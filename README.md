<h1 align="center">
  <img src="src/main/resources/static/favicon.svg" width="30" height="30" alt="">
  FlowOA · 审批与协作
</h1>

<p align="center"><strong>从报销到付款，从会议纪要到任务交付。</strong></p>

<p align="center">
  <a href="#快速开始">本地体验</a> ·
  <a href="#演示账号">演示账号</a> ·
  <a href="docs/GUIDE.md">使用手册</a> ·
  <a href="docs/DEVELOPMENT.md">开发与部署</a>
</p>

![张伟的工作台，待收货的采购单、下周的客户交付会议和已经付款的报销单出现在同一页](docs/screenshots/employee-workspace.png)

**今天要办什么？上次提交的申请有结果了吗？** 打开 FlowOA，张伟一眼就能看到待收货的办公设备、周一的客户交付会，还有刚标记为「已付款」的杭州差旅报销单。

FlowOA 是一套企业协同办公系统，把审批、日历、任务、消息和邮件放在同一个工作台。员工可以直接发起[请假、报销、出差、采购、用印和会议室预约申请](docs/screenshots/application-center.png)，经理可以在[待办中心](docs/screenshots/workspace-todos.png)处理审批、回复会议邀请。管理员、人事和财务还能查看[全公司申请统计](docs/screenshots/dashboard.png)。

## 审批通过后，办到哪一步了？

### 一趟出差，一张报销单

张伟从[杭州出差单](docs/screenshots/trip-paid.png)发起报销，往返高铁 280 元，住宿 420.50 元，合计 **700.50 元**。财务在银行完成付款后登记回执。张伟点开报销单就能查到回执号和登记时间，回到出差单还能对照预估费用、获批金额和实际付款。

![杭州项目差旅报销单，列出关联出差、逐笔费用、票号、附件与付款回执](docs/screenshots/expense-receipt.png)

### 分批到货、分次用印，都有记录

办公椅到了 4 把，显示器还差 2 台，采购单保留待收数量。合同 V1.2 批准用印 3 份，保管人登记了 2 份，下次办理时能看到还可用印 1 份。

<p align="center">
  <a href="docs/screenshots/procurement-status.png"><img src="docs/screenshots/procurement-status.png" width="49%" align="top" alt="采购单按明细核对到货批次，显示器仍待收 2 台"></a>
  <a href="docs/screenshots/seal-status.png"><img src="docs/screenshots/seal-status.png" width="49%" align="top" alt="用印登记保留合同版本、办理人、批次和剩余份数"></a>
</p>

### 哪些单据需要多一级审批？

假设公司规定，报销满 1,000 元需要预算终审。管理员可以先用 999.99 元和 1,000 元分别试算，确认只有后一笔进入终审，再发布新规则。

遇到需要核实出勤记录的差旅费，经理可以[加签给人事](docs/screenshots/add-signer.png)。两位财务会签时，申请人能看到已通过几票。抄送给项目同事的摘要只显示必要信息，原始票据不会随抄送公开。

[查看这笔报销的流程配置](docs/GUIDE.md#审批协作) · [加审条件](docs/screenshots/route-preview.png) · [财务会签进度](docs/screenshots/joint-approval.png) · [抄送人看到的内容](docs/screenshots/copy-summary.png)

### 在消息里处理审批

在「消息 → OA 审批」中，当前审批人可以查看申请摘要、打开原单，或直接同意和驳回。请假卡片列出假期类型、起止日期与天数，会议室卡片列出场地、时间和人数。最后一关通过或申请被驳回后，申请人会在自己的会话里收到结果和审批意见。

## 会开完了，谁在跟进？

在[日历](docs/screenshots/calendar.png)里选好时间，从通讯录添加参会人，查看同事忙闲和[可用会议室](docs/screenshots/meeting-booking.png)。时间有冲突时，点[查找共同空闲时间](docs/screenshots/meeting-suggestions.png)，保留参会人、会议室和会议时长，直接换到合适的时段。

也可从「申请中心 → 会议室预约」发起同一笔申请。提交后，会议室会暂留所选时段，组织者可以在日历中查看审批进度。人事行政复核通过后，系统自动创建会议并向参会同事发送邀请。退回、驳回或撤回后，时段重新开放。线上会议和其他地点的会议可直接保存。

发出邀请后，组织者可以在[会议详情](docs/screenshots/meeting-detail.png)里查看谁已接受、谁还没回复。

客户交付评审会上定了三件事。张伟直接在纪要里为每一项指定负责人和截止时间。再打开纪要，王芳已核对完验收清单，周启航正在确认现场联调环境，张伟还要汇总联调记录。**下次开会，直接从未完成的两项接着谈。**

![客户交付评审会纪要，右侧列出三项行动的负责人、截止时间、当前状态以及纪要修订记录](docs/screenshots/meeting-minutes.png)

## 找到对的人，看清任务交到谁手里

在通讯录切换到[组织架构图](docs/screenshots/organization-chart.png)，展开技术部和研发中心，就能找到平台工程组。点「查看成员」可直接联系组里的同事。「我的部门」能带你回到自己所在的团队。

张伟把交付清单交给周启航核对，王芳负责整理签收回执。两人在同一条任务下更新进展。回执齐了，周启航提交验收，张伟从待办里打开结果。还缺材料时，他可以写明原因退回，补齐后再验收。

打开[任务看板](docs/GUIDE.md#任务看板与协作)，就能看到哪些工作还没开始、哪些正在推进、哪些在等你验收。任务详情里的时间线按最近一次操作排在最前，交接人、提交说明和退回原因都能直接查看。

## 全公司都在一个群里

林晓雯在全员群里约好周五的分享会。王芳在客户现场，想知道有没有回放。张伟接下录制，周启航负责准备设备。打开「消息」，大家都能看到这段讨论，张伟还能看到自己的回复有几人已读。

![全员群固定在会话列表首位，张伟的回复已有 3 人读过，另外 3 条单聊消息仍未读](docs/screenshots/chat.png)

### 出门在外，也能接着办

手机浏览器里可以查公历、农历和节假日，从[消息列表](docs/screenshots/mobile-messages.png)进入[全员群](docs/screenshots/mobile-group.png)，也可以从通讯录找同事单独沟通。把两个人约好的事项建成任务，后面还能从任务详情回到当时的对话。

<p align="center">
  <a href="docs/screenshots/mobile-calendar.png"><img src="docs/screenshots/mobile-calendar.png" width="31%" alt="手机日历显示公历、农历、春节和当天的两项安排"></a>
  <a href="docs/screenshots/mobile-chat.png"><img src="docs/screenshots/mobile-chat.png" width="31%" alt="张伟与周启航在私聊里敲定交付会时间和参会人"></a>
  <a href="docs/screenshots/m-task-progress.png"><img src="docs/screenshots/m-task-progress.png" width="31%" alt="周启航从手机更新联调进度，记录已到位的人员和待复测的网络"></a>
</p>

## 出发前，再核对一遍行程

王芳把客户走访安排发给李娜，抄送周启航。李娜打开收件箱，一边查阅原信，一边回复。写到一半要去开会，收起窗口就能保留草稿，路上用手机继续写，附上访谈问题清单。

![李娜在收件箱中阅读客户走访安排，核对抄送人和附件](docs/screenshots/mail-inbox.png)

[写邮件与自动存稿](docs/screenshots/mail-compose.png) · [从通讯录选人](docs/screenshots/mail-contacts.png) · [手机续写](docs/screenshots/mobile-mail-compose.png) · [使用与配置](docs/MAIL.md)

## 跨部门协作

| 日常问题 | 在 FlowOA 里怎么处理 |
| --- | --- |
| 新制度还有谁没签收？ | 这份[归档规范](docs/screenshots/bulletin-signatures.png)发给了 5 人，3 人读过，2 人已签收。发布人可以分别查看阅读和签收名单。 |
| 客户和供应商的联系方式在哪？ | 在[通讯录](docs/screenshots/partners.png)里分开管理上游供应商和下游客户，按需共享给本部门或全公司。 |
| 经理休假，谁接新申请？ | 人事可以提前[设置审批代理](docs/screenshots/delegations.png)，指定生效时段。经理提交自己的申请时，系统也会检查审批人是否需要回避。 |
| 项目换人，谁主持后续会议？ | 停用账号时，可以把未结束的会议和共享日程[转交给在职同事](docs/screenshots/employee-handover.png)，或取消安排并释放会议室。 |
| 只记得项目名，怎么找单据？ | 按 <kbd>Ctrl</kbd> + <kbd>K</kbd> 或 <kbd>⌘</kbd> + <kbd>K</kbd>，搜索[“杭州”](docs/screenshots/workspace-search.png)，一次找到自己有权查看的出差、采购和报销单。 |

## 快速开始

准备 **JDK 21**，在仓库根目录选择一条命令运行，或直接在 IDE 启动 [FlowOaApplication](src/main/java/com/example/flowoa/FlowOaApplication.java)。

| 环境 | 启动命令 |
| --- | --- |
| macOS / Linux | `sh ./mvnw spring-boot:run` |
| Windows PowerShell | `.\mvnw.cmd spring-boot:run` |

打开 [FlowOA 登录页](http://127.0.0.1:8090/login)。默认使用 H2 文件库，首次启动会准备演示数据。Redis 不可用时，应用会直接查询数据库。

### 一次登录，访问两个应用

本地启动 OA 后，系统会在后台准备 Keycloak 和员工服务门户，首次运行需联网下载依赖。准备期间可直接使用账号密码登录。

要体验单点登录，等「统一身份认证」可用后，点击该入口，用 `zhangwei` 登录。再点工作台姓名旁的「员工服务门户」，无需再次输入密码即可下载电子名片。退出任一应用，刷新另一端即可验证单点退出。[查看完整演示](docs/SSO.md)

<p align="center">
  <a href="docs/screenshots/sso-login.png"><img src="docs/screenshots/sso-login.png" width="49%" alt="FlowOA 登录页提供账号密码和统一身份认证两种入口"></a>
  <a href="docs/screenshots/sso-portal.png"><img src="docs/screenshots/sso-portal.png" width="49%" alt="通过统一认证直接进入员工服务门户查看和下载名片"></a>
</p>

### 在本机体验邮件收发

准备本机 Docker 和 Compose，像平常一样启动 OA。默认演示环境会自动启动独立的邮件服务器，给 11 名演示员工开通内部邮箱。用 `zhangwei` 登录，进入[邮箱](http://127.0.0.1:8090/mail)，从通讯录选择王芳并发送一封邮件。再用 `wangfang`（初始密码 `123456`）登录，即可阅读、下载附件和回复。无需在 OA 中另输邮箱密码。

邮件仅在内部流转。没有 Docker 时，审批和统一认证仍可使用。[管理员查看状态](http://127.0.0.1:8090/admin/mail/status) · [邮件客户端、收发验收与独立部署](docs/MAIL.md)

## 演示账号

以下为新建本地演示库的初始账号。首次体验可以让张伟提交一张请假单，切换到周启航审批，再由林晓雯复核，最后回到张伟的通知中心查看结果。

| 身份 | 账号 | 初始密码 | 适合体验 |
| --- | --- | --- | --- |
| 张伟 · 员工 | `zhangwei` | `123456` | 提交申请、查看进度、预订会议 |
| 周启航 · 部门经理 | `manager` | `manager123` | 审批、加签、退回补正 |
| 林晓雯 · 人事 | `hr` | `hr123` | 人事复核、组织管理、发布制度 |
| 沈静怡 · 财务 | `finance` | `finance123` | 财务审核、登记付款回执 |
| 陈明远 · 管理员 | `admin` | `admin123` | 配置审批流程、管理会议室、查看审计日志 |

[全部 11 个账号](docs/GUIDE.md#演示账号) · [图解请假审批](docs/GUIDE.md#请假审批演示) · [统一认证可用账号](docs/SSO.md#演示账号)

> 页面截图取自独立演示库，包含为展示业务进度额外录入的单据、邮件、会议和任务。首次启动时，工作台内容会有所不同。

## 开发与部署

FlowOA 使用 Spring Boot、Spring MVC 和 Thymeleaf 渲染页面，通过 Spring Security 管理访问权限。业务数据由 Spring Data JPA 持久化到 H2 或 MySQL，Redis 缓存常用查询，统一身份认证使用 OpenID Connect。

[部署、监控与恢复](docs/OPERATIONS.md) · [用户验收清单](docs/UAT.md) · [系统设计](docs/DESIGN.md) · [技术架构](docs/DEVELOPMENT.md#技术架构) · [MySQL 建库与升级](docs/DEVELOPMENT.md#切换到-mysql) · [Redis 缓存](docs/DEVELOPMENT.md#redis-缓存设计) · [性能复测](docs/PERFORMANCE.md) · [运行测试](docs/DEVELOPMENT.md#测试与验证) · [验收清单与功能边界](docs/ACCEPTANCE.md)
