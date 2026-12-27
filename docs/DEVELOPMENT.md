# FlowOA 开发与部署指南

[产品介绍](../README.md) · [本地启动](#本地启动) · [技术架构](#技术架构) · [配置说明](#配置说明) · [切换到 MySQL](#切换到-mysql) · [Redis 缓存设计](#redis-缓存设计) · [测试与验证](#测试与验证) · [常见问题](#常见问题)

所有命令均在仓库根目录执行。使用 **JDK 21**，项目已包含 Maven Wrapper。首次构建需要联网下载依赖。

| 使用场景 | 启动配置 | 数据与认证 |
| --- | --- | --- |
| 本机开发、试用产品 | 默认 `demo` | H2 文件库保留业务数据，支持密码登录，后台自动准备统一认证 |
| 本机只使用密码登录 | 默认 `demo`，设置 `OA_SSO_ENABLED=false` | 继续使用原 H2 文件库，跳过 Keycloak 和门户 |
| 独立验证停用与单点退出 | `demo,sso` | 18090 端口，H2 内存库，关闭缓存，退出后数据清空 |
| 连接 MySQL 8.x | `mysql` | 手动建表或升级，启动时校验表结构，使用独立账号，不启用演示认证中心 |

## 本地启动

在 IDE 中运行 [FlowOaApplication](../src/main/java/com/example/flowoa/FlowOaApplication.java) 的 `main` 方法，也可以在终端启动。

**macOS / Linux**

```bash
sh ./mvnw spring-boot:run
```

**Windows PowerShell**

```powershell
.\mvnw.cmd spring-boot:run
```

打开 [FlowOA 登录页](http://127.0.0.1:8090/login)。在全新演示库中使用 `zhangwei` / `123456` 登录。可按「员工 `zhangwei` 提交请假 → 经理 `manager` 审批 → 人事 `hr` 复核」验证主流程。经理和人事的本地初始密码分别是 `manager123` 和 `hr123`。

[演示数据初始化器](../src/main/java/com/example/flowoa/config/DataInitializer.java) 在员工表为空时创建 6 个部门、11 名员工、6 套审批流程和示例申请。[会议室初始化器](../src/main/java/com/example/flowoa/config/MeetingRoomInitializer.java) 在会议室表为空时添加 3 个房间。演示数据仅写入启用 `demo` 或 `test` 的 H2 环境，且排除 `mysql` 和 `prod`。

### 统一认证与停止

OA 启动后，[本地服务管理器](../src/main/java/com/example/flowoa/sso/LocalSsoServices.java) 会在后台准备 Keycloak 和员工服务门户。首次运行需联网下载并校验 Keycloak，后续复用本机缓存。登录页会自动启用「统一身份认证」。准备期间和认证服务不可用时，仍可使用本地密码登录。

| 服务 | 默认地址 | 验证方式 |
| --- | --- | --- |
| FlowOA | [127.0.0.1:8090](http://127.0.0.1:8090/login) | [查看统一认证状态](http://127.0.0.1:8090/login/sso-status)，就绪时返回 `ready` |
| Keycloak | [127.0.0.1:18080](http://127.0.0.1:18080/realms/flowoa/.well-known/openid-configuration) | 可读取 `flowoa` 的 OIDC 发现文档 |
| 员工服务门户 | [localhost:18092](http://localhost:18092/) | 在同一浏览器中从统一认证登录后的工作台打开门户，可直接查看本人名片 |

默认文件库中，统一认证只绑定仍使用初始密码、已启用且无需强制改密的三个演示账号。修改本地密码后，请改用新密码登录 OA。完整账号、认证时序与退出验证见 [单点登录指南](SSO.md)。

默认演示环境还会尝试启动 [本地邮件服务](MAIL.md)。邮件需要 Docker Compose 2.23.1 或更新版本。未安装 Docker 时仅跳过邮件模块，普通登录与 SSO 都可继续使用。邮件正文和附件独立保存在 Docker 数据卷。

终端按 Ctrl+C 或在 IDE 停止项目，OA 会关闭本次启动的认证中心、门户和本地邮件容器。业务数据保存在启动目录的 `data/flowoa.mv.db`。从 IDE 和命令行交替运行时，请保持工作目录一致。

### 打包运行

```bash
sh ./mvnw clean package
java -jar target/flowoa-1.0.0.jar
```

Windows 将首行换为 `.\mvnw.cmd clean package`。员工服务门户的代码与资源已经随 OA 打包，无需单独构建。打包后仍按所选运行配置连接数据库。

## 技术架构

[构建配置](../pom.xml) 使用 Java 21 和 Spring Boot 3.3.5。Spring MVC 处理请求，Thymeleaf 在服务端渲染页面。表单使用 IMask、Air Datepicker 和 Tom Select。Spring Security 6 负责身份认证、角色权限与 CSRF 防护，本地密码经 BCrypt 哈希后存储。

```mermaid
flowchart TD
    Browser[浏览器] --> Security[Spring Security]
    Security --> MVC[Spring MVC]
    MVC --> View[Thymeleaf 页面]
    MVC --> Service[业务服务]
    Service --> JPA[Spring Data JPA]
    Service --> Cache[Spring Cache]
    JPA --> DB[(H2 / MySQL)]
    Cache --> Redis[(Redis)]
    Security -. OIDC .-> IdP[本机 Keycloak]
    Browser -.-> Portal[员工服务门户]
    Portal -. OIDC .-> IdP
    Portal -. 本人资料接口 .-> Security
```

| 代码与文档 | 主要职责 |
| --- | --- |
| [ApplicationService](../src/main/java/com/example/flowoa/service/ApplicationService.java) | 表单校验、提交时的档案和流程快照、查询及撤回 |
| [ApprovalRouting](../src/main/java/com/example/flowoa/service/ApprovalRouting.java) | 选择审批人、处理回避和待办转交 |
| [ApprovalService](../src/main/java/com/example/flowoa/service/ApprovalService.java) | 审批、驳回、激活下一节点和通知申请人 |
| [领域模型](../src/main/java/com/example/flowoa/domain) · [数据访问](../src/main/java/com/example/flowoa/repository) | JPA 实体、状态枚举与数据库查询 |
| [页面模板](../src/main/resources/templates) · [静态资源](../src/main/resources/static) | Thymeleaf 片段、样式、图标和表单交互 |
| [统一认证](../src/main/java/com/example/flowoa/sso) · [员工服务门户](../src/main/java/com/example/flowportal) | 本机服务管理、OIDC 客户端注册及独立门户 |
| [设计说明](DESIGN.md) · [自动化测试](../src/test) · [验收清单](ACCEPTANCE.md) | 数据模型、审批时序、回归用例与验收范围 |

### 工作空间内的无刷新导航

[导航脚本](../src/main/resources/static/js/navigation.js) 接管已登录工作空间的同源链接与表单。直接打开地址时仍能得到完整的 Thymeleaf 页面。站内跳转等待新页面、样式和脚本准备好，再一次替换主内容，按最新响应同步导航选中项、姓名和计数。浏览器历史只存导航位置和模块状态，不把业务页面、审批意见和聊天内容写入历史。登录、退出、跨站链接、下载和新窗口保留浏览器原生行为。

- **局部操作**　水印开关只提交一次并更新当前按钮。聊天、邮件和日历通过各自的接口更新会话、阅读区和日程。关闭公告、连续审批和常规筛选按当前条件重新获取服务端页面，复用侧栏和顶栏。
- **页面脚本**　把模块脚本放在模板的 `body` 末尾，使用 `FlowPage.register('文件名去掉扩展名', init)` 注册初始化函数。每次进入页面调用一次。全局事件使用作用域的 `signal`，轮询、观察器和第三方控件使用 `cleanup(fn)` 释放。页面内导航使用 `push`、`replace` 和 `onPop`，未存稿保护使用 `beforeLeave`。
- **请求失败**　新的读取可取消较早的读取。普通表单写入期间拦截重复提交，保留原有校验、确认对话框、提交按钮值、附件及 CSRF 字段。超时或中断后先核对记录，客户端不会自动重放写请求。
- **验证**　[导航回归](../src/test/browser/navigation.cjs) 检查五个角色登录后的文档请求次数、导航节点身份、后退与前进、慢请求、重复点击和未保存修改。[聊天回归](../src/test/browser/chat-navigation.cjs) 通过可控的延迟响应检查不同会话间的输入、阅读位置与轮询隔离。

### 组织架构和任务流转

- **组织架构图**　[通讯录](http://127.0.0.1:8090/contacts?view=chart)和[部门管理](http://127.0.0.1:8090/departments?view=chart)使用同一个[视图片段](../src/main/resources/templates/fragments/organization-chart.html)。由服务端按当前入口的权限提供部门、直属成员链接和管理操作。切换视图保留原列表和查询条件，返回时展开并定位上一次查看的部门。上下游联系人不参与内部组织树。
- **任务流转**　[任务服务](../src/main/java/com/example/flowoa/service/WorkTaskService.java)校验查看权限后，按日志编号读取创建、开始、转交、收回、送审、退回、验收通过、完成、取消和重开记录。跨页任务会单独查询流转动作。评论不会生成节点，最近四步在时间线上直接显示。
- **浏览器验证**　[组织架构](../src/test/browser/organization-chart.cjs)检查五种角色、三级部门、列表和图形切换、返回定位及窄屏布局。[任务流转](../src/test/browser/task-flow.cjs)检查节点顺序、编辑窗口位置、三人协作、子任务转派、看板拖动、退回再验收、键盘操作和手机布局。

## 配置说明

[基础配置](../src/main/resources/application.yml) 默认选择 [demo](../src/main/resources/application-demo.yml)。切换存储或运行隔离验证时，请分别核对 [mysql](../src/main/resources/application-mysql.yml) 和 [sso](../src/main/resources/application-sso.yml) 的覆盖项。

| 配置项 | 本地默认值 | 常用调整 |
| --- | --- | --- |
| `server.address`、`server.port` | `127.0.0.1`、`8090` | `SERVER_ADDRESS`、`SERVER_PORT` |
| `oa.mail.enabled` | 仅 `demo` 默认开启 | 设置 `OA_MAIL_ENABLED=false` 可独立关闭邮件 |
| `oa.mail.auto-start` | 仅 `demo` 默认开启 | 连接独立服务时显式设置 `OA_MAIL_AUTO_START=false` |
| `oa.mail.accounts-file` | 空 | `OA_MAIL_ACCOUNTS_FILE` 指向独立部署的受保护员工绑定文件 |
| `oa.mail.endpoint`、`oa.mail.domain` | 空 | 独立服务使用 `OA_MAIL_ENDPOINT` 和 `OA_MAIL_DOMAIN`，详见 [接入说明](MAIL.md#接入独立邮件服务) |
| `oa.sso.enabled` | `true` | 通过 `OA_SSO_ENABLED=false` 关闭本机统一认证 |
| `oa.sso.idp-port`、`oa.sso.portal-port` | `18080`、`18092` | `SSO_IDP_PORT`、`SSO_PORTAL_PORT` |
| `spring.datasource.url` | `jdbc:h2:file:./data/flowoa;…` | 文件路径相对于启动目录 |
| `spring.jpa.hibernate.ddl-auto` | `update` | MySQL 环境默认 `validate` |
| `spring.jpa.open-in-view` | `false` | 视图渲染阶段不依赖打开的 JPA 会话 |
| `spring.data.redis.host`、`spring.data.redis.port` | `127.0.0.1`、`6379` | `REDIS_HOST`、`REDIS_PORT` |
| `spring.data.redis.database` | `0` | `REDIS_DATABASE`，MySQL 环境默认 `1` |
| `spring.data.redis.timeout`、`spring.data.redis.connect-timeout` | 均为 `400ms` | `REDIS_TIMEOUT`、`REDIS_CONNECT_TIMEOUT` |
| `spring.thymeleaf.cache` | `false` | 部署时可改为 `true` |
| `server.servlet.session.timeout` | `60m` | 会话超时时间 |

[本机统一认证的启用条件](../src/main/java/com/example/flowoa/sso/LocalSsoCondition.java) 包括使用 `demo`、HTTP、根路径、`127.0.0.1`、默认 H2 文件库或 H2 内存库。三个端口需互不相同，范围为 1024 至 65535。启用 `mysql`、`prod` 或 `test` 时会关闭本机认证中心。正式环境请配置可信身份源，勿将演示账号和 HTTP 认证端口对外开放。

## 切换到 MySQL

以下命令按 MySQL 8.x、本地数据库服务器和默认库名 `flowoa` 编写。示例在 Bash 中执行。先设置 `MYSQL_DDL_USER` 为有建表和升级权限的数据库账号。应用连接使用独立的业务表读写账号。远程执行时，在每条 `mysql` 命令中指定目标主机和端口。

### 新库建表

[建表脚本](schema-mysql.sql) 创建数据库和缺失的表，保留已有数据。若使用其他库名，请同步调整脚本中的 `CREATE DATABASE` 和 `USE` 语句。已经存在的列需要按下一节的版本顺序迁移。

```bash
mysql -u "$MYSQL_DDL_USER" -p < docs/schema-mysql.sql
```

### 存量库升级

**先停止应用并备份数据库。** MySQL 的 DDL 会自动提交。若之前通过 Hibernate 改动了结构，或曾中断迁移，先对照表结构核实已执行的部分。每份增量脚本只执行一次。

找到当前库对应的起始版本，从该行开始依次执行到末尾。使用 `9680743` 全员群版本时从员工档案脚本开始。已执行 `upgrade-36c1cfe-mysql.sql` 的库从通知时间索引开始。已升级通知时间索引的库从任务协作脚本开始。已启用任务协作的库从会议室预约脚本开始。已有会议室预约表且尚无交接字段的库从 76e8d75 脚本开始。原有单聊消息和回执会保留。

| 起始版本与脚本 | 主要变更 |
| --- | --- |
| [53c837f](upgrade-53c837f-mysql.sql) | 部门代理经理、会话版本、申请人档案快照与提交标识 |
| [531e457](upgrade-531e457-mysql.sql) | 业务明细、草稿、附件、票据和办理记录 |
| [bc7cd4b](upgrade-bc7cd4b-mysql.sql) | 流程版本、条件审批、会签和抄送 |
| [5fe647c](upgrade-5fe647c-mysql.sql) | 会议室、日程、邀请和上下游联系人 |
| [b3bb1ce](upgrade-b3bb1ce-mysql.sql) | 员工私聊 |
| [24c1a40](upgrade-24c1a40-mysql.sql) | 工作台常用应用 |
| [aa1aecc](upgrade-aa1aecc-mysql.sql) | 多级部门和审批代理 |
| [eb02759](upgrade-eb02759-mysql.sql) | 任务、进展、会议纪要、公告及收件人共 5 张表 |
| [1a058ce](upgrade-1a058ce-mysql.sql) | 全员群、群消息和每位员工的已读进度共 3 张表 |
| [9680743 员工](upgrade-9680743-employees-mysql.sql) | 员工档案与授权变更的并发版本 |
| [9680743 通知与办理](upgrade-9680743-notifications-mysql.sql) | 业务来源、审批任务编号、会议室版本、采购和用印待办索引 |
| [36c1cfe](upgrade-36c1cfe-mysql.sql) | 安全设置。聊天水印默认开启，保留已保存的开关 |
| [11ed0fa 通知时间索引](upgrade-notification-timeline-mysql.sql) | 按接收人、创建时间、主键查询全部通知，保留原有的已读筛选索引 |
| [8c75814 任务协作](upgrade-8c75814-mysql.sql) | 支持待验收状态，添加验收选项、协作人及子任务表，既有任务保持原状态 |
| [6c735cf 会议室预约](upgrade-6c735cf-mysql.sql) | 保存申请快照和生效日程关联，保留既有会议及邀请 |
| [76e8d75 人员交接](upgrade-76e8d75-mysql.sql) | 区分申请人和办理人、任务创建人和管理人，新增两列和对应索引、外键 |

```bash
# 仅从 53c837f 升级时需要执行首行，其他版本从对应文件名所在行开始
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-53c837f-mysql.sql
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-531e457-mysql.sql
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-bc7cd4b-mysql.sql
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-5fe647c-mysql.sql
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-b3bb1ce-mysql.sql
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-24c1a40-mysql.sql
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-aa1aecc-mysql.sql
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-eb02759-mysql.sql
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-1a058ce-mysql.sql
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-9680743-employees-mysql.sql
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-9680743-notifications-mysql.sql
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-36c1cfe-mysql.sql
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-notification-timeline-mysql.sql
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-8c75814-mysql.sql
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-6c735cf-mysql.sql
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-76e8d75-mysql.sql
```

首次启动时，系统仅在缺少会议室预约流程时创建一个「人事行政复核」节点。启用预约前，管理员应确认有可审批的在职人事人员，或在流程管理中调整审批角色。条件审批按包含组织者在内的参会人数计算。已有会议无需补录，已停用或修改的预约流程不会被覆盖。

升级后首次启动时，应用以每批 100 条补录可识别的通知来源与办理状态。无法还原具体审批任务的旧提醒按申请和接收人处理。缺少或损坏的历史明细仍可查阅，需先核实才能办理。建议升级前先用备份在隔离环境试跑。

从 `53c837f` 升级时，系统按升级时可用的姓名、工号、部门和岗位补录一次申请人档案，无法还原更早的人员变更。旧记录缺失的凭证、办理结果和节点激活时间保留为空。请核对部门负责人和代理经理，特别是原来依赖跨部门代审的部门。存量演示账号不会自动删除，正式启用前请核对并停用。

任务协作脚本适用于带有 `ck_work_state` 检查约束的原始 MySQL 任务表。若约束名不同，请先查阅 `SHOW CREATE TABLE work_tasks` 并核对后再执行。旧任务的 `review_required` 留空，仍按直接完成处理。版本回退时请恢复升级前快照，旧应用无法处理待验收中的任务。

H2 演示库首次升级前请备份 `data` 目录。默认 `ddl-auto=update` 下，应用会自动扩展审批状态及申请类型枚举，补充验收与交接字段、协作人、子任务和会议室预约表，无需执行 MySQL 脚本。

### 交接与印章授权

采购单初始由申请人负责收货。停用时，在审且有可办理明细的单据和未收齐的采购单一起转交。接手人可在审批通过后从待办、办理台账或搜索进入，原申请人和每次登记记录保留。升级前已经停用且有遗留采购的账号应由管理员核实，安排交接后再恢复使用。

用印按印章类型选择在职保管人。用印申请人不能登记自己的单据。演示环境默认按 `admin,admin2` 的顺序选择。正式环境需明确指定授权名单，备用人员只接收分派给自己的事项。按章配置时，键须与表单的印章类型一致，使用 YAML 方括号保留中文键名。下列配置放在部署环境的 Spring 配置中，登录名按实际情况替换。

```yaml
oa:
  seal-custodian: office01,office02
  seal-custodians:
    "[合同专用章]": contracts01,contracts02
    "[财务专用章]": cashier01,cashier02
```

已单独配置的印章只从该印章的名单选择。提交、终审和人员停用都会核对资格。备用人员接手后，原保管人重新启用不会自动收回单据。实例启动时按批次复核未完成的用印单，变更配置前应确保保留可办理人员并同步更新所有实例。上线前检查日志中是否有未匹配保管人的存量单据。

### 连接与初始化

通过部署环境注入凭据，避免将密码写入仓库、命令历史或配置文件。

| 环境变量 | 用途 |
| --- | --- |
| `MYSQL_USER`、`MYSQL_PASSWORD` | 必填，应用连接账号和密码 |
| `MYSQL_HOST`、`MYSQL_PORT`、`MYSQL_DB` | 依次默认为 `localhost`、`3306`、`flowoa` |
| `MYSQL_SSL_MODE` | 默认 `VERIFY_IDENTITY`，需要受信任的服务器证书和匹配的主机名 |
| `MYSQL_DDL_AUTO` | 默认 `validate`，启动时校验现有结构 |
| `OA_BOOTSTRAP_PASSWORD` | 员工表为空时用于创建首个管理员，设置 12 至 64 位随机密码 |
| `OA_SEAL_CUSTODIAN` | 默认保管人登录名，多个账号按主备次序用英文逗号分隔。未匹配到合格保管人时禁止提交用印申请 |
| `REDIS_DATABASE`、`REDIS_PASSWORD` | MySQL 环境使用的 Redis 库编号和密码。为不同部署分配独立 Redis 实例或库 |

```bash
sh ./mvnw spring-boot:run -Dspring-boot.run.profiles=mysql
```

Windows PowerShell 使用 `.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=mysql"`。已有可执行 JAR 时可以直接运行 `java -jar target/flowoa-1.0.0.jar --spring.profiles.active=mysql`。

全新空库首次启动会创建总经办、管理员 `admin` 和六套审批流程模板。首次登录需改密，随后从部署环境移除 `OA_BOOTSTRAP_PASSWORD`。在员工与部门管理中配置审批人后再开放申请，会议室资源按实际情况录入。

## Redis 缓存设计

要体验缓存管理，在另一个终端启动本机 Redis。Windows 可使用已安装的 `redis-server.exe`。

```bash
redis-server --bind 127.0.0.1 --save "" --appendonly no
```

也可以用 Docker 运行独立的本地 Redis。

```bash
docker run -d --name flowoa-redis -p 127.0.0.1:6379:6379 redis:7-alpine
```

默认连接 `127.0.0.1:6379`。执行 `redis-cli ping` 应返回 `PONG`。Redis 不可用时，应用记录告警并转为查询数据库。

[缓存配置](../src/main/java/com/example/flowoa/config/CacheConfig.java) 使用 `oa:cache:` 键前缀和 JSON 序列化。工作台按年月和 `company`、`mine:{员工ID}` 分开缓存。未读数与待办数按员工隔离。

| 缓存空间 | 内容 | 有效期 | 主动失效时机 |
| --- | --- | --- | --- |
| `dashboardStats` | 工作台统计 | 5 分钟 | 提交、审批、撤回、员工或部门变动 |
| `flows` | 各类申请的审批节点 | 60 分钟 | 保存流程配置 |
| `departments` | 部门选项与负责人 | 60 分钟 | 部门或员工变动 |
| `unreadCounts` | 个人未读消息数 | 3 分钟 | 新消息、标记已读、清理消息、审批流转 |
| `pendingCounts` | 个人待办审批数 | 2 分钟 | 提交、审批、撤回、员工状态或角色变化 |

[缓存管理器](../src/main/java/com/example/flowoa/config/RecoveringRedisCacheManager.java) 在事务提交后写入或失效缓存。Redis 访问失败后，应用在 3 秒内直接查询数据库。重试成功时先通过 `SCAN` 清理本应用前缀下可能过期的缓存，再恢复读写。

### 计数更新与多实例消息

审批流转会更新申请人和公司看板、涉及的审批候选人和通知接收人的缓存。同一事务按键去重，回滚不清理。个人日程未产生通知时保留未读计数。全员公告、批量撤回和组织调整仍可清空相应缓存区。

聊天页打开时使用 `/api/chat/updates` 接收 SSE 刷新信号，正文和回执继续通过鉴权接口按游标补拉。反向代理应关闭此路径的响应缓冲，读取超时应大于 15 秒心跳间隔。连接正常时每 15 秒校对一次，断线后回退到 2.5 秒轮询，持续失败时延长重试间隔。离开页面或切到后台时断开事件流。

单机部署无需配置消息频道。多个实例共享业务数据库时，设置相同的 `OA_CHAT_CHANNEL` 并连接同一个 Redis。各环境使用不同频道名，Redis Pub/Sub 不按数据库编号隔离。未配置跨实例转发时，其他实例的更新会在下次校对时到达。

### 前端资源与开发调试

默认缓存 Thymeleaf 模板，渲染仍使用每次请求的当前用户与业务数据。带内容版本的脚本、样式和图片可由浏览器长期缓存。无版本路径每次向服务端确认是否变更，业务页仍禁止存储。开发时若需要频繁更新资源，可设置 `SPRING_THYMELEAF_CACHE=false` 和 `SPRING_WEB_RESOURCES_CHAIN_CACHE=false`，同时确保 IDE 已将修改后的文件复制到运行目录。

[性能复测记录与复核步骤](PERFORMANCE.md)

## 测试与验证

- [需求验收清单](UAT.md)按 TC01–TC40 列出断言和现场复核步骤。[多角色读写回归](../src/test/load/README.md)使用一次性内存数据库，支持短测和长时间运行。
- [核心服务部署与恢复](OPERATIONS.md)包含 Compose 配置、数据库恢复演练、健康检查、可选监控与告警规则。
- 已在本机准备 Keycloak 发行包时，用下方浏览器依赖设置好 `NODE_PATH`，运行 `bash ops/verify-sso.sh target/flowoa-1.0.0.jar`，在单独端口、独立用户目录和内存数据库中验证身份联动，结束后自动回收。


默认测试使用独立的内存 H2，覆盖六类申请、日期和金额校验、并发提交与审批、角色权限、代理经理、调岗快照、撤回通知和账号会话。Windows PowerShell 使用 `.\mvnw.cmd test`。

```bash
sh ./mvnw test
```

[角色路由测试](../src/test/java/com/example/flowoa/RoleRouteTests.java) 会从当前 Spring MVC 映射获取基线，逐一检查管理员、HR、部门经理、财务专员和普通员工。运行 `mvn -Dtest=RoleRouteTests test` 后查看 `target/role-routes.tsv`。每行记录角色、路由、HTTP 状态和预期行为。会话登录过滤器、独立门户、单点登录专用接口和实际投递不在此内存库中运行，使用下方的浏览器及协议测试独立验证。

### 扩展回归

| 测试 | 依赖与触发方式 | 重点检查 |
| --- | --- | --- |
| [Redis 恢复](../src/test/java/com/example/flowoa/RedisRecoveryTests.java) | `-Doa.redis.test=true`，PATH 中需有 `redis-server` | 启动临时实例，检查缓存隔离、断线降级与恢复 |
| [浏览器业务回归](../src/test/browser/approval.cjs) | `-Doa.browser.test=true`，需 Node.js、Chrome 和 `playwright-core` | 多角色审批、工作台、移动端、通讯录、日程、任务及公告。另覆盖审批导航、员工生命周期、消息与邮箱交互、跨页面回归、五角色导航、会话切换、表单控件、申请校验、组织架构、任务流转、双视口日期提交与计数故障恢复。共 12 个脚本，每个脚本重建内存库 |
| [单点登录浏览器验证](../src/test/browser/sso.cjs) | 另行启动 OA 并执行脚本，见 [SSO 验证步骤](SSO.md#自动化验证) | 五个角色密码登录、三个预置身份跨应用免登、双向退出、门户令牌校验、未绑定账号与停用拦截 |
| [邮箱网页验收](../src/test/browser/mail.cjs) | OA 和本地邮件服务就绪，使用浏览器回归依赖 | 选人、自动存稿、跨账号收发、手机回复和附件校验 |
| [五角色邮箱回归](../src/test/browser/mail-roles.cjs) | 仅在单独的本机测试环境运行，临时邮箱需与日常环境隔离。设好上述浏览器依赖后执行 `OA_E2E_URL=http://127.0.0.1:18971 node src/test/browser/mail-roles.cjs`，按实际端口调整 | 五个角色之间真实投递，核对抄送、附件、草稿、转发与阅读状态 |
| [邮件服务验收](../src/test/mail/roundtrip.py) | 本机邮件服务就绪后执行，见 [收发与复验](MAIL.md#启动和验收) | 双向收发、JMAP、外域拒绝、附件完整性与重启后已读状态 |

前两组测试默认跳过。要同时启用这两组，在 macOS 或 Linux 运行以下命令。临时安装的浏览器依赖不会写入仓库。如果 Chrome 不在默认位置，可通过 `CHROME_PATH` 指定其可执行文件。

```bash
deps=$(mktemp -d)
npm install --prefix "$deps" playwright-core@1.66.1
NODE_PATH="$deps/node_modules" sh ./mvnw clean package -Doa.redis.test=true -Doa.browser.test=true
```

业务回归涵盖以下操作。失败时检查 `target/browser-*.log` 与 `target/surefire-reports/`。

- **组织与工作台**　部门树和角色筛选、代理与撤销、员工停用和日程交接、管理导航、应用收藏、选日、轮询、统计范围、全局搜索、待办快捷处理与手机导航。
- **申请与办理**　日期输入、草稿与附件、筛选后返回列表、审批条件试算、前后加签、会签、抄送与回执、催办、退回重提、报销审批、付款登记和撤回。
- **协同办公**　日程隔离、通讯录选人、邀请草稿、会议改期、共同空闲时段、会议室占用与释放、外部联系人可见范围、消息定位、私聊转任务、纪要发布、行动项指派和办结、任务修改、公告签收与撤回、批量已读。

可复用刚才的浏览器依赖，在另一个终端启动 OA 后执行 `NODE_PATH="$deps/node_modules" node src/test/browser/sso.cjs`。普通验证会记录登录审计。涉及停用员工的场景请先按 [隔离测试说明](SSO.md#自动化验证) 启动内存库。

## 常见问题

**8090 端口被占用怎么办？** 设置环境变量 `SERVER_PORT=9090`，或运行 `java -jar target/flowoa-1.0.0.jar --server.port=9090`。统一认证回调地址会随 OA 端口调整。

**为什么只看到密码登录？** 查看 [统一认证状态](http://127.0.0.1:8090/login/sso-status)。`starting` 表示正在准备，`ready` 表示就绪，`off` 表示未启用或服务已退出。核对运行配置、端口及 OA 控制台。服务日志保存在 `~/.cache/flowoa-sso/local/` 下的 `keycloak.log` 和 `portal.log`。排除故障后重启 OA。

**为什么没有待办？** 先确认申请处在哪一级，再核对登录角色和申请人提交时的部门。以请假为例，经理通过后人事才会收到待办。申请人本人不能审批。

**如何重新体验初始数据？** 停止本机演示服务，备份并重命名 `data` 目录，然后以默认配置启动。若复用原演示 Redis 库，用 `admin` 在「缓存管理」清理本应用缓存。保留原备份以便恢复。

[返回产品介绍](../README.md) · [系统设计](DESIGN.md) · [单点登录](SSO.md) · [验收清单](ACCEPTANCE.md)
