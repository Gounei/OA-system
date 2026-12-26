# FlowOA · 企业员工 OA 审批管理系统

基于 **Spring Boot 3 + Spring MVC + Spring Data JPA + Thymeleaf + Spring Security + Redis** 开发的企业员工 OA 审批系统。系统围绕“员工信息管理、多类型申请提交、线上多级流转审批、角色权限控制、待办消息提醒”构建，内置完整的演示数据和可运行的审批流程。

![工作台](docs/screenshots/dashboard.png)

## 功能模块

系统包含 9 个业务与治理模块，并配套统一的安全认证与个人中心：

| # | 模块 | 主要能力 |
|---|------|----------|
| 1 | 工作台与统计 | 员工/申请/待办/未读概览、申请状态分布、本月数据、最近申请、快捷入口、待我审批 |
| 2 | 申请管理 | 申请中心、5 类独立表单、审批流程预览、关键词/类型/状态筛选、分页、审批时间线、申请人撤回 |
| 3 | 审批中心 | 待我审批、审批记录；通过/驳回、角色池与部门经理自动匹配、审批意见、防重复审批 |
| 4 | 消息中心 | 审批进度与待办提醒、未读筛选、单条已读并跳转、全部已读、清理已读消息 |
| 5 | 员工管理 | 搜索筛选、新增/编辑员工、角色分配、部门归属、启用/停用、重置密码、初始密码 BCrypt 加密 |
| 6 | 部门管理 | 部门新增/编辑/删除、编码唯一性校验、部门负责人指定、成员数量统计 |
| 7 | 审批流程配置 | 5 类申请流程、1-6 个审批节点、角色配置、启用/停用、节点格式校验、仅对新申请生效 |
| 8 | 审计日志 | 登录、提交、审批、员工/部门调整、流程变更、缓存清理等操作留痕，支持关键词与操作类型筛选 |
| 9 | 缓存治理 | Redis 运行指标、缓存键数量、TTL 说明、按缓存空间清空、清空全部缓存 |
| 10 | 安全与个人中心 | 表单登录、角色权限、CSRF、防会话固定、账号状态实时校验、修改本人密码 |

### 支持的申请类型

工作台的「快速发起」可直接进入对应表单。侧边栏的「发起申请」和工作台的「全部类型」打开申请中心（`/applications/new`），可在填写前查看每类申请的审批顺序。旧链接（如 `/applications/new?type=LEAVE`）仍可使用。

| 申请类型 | 必填业务字段 | 默认审批流程 |
|----------|--------------|--------------|
| 请假申请 LEAVE | 开始日期、结束日期（自动计算自然日天数） | 直属经理审批(MANAGER) → 人事复核(HR) |
| 费用报销 EXPENSE | 申请金额 | 部门经理审批(MANAGER) → 财务审核(FINANCE) |
| 出差申请 TRIP | 开始日期、结束日期 | 部门经理审批(MANAGER) → 人事备案(HR) |
| 采购申请 PROCUREMENT | 申请金额 | 部门经理审批(MANAGER) → 财务预算审核(FINANCE) → 总经理审批(ADMIN) |
| 用印申请 SEAL | 申请标题、事由 | 部门经理审批(MANAGER) → 行政用印审批(ADMIN) |

默认流程可由系统管理员在「审批流程」中修改，支持 1-6 个节点，角色可选 `MANAGER / HR / FINANCE / ADMIN`。

## 技术栈

| 层次 | 技术 |
|------|------|
| 语言与构建 | Java 21、Maven 3.9（项目自带 Maven Wrapper，无需本机安装 Maven） |
| Web 框架 | Spring Boot 3.3.5、Spring MVC |
| 视图模板 | Thymeleaf 3、thymeleaf-extras-springsecurity6、原生 CSS / JavaScript |
| 数据访问 | Spring Data JPA、Hibernate 6、H2 文件数据库（默认）/ MySQL 8.x |
| 缓存 | Spring Cache 注解、Redis、Spring Data Redis（Lettuce） |
| 安全 | Spring Security 6、BCrypt、CSRF Token、会话固定保护、方法级权限 |
| 校验 | Jakarta Bean Validation（Hibernate Validator） |
| 测试 | JUnit 5、Spring Boot Test，另使用 Playwright 进行了浏览器端到端验证 |

## 架构概览

```mermaid
flowchart LR
    B[浏览器] -->|Session / CSRF| W[Spring MVC 控制器]
    W --> SEC[Spring Security 角色权限]
    W --> T[Thymeleaf 页面]
    W --> S[Service 业务层 / 审批引擎]
    S --> JPA[Spring Data JPA]
    JPA --> DB[(H2 文件数据库 / MySQL)]
    S --> C[Spring Cache]
    C --> R[(Redis)]
    W --> R
```

- 控制器只负责参数绑定、权限入口和页面跳转；
- `ApplicationService` 负责申请提交、查询与撤回；`ApprovalService` 负责审批流转与并发控制；
- JPA 实体持久化业务数据，审批任务在提交时按流程模板生成快照，保证流程变更不影响在途申请；
- 看板统计、流程定义、部门选项、未读消息数和待办审批数写入 Redis，业务变更时主动失效；
- Redis 不可用时通过自定义 `CacheErrorHandler` 降级为数据库访问并记录告警，不影响主流程。

## 权限模型

管理员、人事和财务可查看全公司汇总与通过金额。经理和员工只看个人统计。财务查看汇总不会获得全公司申请明细或员工管理权限。

| 能力 | 系统管理员 ADMIN | 人事专员 HR | 部门经理 MANAGER | 财务专员 FINANCE | 普通员工 EMPLOYEE |
|------|:---:|:---:|:---:|:---:|:---:|
| 工作台 / 发起申请 / 我的申请 | ✅ | ✅ | ✅ | ✅ | ✅ |
| 待办审批 / 审批记录 / 消息中心 / 个人中心 | ✅ | ✅ | ✅ | ✅ | ✅ |
| 员工管理 | ✅ | ✅（不可操作管理员） | — | — | — |
| 部门管理 | ✅ | ✅ | — | — | — |
| 审批流程配置 | ✅ | — | — | — | — |
| 审计日志 | ✅ | — | — | — | — |
| 缓存管理 | ✅ | — | — | — | — |

关键规则：

- 页面入口由 `SecurityFilterChain` 控制，关键服务同时校验当前账号角色；
- 人事专员不能创建、修改、停用或重置系统管理员账号；
- 管理员不能停用当前登录账号或修改自己的角色，系统至少保留一名启用中的管理员；
- 停用、角色变更、改密或重置密码后，旧会话在下次请求失效。重置后的随机临时密码只显示一次，登录后须修改。
- 审批实行“禁止自批”：申请人不能审批本人提交的申请；
- 部门经理节点优先匹配申请人所在部门负责人；负责人是本人或不可用时，只转给该部门已指定的代理经理。两人都不可用时，先配置人员再重试。
- HR / FINANCE / ADMIN 节点为角色池审批，候选人排除申请人及已通过本单其他节点的人员，先处理者生效。
- 审批任务使用悲观锁按「申请 → 任务」顺序加锁，避免与撤回或其他审批人并发操作产生重复审批。

## 界面预览

| 登录页 | 申请详情与审批进度 |
|---|---|
| ![登录页](docs/screenshots/login.png) | ![申请详情](docs/screenshots/application-detail.png) |

| 审批流程配置 | Redis 缓存治理 |
|---|---|
| ![审批流程](docs/screenshots/workflow.png) | ![缓存管理](docs/screenshots/cache.png) |

## 快速开始

### 1. 环境要求

- JDK 21（请确认 `java -version` 为 21 或更高版本，且 `JAVA_HOME` 指向 JDK 21）
- Redis 5.0 及以上（默认连接 `127.0.0.1:6379`，无密码）
- 不需要单独安装 Maven：工程内已包含 `mvnw` / `mvnw.cmd`

### 2. 启动 Redis

任选一种方式：

```powershell
# Windows：使用本机已安装的 Redis
redis-server.exe
```

```bash
# Linux / macOS
redis-server --save "" --appendonly no
```

```bash
# 或使用 Docker
docker run -d --name flowoa-redis -p 6379:6379 redis:7-alpine
```

确认 Redis 可用：

```bash
redis-cli ping
# PONG
```

### 3. 启动应用（默认 H2 文件数据库）

Windows PowerShell：

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21"
.\mvnw.cmd spring-boot:run
```

Linux / macOS：

```bash
chmod +x mvnw
./mvnw spring-boot:run
```

也可以先打包再运行：

```powershell
.\mvnw.cmd clean package
java -jar target\flowoa-1.0.0.jar
```

启动成功后访问：**http://localhost:8090**

首次启动会在项目根目录自动创建 `data/flowoa.mv.db`，并初始化 6 个部门、11 位员工、5 类审批流程模板、5 份示例申请以及对应消息。后续启动检测到员工数据后不会重复初始化。

> Redis 未启动时应用仍可访问业务页面，但缓存功能会降级并记录告警；要体验缓存治理页面，请保持 Redis 运行。

### 4. 重置演示数据

停止应用后，删除项目根目录下的 `data` 文件夹并重新启动即可。若 Redis 中仍有旧缓存，可执行 `redis-cli --scan --pattern "oa:cache:*"` 查看，或在管理员「缓存管理」页面清空。

## 演示账号

| 账号 | 密码 | 姓名 | 角色 | 部门 |
|------|------|------|------|------|
| `admin` | `admin123` | 陈明远 | 系统管理员 | 总经办 |
| `admin2` | `admin123` | 顾清和 | 系统管理员（备份审批人） | 总经办 |
| `hr` | `hr123` | 林晓雯 | 人事专员 | 人力资源部 |
| `hr2` | `hr123` | 苏婉清 | 人事专员（备份审批人） | 人力资源部 |
| `manager` | `manager123` | 周启航 | 部门经理 | 技术部 |
| `manager2` | `manager123` | 赵文博 | 部门经理 | 市场部 |
| `finance` | `finance123` | 沈静怡 | 财务专员 | 财务部 |
| `finance2` | `finance123` | 方致远 | 财务专员（备份审批人） | 财务部 |
| `zhangwei` | `123456` | 张伟 | 普通员工 | 技术部 |
| `lina` | `123456` | 李娜 | 普通员工 | 市场部 |
| `wangfang` | `123456` | 王芳 | 普通员工 | 产品部 |

> 全新演示库已为每个部门配置两位不同的负责人和代理经理，其他审批角色各有两名启用员工。

首次登录可使用上表中的演示账号，登录后可在个人中心修改密码。推荐体验路径：

1. `zhangwei` 登录 → 发起一份请假申请；
2. `manager` 登录 → 待办审批 → 查看详情并通过第一级；
3. `hr` 登录 → 待办审批 → 通过第二级，流程办结；
4. `zhangwei` 登录 → 消息中心查看“申请已通过”消息并点击跳转详情；
5. `finance` 可处理示例中的费用报销；`admin` 可体验流程配置、审计日志与缓存管理。

## 配置说明

主要配置位于 [`application.yml`](src/main/resources/application.yml)：

| 配置项 | 默认值 | 说明 |
|--------|--------|------|
| `server.port` | `8090` | 应用端口，可通过环境变量 `SERVER_PORT` 覆盖 |
| `spring.datasource.url` | `jdbc:h2:file:./data/flowoa;...` | H2 文件数据库，路径相对启动目录 |
| `spring.data.redis.host` | `127.0.0.1` | Redis 地址，可通过 `REDIS_HOST` 覆盖 |
| `spring.data.redis.port` | `6379` | Redis 端口，可通过 `REDIS_PORT` 覆盖 |
| `spring.jpa.hibernate.ddl-auto` | `update` | 自动创建/更新表结构 |
| `spring.jpa.open-in-view` | `false` | 关闭 OSIV，避免视图层触发懒加载查询 |
| `spring.thymeleaf.cache` | `false` | 开发环境关闭模板缓存；生产可改为 `true` |
| 会话超时 | `60m` | `server.servlet.session.timeout` |

### 切换到 MySQL

默认的 `demo` 配置使用本机 H2。只有 H2 的 `demo` 或 `test` 环境会写入演示数据。MySQL 默认执行结构校验，数据库凭据从环境变量读取。请为应用准备只有业务表读写权限的独立账号。建表或升级时使用具备 DDL 权限的账号。

**新库** 使用 [建表脚本](docs/schema-mysql.sql) 创建默认的 `flowoa` 库和缺失表。重复执行会保留现有表及数据，不会修改已有列。若使用其他库名，请同步调整脚本中的建库和选库语句。

```bash
mysql -u "$MYSQL_DDL_USER" -p < docs/schema-mysql.sql
```

**旧库** 从 `53c837f` 升级时，先停服并备份数据库，核对表结构后对业务库执行一次 [增量脚本](docs/upgrade-53c837f-mysql.sql)。已包含新增列的库请勿重复执行。MySQL 的 DDL 会自动提交。

```bash
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-53c837f-mysql.sql
```

连接参数如下。将密码通过部署环境注入，避免写入代码、命令历史或配置文件。

| 变量 | 用途 |
| --- | --- |
| `MYSQL_USER`、`MYSQL_PASSWORD` | 必填，应用连接账号和密码 |
| `MYSQL_HOST`、`MYSQL_PORT`、`MYSQL_DB` | 默认 localhost、3306、flowoa |
| `MYSQL_SSL_MODE` | 默认 VERIFY_IDENTITY，需配置受信任的服务器证书及匹配的主机名 |
| `OA_BOOTSTRAP_PASSWORD` | 仅新库首次启动需要，12 至 64 位随机密码 |
| `REDIS_DATABASE`、`REDIS_PASSWORD` | 演示库默认 0，MySQL 环境默认 1。不同部署请使用独立 Redis 实例或库 |

```bash
./mvnw spring-boot:run -Dspring-boot.run.profiles=mysql
```

Windows 可使用 `./mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=mysql"`。空库首次启动只创建总经办、初始管理员 `admin` 和五套流程模板。首次登录需改密，随后移除部署环境中的 `OA_BOOTSTRAP_PASSWORD`。在员工与部门管理中配置审批人后再开放申请。

旧库没有保存提交时的档案。升级时只按当时可用的姓名、工号、部门和岗位补录一次，不能还原更早的变更。请为已有部门指定负责人和代理经理，特别是原来依赖自动跨部门代审的部门。已有演示账号不会自动删除，正式部署前请核对并停用。

## Redis 缓存设计

| 缓存空间 | 键示例 | 内容 | TTL | 主动失效时机 |
|----------|--------|------|-----|--------------|
| `dashboardStats` | `oa:cache:dashboardStats::company` 或 `mine:{员工ID}` | 工作台统计 | 5 分钟 | 提交/审批/撤回、员工/部门变动 |
| `flows` | `oa:cache:flows::{申请类型}` | 各类申请的流程节点视图 | 60 分钟 | 管理员保存流程配置 |
| `departments` | `oa:cache:departments::options` | 部门下拉选项与负责人 | 60 分钟 | 部门/员工变动 |
| `unreadCounts` | `oa:cache:unreadCounts::{员工ID}` | 未读消息数 | 3 分钟 | 创建消息、标记已读、清理消息、审批流转 |
| `pendingCounts` | `oa:cache:pendingCounts::{员工ID}` | 待办审批数 | 2 分钟 | 提交/审批/撤回、员工状态或角色变化 |

实现要点：

- 缓存键统一使用 `oa:cache:` 前缀，值使用 JSON 序列化，便于通过 Redis 客户端排查；
- `RedisCacheManager` 开启 `transactionAware()`，缓存失效在事务提交后执行，避免并发读到回滚前的状态；
- Redis 超时后 3 秒内直接查询数据库。下一次访问恢复前，先用 SCAN 清理本应用前缀下可能过期的键。读取消息仅失效本人的未读缓存。
- 短 TTL 作为主动失效之外的兜底，降低极端情况下数据不一致的持续时间；
- `/admin/cache` 页面通过 Redis `INFO`、`SCAN` 展示内存、客户端连接、运行时长、命中/未命中次数及各业务缓存键数量。

## 项目结构

```text
flowoa/
├─ pom.xml                              Maven 依赖与构建配置
├─ mvnw / mvnw.cmd / .mvn/              Maven Wrapper
├─ docs/
│  ├─ DESIGN.md                         系统设计说明（架构、ER、流程、缓存、安全）
│  ├─ schema-mysql.sql                  MySQL 建表脚本
│  └─ screenshots/                      README 使用的界面截图
├─ src/main/java/com/example/flowoa/
│  ├─ FlowOaApplication.java            启动类
│  ├─ config/                           安全、缓存、数据初始化、登录事件
│  ├─ domain/                           JPA 实体与枚举
│  ├─ repository/                       Spring Data JPA 仓库
│  ├─ dto/                              表单、视图与缓存 DTO
│  ├─ service/                          员工、部门、流程、申请、审批、消息、审计、缓存服务
│  ├─ security/                         UserDetails、账号状态过滤器
│  ├─ web/                              MVC 控制器、全局模型与异常处理、模板格式化工具
│  └─ exception/                        业务异常
├─ src/main/resources/
│  ├─ application.yml                   默认 H2 + Redis 配置
│  ├─ application-mysql.yml             MySQL profile
│  ├─ templates/                        Thymeleaf 页面与布局片段
│  └─ static/                           CSS、JavaScript、SVG 图标
└─ src/test/                            JUnit 集成测试与测试配置
```

## 测试与验证

运行自动化测试：

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21"
.\mvnw.cmd test
```

集成测试覆盖以下功能

- 申请中心、五类独立表单、旧链接及提交兼容、错误回显、停用流程限制
- 请假两级审批完整流转与站内消息；
- 费用报销驳回、驳回意见校验、剩余节点取消、越权审批拦截；
- 部门负责人回避和代理接手、人员停用、缺少审批人的回滚和恢复。
- 申请人撤回与撤回后禁止继续审批；
- 人事专员本人提交请假时，角色池由另一位人事专员完成复核；
- 人事专员管理系统管理员账号的越权拦截；
- 员工创建、编号生成、密码修改与旧密码校验。

### 扩展回归

普通测试使用内存 H2，覆盖跨年天数、并发提交与审批、调岗快照、角色范围、多会话改密、空库启动和消息撤回。以下两组需要本机额外依赖，默认跳过。

- `-Doa.redis.test=true` 需要 `redis-server` 在 PATH 中。测试会创建独立临时实例、保存快照、模拟断线并恢复，验证个人缓存和过期数据处理。
- `-Doa.browser.test=true` 需要 Node.js、Chrome 和 `playwright-core`。测试自动启动随机端口的隔离实例及四个浏览器会话，覆盖工作台轮询、统计权限、手机日期输入、报销审批和撤回。可用 `CHROME_PATH` 指定浏览器可执行文件。

在 macOS 或 Linux 上执行完整检查，临时安装的依赖不会写入仓库。

```bash
deps=$(mktemp -d)
npm install --prefix "$deps" playwright-core@1.66.1
NODE_PATH="$deps/node_modules" ./mvnw clean package -Doa.redis.test=true -Doa.browser.test=true
```

## 常见问题

**Q：启动时报端口被占用？**
A：使用 `java -jar target\flowoa-1.0.0.jar --server.port=9090`，或设置环境变量 `SERVER_PORT`。

**Q：不启动 Redis 可以运行吗？**
A：可以。Redis 不可用时业务降级为数据库访问并记录告警日志；启动 Redis 后缓存会自动恢复。

**Q：忘记管理员密码或想恢复初始演示数据？**
A：停止应用，删除 `data` 目录后重新启动，系统会重新创建演示数据并重置所有演示账号密码。

**Q：审批流程修改后会影响正在审批的申请吗？**
A：不会。申请提交时会把当时的流程节点复制为审批任务；流程修改只影响之后新提交的申请。

**Q：为什么普通员工在“待办审批”里没有任务？**
A：审批任务按流程节点的角色匹配。普通员工可以发起和查看本人申请；部门经理、人事、财务、管理员会按流程配置收到对应的待办。

更详细的设计说明见 [`docs/DESIGN.md`](docs/DESIGN.md)。
