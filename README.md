# <img src="src/main/resources/static/favicon.svg" width="32" height="32" alt=""> FlowOA · 企业员工 OA 审批管理系统

基于 Spring Boot 的企业办公系统，支持请假、报销、出差、采购和用印。支持条件审批、全员会签、前后加签和抄送回执。员工可在日历中管理个人安排、邀请同事参与日程和预订会议室，也可以从通讯录发起私聊、查找供应商与客户。会议纪要、私聊和审批单都可以生成任务。管理员和人事可以发布公告、制度并跟踪签收。申请人可以保存草稿、提交凭证、催办或补正，审批通过后可跟踪付款、到货和用印进度。

[工作空间](#工作空间) · [快速开始](#快速开始) · [单点登录演示](#单点登录演示) · [演示账号](#演示账号) · [审批演示](#审批演示) · [移动端](#移动端) · [日历与通讯录](#日历与通讯录) · [协同办公](#协同办公) · [审批与办理](#审批与办理) · [审批协作](#审批协作) · [管理后台](#管理后台) · [技术架构](#技术架构) · [系统设计](docs/DESIGN.md) · [验收清单与待办](docs/ACCEPTANCE.md)

![管理员工作台，展示全公司申请统计、最近申请、五类业务入口和申请状态分布](docs/screenshots/dashboard.png)

*管理员工作台。截图使用独立演示库。工作台统计按角色显示，日程栏按个人权限显示安排与任务截止时间，草稿只对本人开放。*

## 工作空间

| 入口 | 可以做什么 |
| --- | --- |
| 工作台 `/dashboard` | 按类别切换个人待办。选中未来七天内的日期查看当天安排，直接新建日程、预订会议或创建任务。最近申请显示审批节点、会签票数和办理进度。 |
| 待办中心 `/todos` | 集中处理审批、补正、付款、收货、用印、日程邀请、任务和签收。可按标题、姓名或申请编号搜索，按今天、加急与逾期筛选，按优先级或时间排序。展开一行可回复邀请或完成任务。 |
| 任务中心 `/tasks` | 按我负责的、我创建的、状态、截止时间和名称筛选。创建人可修改未完成任务的名称和说明。 |
| 申请管理 `/applications` | 按提交日期、类型、状态和关键词查找，查看当前节点及会签进度。由详情返回时保留筛选和页码。 |
| 消息中心 `/notifications` | 从右上角铃铛查看通知、公告与制度，按类型、已读状态和关键词筛选。可批量标记已读，打开原文后可签收。 |
| 应用中心 `/apps` | 按分类和名称筛选。点星标将应用固定到个人工作台，最多 8 个。清空收藏后恢复角色默认入口。 |
| 搜索 `/search` | 按 Ctrl K 或 ⌘ K 搜索申请、在职同事、可见日程、任务、公告与制度及应用。手机使用顶部放大镜。同事结果可直接打开私聊。 |
| 管理后台 `/manage` | 管理员和人事从侧栏底部进入，查看在职人员、停用账号、部门和缺少负责人及代理人的部门，核对角色权限并安排审批代理。流程、会议室和系统管理仅管理员可用。 |

<details>
<summary>应用、待办及搜索界面</summary>

![按分类筛选和收藏应用](docs/screenshots/workspace-apps.png)

![在待办中心核对会议时间、地点和议题，直接回复邀请](docs/screenshots/workspace-todos.png)

![按提交日期查看各项申请的审批节点和状态](docs/screenshots/application-list.png)

![按权限检索申请和应用](docs/screenshots/workspace-search.png)

</details>

## 快速开始

准备 **JDK 21**，在仓库根目录运行。项目自带 Maven Wrapper，默认使用 H2 文件数据库。

**macOS / Linux**

```bash
sh ./mvnw spring-boot:run
```

**Windows PowerShell**

```powershell
.\mvnw.cmd spring-boot:run
```

打开 [本地登录页](http://127.0.0.1:8090/login)，可直接用 `zhangwei` / `123456` 登录，或等待「统一身份认证」按钮可用后进入单点登录。首次启动会在 `data/flowoa.mv.db` 初始化 6 个部门、11 名员工、5 套流程和示例申请。再次启动会保留已有数据。

<details>
<summary>查看登录页</summary>

![FlowOA 登录页，使用员工账号和密码进入工作台](docs/screenshots/login.png)

</details>

<details>
<summary>启用 Redis 缓存或打包运行</summary>

Redis 不可用时，系统会记录告警并直接查询数据库。要体验缓存管理，在另一个终端启动本机 Redis，或使用 Docker。

```bash
redis-server --bind 127.0.0.1 --save "" --appendonly no
```

```bash
docker run -d --name flowoa-redis -p 127.0.0.1:6379:6379 redis:7-alpine
```

默认连接 `127.0.0.1:6379`，可用 `redis-cli ping` 确认返回 `PONG`。Windows 也可以使用已安装的 `redis-server.exe`。

如需生成可执行 JAR，在 macOS 或 Linux 上运行以下命令。Windows 将首行换成 `.\mvnw.cmd clean package`。

```bash
sh ./mvnw clean package
java -jar target/flowoa-1.0.0.jar
```

</details>

## 单点登录演示

**直接启动 OA 即可。** 在 IDE 运行 `FlowOaApplication`、使用上面的 Maven 命令或运行打包后的 JAR，默认本机演示环境都会在后台准备 Keycloak 和独立的员工服务门户。首次使用需联网下载并校验 Keycloak，后续复用本机缓存。无需 Docker。准备期间，账号密码登录可以正常使用。

1. 打开 [8090 登录页](http://127.0.0.1:8090/login)，点击「统一身份认证」，使用 `zhangwei` / `123456` 登录。
2. 从工作台打开「员工服务门户」，无需再次输入密码。
3. 从任一应用退出并刷新另一端，确认已退出。

两种登录方式使用同一个 OA 数据库。正常停止 OA 时，其启动的两个服务也会退出。只想运行 OA 时，可在启动前设置 `OA_SSO_ENABLED=false`。账号、配置范围、端口冲突和隔离测试详见 [单点登录指南](docs/SSO.md)。

## 演示账号

下表仅适用于全新 H2 演示库。按前三行的顺序切换账号，就能走完一次请假审批。

| 账号 | 密码 | 姓名与部门 | 可以体验的操作 |
| --- | --- | --- | --- |
| `zhangwei` | `123456` | 张伟 · 技术部 | 提交请假，查看进度和结果 |
| `manager` | `manager123` | 周启航 · 技术部 | 审批本部门员工的申请 |
| `hr` | `hr123` | 林晓雯 · 人力资源部 | 人事复核，维护员工和部门 |
| `finance` | `finance123` | 沈静怡 · 财务部 | 审核示例中的「客户现场差旅报销」 |
| `admin` | `admin123` | 陈明远 · 总经办 | 配置流程，查看审计日志和缓存 |

<details>
<summary>查看另外 6 个账号，包括代理经理和同角色审批人</summary>

| 账号 | 密码 | 姓名与部门 | 角色 |
| --- | --- | --- | --- |
| `manager2` | `manager123` | 赵文博 · 市场部 | 部门经理、技术部代理经理 |
| `hr2` | `hr123` | 苏婉清 · 人力资源部 | 人事专员 |
| `finance2` | `finance123` | 方致远 · 财务部 | 财务专员 |
| `admin2` | `admin123` | 顾清和 · 总经办 | 系统管理员 |
| `lina` | `123456` | 李娜 · 市场部 | 普通员工 |
| `wangfang` | `123456` | 王芳 · 产品部 | 普通员工 |

</details>

## 审批演示

### 1. 张伟提交三天年假

用 `zhangwei` 在工作台选择「快速发起 → 请假申请」。标题填「一月年假申请」，在事由中写明交接安排。用日历选择 2027 年 1 月 13 日至 15 日，或在两个日期框里分别输入 `20270113` 和 `20270115`。系统按自然日计算，含首尾共 **3 天**。

![请假表单中已选择 1 月 13 日至 15 日，右侧显示直属经理审批、人事复核两级流程](docs/screenshots/leave-form.png)

### 2. 直属经理审批，人事复核

切换到 `manager`，打开「待办审批」，在左侧选中张伟的「一月年假申请」。核对日期和事由，填写「工作已交接，同意休假。」并点击「通过」。此时申请仍在审批中，下一步由人事处理。

![经理待办审批，左侧选中了张伟的申请，右侧显示申请详情、审批进度和操作按钮](docs/screenshots/approvals.png)

换用 `hr` 打开同一张申请，查看经理的意见，填写复核意见后点击「通过」。

<details>
<summary>查看人事复核时的审批进度</summary>

![林晓雯复核时，直属经理已通过，第二级人事复核待处理](docs/screenshots/hr-review.png)

</details>

### 3. 张伟查看办结结果

用 `zhangwei` 打开「消息中心」，找到「申请已通过」消息并点击「查看详情」。申请状态变为 **已通过**，审批进度中可以核对周启航、林晓雯的处理时间和意见。

![同一张年假申请已通过，时间线记录了直属经理和人事专员的两条审批意见](docs/screenshots/application-detail.png)

还可以另起一单试试其他结果。审批人选择「驳回」时需要填写意见，后续节点随即取消。申请人也可以在审批期间从「我的申请」撤回，原待办随之关闭。

## 移动端

手机上可从底部切换工作台、待办、日历、私聊和应用。进入编辑表单、单据详情或聊天窗口时，底部导航收起。下图从左到右依次为个人工作台、请假表单和消息中心。

<p align="center">
  <a href="docs/screenshots/mobile-home.png"><img src="docs/screenshots/mobile-home.png" width="32%" alt="手机工作台与常用导航"></a>
  <a href="docs/screenshots/mobile-leave.png"><img src="docs/screenshots/mobile-leave.png" width="32%" alt="手机请假表单，审批流程位于日期输入框上方"></a>
  <a href="docs/screenshots/mobile-notices.png"><img src="docs/screenshots/mobile-notices.png" width="32%" alt="手机消息中心，选择未读消息"></a>
</p>

## 日历与通讯录

**双历月视图**　点击月份标题可切换年月。日期格同步显示公历、农历、节日和节气。手机上有安排的日期下方显示圆点。工作台展示未来七天的安排。

![二月月历，显示农历、春节、调休以及选中日期的会议和个人日程](docs/screenshots/calendar.png)

农历、节气、节日及中国内地休班标记来自 [lunar-java](https://github.com/6tail/lunar-java) 1.7.9，本地计算，无需联网。休班标记仅在数据源有记录时显示，未标注的日期不能据此判定是否放假。当前未接入公司排班和假期扣减。

**查看安排**　点选当月日期，查看当天的日程、会议和截止任务。新建日程、预订会议、新建任务及发起请假、出差时，表单会带入所选日期。

**新建日程**　用 `zhangwei` 打开「我的日历 → 新建日程」，填写标题与时间，支持指定时段、全天和跨日安排。不添加参与人时只有本人可查看内容，其他同事查询该时段只能看到忙闲状态。

**添加参与人**　点击「添加参与人」，按部门浏览，或搜索同事的姓名、岗位、工号和邮箱。勾选周启航、李娜等同事，确定后可以继续编辑。点击「保存并通知参与人」才会发出站内邀请。参与人可查看日程详情、备注和参与名单。移除全部参与人并保存后，日程恢复为仅本人可见。

![在日程中从通讯录跨部门选择参与人](docs/screenshots/participants.png)

**预订会议**　在「我的日历 → 预订会议」中使用同一个选人窗口。填写主题和起止时间，选择会议室或填写地点、线上链接。时间均为北京时间。

![会议预订，已选三位同事并显示当前时段的会议室容量和占用状态](docs/screenshots/meeting-booking.png)

- 同事时间冲突只作提示。会议室容量包含组织者及受邀同事。同一会议室同一时段只能有一场会议，上一场结束后可立即开始下一场。
- 用 `manager` 从「日程邀请」或消息中心进入详情，可接受、拒绝或修改回复。待回复和已接受会议显示在个人日历。拒绝后可在邀请列表重新接受。
- 组织者可调整参会人、时间或地点。改期和地点变更会要求重新确认。取消会议将通知站内参会人并释放会议室。
- 邀请供应商或客户时，组织者在会议详情展开「邀请外部联系人」，可复制邀请正文或选择通讯录内的外部邮箱并打开本机邮件草稿。默认不包含内部议程和其他参会人。发送、改期通知和回执由组织者通过邮件处理。
- 演示库提供三间示例会议室。正式环境由 `admin` 从预订页进入「管理会议室」录入实际资源。还有有效预订时不能停用会议室。

<details>
<summary>参会回执与手机月历</summary>

![会议详情显示组织者、地点、议程与每位同事的回复](docs/screenshots/meeting-detail.png)

<img src="docs/screenshots/mobile-calendar.png" width="320" alt="手机双历月视图与当天安排">

</details>

**私聊**　从「通讯录 → 公司同事」找到周启航，点击「发消息」进入一对一对话。用 `manager` 在另一浏览器登录，从「私聊」查看和回复。桌面端按 Enter 发送，Shift + Enter 换行。最近会话支持按姓名和部门搜索。进入对话后可查找消息并跳到前后文。网络恢复后自动补拉消息，未送达的内容可原地重试或编辑。发送失败的文本仅保留在当前页面，刷新前请先处理。外部联系人通过电话和邮箱联系。

![桌面端私聊中的最近会话、未读消息和已读回执](docs/screenshots/chat.png)

<details>
<summary>手机选人和私聊</summary>

<img src="docs/screenshots/mobile-participants.png" width="310" alt="手机上从通讯录选择参与人">
<img src="docs/screenshots/mobile-chat.png" width="310" alt="手机上的一对一会话">

</details>

**通讯录**　公司同事可按部门浏览，按姓名、工号、岗位或工作邮箱查找。部门视图显示负责人和代理经理。上游供应商与下游客户独立分类，支持联系人搜索、编辑、归档与恢复。新建联系人默认仅自己可见，可按需共享给本部门或全公司。共享范围包含电话、邮箱和业务备注。

<details>
<summary>公司同事和供应商联系人</summary>

![公司同事与部门筛选](docs/screenshots/contacts.png)

![上游供应商联系人与共享范围](docs/screenshots/partners.png)

</details>

## 协同办公

### 从会议纪要跟进任务

1. 张伟在「我的日历」预订会议，邀请周启航。打开会议详情，进入「会议纪要」。保存草稿后仅本人可见，发布后参会人收到通知。修订会保留历史版本。
2. 点击「新建行动项」，填写任务名称、负责人和截止时间。可分给自己或未拒绝邀请的在职参会人。任务只对创建人和当前负责人可见，其他参会人只看到与自己相关的行动项。
3. 周启航在「待办中心」或日历的截止日期打开任务，点击「开始任务」，记录进展并完成。张伟可以从纪要查看结果，也可以在「任务中心 → 我创建的」调整期限或重新打开任务。

![会议纪要的发布版本、行动项和修订记录](docs/screenshots/meeting-minutes.png)

### 从私聊或审批单跟进

私聊中选择消息旁的「新建任务」，可修改由消息生成的标题，负责人限对话双方。任务详情可以返回原消息。审批详情的「创建跟进任务」仅给当前用户建立个人提醒，不改变原审批流程。再次打开原单仍需通过权限检查。

独立任务可以在工作台、任务中心或日历创建。任务列表的「未来七天」含今天。修改任务名称或说明后，进展记录会注明变更，若创建人和负责人不同，系统还会通知负责人。转交后，新负责人可查看历史进展，原负责人失去访问权，创建人始终可见。账号停用时，未完成的协作任务退回创建人，个人任务保留。

![任务中心按截止时间排列未完成事项](docs/screenshots/tasks.png)

<details>
<summary>手机查看任务和更新进展</summary>

<img src="docs/screenshots/m-tasks.png" width="300" alt="手机任务列表"> <img src="docs/screenshots/m-task-progress.png" width="300" alt="手机查看会议任务并更新进展">

</details>

### 定向公告与签收

点击右上角的铃铛，公告和制度会和其他通知一起显示。点击标题可在当前页面阅读原文，电脑上从右侧展开，手机上全屏显示。「公告与制度」可以按标题、发布人和签收状态查找历史内容。

![消息中心显示通知、待签收公告与会议邀请](docs/screenshots/notifications.png)

标记通知已读只会更新消息状态。打开原文才记录阅读，点击「确认签收」才会完成签收待办。在「已读」中清理消息后，仍可在「公告与制度」找到原文和签收记录。

管理员或人事在消息中心点击「发布公告」，选择公告或制度，可发给全体在职员工，也可选择多个部门的直属成员。发布时确定名单，后续调岗不影响分发范围。发布后进入「我发布的」，点击标题可以查看阅读和签收名单，也可填写原因撤回，历史回执保留。

![发布人查看公告阅读和签收进度](docs/screenshots/bulletin-signatures.png)

## 审批与办理

**员工工作台**　从「我的日历」选定日期即可发起请假和出差。系统会提醒已提交或已通过的重叠行程。日期按自然日展示，未接入假勤排班，不自动扣减余额。表单可保存到个人草稿箱，每个账号最多保存 50 份。

[查看办理台账](docs/screenshots/ledger.png)

**费用报销**　从已批准的出差单发起报销，添加费用明细与凭证。费用合计由服务端按行复核。相同票号不能同时用于多笔在审或已批报销。出差单独立列示在审、已批和已付金额，在审与已批合计超出预估时显示提醒。

![报销引用已批准的出差单，逐项合计车费和住宿费](docs/screenshots/expense.png)

**待办与补正**　审批人在待办页搜索标题、姓名、申请编号或节点。退回时填写需要更正的内容。申请人从待办中心「待补正」查看意见，重新上传本版凭证后提交。新单按当时生效的流程从第一级重新审批，旧单、意见和附件原样保留。申请人每个在审节点 30 分钟内可催办一次。

**付款台账**　财务在核实外部付款后登记全额回执。同一回执号只能登记一次。登记会通知申请人，不发起银行转账。工作台「通过金额」为批准的采购和报销金额，不能用作实付金额。

<details>
<summary>查看付款登记、采购收货和用印记录</summary>

![财务按报销单登记付款回执](docs/screenshots/payments.png)

**采购收货**　在采购申请中填写明细。全部审批通过后，申请人从「办理台账」按项目输入收货批次和数量。同一项目的同一批次重复登记不增加数量，收齐前会保留未到货余量。

![四把座椅已收，尚有两台显示器未到货](docs/screenshots/delivery.png)

**用印登记**　填写印章类型、版本和份数后，指定保管人可在审批通过后按批登记。版本与批准记录不符、超量或者本人申请时，系统拒绝登记。演示配置将 `admin` 指定为保管人，其他管理员没有该权限。生产环境需显式指定账号。

![同一批准版本已使用两份，还可用印一份](docs/screenshots/stamp.png)

</details>

### 附件与隐私

- 每单最多 5 个附件，单个最多 5 MB。支持 PDF、PNG 和 JPG，服务端检查扩展名、文件头、大小和重复内容。下载以附件方式返回。上线前仍需配套恶意文件检测、容量监控和备份策略。
- 草稿仅创建人可读。正式单据的原件默认由本人及当前有权核验的人员查看。报销原件和票号仅向本人及当前财务核验人开放，请假材料仅向本人及当前人事核验人开放。指定保管人可取阅已批准的用印文件。
- 历史审批、全局查询和公司统计权限不会自动授予原件下载权限。正式附件下载及拒绝记录可查审计日志。

## 申请类型与默认流程

工作台的图标可以直接打开对应表单。选择「全部类型」或侧栏「发起申请」进入申请中心，填写前就能查看审批顺序。

| 申请类型 | 填写要点 | 默认审批顺序 |
| --- | --- | --- |
| 请假申请 `LEAVE` | 假期类型、交接人、起止日期和事由，最多 365 天 | 直属经理审批 → 人事复核 |
| 费用报销 `EXPENSE` | 关联出差单、逐项费用、票号与凭证 | 部门经理审批 → 财务审核 |
| 出差申请 `TRIP` | 目的地、交通方式、预估费用和行程，最多 180 天 | 部门经理审批 → 人事备案 |
| 采购申请 `PROCUREMENT` | 供应商、品名规格、数量、单价和用途 | 部门经理审批 → 财务预算审核 → 总经理审批 |
| 用印申请 `SEAL` | 印章类型、文件版本、份数、接收单位和用途 | 部门经理审批 → 行政用印审批 |

<details>
<summary>查看申请中心的列表视图</summary>

![申请中心按业务类型列出五套表单和默认审批顺序](docs/screenshots/application-center.png)

申请中心地址为 `/applications/new`，旧链接如 `/applications/new?type=LEAVE` 仍可使用。

</details>

## 审批协作

现有五套模板默认沿用原有审批顺序。管理员可以在「审批流程」中按业务需要启用条件和会签。下面用一笔报销说明四项功能如何配合。1,000 元是演示阈值，正式使用时请按公司的审批制度设置。

1. **配置与试算**　用 `admin` 打开「审批流程 → 费用报销 → 配置流程」。填入加审阈值 `1000`，保留部门经理审批，将财务审核改为「全员会签」。新增「预算终审」，选择系统管理员、单人审批、仅加审路径。在右侧选择张伟，分别试算 999.99、1,000、1,000.01 元。只有后两笔需要终审。确认无误后发布。
2. **提交与抄送**　用 `zhangwei` 发起 1,000 元报销并抄送李娜。申请表会显示命中依据和审批顺序。报销、采购按金额，请假、出差按含首尾日期的自然日数，用印按份数。补正重提使用最新版本重新匹配。
3. **加签**　用 `manager` 打开单据详情，在「加签」里选择后加签、林晓雯并说明原因。经理通过后由 `hr` 处理。若选择前加签，当前待办会暂停，林晓雯通过后原审批人再继续处理。已完成的会签票保留。
4. **会签与终审**　用 `finance` 和 `finance2` 分别处理。首人同意后显示「会签 1/2」，第二人同意才进入预算终审。任何一人退回或驳回即结束本轮。最后用 `admin` 完成审批。
5. **查阅回执**　用 `lina` 进入「抄送给我」，可按标题、编号、申请人和抄送人搜索，打开摘要后记录首次阅读时间。申请人或当前审批人也能在详情页追加抄送。抄送不授予原单、附件或审批权限。

<details>
<summary>查看路径预览、会签进度和抄送摘要</summary>

![报销单达到阈值，显示加审路径和所选抄送人](docs/screenshots/route-preview.png)

![经理后加签和财务会签进度，右侧显示抄送回执](docs/screenshots/joint-approval.png)

![抄送收件人只能查阅申请摘要和当前进度](docs/screenshots/copy-summary.png)

</details>

## 管理后台

![管理概览和后台导航](docs/screenshots/manage.png)

管理员、人事和财务可以看全公司汇总和通过金额，经理和普通员工只看个人统计。**财务能看公司汇总，但只能查看本人申请和有权参与的审批明细。**

| 角色 | 业务权限 |
| --- | --- |
| 所有员工 | 发起和撤回本人申请、筛选申请、标记和清理已读消息、修改本人密码 |
| 部门经理 `MANAGER` | 处理分派给自己的经理节点，查看审批记录 |
| 财务专员 `FINANCE` | 处理财务审核和预算审核，登记报销付款回执 |
| 人事专员 `HR` | 处理人事节点，查看全公司申请，维护员工和部门，不能操作管理员账号 |
| 系统管理员 `ADMIN` | 查看全公司申请，维护员工和部门，处理管理员节点，配置流程、查看审计日志和管理缓存 |

<details>
<summary>部门管理 · 组织树、限时代理与日程交接</summary>

系统按申请提交时的部门寻找负责人。负责人需要回避或不可用时，只有该部门指定的代理经理可以接手。两人都不符合条件时，系统会提示补齐配置后重试。

![部门管理页面，技术部下设平台工程组，分别列出负责人、代理经理和直属人数](docs/screenshots/departments.png)

组织管理支持添加下级、移动部门及展开收起。部门人数仅计直属成员。在通讯录选中部门后，可切换到「包含下级」。批准权限和外部联系人共享范围仍按原有规则判断。

**限时代理**　在「审批代理」选择配有负责人和代理经理的部门，设置北京时间起止点。期间新到的部门经理审批优先派给代理经理，仍执行本人回避和会签规则。已分配的待办不因代理开始、到期或撤销而重新分配。更换负责人、代理经理或撤销其经理权限后，旧安排失效。

![部门代理安排与历史](docs/screenshots/delegations.png)

**角色权限**　核对各角色的汇总数据、申请明细范围与在职人数。点击角色可筛选对应成员。系统沿用五个固定角色，每个账号一个角色。

![角色权限及在职人数](docs/screenshots/roles.png)

**账号停用**　员工有未结束的会议或共享日程时，选择转交给另一名在职同事或取消并释放会议室。停用页只显示数量。个人日程与历史记录保留，未结束的受邀安排撤回。审批交接受阻时，停用和日程变更一起回滚。

![停用前检查未结束的共享安排并指定接手人](docs/screenshots/employee-handover.png)

可以用 `manager` 提交自己的请假申请，随后用 `manager2` 查看待办。技术部的负责人周启航就是申请人，这一单会转给技术部代理经理赵文博。

</details>

<details>
<summary>审批流程 · 五套模板与报销条件试算</summary>

管理员可为每类申请配置 1 至 6 个节点，调整顺序或停用流程。系统在员工提交时保存申请人档案和审批节点，调整模板只影响新申请。

![审批流程列表展示五类申请的启用状态和节点顺序](docs/screenshots/workflow.png)

节点可设为通用、仅常规路径或仅加审路径。发布后立刻生效，编辑页可展开最近 20 次发布记录。已提交申请保留原流程版本、匹配依据和节点。

![报销流程编辑页，管理员按申请人和报销金额试算财务会签及预算终审](docs/screenshots/workflow-editor.png)

</details>

<details>
<summary>缓存管理 · Redis 状态、缓存数量与有效期</summary>

管理员可以在 `/admin/cache` 查看五类业务缓存，按类别清理或清空本应用的缓存。内存、连接数和命中次数来自 Redis 实例，多个应用共用实例时这些指标会包含其他应用的访问。

![缓存管理页面，上方为 Redis 运行指标，下方按业务展示键数量、有效期和清理操作](docs/screenshots/cache.png)

</details>

### 审批和账号规则

- **审批回避**　申请人不能审批自己的申请，同一人不能通过同一张单的多个节点。人事、财务和管理员默认由同角色人员中一人处理。全员会签需至少两人，激活时确定名单。
- **人员变动**　如果流转时下一节点无人可审，本次操作会回滚，当前待办保留，补齐审批人后可重试。
- **防重复操作**　同一表单重复提交只生成一张单。审批和撤回按申请、任务的顺序加锁，避免两人同时处理一项待办。
- **账号安全**　系统至少保留一名启用的管理员。停用、改角色、改密或重置密码后，旧会话在下次请求失效。随机临时密码只显示一次，登录后须修改。

## 技术架构

[配置说明](#配置说明) · [切换到 MySQL](#切换到-mysql) · [Redis 缓存设计](#redis-缓存设计) · [测试与验证](#测试与验证)

项目使用 Java 21 和 Spring Boot 3.3.5。Spring MVC 配合 Thymeleaf 渲染页面，表单使用 IMask、Air Datepicker 和 Tom Select。Spring Security 6 负责登录、角色权限和 CSRF 防护，密码经 BCrypt 哈希后存储。

```mermaid
flowchart TD
    Browser[浏览器] --> Security[Spring Security]
    Security --> MVC[Spring MVC]
    MVC --> View[Thymeleaf 页面]
    MVC --> Service[申请与审批服务]
    Service --> JPA[Spring Data JPA]
    Service --> Cache[Spring Cache]
    JPA --> DB[(H2 / MySQL)]
    Cache --> Redis[(Redis)]
```

| 代码与文档 | 主要职责 |
| --- | --- |
| [ApplicationService](src/main/java/com/example/flowoa/service/ApplicationService.java) | 校验表单、保存提交时的档案与流程、查询和撤回 |
| [ApprovalRouting](src/main/java/com/example/flowoa/service/ApprovalRouting.java) | 选择审批人、处理回避和待办转交 |
| [ApprovalService](src/main/java/com/example/flowoa/service/ApprovalService.java) | 审批、驳回、激活下一节点和通知申请人 |
| [领域模型](src/main/java/com/example/flowoa/domain) · [数据访问](src/main/java/com/example/flowoa/repository) | JPA 实体、枚举和数据库查询 |
| [页面模板](src/main/resources/templates) · [静态资源](src/main/resources/static) | Thymeleaf 片段、样式、图标和表单交互 |
| [设计说明](docs/DESIGN.md) · [自动化测试](src/test) | 数据模型、状态机、审批时序及回归用例 |

## 配置说明

本地演示使用 [application.yml](src/main/resources/application.yml)，MySQL 环境额外加载 [application-mysql.yml](src/main/resources/application-mysql.yml)。

| 配置项 | 默认值 | 说明 |
|--------|--------|------|
| `server.port` | `8090` | 应用端口，可通过环境变量 `SERVER_PORT` 覆盖 |
| `spring.datasource.url` | `jdbc:h2:file:./data/flowoa;...` | H2 文件数据库，路径相对启动目录 |
| `spring.data.redis.host` | `127.0.0.1` | Redis 地址，可通过 `REDIS_HOST` 覆盖 |
| `spring.data.redis.port` | `6379` | Redis 端口，可通过 `REDIS_PORT` 覆盖 |
| `spring.jpa.hibernate.ddl-auto` | `update` | 自动创建/更新表结构 |
| `spring.jpa.open-in-view` | `false` | 关闭 OSIV，避免视图层触发懒加载查询 |
| `spring.thymeleaf.cache` | `false` | 开发环境关闭模板缓存，生产可改为 `true` |
| 会话超时 | `60m` | `server.servlet.session.timeout` |

### 切换到 MySQL

默认的 `demo` 配置使用本机 H2。只有 H2 的 `demo` 或 `test` 环境会写入演示数据。MySQL 默认执行结构校验，数据库凭据从环境变量读取。请为应用准备只有业务表读写权限的独立账号。建表或升级时使用具备 DDL 权限的账号。

**新库** 使用 [建表脚本](docs/schema-mysql.sql) 创建默认的 `flowoa` 库和缺失表。重复执行会保留现有表及数据，不会修改已有列。若使用其他库名，请同步调整脚本中的建库和选库语句。

```bash
mysql -u "$MYSQL_DDL_USER" -p < docs/schema-mysql.sql
```

**旧库** 请先停服、备份并核对表结构。MySQL 的 DDL 会自动提交。每份增量脚本只执行一次。

- 从 `eb02759` 升级，执行[任务、会议纪要与公告脚本](docs/upgrade-eb02759-mysql.sql)，新增 5 张表。
- 从 `aa1aecc` 升级，先执行[多级部门和审批代理脚本](docs/upgrade-aa1aecc-mysql.sql)，再执行协同办公脚本。
- 从 `24c1a40` 升级，依次执行[常用应用脚本](docs/upgrade-24c1a40-mysql.sql)、多级部门和审批代理脚本、协同办公脚本。
- 从更早版本升级，在下方找到现有数据库对应的起点，按顺序执行到最后一行。
- H2 演示库在默认 `ddl-auto=update` 下自动扩展状态枚举。首次升级前请备份 `data` 目录。旧记录没有的凭证、办理结果和历史激活时间留空。

```bash
# 仅 53c837f 需要先执行这一行
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-53c837f-mysql.sql
# 已有 531e457 表结构的库从这一行开始
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-531e457-mysql.sql
# 已有 bc7cd4b 表结构的库从这一行开始
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-bc7cd4b-mysql.sql
# 已有 5fe647c 表结构的库从这一行开始
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-5fe647c-mysql.sql
# 已有 b3bb1ce 表结构的库从这一行开始
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-b3bb1ce-mysql.sql
# 已有 24c1a40 表结构的库从这一行开始
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-24c1a40-mysql.sql
# 已有 aa1aecc 表结构的库从这一行开始
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-aa1aecc-mysql.sql
# 已有 eb02759 表结构的库从这一行开始
mysql -u "$MYSQL_DDL_USER" -p flowoa < docs/upgrade-eb02759-mysql.sql
```

连接参数如下。将密码通过部署环境注入，避免写入代码、命令历史或配置文件。

| 变量 | 用途 |
| --- | --- |
| `MYSQL_USER`、`MYSQL_PASSWORD` | 必填，应用连接账号和密码 |
| `MYSQL_HOST`、`MYSQL_PORT`、`MYSQL_DB` | 默认 localhost、3306、flowoa |
| `MYSQL_SSL_MODE` | 默认 VERIFY_IDENTITY，需配置受信任的服务器证书及匹配的主机名 |
| `OA_SEAL_CUSTODIAN` | 用印保管人的登录名。MySQL 环境未配置时不开放用印登记 |
| `OA_BOOTSTRAP_PASSWORD` | 仅新库首次启动需要，12 至 64 位随机密码 |
| `REDIS_DATABASE`、`REDIS_PASSWORD` | 演示库默认 0，MySQL 环境默认 1。不同部署请使用独立 Redis 实例或库 |

```bash
sh ./mvnw spring-boot:run -Dspring-boot.run.profiles=mysql
```

Windows 可使用 `./mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=mysql"`。空库首次启动只创建总经办、初始管理员 `admin` 和五套流程模板。首次登录需改密，随后移除部署环境中的 `OA_BOOTSTRAP_PASSWORD`。在员工与部门管理中配置审批人后再开放申请。

从 `53c837f` 升级的旧库没有保存提交时的档案。升级时只按当时可用的姓名、工号、部门和岗位补录一次，不能还原更早的变更。请为已有部门指定负责人和代理经理，特别是原来依赖自动跨部门代审的部门。已有演示账号不会自动删除，正式部署前请核对并停用。

## Redis 缓存设计

缓存键统一以 `oa:cache:` 开头，值使用 JSON 序列化。工作台按年月及 `company`、`mine:{员工ID}` 分开缓存，未读数和待办数按员工隔离。

| 缓存空间 | 内容 | 有效期 | 主动失效时机 |
| --- | --- | --- | --- |
| `dashboardStats` | 工作台统计 | 5 分钟 | 提交、审批、撤回、员工或部门变动 |
| `flows` | 各类申请的审批节点 | 60 分钟 | 保存流程配置 |
| `departments` | 部门选项与负责人 | 60 分钟 | 部门或员工变动 |
| `unreadCounts` | 个人未读消息数 | 3 分钟 | 新消息、标记已读、清理消息、审批流转 |
| `pendingCounts` | 个人待办审批数 | 2 分钟 | 提交、审批、撤回、员工状态或角色变化 |

[缓存管理器](src/main/java/com/example/flowoa/config/RecoveringRedisCacheManager.java) 在事务提交后执行缓存写入与失效。Redis 访问失败后，系统在 3 秒内直接查询数据库。重试成功时先通过 `SCAN` 清理本应用前缀下可能过期的缓存，再恢复读写。

## 测试与验证

默认测试使用内存 H2，覆盖五类表单、日期和金额校验、并发提交与审批、角色权限、代理经理、调岗快照、撤回通知和账号会话。Windows 使用 `.\mvnw.cmd test`，macOS 和 Linux 使用以下命令。

```bash
sh ./mvnw test
```

### 扩展回归

以下两组测试默认跳过。

- `-Doa.redis.test=true` 需要 `redis-server` 在 PATH 中。测试启动独立临时实例，验证缓存隔离、断线降级与恢复。
- `-Doa.browser.test=true` 需要 Node.js、Chrome 和 `playwright-core`。测试使用七个独立浏览器会话，覆盖部门树与角色筛选、代理设置与撤销、账号停用和日程交接、工作台收藏与选日、手机导航、管理导航、跨模块搜索、待办快捷处理、任务修改、批量已读、申请筛选及返回、条件试算、前后加签、会签、抄送和回执，以及工作台轮询、统计权限、手机日期输入、草稿与附件、催办、退回重提、付款登记、日程隔离、通讯录选人、私聊转任务和消息定位、纪要发布、行动项指派与办结、公告签收与撤回、会议改期、会议室占用与释放、外部联系人可见范围、邀请草稿、报销审批和撤回。可用 `CHROME_PATH` 指定浏览器路径。

在 macOS 或 Linux 上运行完整检查，临时安装的依赖不会写入仓库。

```bash
deps=$(mktemp -d)
npm install --prefix "$deps" playwright-core@1.66.1
NODE_PATH="$deps/node_modules" sh ./mvnw clean package -Doa.redis.test=true -Doa.browser.test=true
```

## 常见问题

**8090 端口已占用怎么办？** 设置环境变量 `SERVER_PORT=9090`，或在打包后运行 `java -jar target/flowoa-1.0.0.jar --server.port=9090`。

**为什么没有待办？** 先确认申请当前处在哪一级，再核对登录角色和申请人提交时的部门。以请假为例，经理通过后人事才会收到待办。申请人本人不能审批。

**如何重新体验初始数据？** 停止本机演示服务，备份并重命名 `data` 目录，再以默认配置启动。若复用原演示 Redis 库，请用 `admin` 在「缓存管理」清理本应用缓存。旧数据保留在备份中。

[返回快速开始](#快速开始) · [查看系统设计说明](docs/DESIGN.md)
