"""本机邮件验收（Python 3.9+）。首次双向投递，重启后用 --verify TOKEN 只读复查。"""
import argparse
import base64
import http.client
import imaplib
import json
import re
import secrets
import smtplib
import ssl
import sys
import time
from contextlib import closing
from email import policy
from email.message import EmailMessage
from email.parser import BytesParser
from email.utils import formatdate
from pathlib import Path

HOST = "127.0.0.1"
USERS = ("zhangwei", "wangfang")


def check(ok, message):
    if not ok:
        raise RuntimeError(message)


def options():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--accounts", type=Path, default=Path.home() / ".flowoa/mail/local/accounts.json")
    parser.add_argument("--smtp-port", type=int, default=10465)
    parser.add_argument("--imap-port", type=int, default=10993)
    parser.add_argument("--jmap-port", type=int, default=18443)
    parser.add_argument("--verify", metavar="TOKEN", help="只读取此前的两封验收邮件")
    parser.add_argument("--ca", type=Path, help="受信任的 PEM 证书，默认使用账号文件同目录的 cert.pem")
    args = parser.parse_args()
    if not all(1 <= p <= 65535 for p in (args.smtp_port, args.imap_port, args.jmap_port)):
        parser.error("端口必须在 1 到 65535 之间")
    if args.verify is not None and not re.fullmatch("[0-9a-f]{32}", args.verify):
        parser.error("请使用上次输出的 32 位验收编号")
    return args


def verify_jmap(port, context, account):
    auth = base64.b64encode(f"{account['address']}:{account['password']}".encode()).decode()
    headers = {"Authorization": "Basic " + auth, "Content-Type": "application/json"}
    mail = "urn:ietf:params:jmap:mail"
    # 只访问本机固定端点，不把认证信息转发到会话返回的其他地址。
    with closing(http.client.HTTPSConnection(HOST, port, timeout=10, context=context)) as conn:
        conn.request("GET", "/jmap/session", headers=headers)
        response = conn.getresponse()
        check(response.status == 200, "JMAP 登录失败")
        session = json.load(response)
        check(session["username"] == account["address"], "JMAP 账号不一致")
        query = {"accountId": session["primaryAccounts"][mail], "properties": ["id", "role"]}
        body = {"using": ["urn:ietf:params:jmap:core", mail], "methodCalls": [["Mailbox/get", query, "m"]]}
        conn.request("POST", "/jmap/", body=json.dumps(body), headers=headers)
        response = conn.getresponse()
        check(response.status == 200, "JMAP 请求失败")
        method, result, _ = json.load(response)["methodResponses"][0]
        check(method == "Mailbox/get" and any(item["role"] == "inbox" for item in result["list"]),
              "JMAP 未返回收件箱")


def message(sender, recipient, token):
    mail = EmailMessage(policy=policy.SMTP)
    mail["From"], mail["To"] = sender, recipient
    mail["Date"] = formatdate(localtime=True)
    mail["Message-ID"] = f"<flowoa.{token}.{sender}>"
    mail["Subject"] = f"本地邮件验收 {token}"
    mail.set_content(f"你好，正在核对 {sender} 发给 {recipient} 的中文邮件。", cte="base64")
    mail.add_attachment(b"FlowOA\x00\xff\r\n" + token.encode("ascii"), maintype="application",
                        subtype="octet-stream", filename="验收附件.bin")
    return mail


def verify(box, expected, token, readonly):
    check(box.select("INBOX", readonly=readonly)[0] == "OK", "无法打开收件箱")

    def uid(command, *params):
        status, rows = box.uid(command, *params)
        check(status == "OK", f"IMAP {command} 失败")
        return rows

    # 用主题中的独立编号定位，再核对完整 Message-ID 后才标记已读。
    deadline = time.monotonic() + 30
    while True:
        ids = uid("SEARCH", None, "SUBJECT", token)[0].split()
        if ids:
            break
        check(time.monotonic() < deadline, "等待投递超时")
        time.sleep(0.5)
        box.noop()
    check(len(ids) == 1, "同一编号出现了重复投递")
    key = ids[0]
    raw = uid("FETCH", key, "(BODY.PEEK[])")[0][1]
    received = BytesParser(policy=policy.default).parsebytes(raw)
    for header in ("Message-ID", "From", "To", "Subject"):
        check(received[header] == expected[header], f"邮件头 {header} 不一致")
    check(received.get_body().get_content().splitlines() == expected.get_body().get_content().splitlines(),
          "中文正文不一致")
    attachments = list(received.iter_attachments())
    original = next(expected.iter_attachments())
    check(len(attachments) == 1 and attachments[0].get_filename() == original.get_filename()
          and attachments[0].get_payload(decode=True) == original.get_payload(decode=True), "附件名或原始字节不一致")
    if not readonly:
        uid("STORE", key, "+FLAGS.SILENT", r"(\Seen)")
    check(rb"\Seen" in imaplib.ParseFlags(uid("FETCH", key, "(FLAGS)")[0]), "已读标记未保存")


def main():
    args = options()
    accounts = json.loads(args.accounts.expanduser().read_text(encoding="utf-8"))
    for user in USERS:
        check(accounts[user]["address"] == user + "@flowoa.test" and accounts[user]["password"],
              "仅允许两个指定的 flowoa.test 演示账号")
    context = ssl.create_default_context(cafile=(args.ca or args.accounts.with_name("cert.pem")).expanduser())
    token = args.verify or secrets.token_hex(16)
    print(f"TOKEN={token}", flush=True)
    for sender, recipient in (USERS, USERS[::-1]):
        src, dst = accounts[sender], accounts[recipient]
        mail = message(src["address"], dst["address"], token)
        if args.verify is None:
            with smtplib.SMTP_SSL(HOST, args.smtp_port, local_hostname="oa.flowoa.test",
                                 timeout=10, context=context) as smtp:
                smtp.login(src["address"], src["password"])
                # 外域仅探测 RCPT 拒绝策略，结束本次事务后才投递内网邮件。
                check(smtp.mail(src["address"])[0] == 250, "SMTP 发件人未获允许")
                status, _ = smtp.rcpt("nobody@external.invalid")
                check(smtp.rset()[0] == 250 and status == 550, "SMTP 未按预期拒绝外域收件人或重置事务")
                smtp.send_message(mail)
        with imaplib.IMAP4_SSL(HOST, args.imap_port, timeout=10, ssl_context=context) as box:
            box.login(dst["address"], dst["password"])
            verify(box, mail, token, args.verify is not None)
        verify_jmap(args.jmap_port, context, dst)
        print(f"PASS {sender} → {recipient} 中文正文、附件、已读状态与 JMAP 收件箱")


if __name__ == "__main__":
    try:
        main()
    except RuntimeError as exc:
        sys.exit(str(exc))
    except Exception as exc:
        # 服务端错误文本可能带有凭据，不直接打印。
        sys.exit(f"邮件验收未完成（{type(exc).__name__}），请检查本机服务、测试账号和 TLS 配置")
