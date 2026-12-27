#!/usr/bin/env bash
# 用法：bash ops/verify-sso.sh [可执行 JAR]。需要 Python 3、lsof、JDK 21、Chrome、Node 和 playwright-core。
# 只使用本机已缓存的 Keycloak 发行包，可用 FLOWOA_KEYCLOAK_ARCHIVE 指定。不会启动默认演示实例。
set -euo pipefail
umask 077
root=$(cd "$(dirname "$0")/.." && pwd)
exec python3 - "$root" "${1:-$root/target/flowoa-1.0.0.jar}" <<'PY'
import contextlib
import hashlib
import json
import os
from pathlib import Path
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import time
import urllib.request
import zipfile

repo, jar = map(Path, sys.argv[1:])
version = '26.8.4'
filename = 'keycloak-' + version + '.zip'
archive = Path(os.getenv('FLOWOA_KEYCLOAK_ARCHIVE', Path.home() / '.cache/flowoa-sso/local' / filename))
if not archive.is_file():
    sys.exit(f'未找到 {filename}，请用 FLOWOA_KEYCLOAK_ARCHIVE 指定本机发行包。')
if not jar.is_file():
    sys.exit('未找到可执行 JAR，请先打包或指定 JAR 路径。')
with zipfile.ZipFile(jar) as bundle:
    installer = bundle.read('BOOT-INF/classes/com/example/flowoa/sso/KeycloakProcess.class')
    if filename.encode() not in installer:
        sys.exit('构建产物与本地 Keycloak 版本不一致，请先更新验收脚本。')
for tool in ('java', 'node', 'lsof'):
    if not shutil.which(tool):
        sys.exit('缺少 ' + tool)
script = repo / 'src/test/browser/sso.cjs'

@contextlib.contextmanager
def child(command, output):
    # 独立进程组只用于本次测试。先让 OA 的关闭钩子退出门户和 Keycloak。
    proc = subprocess.Popen(command, env=env, cwd=tmp, start_new_session=True,
                            stdout=output, stderr=subprocess.STDOUT)
    try:
        yield proc
    finally:
        if proc.poll() is None:
            proc.terminate()
            try:
                proc.wait(timeout=18)
            except subprocess.TimeoutExpired:
                os.killpg(proc.pid, signal.SIGKILL)
                proc.wait(timeout=5)
        with contextlib.suppress(ProcessLookupError):
            os.killpg(proc.pid, signal.SIGTERM)

def owns_listener(port, group):
    check = subprocess.run(['lsof', '-nP', '-iTCP:' + port, '-sTCP:LISTEN', '-Fpn'],
                           capture_output=True, text=True)
    if check.returncode == 1 and not check.stdout and not check.stderr:
        return False
    check.check_returncode()
    lines = check.stdout.splitlines()
    pids = [int(s[1:]) for s in lines if s.startswith('p')]
    if len(pids) != 1 or os.getpgid(pids[0]) != group or 'n127.0.0.1:' + port not in lines:
        sys.exit('监听地址或进程归属不符，停止测试。')
    return True

def stop(signum, frame):
    raise SystemExit(128 + signum)

signal.signal(signal.SIGTERM, stop)
with tempfile.TemporaryDirectory(prefix='flowoa-sso-') as work, contextlib.ExitStack() as stack:
    tmp = Path(work).resolve()
    home = tmp / 'home'
    cache = home / '.cache/flowoa-sso/local'
    cache.mkdir(parents=True)
    shutil.copyfile(archive, cache / filename)
    shutil.copyfile(jar, tmp / 'app.jar')
    print('验收包 SHA-256', hashlib.sha256((tmp / 'app.jar').read_bytes()).hexdigest(), flush=True)

    # 由系统分配互不重复的临时端口。最后一个端口保留不监听，避免误连已有 Redis。
    sockets = [stack.enter_context(socket.socket()) for _ in range(4)]
    for sock in sockets:
        sock.bind(('127.0.0.1', 0))
    oa, idp, portal, unused = [str(s.getsockname()[1]) for s in sockets]
    env = {key: os.environ[key] for key in ('PATH', 'LANG', 'LC_ALL', 'JAVA_HOME', 'NODE_PATH', 'CHROME_PATH')
           if key in os.environ}
    env.update(HOME=str(home), TMPDIR=str(tmp), SPRING_PROFILES_ACTIVE='demo,sso',
               SSO_OA_PORT=oa, SSO_IDP_PORT=idp, SSO_PORTAL_PORT=portal, SSO_TEST_DISABLE='1',
               SPRING_CACHE_TYPE='none', REDIS_PORT=unused, OA_MAIL_ENABLED='false', OA_MAIL_AUTO_START='false')
    java = ['java', '-Duser.home=' + str(home), '-Djava.io.tmpdir=' + str(tmp), '-jar', 'app.jar',
            '--server.address=127.0.0.1', '--server.port=' + oa,
            '--spring.datasource.url=jdbc:h2:mem:flowoa-sso;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1']
    for sock in sockets[:3]:
        sock.close()
    print('临时回环端口 OA / Keycloak / 门户', oa, idp, portal, flush=True)
    http = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    with (tmp / 'app.log').open('wb') as log, child(java, log) as app:
        deadline = time.monotonic() + 150
        while app.poll() is None and time.monotonic() < deadline:
            time.sleep(1)
            if not owns_listener(oa, app.pid):
                continue
            with http.open('http://127.0.0.1:' + oa + '/login/sso-status', timeout=5) as response:
                state = json.load(response)['state']
            if state == 'off':
                sys.exit('临时 SSO 启动失败，请检查本地发行包及 Java 环境。')
            if state == 'ready' and all(owns_listener(port, app.pid) for port in (idp, portal)):
                break
        else:
            sys.exit('OA 启动失败或统一认证准备超时。')
        with child(['node', str(script)], None) as browser:
            result = browser.wait(timeout=180)
            if result:
                sys.exit('SSO 浏览器验证未通过。')
    if any(owns_listener(port, app.pid) for port in (oa, idp, portal)):
        sys.exit('测试服务尚未退出。')
    print('SSO 验收完成，三个临时监听端口已释放。')
PY
