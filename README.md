<h1 align="center">
  <img src="src/main/resources/static/favicon.svg" width="34" height="34" alt="">
  FlowOA
</h1>

<p align="center">企业协同办公系统</p>

<p align="center">
  <strong><a href="docs/user-manual/FlowOA-用户手册-1.0.pdf">用户手册（PDF）</a></strong> ·
  <a href="docs/user-manual/FlowOA-用户手册-1.0.html">离线版（HTML）</a><br>
  <a href="#快速开始">快速开始</a> ·
  <a href="#演示账号">演示账号</a> ·
  <a href="#开发与部署">开发与部署</a>
</p>

![张伟的工作台，左侧列出待补正的报销单和待验收的任务，右侧显示日程与截止时间](docs/screenshots/workspace-overview.png)

员工在工作台发起申请，审批人在消息里处理待办。审批通过后，申请人可以回到原单核对付款、收货和用印记录。会议结束后，组织者可以把纪要里的行动项分派给同事，跟进到验收。

张伟今天有两件事要先办。他点「补正申请」，为杭州客户回访的报销单补交住宿发票和费用清单。再点「去验收」，核对周启航提交的华东区交付材料。

## 申请与审批

### 在消息里处理一张请假单

张伟申请三天年假，直属经理在「消息 → OA 审批」收到待办。核对日期和交接安排后，经理可以直接点「同意」，也可以打开原单加签或退回补正。人事复核通过后，张伟在自己的会话里收到结果。若申请被驳回，卡片会写明原因。

<p align="center">
  <a href="docs/screenshots/approval-pending.png"><img src="docs/screenshots/approval-pending.png" width="45%" align="top" alt="直属经理收到的请假待办，可查看详情、驳回或同意"></a>
  <a href="docs/screenshots/approval-result.png"><img src="docs/screenshots/approval-result.png" width="45%" align="top" alt="张伟收到同一张请假单的通过结果与人事复核意见"></a>
</p>

### 六类申请的默认流程

工作台的「快速发起」列出五类常用申请。点击第六格「全部类型」进入[申请中心](docs/screenshots/application-center.png)，可以查看所有流程，或发起会议室预约。

| 申请类型 | 审批顺序 | 通过后 |
| --- | --- | --- |
| 请假 | 直属经理 → 人事复核 | 安排会议时，预订助手会避开请假日期 |
| 出差 | 部门经理 → 人事备案 | 从[出差单](docs/screenshots/trip-paid.png)发起报销，对照预估、获批和已付金额 |
| 费用报销 | 部门经理 → 财务审核 | 财务在外部付款后登记回执，申请人可查[回执号和登记时间](docs/screenshots/expense-receipt.png) |
| 采购 | 部门经理 → 财务预算审核 → 总经理审批 | 收货人按明细[分批登记到货](docs/screenshots/procurement-status.png)，核对待收数量 |
| 用印 | 部门经理 → 行政用印审批 | 指定保管人按获批文件版本[分次登记用印](docs/screenshots/seal-status.png)，核对剩余份数 |
| 会议室预约 | 人事行政复核 | 系统创建会议，写入日历并向参会同事发出邀请 |

### 调整审批规则

假设公司规定报销满 1,000 元需要预算终审。管理员在「管理后台 → 审批流程」设置金额条件，分别输入 999.99 元和 1,000 元[试算审批路径](docs/screenshots/workflow-editor.png)。确认只有第二笔需要终审，再发布新规则。已提交的单据仍按原流程办理。

需要多人共同决定时，可设置[全员会签](docs/screenshots/joint-approval.png)。临时需要同事核实材料，可以选择[前加签或后加签](docs/screenshots/add-signer.png)。仅需知会时，选择[抄送摘要](docs/screenshots/copy-summary.png)，收件人可以查看进度，不能凭抄送下载附件。

## 会议与任务

### 预订会议室

1. 在「我的日历 → 预订会议」中从[通讯录选择参会人](docs/screenshots/participants.png)。遇到时间冲突，可让预订助手[查找共同空闲时间](docs/screenshots/meeting-suggestions.png)。
2. 选择公司会议室并提交审批。系统暂留时段，终审通过后才发出邀请。若申请被撤回、退回、驳回，或到会议开始时仍未获批，系统会释放时段。线上会议和其他地点的会议可直接保存。
3. 在[会议详情](docs/screenshots/meeting-detail.png)查看参会回复。如需更换会议室或调整时段，改签审批期间仍保留原会议。

### 从会议纪要跟进到验收

会议组织者可以从[会议纪要](docs/screenshots/meeting-minutes.png)新建行动项，指定负责人、协作人和截止时间。若勾选「负责人提交后由我验收」，负责人需等全部子任务完成后再提交验收。组织者在「任务中心 → 我管理的 → 看板」查看进度。

![任务中心「我管理的」看板，四列分别为待开始、进行中、待验收和已完成](docs/screenshots/task-board.png)

以「华东区交付材料复核」为例，周启航已完成子任务，这张卡片仍在「待验收」一列。张伟核对材料后，点「验收通过」即可完成任务。若缺少签收回执，可写明原因退回，任务会回到「进行中」。双方都能在任务详情里查看历次交接、退回和验收记录。

## 日常协作

- **找人和沟通**　在[组织架构图](docs/screenshots/organization-chart.png)中展开部门，查看成员并发起单聊。单聊中的约定可以转成任务，任务详情保留原对话入口。在全员群发消息后，可以查看已读人数。
- **管理外部联系人**　[供应商和客户](docs/screenshots/partners.png)分开管理，可按个人、部门或全公司设置可见范围。
- **收发内部邮件**　从通讯录选择收件人和抄送人。[写信窗口](docs/screenshots/mail-compose.png)可以拖动、缩放或收起，方便对照原信。草稿显示「已保存」后，换到手机浏览器也能续写并发送附件。
- **发布制度**　人事或管理员在「通知中心」向指定部门或全体员工发布制度。员工打开原文时系统记录阅读，点击「确认签收」后才算签收。发布人可[分别核对两份名单](docs/screenshots/bulletin-signatures.png)。
- **查找工作记录**　按 <kbd>Ctrl</kbd> + <kbd>K</kbd> 或 <kbd>⌘</kbd> + <kbd>K</kbd>，用项目名[跨模块搜索](docs/screenshots/workspace-search.png)有权查看的申请、日程和任务。手机上点顶部放大镜。

<p align="center">
  <a href="docs/screenshots/mobile-calendar.png"><img src="docs/screenshots/mobile-calendar.png" width="30%" alt="手机日历显示公历、农历、节假日和当天安排"></a>
  <a href="docs/screenshots/mobile-participants.png"><img src="docs/screenshots/mobile-participants.png" width="30%" alt="从手机通讯录按部门选取日程参与人"></a>
  <a href="docs/screenshots/mobile-mail-compose.png"><img src="docs/screenshots/mobile-mail-compose.png" width="30%" alt="在手机浏览器里续写邮件并添加附件"></a>
</p>

## 组织与权限

管理员可以配置[聊天水印](docs/screenshots/security-settings.png)，在单聊和全员群中显示当前查看人的姓名和工号。

经理休假前，人事可以安排[限时审批代理](docs/screenshots/delegations.png)。代理期间新到的经理审批优先分派给代理人，原有待办继续由原审批人处理。

停用员工账号时，系统检查未办结的审批、会议、任务、采购和用印。经办人可以转交会议、任务验收和收货等职责。用印需由获授权的保管人接手，系统会撤回该员工仍在审批中的会议室预约，释放预留时段。

普通员工和经理在工作台查看个人统计，人事、财务和管理员查看公司汇总。财务可以核对全公司获批金额，查阅明细仍需相应的单据权限。[查看角色与权限说明](docs/GUIDE.md#角色与可见范围)

## 快速开始

准备 **JDK 21**，首次构建时保持联网。仓库已包含 Maven Wrapper。先获取源码，已有本地副本可直接进入仓库根目录。

```bash
git clone https://github.com/Gounei/OA-system.git
cd OA-system
```

**macOS / Linux**

```bash
sh ./mvnw spring-boot:run
```

**Windows PowerShell**

```powershell
.\mvnw.cmd spring-boot:run
```

在浏览器打开 [127.0.0.1:8090/login](http://127.0.0.1:8090/login)，用 `zhangwei` 和 `123456` 登录。首次启动会初始化 6 个部门、11 名员工、3 间会议室和 6 套审批流程。

默认使用 H2，数据保存在启动目录的 `data/flowoa.mv.db`，重启会保留修改。文中的业务截图来自独立演示库，首次登录时的待办和单据会有所不同。

### 可选服务

- **统一身份认证**　默认在后台启动 Keycloak 和员工服务门户。「统一身份认证」入口就绪后，点击该入口，用 `zhangwei`、`manager` 或 `admin` 登录，再从工作台打开「员工服务门户」体验单点登录。服务准备期间可直接用账号密码登录 OA。[单点登录与退出](docs/SSO.md)
- **内部邮箱**　需要本机 Docker 引擎和 Compose 2.23.1 或更高版本。默认演示环境会尝试启动 Stalwart。可以从张伟的邮箱给王芳发信，再用 `wangfang`（初始密码 `123456`）登录并回复。站内邮件仅在已开通邮箱的内部员工之间收发。[邮件配置与收发验证](docs/MAIL.md)
- **Redis**　默认连接 `127.0.0.1:6379`。Redis 不可用时，系统直接查询数据库，仍能体验申请和审批。

只体验核心办公功能时，可在 macOS 或 Linux 上用以下命令跳过统一认证和邮件服务。

```bash
OA_SSO_ENABLED=false \
OA_MAIL_ENABLED=false \
sh ./mvnw spring-boot:run
```

## 演示账号

以下初始密码仅适用于新建的本地演示库。切换角色前先退出当前账号，或使用不同的浏览器分别登录。

| 角色 | 登录账号 | 初始密码 |
| --- | --- | --- |
| 普通员工 | `zhangwei` | `123456` |
| 部门经理 | `manager` | `manager123` |
| 人事专员 | `hr` | `hr123` |
| 财务专员 | `finance` | `finance123` |
| 系统管理员 | `admin` | `admin123` |

[全部 11 个演示账号](docs/GUIDE.md#演示账号) · [统一认证账号与改密说明](docs/SSO.md#演示账号)

### 用三个账号办理一张请假单

1. **张伟**（`zhangwei`）打开「工作台 → 快速发起 → 请假申请」，填写标题、假期类型、交接人、起止日期和事由，点「提交申请」。
2. **周启航**（`manager`）打开「消息 → OA 审批」，找到相同标题的卡片，点「同意」并确认。此时单据仍为「审批中」，下一步等待人事复核。
3. **林晓雯**（`hr`）通过账号密码登录，在「OA 审批」里复核并同意。
4. 切回 `zhangwei`，从「消息 → OA 审批」打开结果卡片，点「查看详情」。确认状态为「已通过」，并在「审批进度」中核对两次处理的时间和意见。

## 开发与部署

FlowOA 基于 **Java 21 和 Spring Boot 3.3.5**。Spring MVC 与 Thymeleaf 负责页面渲染，工作空间通过[局部导航](src/main/resources/static/js/navigation.js)保留侧栏和顶栏。Spring Security 负责认证与访问控制，Spring Data JPA 读写 H2 或 MySQL，Redis 缓存常用查询。

跟踪一张申请的处理过程，可以依次查看[提交与流程快照](src/main/java/com/example/flowoa/service/ApplicationService.java)、[审批人分派](src/main/java/com/example/flowoa/service/ApprovalRouting.java)、[审批决定与节点流转](src/main/java/com/example/flowoa/service/ApprovalService.java)和[审批消息](src/main/java/com/example/flowoa/service/ApprovalChat.java)。

### 测试与验收

在仓库根目录运行 `sh ./mvnw test`，Windows 使用 `.\mvnw.cmd test`。常规测试使用内存 H2。浏览器与 Redis 回归需要[另外启用](docs/DEVELOPMENT.md#扩展回归)。[持续集成](.github/workflows/verify.yml)还会执行混合读写测试和 MySQL 备份恢复演练。

### 独立部署

[Docker Compose 核心服务](docs/OPERATIONS.md#首次启动)使用 MySQL 8.4 和 Redis 7.4，默认入口为 [127.0.0.1:18099](http://127.0.0.1:18099/login)，与本地演示库相互独立。首次使用 `admin` 和初始化生成的 `FLOWOA_BOOTSTRAP_PASSWORD` 登录并改密。邮件和演示认证服务默认关闭，对外提供服务前请核对[正式环境配置](docs/OPERATIONS.md#外部服务和正式环境)。

## 文档索引

[《FlowOA 1.0 用户手册》](docs/user-manual/FlowOA-用户手册-1.0.pdf)共 9 章，附录收录常见问题、申请审批流程图和会议预约流程图。需要离线查阅时，从 [HTML 文件页](docs/user-manual/FlowOA-用户手册-1.0.html)下载原文件。文件内含全部插图，用浏览器打开即可。

| 内容 | 相关文档 |
| --- | --- |
| 操作步骤与默认规则 | [图文操作指南](docs/GUIDE.md) · [审批协作示例](docs/GUIDE.md#审批协作) · [手机操作](docs/GUIDE.md#移动端) |
| 架构与环境配置 | [系统设计](docs/DESIGN.md) · [开发指南](docs/DEVELOPMENT.md) · [单点登录](docs/SSO.md) · [独立邮件服务](docs/MAIL.md#接入独立邮件服务) |
| 数据与运维 | [MySQL 建库与升级](docs/DEVELOPMENT.md#切换到-mysql) · [备份与恢复](docs/OPERATIONS.md#mysql-备份与隔离恢复) · [运行监控](docs/OPERATIONS.md#可选监控) |
| 测试与交付 | [功能验收](docs/ACCEPTANCE.md) · [用户验收清单](docs/UAT.md) · [性能复测](docs/PERFORMANCE.md) |
