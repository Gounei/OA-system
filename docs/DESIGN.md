# FlowOA 系统设计说明

## 1. 设计目标

FlowOA 面向企业日常线上办公场景，围绕“人、申请、流程、消息”四类核心对象设计：

- **员工与组织可管理**：维护员工账号、岗位、部门归属、角色权限与启用状态；
- **多类型申请可提交**：支持请假、费用报销、出差、采购、用印五类申请，并按类型展示不同业务字段；
- **审批可流转、可追溯**：按流程模板生成多级审批任务，支持通过、驳回、撤回和完整时间线；
- **待办与消息可触达**：提交、流转、办结、驳回时自动生成站内待办消息；
- **权限边界清晰**：页面与接口按角色控制，审批环节再增加“申请人不可自批”等业务约束；
- **性能与一致性兼顾**：使用 Redis 缓存热点数据，并在数据变化时主动失效。

## 2. 总体架构

```mermaid
flowchart TB
    subgraph Browser[浏览器]
        UI[Thymeleaf 页面 + 原生 JS]
    end
    subgraph Web[Web 层]
        SEC[Spring Security 过滤链]
        MVC[Spring MVC 控制器]
        ADV[全局模型 / 异常处理]
    end
    subgraph Biz[业务层]
        EMP[EmployeeService]
        DEP[DepartmentService]
        FLOW[WorkflowService]
        APP[ApplicationService]
        APV[ApprovalService]
        MSG[NotificationService]
        AUD[AuditService]
        CACHE[CacheAdminService]
    end
    subgraph Data[数据与缓存]
        JPA[Spring Data JPA / Hibernate]
        DB[(H2 文件库 / MySQL)]
        SPRINGCACHE[Spring Cache]
        REDIS[(Redis)]
    end
    UI --> SEC --> MVC --> Biz
    MVC --> ADV
    Biz --> JPA --> DB
    Biz --> SPRINGCACHE --> REDIS
```

分层原则：

1. **控制器薄、服务厚**：控制器完成参数绑定、页面模型准备和跳转，业务规则集中在 Service；
2. **实体不直接暴露给模板之外的调用方**：页面模型主要使用实体视图与专用 DTO；
3. **缓存注解位于 Service 公共方法**，由 Spring AOP 代理生效；
4. **写操作在事务中完成**，缓存失效受 `transactionAware` 管理。

## 3. 领域模型

```mermaid
erDiagram
    DEPARTMENT ||--o{ EMPLOYEE : "包含"
    EMPLOYEE |o--o{ DEPARTMENT : "担任负责人"
    APPROVAL_FLOW ||--|{ APPROVAL_FLOW_STEP : "定义"
    EMPLOYEE ||--o{ APPLICATION : "提交"
    APPLICATION ||--|{ APPROVAL_TASK : "生成"
    EMPLOYEE o|--o{ APPROVAL_TASK : "审批"
    EMPLOYEE ||--o{ NOTIFICATION : "接收"
    EMPLOYEE o|--o{ AUDIT_LOG : "操作"

    DEPARTMENT {
        bigint id PK
        string code UK
        string name UK
        bigint manager_id FK
    }
    EMPLOYEE {
        bigint id PK
        string username UK
        string email UK
        string full_name
        string role
        bigint department_id FK
        boolean enabled
    }
    APPLICATION {
        bigint id PK
        string application_no UK
        string type
        string status
        int current_step
        int total_steps
        bigint applicant_id FK
    }
    APPROVAL_TASK {
        bigint id PK
        bigint application_id FK
        int step_order
        string approver_role
        bigint approver_id FK
        string status
        string comment
    }
```

### 核心表说明

| 表 | 说明 | 关键约束 |
|----|------|----------|
| `departments` | 部门与负责人 | 编码、名称唯一；负责人只能选择启用中的部门经理 |
| `employees` | 员工、登录账号与角色 | 账号、邮箱、工号唯一；密码以 BCrypt 存储 |
| `approval_flows` | 每类申请一个流程模板 | 申请类型唯一 |
| `approval_flow_steps` | 流程节点定义 | `(flow_id, step_order)` 唯一，1-6 个节点 |
| `applications` | 申请主表 | 申请编号唯一，申请人和表单标识联合唯一，冻结提交时的员工档案与流程节点 |
| `application_drafts` | 私人草稿 | 按申请人、提交标识隔离，使用版本号检测并发修改 |
| `application_files` | 附件 | 草稿提交时在同一事务内转移到正式单据。独立查询元数据和二进制内容 |
| `invoice_claims` | 票号占用 | 在审和已批准的报销共用唯一票号约束，撤回、退回或驳回释放占用 |
| `execution_entries` | 采购收货和用印批次 | 单据、明细序号、批次号联合唯一 |
| `approval_tasks` | 本次申请的审批任务 | 每个节点一行；`approver_id` 可空，代表角色池待领取状态 |
| `notifications` | 站内消息 | 按接收人与已读状态查询 |
| `audit_logs` | 操作审计 | 操作人可空（系统任务）；记录动作、对象、摘要与 IP |

完整的 MySQL DDL 见 [`schema-mysql.sql`](schema-mysql.sql)。H2 使用 Hibernate 自动更新表结构。MySQL 默认只校验表结构，旧库升级步骤见 [部署说明](../README.md#切换到-mysql)。

## 4. 申请状态机

```mermaid
stateDiagram-v2
    [*] --> PENDING: 提交申请
    PENDING --> PENDING: 中间节点通过，激活下一节点
    PENDING --> APPROVED: 最后一个节点通过
    PENDING --> RETURNED: 退回补正并保留原记录
    RETURNED --> [*]
    PENDING --> REJECTED: 任一节点驳回
    PENDING --> WITHDRAWN: 申请人撤回
    APPROVED --> [*]
    REJECTED --> [*]
    WITHDRAWN --> [*]
```

审批任务状态：

| 任务状态 | 含义 |
|----------|------|
| `WAITING` | 尚未轮到该节点 |
| `PENDING` | 当前节点，等待审批 |
| `APPROVED` | 当前节点已通过 |
| `REJECTED` | 当前节点已驳回 |
| `RETURNED` | 当前节点已退回，重提生成新申请和新任务 |
| `CANCELLED` | 因撤回或前序驳回而取消 |

规则：

- 同一申请同一时刻最多只有一个 `PENDING` 任务；
- 驳回时当前任务置为 `REJECTED`，其余 `WAITING` 任务全部置为 `CANCELLED`；
- 撤回时所有 `PENDING` / `WAITING` 任务置为 `CANCELLED`；
- 流程模板允许修改，但已经在途的申请使用提交时的任务快照，不受后续模板变更影响。

## 5. 审批流转设计

### 5.1 提交阶段

1. `ApplicationService.submit` 按申请人加锁，校验字段。日期含起止两天，请假上限 365 天，出差上限 180 天。每次打开新表单分配独立 UUID，重试返回原单据；同一 UUID 携带不同内容时提示重新发起。旧版无标识表单仅合并 30 秒内内容相同的重试。
2. 读取对应流程模板并校验流程已启用、节点数量合法；
3. 逐节点校验是否存在可用审批人，避免提交后无人可审；
4. 保存申请，生成申请编号 `OA + yyyyMMdd + 5 位主键`；
5. 按节点顺序生成任务，第一节点为 `PENDING`，其余为 `WAITING`；
6. 第一节点为 `MANAGER` 时解析并分配具体审批人；其他角色保持角色池；
7. 通知第一节点候选审批人，并写入审计日志。

### 5.2 审批人解析

| 节点角色 | 解析规则 |
|----------|----------|
| `MANAGER` | 按申请时的部门优先匹配负责人，缺位或需回避时只选该部门指定的代理经理。两人都不可用时提示管理员补配 |
| `HR` / `FINANCE` / `ADMIN` | 任务 `approver_id` 保持为空，属于角色池；同角色启用员工共同候选，申请人及已审批过本单的人员不可再次处理 |
| `EMPLOYEE` | 不允许配置为审批角色 |

提交前按角色检查独立审批人数。每次流转都会再次校验候选人。下一节点无人可审时整笔操作回滚，当前任务和提醒保留。管理员补配人员后可重试。

停用或变更审批角色时，系统检查现有待办。经理交接时关闭原提醒并通知接手人。转入角色池、重新启用或新增员工时，只补发本人有权处理且尚无待办提醒的任务。若人员变更会导致已有待办无人处理，系统阻止该次调整。

### 5.3 通过 / 驳回时序

```mermaid
sequenceDiagram
    participant P as 审批人
    participant C as ApprovalController
    participant S as ApprovalService
    participant DB as JPA / DB
    participant N as NotificationService
    P->>C: POST /approvals/tasks/{id}/decide
    C->>S: decide(taskId, actorId, decision, comment)
    S->>DB: 查申请ID，锁定申请（PESSIMISTIC_WRITE）
    S->>DB: 锁定任务并校验状态、归属、是否自批
    alt 通过且存在下一节点
        S->>DB: 当前任务 APPROVED，下一任务 PENDING
        S->>N: 通知申请人进度 + 下一节点候选人待办
    else 通过且为最后一个节点
        S->>DB: 申请 APPROVED，记录完成时间
        S->>N: 通知申请人全部通过
    else 驳回
        S->>DB: 当前任务 REJECTED，其余 WAITING → CANCELLED，申请 REJECTED
        S->>N: 通知申请人驳回意见
    end
    S->>DB: 写入审计日志
    S-->>C: 返回处理结果
    C-->>P: 重定向申请详情并显示结果提示
```

### 5.4 并发与一致性

- 审批操作按固定顺序加锁：**先锁定申请，再锁定任务**；撤回操作只锁定申请。统一的锁顺序避免死锁；
- 任务锁为 `PESSIMISTIC_WRITE`，两名同角色审批人同时点击时，只有一人成功，另一人会看到“任务已处理”的业务提示；
- 已结束或已撤回的申请不允许继续审批或再次撤回；
- 缓存失效通过 `transactionAware` 延迟到事务提交后执行，避免其他请求在提交前读到旧状态。

### 5.5 撤回

- 仅申请人本人、且申请状态为 `PENDING` 时可以撤回；
- 撤回后所有未完成任务取消，申请状态变为 `WITHDRAWN`，记录完成时间与审计日志；
- 撤回会关闭对应待办提醒、标为已读并移除详情链接。如需重新申请须新建一份申请。

### 5.6 补正、凭证与后续办理

申请主表的 `business_data` 保存规范化的业务字段和明细快照。兼容旧表单直接填写金额。录入明细后以服务端十进制计算为准，表头与明细不一致时拒绝提交。`previous_id` 唯一，防止同一旧版分叉重提。`trip_id` 指向申请人本人已通过的出差单。

草稿、提交和重试按申请人加锁。表单标识、明细、原单、附件指纹共同识别重复请求。节点激活时记录 `activated_at`，不使用预生成的节点创建时间推断历史耗时。催办核对申请人、当前任务和该节点上次提醒时间。

申请审批状态与执行结果分开。登记报销付款、收货或用印时先锁定已批准的申请，再检查经办权限、重复凭据和余量，写入办理记录与审计。付款以单据上的唯一回执号识别，登记时间只代表录入时刻。收货与用印数量按行累加。未提供明细的旧采购和缺少版本、章种或份数的用印不能补造办理依据。

## 6. 权限与安全设计

### 6.1 认证

- 表单登录，账号为 `employees.username`，密码使用 BCrypt 加密校验；
- 登录成功后记录最近登录时间与审计日志；
- 默认启用 CSRF 防护；Thymeleaf 表单通过 `th:action` 自动写入 CSRF Token；
- 会话固定保护使用 `migrateSession`；Cookie 设置 `HttpOnly` 与 `SameSite=Lax`；
- 退出登录使用 POST，销毁会话并清理认证信息。

### 6.2 授权

- URL 级权限在 `SecurityFilterChain` 中配置；
- 控制器类/方法通过 `@PreAuthorize` 增加第二层保护；
- Service 层对员工管理、审批归属、申请查看等业务边界再次校验；
- 账号状态过滤器检查启用状态、角色和会话版本。改密、重置、停用或角色变更会使此前的登录失效。密码重置后需使用随机临时密码登录并改密。
- 管理员、人事和财务可查看公司汇总，其他人只看个人汇总。财务的明细权限仍限于本人及审批相关单据。

### 6.3 申请详情查看权限

以下任一类用户可以查看申请详情：

1. 申请人本人；
2. 系统管理员或人事专员；
3. 已处理过该申请某一节点的审批人；
4. 当前处于 `PENDING` 状态节点的审批候选人（指定审批人或同角色角色池成员）。

尚未激活的后续节点不提前授予查看权限。

已批准的用印申请另向显式指定的保管人开放。材料下载按申请人、当前有效任务、材料种类和指定的办理权限单独判定。管理员和人事的全量查询权限不包含全部原件。

### 6.4 关键业务防护

- 禁止审批本人提交的申请；
- 驳回必须填写审批意见，长度最多 500 字符；
- 人事专员不能操作系统管理员账号、不能分配管理员角色；
- 当前登录账号不能停用自己或修改自己的角色；
- 系统至少保留一名启用中的系统管理员；
- 全局异常处理器只允许跳回同源地址，避免开放重定向。

## 7. 缓存设计

### 7.1 缓存空间

| 名称 | 内容 | TTL | 失效策略 |
|------|------|-----|----------|
| `dashboardStats` | 工作台统计 DTO | 5 分钟 | 员工、部门、申请或审批变化时失效 |
| `flows` | 各类型流程节点视图 | 60 分钟 | 管理员保存流程后全部失效 |
| `departments` | 部门下拉选项 | 60 分钟 | 部门或员工变更后全部失效 |
| `unreadCounts` | 员工未读消息数 | 3 分钟 | 个人已读、清理仅失效本人，流程变更时全量失效 |
| `pendingCounts` | 员工待办审批数 | 2 分钟 | 提交、审批、撤回、员工变动后全部失效 |

### 7.2 键与序列化

- 缓存前缀：`oa:cache:`；
- 键格式：`oa:cache:{缓存空间}::{业务键}`，例如 `oa:cache:dashboardStats::mine:1:2026-12`；
- Key 使用字符串序列化，Value 使用 JSON 序列化；
- 所有缓存值使用只含基础类型、字符串或简单 DTO 的对象，避免直接缓存 JPA 实体与懒加载集合。

### 7.3 一致性与降级

- 写方法上的 `@CacheEvict` 在事务提交后由事务感知的 `RedisCacheManager` 执行；
- Redis 异常时共享 3 秒退避窗口，直接查询数据库。到期后按需尝试恢复，先用 SCAN 清除当前 Redis 库中 oa:cache: 前缀下的旧数据。每个独立部署应使用独立 Redis 库。
- 短 TTL 是主动失效之外的兜底；
- 缓存页面只读展示 Redis 指标，清空操作仅作用于业务缓存前缀对应的五个缓存空间。

## 8. 页面与交互设计

- **整体布局**：浅色分组导航（按角色动态显示模块）、顶部工具栏、主内容区；移动端侧栏抽屉化，适配 390px 宽度；
- **工作台**：欢迎横幅、角色相关指标卡、申请状态分布、最近申请、快捷入口、待我审批；
- **发起申请**：五类申请卡片选择，每类都有独立表单，右侧展示当前流程预览；
- **申请详情**：左侧信息与时间线，右侧申请人信息与审批操作；驳回意见在时间线中以红色强调；
- **审批中心**：卡片式待办列表，加急申请带优先标记；审批记录以表格展示结果与意见；
- **消息中心**：每 30 秒及页面重新可见时同步未读和待办数。工作台核对待办总数和前三个任务编号，数量或顺序变化时刷新列表，审批页提示手动刷新以保留正在输入的意见。
- **管理页面**：员工、部门、流程、审计、缓存页面统一采用面板 + 表格/卡片布局，并提供空状态、分页、筛选与操作确认；
- **反馈机制**：重定向后的 Flash 成功/错误提示，自动消失且可手动关闭；使用统一的确认对话框。

## 9. 扩展方向

- 现有附件保存在数据库，后续可增加对象存储、恶意文件检测与归档策略。
- 增加条件路由、会签和业务授权试算。退回补正已支持整单重审。
- 接入企业微信 / 钉钉 / 邮件通知；
- 通过 Micrometer 和 Actuator 提供应用级命中率等指标；
- 接入 Flyway / Liquibase 管理数据库版本；
- 为审批流程增加可视化设计器与流程版本号；
- 增加导出（Excel/PDF）与审批时效分析。

## 10. 测试策略

- **服务集成测试**：使用 `@SpringBootTest` + 内存 H2 + `spring.cache.type=none`，覆盖多级通过、驳回、撤回、禁止自批、越权与员工管理规则；
- **浏览器端到端验证**：使用隔离的 H2 内存库，通过 Chrome 和 Playwright 验证日期输入、权限、跨会话轮询及完整报销审批和撤回。
- **Redis 集成测试** 使用独立进程验证个人缓存失效、断线降级和带旧快照恢复。
- **人工检查**：桌面 1440px 与移动 390px 截图核对，修复了开关组件渲染、代码示例换行、表格折行与移动端横向溢出等问题。
