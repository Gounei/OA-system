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
| `applications` | 申请主表 | 申请编号唯一；提交后保存流程节点快照数量 |
| `approval_tasks` | 本次申请的审批任务 | 每个节点一行；`approver_id` 可空，代表角色池待领取状态 |
| `notifications` | 站内消息 | 按接收人与已读状态查询 |
| `audit_logs` | 操作审计 | 操作人可空（系统任务）；记录动作、对象、摘要与 IP |

完整的 MySQL DDL 见 [`schema-mysql.sql`](schema-mysql.sql)。应用使用 Hibernate `ddl-auto=update` 自动维护表结构。

## 4. 申请状态机

```mermaid
stateDiagram-v2
    [*] --> PENDING: 提交申请
    PENDING --> PENDING: 中间节点通过，激活下一节点
    PENDING --> APPROVED: 最后一个节点通过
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
| `CANCELLED` | 因撤回或前序驳回而取消 |

规则：

- 同一申请同一时刻最多只有一个 `PENDING` 任务；
- 驳回时当前任务置为 `REJECTED`，其余 `WAITING` 任务全部置为 `CANCELLED`；
- 撤回时所有 `PENDING` / `WAITING` 任务置为 `CANCELLED`；
- 流程模板允许修改，但已经在途的申请使用提交时的任务快照，不受后续模板变更影响。

## 5. 审批流转设计

### 5.1 提交阶段

1. `ApplicationService.submit` 校验申请类型、标题、事由、金额或日期等字段；
2. 读取对应流程模板并校验流程已启用、节点数量合法；
3. 逐节点校验是否存在可用审批人，避免提交后无人可审；
4. 保存申请，生成申请编号 `OA + yyyyMMdd + 5 位主键`；
5. 按节点顺序生成任务，第一节点为 `PENDING`，其余为 `WAITING`；
6. 第一节点为 `MANAGER` 时解析并分配具体审批人；其他角色保持角色池；
7. 通知第一节点候选审批人，并写入审计日志。

### 5.2 审批人解析

| 节点角色 | 解析规则 |
|----------|----------|
| `MANAGER` | 优先使用申请人所在部门的负责人；若负责人是申请人本人、已停用或不是部门经理，则选择其他启用中的部门经理；通过任务上的 `approver_id` 固定给该审批人 |
| `HR` / `FINANCE` / `ADMIN` | 任务 `approver_id` 保持为空，属于角色池；同角色任意启用员工均可看到并处理，且排除申请人本人 |
| `EMPLOYEE` | 不允许配置为审批角色 |

当员工被停用或角色变更时，其名下未处理的审批任务会把 `approver_id` 置空，重新回到角色池，避免审批卡住。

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
- 撤回不可恢复，如需重新申请须新建一份申请。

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
- 账号状态过滤器在每次请求时核对数据库中的启用状态与角色，停用或角色变更立即生效。

### 6.3 申请详情查看权限

以下任一类用户可以查看申请详情：

1. 申请人本人；
2. 系统管理员或人事专员；
3. 已处理过该申请某一节点的审批人；
4. 当前处于 `PENDING` 状态节点的审批候选人（指定审批人或同角色角色池成员）。

尚未激活的后续节点不提前授予查看权限。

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
| `dashboardStats` | 工作台统计 DTO | 5 分钟 | 员工、部门、申请、审批、消息变更后全部失效 |
| `flows` | 各类型流程节点视图 | 60 分钟 | 管理员保存流程后全部失效 |
| `departments` | 部门下拉选项 | 60 分钟 | 部门或员工变更后全部失效 |
| `unreadCounts` | 员工未读消息数 | 3 分钟 | 新消息、标记已读、清理消息后全部失效 |
| `pendingCounts` | 员工待办审批数 | 2 分钟 | 提交、审批、撤回、员工变动后全部失效 |

### 7.2 键与序列化

- 缓存前缀：`oa:cache:`；
- 键格式：`oa:cache:{缓存空间}::{业务键}`，例如 `oa:cache:dashboardStats::1`；
- Key 使用字符串序列化，Value 使用 JSON 序列化；
- 所有缓存值使用只含基础类型、字符串或简单 DTO 的对象，避免直接缓存 JPA 实体与懒加载集合。

### 7.3 一致性与降级

- 写方法上的 `@CacheEvict` 在事务提交后由事务感知的 `RedisCacheManager` 执行；
- Redis 读写异常由自定义 `CacheErrorHandler` 捕获并记录告警，缓存读取按未命中处理，业务查询继续走数据库；
- 短 TTL 是主动失效之外的兜底；
- 缓存页面只读展示 Redis 指标，清空操作仅作用于业务缓存前缀对应的五个缓存空间。

## 8. 页面与交互设计

- **整体布局**：左侧深色导航（按角色动态显示模块）、顶部工具栏、主内容区；移动端侧栏抽屉化，适配 390px 宽度；
- **工作台**：欢迎横幅、角色相关指标卡、申请状态分布、最近申请、快捷入口、待我审批；
- **发起申请**：五类申请卡片选择，前端按类型切换金额或日期字段并同步必填校验，右侧实时更新流程预览；
- **申请详情**：左侧信息与时间线，右侧申请人信息与审批操作；驳回意见在时间线中以红色强调；
- **审批中心**：卡片式待办列表，加急申请带优先标记；审批记录以表格展示结果与意见；
- **消息中心**：未读消息左侧高亮、红点与数量角标；点击消息后标记已读并跳转到对应申请；
- **管理页面**：员工、部门、流程、审计、缓存页面统一采用面板 + 表格/卡片布局，并提供空状态、分页、筛选与操作确认；
- **反馈机制**：重定向后的 Flash 成功/错误提示，自动消失且可手动关闭；原生 `confirm` 二次确认高风险操作。

## 9. 扩展方向

- 增加申请附件上传（对象存储、类型与大小白名单、下载鉴权）；
- 增加审批转交、加签、会签、或签与退回修改；
- 接入企业微信 / 钉钉 / 邮件通知；
- 对缓存键统计改用 `SCAN` 游标并暴露 Micrometer + Actuator 指标；
- 接入 Flyway / Liquibase 管理数据库版本；
- 为审批流程增加可视化设计器与流程版本号；
- 增加导出（Excel/PDF）与审批时效分析。

## 10. 测试策略

- **服务集成测试**：使用 `@SpringBootTest` + 内存 H2 + `spring.cache.type=none`，覆盖多级通过、驳回、撤回、禁止自批、越权与员工管理规则；
- **浏览器端到端验证**：使用真实 Redis 与 H2 文件库，通过 Edge + Playwright 覆盖页面交互、表单校验联动、审批流转、消息已读、管理端表单、权限边界与移动端布局；
- **人工检查**：桌面 1440px 与移动 390px 截图核对，修复了开关组件渲染、代码示例换行、表格折行与移动端横向溢出等问题。
