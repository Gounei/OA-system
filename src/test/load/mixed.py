#!/usr/bin/env python3
"""五角色并发读写，目标仅限本脚本启动的临时 FlowOA 进程。"""
import argparse
from collections import Counter, defaultdict
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
import hashlib
import http.client
from http.cookies import SimpleCookie
import json
import math
import os
from pathlib import Path
import re
import signal
import socket
import subprocess
import sys
import tempfile
import threading
import time
from urllib.parse import urlencode, urlsplit
import uuid

# 与 DataInitializer 中公开的内存演示数据对应。
ROLE = [('employee', 'zhangwei', '123456'), ('manager', 'manager', 'manager123'),
        ('hr', 'hr', 'hr123'), ('finance', 'finance', 'finance123'), ('admin', 'admin', 'admin123')]
HOST = '127.0.0.1'


@contextmanager
def instance(jar, stop):
    context = '/load-' + uuid.uuid4().hex
    with tempfile.TemporaryDirectory(prefix='oa-mixed-') as tmp, socket.socket() as unused:
        # 缓存关闭。保留一个未监听端口，避免任何 Redis 客户端接触常驻实例。
        unused.bind((HOST, 0))
        command = ['java', '-Xmx512m', '-Duser.home=' + tmp, '-Djava.io.tmpdir=' + tmp,
                   '-jar', str(jar), '--spring.config.location=classpath:/',
                   '--spring.profiles.active=demo', '--server.address=' + HOST, '--server.port=0',
                   '--server.servlet.context-path=' + context,
                   '--spring.datasource.url=jdbc:h2:mem:load;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1',
                   '--spring.cache.type=none', '--spring.data.redis.port=' + str(unused.getsockname()[1]),
                   '--oa.sso.enabled=false', '--oa.mail.enabled=false', '--oa.mail.auto-start=false']
        env = {k: os.environ[k] for k in ('PATH', 'JAVA_HOME', 'LANG', 'SYSTEMROOT') if k in os.environ}
        # 仅读取子进程宣告的端口，要求同一行出现本轮随机上下文。
        log_path = Path(tmp) / 'startup.log'
        with log_path.open('w') as log:
            proc = subprocess.Popen(command, cwd=tmp, env=env, stdout=log,
                                    stderr=subprocess.STDOUT, start_new_session=True)
            try:
                for _ in range(600):
                    if proc.poll() is not None or stop.wait(.1):
                        raise RuntimeError('隔离应用启动失败或已中断')
                    match = re.search(r'Tomcat started on port (\d+) .*' + context,
                                      log_path.read_text(errors='replace'))
                    if match:
                        # Spring 在 ApplicationRunner 初始化演示数据前已启动 Web 端口。
                        if stop.wait(2.5) or proc.poll() is not None:
                            raise RuntimeError('演示数据初始化中断')
                        yield int(match[1]), context, proc
                        return
                raise RuntimeError('等待临时端口超时')
            finally:
                if proc.poll() is None:
                    proc.terminate()
                    try:
                        proc.wait(timeout=12)
                    except subprocess.TimeoutExpired:
                        proc.kill()
                        proc.wait()


class CheckFailed(Exception):
    pass


def field(page, name):
    found = re.search(r'<input\b[^>]*\bname="' + name + r'"[^>]*>', page)
    value = found and re.search(r'\bvalue="([^"]*)"', found[0])
    if not value:
        raise CheckFailed('missing_' + name)
    return value[1]


class Session:
    def __init__(self, index, server):
        port, self.prefix, self.proc = server
        self.connection = http.client.HTTPConnection(HOST, port, timeout=12)
        self.cookies = SimpleCookie()
        self.index = index
        self.role, self.name, self.password = ROLE[index % len(ROLE)]
        self.times = defaultdict(Counter)
        self.errors = Counter()
        self.verified = 0

    def request(self, path, data=None, redirect=None):
        if self.proc.poll() is not None:
            raise CheckFailed('server_stopped')
        headers = {'Cookie': self.cookies.output(header='', sep=';').strip()}
        if data:
            headers['Content-Type'] = 'application/x-www-form-urlencoded'
        self.connection.request('POST' if data else 'GET', self.prefix + path,
                                urlencode(data) if data else None, headers)
        response = self.connection.getresponse()
        page = response.read().decode()
        for k, value in response.getheaders():
            if k.lower() == 'set-cookie':
                self.cookies.load(value)
        if response.status != (302 if redirect else 200):
            raise CheckFailed('http_' + str(response.status))
        if redirect and urlsplit(response.getheader('Location', '')).path != self.prefix + redirect:
            raise CheckFailed('wrong_redirect')
        return page

    def login(self):
        token = field(self.request('/login'), '_csrf')
        self.request('/login', dict(username=self.name, password=self.password, _csrf=token), '/dashboard')
        form = self.request('/applications/new/leave')
        self.csrf = field(form, '_csrf')
        self.key = str(uuid.UUID(field(form, 'submissionId')))
        self.version = int(field(form, 'draftVersion'))

    def operation(self, path):
        if path == 'save':
            self.title = f'Load-{self.index}-{self.verified + 1}'
            self.request('/applications/drafts', dict(type='LEAVE', submissionId=self.key,
                         draftVersion=self.version, title=self.title, _csrf=self.csrf),
                         '/applications/drafts')
        elif path == 'verify':
            page = self.request('/applications/drafts/' + self.key)
            if (field(page, 'title') != self.title or field(page, 'submissionId') != self.key or
                    int(field(page, 'draftVersion')) != self.version + 1):
                raise CheckFailed('draft_mismatch')
            self.version += 1
            self.verified += 1
        elif 'app-shell' not in self.request(path):
            raise CheckFailed('missing_workspace')

    def run(self, deadline, pause, stop):
        # 每个会话只更新自己的一个草稿。写入异常时停止该会话，避免重放未确认的提交。
        while time.monotonic() < deadline and not stop.is_set():
            for path in ('/todos', '/applications', '/tasks', 'save', 'verify'):
                if stop.is_set():
                    return
                start = time.monotonic()
                try:
                    self.operation(path)
                except Exception as error:
                    code = str(error) if isinstance(error, CheckFailed) else type(error).__name__
                    self.errors[path + ':' + code] += 1
                    return
                finally:
                    self.times[path][round((time.monotonic() - start) * 1000)] += 1
            stop.wait(min(pause, max(0, deadline - time.monotonic())))


def metrics(histogram):
    n = sum(histogram.values())
    out = {'requests': n}
    count = 0
    for ms, frequency in sorted(histogram.items()):
        count += frequency
        for q in (50, 95, 99):
            if count >= math.ceil(n * q / 100):
                out.setdefault(f'p{q}_ms', ms)
    return out


def main():
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument('--jar', type=Path, default=Path('target/flowoa-1.0.0.jar'))
    parser.add_argument('--sessions', type=int, default=10)
    parser.add_argument('--seconds', type=int, default=30)
    parser.add_argument('--pause-ms', type=int, default=100)
    args = parser.parse_args()
    if args.sessions not in range(5, 101, 5) or args.seconds < 1 or args.pause_ms < 0:
        parser.error('会话数须为 5 至 100 的 5 的倍数，秒数为正，间隔不得为负')
    if not args.jar.is_file() or args.jar.suffix != '.jar':
        parser.error('请指定本地 FlowOA jar')
    jar = args.jar.resolve()
    stop = threading.Event()
    for sig in (signal.SIGINT, signal.SIGTERM):
        signal.signal(sig, lambda *_: stop.set())
    with jar.open('rb') as content:
        fingerprint = hashlib.sha256()
        for chunk in iter(lambda: content.read(1 << 20), b''):
            fingerprint.update(chunk)
    with instance(jar, stop) as server:
        clients = [Session(i, server) for i in range(args.sessions)]
        try:
            with ThreadPoolExecutor(max_workers=args.sessions) as pool:
                list(pool.map(Session.login, clients))
                start = time.monotonic()
                list(pool.map(lambda c: c.run(start + args.seconds, args.pause_ms / 1000, stop), clients))
                elapsed = time.monotonic() - start
        finally:
            for client in clients:
                client.connection.close()

    histograms = defaultdict(Counter)
    verified, errors = Counter(), Counter()
    for client in clients:
        for path, histogram in client.times.items():
            histograms[path].update(histogram)
            histograms['all'].update(histogram)
        verified[client.role] += client.verified
        errors.update(client.errors)
    ok = not stop.is_set() and not errors and all(c.verified for c in clients)
    report = dict(ok=ok, jar_sha256=fingerprint.hexdigest(), interrupted=stop.is_set(),
                  sessions=args.sessions, seconds=round(elapsed, 3), pause_ms=args.pause_ms,
                  requests_per_second=round(sum(histograms['all'].values()) / elapsed, 1),
                  timings={k: metrics(v) for k, v in histograms.items()}, verified_writes=verified,
                  failed=sum(errors.values()), errors=errors)
    print(json.dumps(report, indent=2))
    return 0 if ok else 1


if __name__ == '__main__':
    try:
        sys.exit(main())
    except Exception as exc:
        reason = str(exc) if isinstance(exc, (CheckFailed, RuntimeError)) else type(exc).__name__
        print('隔离测试未完成：' + reason, file=sys.stderr)
        sys.exit(1)
