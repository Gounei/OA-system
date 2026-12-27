# FlowOA 核心服务部署与恢复

这套配置用于在一台独立主机上验收 OA、MySQL 8.4 和 Redis 7.4。默认仅监听 [127.0.0.1:18099](http://127.0.0.1:18099/login)。它使用单独的 MySQL 数据卷，不读取桌面版 8090 的 H2 数据、邮件或统一登录配置。若只需体验完整的本地演示，按[本地启动](DEVELOPMENT.md#本地启动)运行即可。

## 首次启动

在仓库根目录执行。需要 JDK 21、Bash、OpenSSL、Docker 和支持 `up --wait` 的 Compose v2 或更新版本。请从要发布的提交独立构建，避免覆盖正在运行的本地程序包。若已取得同版本的构建产物，将它放在 `target/flowoa-1.0.0.jar` 后跳过第一行。

```bash
sh ./mvnw clean package
bash ops/stack.sh init
bash ops/stack.sh config -q
bash ops/stack.sh up -d --build --wait --wait-timeout 300
bash ops/stack.sh ps
curl --fail --show-error http://127.0.0.1:18099/healthz
```

1. `init` 将四个独立随机值写入 Git 忽略的 `.tools/compose.env`，权限为 `0600`，遇到已有文件会停止。用本机受信任的编辑器读取 `FLOWOA_BOOTSTRAP_PASSWORD`，使用 `admin` 首次登录并按提示修改密码。不要把环境文件、未脱敏的 Compose 配置或备份提交到仓库。
2. 在首次改密后从环境文件移除 `FLOWOA_BOOTSTRAP_PASSWORD` 一行，执行 `bash ops/stack.sh up -d --wait app`。已有管理员不会被重置。删除环境文件或重新生成密码无法修改已初始化的 MySQL 账号。请将凭据单独保管。
3. 空库仅初始化管理员、总经办和流程模板。配置部门、审批人和相应角色后再发起申请。用印办理需在环境文件设置 `OA_SEAL_CUSTODIAN`。按主备顺序填写获授权的在职员工登录名，以英文逗号分隔。详见[交接与印章授权](DEVELOPMENT.md#交接与印章授权)。调整配置后重新创建应用容器，核对在办用印单。
4. 并行运行多个实例时，在每个终端先设置独立的 `COMPOSE_PROJECT_NAME`、`FLOWOA_PORT` 和 `FLOWOA_ENV_FILE`，此后备份、升级和停机也沿用相同变量。默认项目名为 `flowoa-core`。切换项目名会生成新的卷，请先确认目标再操作。

## 运行检查与停机

| 检查项 | 正常结果 | 失败时处理 |
| --- | --- | --- |
| `bash ops/stack.sh ps` | 三个服务均为 healthy | 检查 `bash ops/stack.sh logs --tail 100 app mysql redis`，按需在本机脱敏 |
| `GET /healthz` | HTTP 200，包含 UP | 若为 503，检查数据库连接、启动日志与表结构版本 |
| `bash ops/stack.sh exec -T redis redis-cli ping` | PONG | 查验 Redis 状态与连接配置。缓存重建后复查待办计数 |
| 首次登录与操作 | 可创建员工、保存流程并查询历史 | 核对账号授权、模板及持久化卷名称 |

MySQL 和 Redis 仅接入内部网络。MySQL 初始化脚本只在空卷执行，应用账号仅有业务库增删改查权限，启动时校验表结构。Redis 仅保留可重建数据。每个服务的日志在本机轮转，最多保留 3 份，每份 10 MB。

短暂停机用 `bash ops/stack.sh stop`，恢复用 `bash ops/stack.sh up -d --wait`。下线时 `bash ops/stack.sh down` 保留数据卷。日常操作请勿附加 `-v`。

## MySQL 备份与隔离恢复

在管理员维护的主机执行。运行期间避免迁移表结构。备份脚本从本项目的 MySQL 容器读取 `flowoa` 库，使用 InnoDB 一致性快照，包括申请附件、密码摘要和审计记录。默认输出至 `.tools/db-backups/`，可用 `FLOWOA_BACKUP_DIR` 指向受保护的独立目录。

```bash
archive=$(bash ops/database.sh backup) &&
  bash ops/database.sh restore-test "$archive"
```

- 备份生成 `.sql.gz` 和同名 `.sha256`。校验和用于发现文件损坏。备份含敏感数据，须加密后离机保存，恢复时只使用可信来源。可将备份命令加入主机的定时任务，单独监控退出码、最近成功时间和存储容量。
- 恢复演练先检查文件摘要，再创建独立的 MySQL 8.4 容器。该容器无网络、无生产卷挂载。导入后逐项比对当前版本[建库脚本](schema-mysql.sql)中的表名和按主键排序的所有数据行摘要，打印员工、申请与附件条数，演练通过或导入失败时均移除本次容器及其匿名数据卷。请预留完整副本的磁盘空间，使用备份对应版本执行。
- 跨版本升级前，暂停业务写入，记录版本、备份路径及演练结果。按[迁移顺序](DEVELOPMENT.md#存量库升级)用单独的 DDL 账号完成升级，重新构建并启动应用。若需要回退表结构，在新卷恢复与旧版匹配的备份，验证登录、审批记录和附件后再切换，保留故障卷供核查。不要将演练脚本当成原库覆盖工具。

## 外部服务和正式环境

- **邮件**。默认关闭。需要企业邮箱时，参照[独立服务接入](MAIL.md#接入独立邮件服务)在 Compose 覆盖文件中设置应用环境变量，并将员工绑定文件只读挂载至容器，运行用户 UID 10001 需可读。不要挂载 Docker 管理套接字。邮件数据另按[冷备份与恢复演练](MAIL.md#冷备份与恢复演练)执行。
- **统一登录**。MySQL 环境使用 OA 账号登录，本地 Keycloak 自动启动和演示账号绑定仅供本机演示。接入企业身份源还需落实[正式部署边界](SSO.md#部署边界)，验证员工生命周期和回调域名。
- **对外服务**。本配置仅供受控主机。正式上线前应配置 HTTPS 入口、会话 Cookie、安全的凭据注入及镜像版本锁定。当前 MySQL 内部连接要求加密，跨主机部署须配置受信任证书并校验服务端身份。反向代理应为聊天事件流关闭缓冲，参见[多实例消息](DEVELOPMENT.md#计数更新与多实例消息)。

## 可选监控

核心服务的 `/healthz` 只返回总体状态。数据库不可用时会影响就绪判断。Redis 可以降级到数据库，单独观察缓存状态。指标默认关闭，普通登录和管理员登录都不授予采集权限。

在已有核心栈配置的目录执行以下命令。切换模式时应用容器会重建，请安排维护时间。

```bash
bash ops/stack.sh init-monitor
export FLOWOA_MONITOR=1
bash ops/stack.sh up -d --wait --wait-timeout 300
bash ops/stack.sh exec -T prometheus promtool check config /etc/prometheus/flowoa.yml
```

- 监控密码与采集令牌单独保存在 `FLOWOA_ENV_FILE` 对应路径后追加 `.monitor` 的文件中，默认为 `.tools/compose.env.monitor`。只初始化一次。打开 [Grafana 运行概览](http://127.0.0.1:13001/d/flowoa-runtime)，使用 Grafana 用户 `admin` 和其中的 `FLOWOA_GRAFANA_PASSWORD` 登录。端口可用 `FLOWOA_GRAFANA_PORT` 修改。
- Prometheus 通过内部网络每 15 秒采集一次。看板显示采集状态、请求速率、P95、5xx 次数、进程 CPU、JVM 堆内存、活跃数据库连接数、Redis 降级状态。流量统计包含健康检查，低流量下 P95 仅供参考。指标保留时间上限 7 天，大小目标 512 MB。
- 采集不可达、持续出现服务端错误或 Redis 长时间降级会触发[告警规则](../ops/monitoring/alerts.yml)。用 `bash ops/stack.sh exec -T prometheus wget -qO- http://127.0.0.1:9090/api/v1/alerts` 检查当前告警。未默认向外发送消息。生产值班通知需配置受控的告警接收端。
- 运维命令应始终在同一终端保留 `FLOWOA_MONITOR=1`。关闭监控并恢复核心栈时，先用该变量执行 `bash ops/stack.sh down`，再执行 `unset FLOWOA_MONITOR` 和 `bash ops/stack.sh up -d --wait`。两次操作均保留数据卷。
- 直接运行 JAR 时可设置 `OA_METRICS_ENABLED=true` 和独立的 `OA_METRICS_TOKEN`。后者应使用随机生成的至少 32 字符值。采集器请求 `GET /internal/metrics` 时以 Bearer 方式携带该令牌。仅允许内网采集，反向代理不得公开此路径。

## 定时备份示例

以下是主机计划任务示例，按部署路径调整。执行账号需具备 Docker 访问权限及独立备份目录的写权限。用绝对路径，设置能找到 Docker、Bash、OpenSSL 的 PATH。先手动成功执行一次并验证恢复，再根据保留策略启用。

```cron
15 2 * * * cd /opt/flowoa && FLOWOA_BACKUP_DIR=/srv/flowoa-backups /bin/bash ops/database.sh backup
```

此任务仅创建快照及校验文件。独立监控备份失败、最近成功时间和剩余空间，并按公司制度安排加密副本和定期恢复。邮件卷、身份提供方和主机配置另行备份。
