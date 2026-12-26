# 企业邮箱与独立部署

使用密码或统一认证登录 OA 后，在「日程与沟通」下打开[邮箱](http://127.0.0.1:8090/mail)。OA 用当前员工的专属凭据访问 Stalwart，浏览器只接收邮件数据。所有邮件、附件和已读状态都保存在邮件服务器，员工资料中的联系邮箱不会被改写。

## 收信、写信和续写

- **收件箱**　点开一封未读邮件后，蓝点和未读数会同步更新。可以标为未读、回复、回复全部或转发。点开收件人一行可查看详细地址。当前文件夹支持按主题、联系人、地址及正文摘要搜索，每页 30 封。
- **写邮件**　在收件人或抄送栏输入姓名、邮箱，用方向键和回车选择。也可以点右侧通讯录，按部门浏览并勾选多人。只允许发送给已启用且开通邮箱的内部员工，发送时会再核验一次。
- **写信窗口**　电脑上拖动标题栏移动窗口，拖动四边或四角调整大小，双击标题栏可最大化或还原。拖动中按 Esc 可取消本次调整。点击减号收起，点击收起后的标题继续写。当前浏览器会按账号记住窗口的位置和尺寸，手机上使用全屏编辑。
- **键盘操作**　用 Tab 将焦点移至标题后，方向键移动窗口，Shift 加方向键调整大小，回车切换最大化与还原。
- **附件**　支持选择文件和拖入窗口，每封最多 5 个，单个最多 5 MB，合计最多 20 MB。转发保留符合限制的附件，可在发出前移除。收件时按纯文本展示正文，不执行邮件中的 HTML 或脚本。
- **草稿箱**　停止输入约 1.3 秒后自动保存。点「存草稿」或关闭写信窗口会先等待保存完成。换设备前确认显示「已保存」。最小化后可以查阅其他邮件。丢弃草稿需要确认。
- **已发送**　邮件提交成功后归档，可查看原文和下载附件。若网络中断且无法确认发送结果，先查已发送及草稿箱，再决定是否重发。

![写信时可以查阅原文，收到保存确认后再换设备](screenshots/mail-compose.png)

<p align="center">
  <img src="screenshots/mail-contacts.png" width="71%" alt="从分部门的通讯录中勾选多位抄送人">
  <img src="screenshots/mobile-mail-compose.png" width="21%" alt="手机端编辑收件人、抄送、正文和附件">
</p>

## 启动和验收

准备 JDK 21、本机 Docker 引擎和 [Docker Compose 2.23.1 或更新版本](https://docs.docker.com/reference/compose-file/configs/)。在 IDE 运行 `FlowOaApplication`，或从仓库根目录执行 `sh ./mvnw spring-boot:run`。Windows 使用 `.\mvnw.cmd spring-boot:run`。不需要另外运行邮件启动脚本。macOS 当前上下文为 OrbStack 时，OA 会尝试唤醒它。其他环境请确保 Docker 引擎可用。

1. 等待控制台出现「邮件服务已就绪」。首次需要下载两个已固定摘要的镜像。期间 OA 登录和审批可以照常使用。
2. 用 OA 管理员登录，打开 [邮件服务状态](http://127.0.0.1:8090/admin/mail/status)。`state` 为 `ready`、`mode` 为 `local` 时即可收发。普通员工无权查看该接口。
3. 用张伟登录 OA，从通讯录选中王芳，写信并添加附件。等自动保存后刷新页面，从草稿箱继续发送。切换到王芳，阅读来信后回复。两个演示账号的初始密码均为 `123456`。

### 自动验收

安装 [浏览器回归依赖](DEVELOPMENT.md#扩展回归) 并配置 `NODE_PATH` 后运行 `node src/test/browser/mail.cjs`。脚本只在本机演示模式操作张伟、王芳两个账号，实际投递一封邮件及其回复，并丢弃本轮额外创建的草稿。可用 `MAIL_OA_PORT` 指定 OA 端口。

使用 Python 3.9 或更新版本验证协议和重启持久化。以下脚本不需要第三方库。

```bash
python3 src/test/mail/roundtrip.py
```

脚本输出 `TOKEN=…`，随后张伟和王芳各发送一封带二进制附件的中文邮件。脚本核对邮件头、正文、附件名与原始字节、已读状态以及 JMAP 收件箱。它还会验证 SMTP 在收件人阶段拒绝外域地址，随即取消该事务。保存编号，停止并重启 OA，等邮件服务就绪后执行只读复验。将下方编号替换为实际值。

```bash
python3 src/test/mail/roundtrip.py --verify 这里填上次的32位编号
```

| 协议 | 本机地址 | 用途 |
| --- | --- | --- |
| JMAP | `https://127.0.0.1:18443/jmap/session` | 发现服务能力，访问邮件接口 |
| SMTP over TLS | `127.0.0.1:10465` | 认证发件，使用隐式 TLS |
| IMAP over TLS | `127.0.0.1:10993` | 收件、附件和邮件标记，使用隐式 TLS |

升级首次启动会补齐缺少的演示邮箱，保留原有三个邮箱的凭据。OA 管理员使用普通邮箱 `oa-admin@flowoa.test`，不能通过 OA 切换到邮件服务管理员。其他演示邮箱使用 `登录名@flowoa.test`。本地演示只开通预置员工，新建员工不会自动获得邮箱。

使用邮件客户端时，登录名填完整地址 `zhangwei@flowoa.test`、`wangfang@flowoa.test` 或 `manager@flowoa.test`。在本人电脑的 `~/.flowoa/mail/local/accounts.json` 查看随机生成的独立密码。测试脚本自动读取此文件，并只信任同目录的 `cert.pem`。不要把邮箱密码、管理凭据或私钥复制到仓库、截图、工单或 OA 配置中。不要全局关闭 TLS 校验。Windows 上 `~` 表示当前用户主目录。

## 数据和生命周期

[本地启动管理器](../src/main/java/com/example/flowoa/mail/LocalMailServer.java) 在 OA 就绪后异步执行。它检查本地 Docker 套接字、目录锁、同名项目和端口，先在隔离网络中启动 [Stalwart](https://stalw.art/docs/install/platform/docker/)，再通过容器内部的 [初始化接口](https://stalw.art/docs/configuration/bootstrap-mode/) 建域、配置证书和演示邮箱。只有配置完成后，HAProxy 才在回环地址转发三项 TLS 服务。引导管理端口不映射到宿主机。

- 自动启动限默认 `demo`、`127.0.0.1` 和默认 H2 文件库或演示内存库。`test`、`prod`、`mysql` 和对外监听的实例不会创建演示容器。`OA_MAIL_ENABLED=false` 可单独关闭邮件模块，不改变 SSO。
- 同一个系统用户只运行一套受管实例。正常停止 OA 时，仅停止本次启动的容器，保留数据卷。已独立运行的一整套服务只接受健康检查。OA 不关闭 Docker 引擎，不停止其他项目。
- Compose 项目名为 `flowoa-mail`。[部署清单](../src/main/resources/mail/compose.yaml) 打包在 JAR 内，启动时复制到 `~/.flowoa/mail/local/`。请在源文件维护清单，运行目录中的副本会更新。
- `flowoa-mail_config` 对应 `/etc/stalwart`，`flowoa-mail_data` 对应 `/var/lib/stalwart`。邮箱账号、邮件、附件及服务配置独立于 H2、MySQL 和 Redis。删除数据卷会丢失邮件。严禁在需要保留数据时使用 `down -v`。
- `admin.txt` 是本地邮件管理员凭据，独立于 OA 的 `admin`。`accounts.json` 保存 11 个演示邮箱的客户端凭据。`cert.pem` 是自签公钥证书，启动时会在到期前 30 天内轮换。请单独安全备份这些文件，恢复时要与对应的数据卷配套。
- 演示域固定为 `flowoa.test`。SMTP 禁止外域转发，投递路由限定在本地，邮件容器仅加入内部网络。容器日志中可能有可选 Web 管理包、IP 地理信息库下载失败的记录。验收使用邮件协议，不依赖这些资源。

## 接入独立邮件服务

将 Stalwart 部署在另一台主机或云内网，由该环境独立管理启动、备份和升级。为 OA 提供受信任的 HTTPS 服务根地址以及实际邮箱域。以下环境变量使用示例域名，部署前替换。

```dotenv
OA_MAIL_ENABLED=true
OA_MAIL_AUTO_START=false
OA_MAIL_ENDPOINT=https://mail.example.org
OA_MAIL_DOMAIN=example.org
OA_MAIL_ACCOUNTS_FILE=/run/secrets/flowoa-mail-accounts.json
```

外部服务需支持 JMAP Mail 和 Submission，主账号的会话用户名及发件身份应与完整邮箱地址一致。预先创建普通企业邮箱，并将绑定文件通过密钥管理系统挂载到绝对路径。POSIX 环境使用应用用户独占的 `0600` 权限。以下是文件格式示意，替换示例值后再挂载，切勿提交实际凭据。

```json
{
  "alice": {
    "employeeId": 42,
    "address": "alice@example.org",
    "password": "<专用邮箱凭据>"
  }
}
```

文件的键为 OA 登录名，`employeeId` 为同一员工的数据库主键。两者都匹配且账号有效才能访问。邮箱必须属于设定的域，不能绑定共享管理员 `admin@…`。人员变动后同步维护绑定和邮箱权限。OA 登录会话用于授权，服务端以映射的专用凭据访问邮箱，未实现向邮件服务器直接传递 Keycloak 令牌。

此模式下 OA 不需要 Docker 权限，不读取演示邮箱凭据，也不创建账号、改动策略或停止远端服务。OA 每 30 秒检查一次 `/jmap/session`，要求服务声明邮件能力，且 `apiUrl` 指向同源 `/jmap/`。反向代理后应将 Stalwart 的 `STALWART_PUBLIC_URL` 设为客户端可访问的 HTTPS 根地址。证书必须受部署环境的 JVM 信任。当前连接检查不代表员工授权或公网投递已经开通。

正式上线时使用企业域名、正式证书、独立身份与密钥管理。演示账号和自签证书仅用于隔离环境。通过公网收发还需单独验证域名解析、收发策略和投递信誉。不要将演示容器直接暴露到公网。

## 冷备份与恢复演练

以下示例用于将同版本、同邮件域的内部实例迁移到另一台受控主机，或恢复到本机新卷。正式环境先制定停机窗口，暂停写入。备份包包含邮件正文、附件和密钥，须在受保护的目录操作，加密保存和传输。示例适用 macOS / Linux 的 Bash 或 Zsh。

**源端**　正常停止管理该实例的 OA，确认两个容器已停止，保留容器和卷。以下命令从只读挂载创建一致的归档，额外保留部署清单。管理凭据和测试客户端凭据需另行安全保存。

```bash
set -e
umask 077
cd "$HOME/.flowoa/mail/local"
backup=$(mktemp -d "$HOME/flowoa-mail-backup.XXXXXXXX")
container=$(docker compose -p flowoa-mail ps -aq mail)
test "$(docker inspect -f '{{.State.Status}}' "$container")" = exited
image=$(docker inspect -f '{{.Config.Image}}' "$container")
docker run --rm --network none --volumes-from "${container}:ro" --entrypoint tar "$image" \
  -czf - -C / etc/stalwart var/lib/stalwart > "$backup/mail.tar.gz"
cp compose.yaml "$backup/"
cd "$backup"
shasum -a 256 mail.tar.gz compose.yaml > SHA256SUMS
pwd
```

**目标端**　进入收到的备份目录。使用新的 Compose 项目名和空卷，确保三个本机端口没有被占用。解包前核对来源与校验值。以下命令会在检测到非空卷时退出。

```bash
set -e
shasum -a 256 -c SHA256SUMS
docker compose -p flowoa-mail-restore run --rm -T --no-deps --entrypoint sh mail -ec '
  test -z "$(ls -A /etc/stalwart)"
  test -z "$(ls -A /var/lib/stalwart)"
  tar xzf - -C /
  test -s /etc/stalwart/config.json
' < mail.tar.gz
docker compose -p flowoa-mail-restore up -d
```

在目标主机用相同的 `accounts.json` 和 `cert.pem` 运行 `roundtrip.py --accounts /安全目录/accounts.json --verify 原编号`，核对历史邮件，再做双向投递。未通过前保留原实例和数据卷。回退时停止目标实例，将访问入口切回源端，再恢复写入。切换期间避免两个实例同时接受写入。

## 故障排查

| 现象 | 检查方式 |
| --- | --- |
| `off` | 确认当前 profile、`server.address` 和邮件开关。 |
| `starting` 持续较久 | 运行 `docker version` 和 `docker compose version`，查看镜像下载和可用空间。 |
| `unavailable` | 查看 OA 启动日志、`docker compose -p flowoa-mail -f ~/.flowoa/mail/local/compose.yaml ps -a` 和端口占用。启动失败时排除故障后重启 OA。运行期间连接中断会自动复查。 |
| 仅部分容器运行 | 核对项目来源后，在本机邮件目录执行 `docker compose -p flowoa-mail stop`，再重新启动 OA。 |
| 本地凭据丢失 | 恢复与数据卷匹配的凭据备份。不要通过删除数据卷来重置账号。 |
| 远端不可用 | 检查证书链、服务根地址、JMAP 能力、反向代理和 `apiUrl`，确认明确关闭自动启动。 |
