# 本地邮件服务与独立部署

本地启动 FlowOA 后，张伟、王芳和周启航可以通过标准邮件协议互发邮件。邮件、附件和已读状态由 Stalwart 保存，OA 负责启动本地服务并检查可用性。这个阶段提供邮件基础服务，尚未接入 OA 收件箱页面、统一登录和员工账号自动开通。原员工资料中的联系方式不会被改写。

## 启动和验收

准备 JDK 21、本机 Docker 引擎和 [Docker Compose 2.23.1 或更新版本](https://docs.docker.com/reference/compose-file/configs/)。在 IDE 运行 `FlowOaApplication`，或从仓库根目录执行 `sh ./mvnw spring-boot:run`。Windows 使用 `.\mvnw.cmd spring-boot:run`。不需要另外运行邮件启动脚本。macOS 当前上下文为 OrbStack 时，OA 会尝试唤醒它。其他环境请确保 Docker 引擎可用。

1. 等待控制台出现「邮件服务已就绪」。首次需要下载两个已固定摘要的镜像。期间 OA 登录和审批可以照常使用。
2. 用 OA 管理员登录，打开 [邮件服务状态](http://127.0.0.1:8090/admin/mail/status)。`state` 为 `ready`、`mode` 为 `local` 时即可收发。普通员工无权查看该接口。
3. 使用 Python 3.9 或更新版本运行验收。脚本只操作下列两个本机测试邮箱，不需要安装第三方库。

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

使用邮件客户端时，登录名填完整地址 `zhangwei@flowoa.test`、`wangfang@flowoa.test` 或 `manager@flowoa.test`。在本人电脑的 `~/.flowoa/mail/local/accounts.json` 查看随机生成的独立密码。测试脚本自动读取此文件，并只信任同目录的 `cert.pem`。不要把邮箱密码、管理凭据或私钥复制到仓库、截图、工单或 OA 配置中。不要全局关闭 TLS 校验。Windows 上 `~` 表示当前用户主目录。

## 数据和生命周期

[本地启动管理器](../src/main/java/com/example/flowoa/mail/LocalMailServer.java) 在 OA 就绪后异步执行。它检查本地 Docker 套接字、目录锁、同名项目和端口，先在隔离网络中启动 [Stalwart](https://stalw.art/docs/install/platform/docker/)，再通过容器内部的 [初始化接口](https://stalw.art/docs/configuration/bootstrap-mode/) 建域、配置证书和演示邮箱。只有配置完成后，HAProxy 才在回环地址转发三项 TLS 服务。引导管理端口不映射到宿主机。

- 自动启动限默认 `demo`、`127.0.0.1` 和默认 H2 文件库或演示内存库。`test`、`prod`、`mysql` 和对外监听的实例不会创建演示容器。`OA_MAIL_ENABLED=false` 可单独关闭邮件模块，不改变 SSO。
- 同一个系统用户只运行一套受管实例。正常停止 OA 时，仅停止本次启动的容器，保留数据卷。已独立运行的一整套服务只接受健康检查。OA 不关闭 Docker 引擎，不停止其他项目。
- Compose 项目名为 `flowoa-mail`。[部署清单](../src/main/resources/mail/compose.yaml) 打包在 JAR 内，启动时复制到 `~/.flowoa/mail/local/`。请在源文件维护清单，运行目录中的副本会更新。
- `flowoa-mail_config` 对应 `/etc/stalwart`，`flowoa-mail_data` 对应 `/var/lib/stalwart`。邮箱账号、邮件、附件及服务配置独立于 H2、MySQL 和 Redis。删除数据卷会丢失邮件。严禁在需要保留数据时使用 `down -v`。
- `admin.txt` 是本地邮件管理员凭据，独立于 OA 的 `admin`。`accounts.json` 是三个演示邮箱的客户端凭据。`cert.pem` 是自签公钥证书，启动时会在到期前 30 天内轮换。请单独安全备份这些文件，恢复时要与对应的数据卷配套。
- 演示域固定为 `flowoa.test`。SMTP 禁止外域转发，投递路由限定在本地，邮件容器仅加入内部网络。容器日志中可能有可选 Web 管理包、IP 地理信息库下载失败的记录。验收使用邮件协议，不依赖这些资源。

## 接入独立邮件服务

将 Stalwart 部署在另一台主机或云内网，由该环境独立管理启动、备份和升级。为 OA 提供受信任的 HTTPS 服务根地址以及实际邮箱域。以下环境变量使用示例域名，部署前替换。

```dotenv
OA_MAIL_ENABLED=true
OA_MAIL_AUTO_START=false
OA_MAIL_ENDPOINT=https://mail.example.org
OA_MAIL_DOMAIN=example.org
```

此模式下 OA 不需要 Docker 权限，不读取本机邮箱凭据，也不创建账号、改动策略或停止远端服务。OA 每 30 秒检查一次 `/jmap/session`，要求服务声明邮件能力，且 `apiUrl` 指向同源 `/jmap/`。反向代理后应将 Stalwart 的 `STALWART_PUBLIC_URL` 设为客户端可访问的 HTTPS 根地址。证书必须受部署环境的 JVM 信任。当前连接检查不代表员工授权或公网投递已经开通。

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
