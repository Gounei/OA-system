# FlowOA 1.0 用户验收清单

本清单依据《FlowOA 企业员工 OA 审批管理系统软件需求规格说明书》第 8 章整理。保留原有 40 个用例的编号和判据，新增的协同办公能力单独验收。

**签验状态**　尚未记录业务用户签验。下表描述测试代码的覆盖范围。每轮执行要关联到同一版本的测试结果，完成现场核对后再给出验收结论。

TC01 至 TC40 均已关联主要判据的自动化断言。表中“自动”表示可执行的技术检查，最后一列供业务验收人在同一候选版本逐条复核。未签验项保持待确认。

## 执行准备

1. 记录提交号、数据库及浏览器版本、时区和环境标识。在独立验收库使用测试账号。除特别说明外，账号启用、负责人和代理为不同人员、六类申请按默认模板流转。每个用例使用独立数据。
2. 在独立构建目录按[扩展回归](DEVELOPMENT.md#扩展回归)准备依赖并运行完整测试。临时安装 Playwright 时在同一终端保留 `deps`，命令为 `NODE_PATH="$deps/node_modules" sh ./mvnw -Doa.browser.test=true -Doa.redis.test=true test`。逐项检查 `target/surefire-reports/`、`target/browser-*.log` 和 `target/role-routes.tsv`。筛选或跳过的测试应标为未执行。
3. 分开登录申请人、审批人和管理人员的浏览器会话，交叉核对列表、详情、通知和审计记录。记录业务单号时用同一脱敏代号关联各视角。截图不得含密码、令牌、真实联系方式或未脱敏附件。

## 01　申请受理与基础流转

| 编号与需求 | 覆盖 | 自动化依据 | 现场复核与补验 |
| --- | --- | --- | --- |
| TC01 · F01.2 | 自动 | [会话] `resetExpiresAllSessionsAndRequiresChange`、[集成] `adminAccountCannotBeManagedByHr`、[人员操作] | 管理员重置后，两个旧会话失效。临时口令刷新后消失，首次登录必须改密。HR 无权重置管理员密码。 |
| TC02 · F06.2 | 自动 | [边界] `tc02ManagerTripUsesOnlyTheDesignatedDelegate` | 经理本人出差仅派给指定代理。移除代理后明确提示缺少独立审批人，不增加申请和待办。 |
| TC03 · F02.2 | 自动 | [交接] `tc03OriginalDepartmentHandsOffAfterApplicantTransfer`、`tc03PausedManagerStepNotifiesTheNewLeadOnlyAfterTheExtraVote`、`tc03ManagerSwapKeepsNamedSignersAndJointVotes` | 调岗后更换原部门负责人，分别验证原经理离任和改任代理。核对旧提醒关闭、新提醒唯一，以及前加签恢复、具名加签与已激活会签的指派。 |
| TC04 · F03.4、F03.5 | 自动 | [边界] `tc04SubmittedPeriodsCountBothEndsAndInvalidDatesCreateNothing`、[集成] `inclusiveDayLimitsAcrossMonthsYearsAndLeapDay`、[申请页面] `invalidDateRangeKeepsTripPage` 与 `invalidFieldsUseChineseFeedbackAndOnlyNewUploadsNeedReselection` | 同日计 1 天，跨闰日按自然日累计。请假 365 天、出差 180 天允许，多一天拒绝。倒置日期或不存在的日期不建单。 |
| TC05 · F03.6 | 自动 | [边界] `tc05And06OnlyExactAmountsAndIdenticalRetriesAreAccepted`、[金额] `invalidAmountIsNotSilentlyConverted` | 本组边界样本中，0.01 和 9,999,999,999.99 元可提交。0、负数、0.001 和 10,000,000,000 元均拒绝，输入值不被改写。 |
| TC06 · F03.2、F03.3 | 自动 | [集成] `concurrentRetriesCreateOneWorkflowButFreshFormCanRepeatAmount`、[边界] `tc05And06OnlyExactAmountsAndIdenticalRetriesAreAccepted` | 同一请求并发重试返回同一单号，任务与通知不重复。原标识改金额被拒，新表单可提交相同金额。 |
| TC07 · F03.1 | 自动 | [边界] `tc07And16PublicationCannotChangeInFlightProcurement`、[申请页面] `mismatchedTypeCannotSubmitThroughAnotherForm` | 从请假入口提交采购类型，以及采购表单打开后流程被停用，均不得生成申请或任务。 |
| TC08 · F04.1 | 自动 | [交接] `tc08LeaveWithdrawalPreservesManagerOpinionAndAllowsASeparateRequest` | 另用请假单，在经理通过、人事复核前撤回。保留经理意见，取消人事任务，旧页不能办理，重新申请生成新编号。 |
| TC09 · F04.1 | 自动 | [集成] `leaveApplicationFlowsThroughManagerAndHrWithNotifications` | 3 天请假由经理、HR 依次处理。首级后仍在审批，末级后已通过，时间线按顺序显示两人。 |
| TC10 · F04.2 | 自动 | [边界] `tc10And37RejectionRequiresOneToFiveHundredCharactersAndApprovalAllowsNone` | 采购驳回不能只填空格。有效理由可在申请人详情中查看，后两级均取消。 |

## 02　权限、消息与一致性

| 编号与需求 | 覆盖 | 自动化依据 | 现场复核与补验 |
| --- | --- | --- | --- |
| TC11 · F06.2 | 自动 | [交接] `tc11HrApplicantNeedsTwoOtherReviewersForConsecutiveHrSteps` | HR 本人不能自批。连续两级人事节点分别保留一名和两名独立候选人，前者不得建单，后者前级经办人不得再批。 |
| TC12 · F04.2 | 自动 | [并发决定] `opposingFinanceDecisionsProduceOneResult` 与 `finalApprovalAndWithdrawalProduceOneResult` | 两位财务一人通过、一人驳回。另用一单同时终审与撤回。每单仅一个终态，意见、通知、成功日志一致。 |
| TC13 · F04.1 | 自动 | [交接] `tc13MissingFinanceRollsBackTheManagerDecisionUntilRetry` | 以财务节点重做。候选人不足时，经理原待办保留，无下级通知或成功日志。补足候选人后才能推进。 |
| TC14 · F05.1 | 自动 | [边界] `tc14And22OnlyTheCurrentAssigneeOrActivePoolCanAct` | 财务甲终审后，乙打开旧提醒回到通知列表。无其他授权的乙不能再读原单或提交意见。 |
| TC15 · F05.2 | 自动 | [账号与权限] `clearReadPreservesOtherRecipientsAndPendingTasks` | 甲阅读审批卡片后清理已读，仍可从会话办理该审批。办理结束后可以清理历史记录。乙的消息列表和计数保持不变。 |
| TC16 · F06.1 | 自动 | [边界] `tc07And16PublicationCannotChangeInFlightProcurement` | 采购进入财务节点后更改顺序并停用模板。旧单按原顺序办结，停用期间不得新建，重新启用后新单按新顺序办理。 |
| TC17 · F07.1 | 自动 | [账号与权限] `fiveRolesSeeScopedTotalsAndPersonalQueues`、[审批浏览器]、[申请页面] `financeGetsCompanyTotalsWithoutEmployeeOrCompanyListAccess`、[集成] `leaveApplicationFlowsThroughManagerAndHrWithNotifications` | 员工、经理仅看本人，HR、财务、管理员看公司汇总。逐一核对个人待办。财务切换公司列表仍只看本人的申请，不能查看无关详情。 |
| TC18 · F07.2 | 自动 | [边界] `tc18FourRecordsAreCountedByCreationAndCompletionMonth`、[Redis 恢复] `monthlyStatsExpireAtCalendarBoundary` | 800 元报销 3 月末提交、4 月初通过。4 月新增 2,000 元采购及请假各一笔并通过，500 元报销驳回。3 月新增 1 单，4 月新增 3 单、通过 3 单、通过金额 2,800 元。 |
| TC19 · F08.2 | 自动 | [Redis 恢复] `tc19FinalApprovalSurvivesRedisRestartWithOldCounts` | 在隔离环境预热待办、未读和汇总。中断 Redis 后办理审批并更新消息，恢复带旧值的实例。与数据库逐项核对，已办任务不得重新出现。 |
| TC20 · F08.1 | 自动 | [角色路由] `runEveryMappingForEachRoleAndCheckGuestAndCsrfBoundaries`、[Redis 恢复] `tc36CacheClearHasAnAuditedScopeAndOfflineAttemptsFail` | 管理员按经办人和动作查询，核对目标、时间及摘要。员工不能访问日志或缓存，不能执行清理。 |

## 03　角色授权与业务边界

| 编号与需求 | 覆盖 | 自动化依据 | 现场复核与补验 |
| --- | --- | --- | --- |
| TC21 · F01.2 | 自动 | [账号与权限] `invalidChangesKeepOriginalPasswordUntilSuccessfulReplacement` | 逐次验证错误原密码、新旧相同和两次新密码不一致均不改变原密码。成功后旧密码失效，需以新密码重新登录。 |
| TC22 · F04.3 | 自动 | [边界] `tc14And22OnlyTheCurrentAssigneeOrActivePoolCanAct`、[审批导航] `unrelatedActorsCannotPreviewOrDecideEvenWithApplicationReadAccess` | 负责人有效且无生效中的限时代理时，由负责人办理。未获单据授权的候补经理及其他经理不能预览、查看或审批。 |
| TC23 · F02.1 | 自动 | [账号与权限] `hrCannotManageAdministratorsAndAdminCannotDemoteSelf` | HR 不能新增管理员、将员工提升为管理员或停用管理员。另核对管理员不能停用本人、改变本人角色，至少一名管理员保持启用。 |
| TC24 · F02.1 | 自动 | [边界] `tc24And33SameNamesRemainIsolatedAcrossPagesDetailsAndMessages` | 同名人员使用重复账号、仅大小写不同的邮箱均被拒。使用新账号和新邮箱后工号独立，单据、记录、消息互不可见。 |
| TC25 · F02.1 | 自动 | [账号与权限] `departmentDeletionWaitsForEmployeeAndPendingManagerNode` | 同一人任负责人和代理时拒绝保存。分别保留员工和待处理经理节点，两次删除都应失败。清除全部关联后可删除。 |
| TC26 · F02.2 | 自动 | [交接] `tc26FinanceHandoverPreservesCoverageAndExpiresTheOldSession` | 在途财务任务仅剩一位办理人时停用应回滚。补充一名后再停用，确认其接到有效待办，原账号旧会话失效。 |
| TC27 · F03.1 | 自动 | [边界] `tc27FieldErrorsKeepOtherFieldsAndAcceptBothLimits` | 标题测试 1、2、120、121 字，事由测试 4、5、2,000、2,001 字。上下限均可提交，越界或全空格拒绝，错误定位且保留其他字段。 |
| TC28 · F03.7 | 自动 | [边界] `tc28And29OnlyTerminalApprovalContributesToStatistics` 的 `SEAL` 参数 | 合同用印不保存额外提交的金额和日期。经理、管理员依次通过，最终只增加通过单数。 |
| TC29 · F03.6 | 自动 | [边界] `tc28And29OnlyTerminalApprovalContributesToStatistics` 的 `PROCUREMENT` 参数 | 3,480 元采购经经理、财务审核后仍待终审。独立管理员终审后通过数增加 1，金额增加 3,480 元。 |
| TC30 · F06.1 | 自动 | [边界] `tc30InvalidEditsPreserveTheLastPublishedRoute` | 独立候选人充足时允许 1 或 6 个节点。0、7 个节点及普通员工审批角色均被拒，前一有效版本仍可提交。 |

## 04　交互、运行与恢复

| 编号与需求 | 覆盖 | 自动化依据 | 现场复核与补验 |
| --- | --- | --- | --- |
| TC31 · F04.3 | 自动 | [队列顺序] `tc31UrgentFirstThenOldestAndOnlyTheHandlerGetsHistory`、[审批导航] `queueReturnsOnlyThisTasksPreviewAndAStableDecisionResult` | 先后提交两张普通单和一张加急单。核对经理审批队列中加急优先、同级先到先办。办一项后仅本人经办新增，待办减少。 |
| TC32 · F06.2 | 自动 | [边界] `tc32AdminRequesterRequiresAnIndependentFinalApprover` | 唯一管理员提交采购因无独立终审人被拒。启用第二名管理员后可提交，申请人本人仍不能终审。 |
| TC33 · F03.8 | 自动 | [边界] `tc24And33SameNamesRemainIsolatedAcrossPagesDetailsAndMessages`、[申请列表] `dateRangeUsesSubmissionTimeAndDoesNotExpandScope` | 同名员工各自提交。按类型、状态、关键词组合并翻页，员工仅见本人，HR 可按工号区分两人。按单号检索不扩大权限。 |
| TC34 · F05.3 | 自动 | [双端验收] `counts` 模拟一次 503 和两个刷新周期、[审批浏览器] 检查等量替换，[连续审批] 检查意见隔离，[工作台] `dashboardPollReturnsOnlyCountersUntilTheQueueChanges` | 甲编辑意见时乙办结其他任务，切回甲的页面。观察两个 30 秒周期，模拟一次查询失败。失败不清零，下一次成功时计数与列表一致，意见保留。 |
| TC35 · Q4 | 自动 | [双端验收] `leave` 与双人事终审、申请人回查 | 分别在 390 与 1,280 像素宽视口中完成键入、选日、非法日期纠错、提交到审批。核对相同日期跨度，提交和审批按钮无遮挡。 |
| TC36 · F08.2 | 自动 | [Redis 恢复] `tc36CacheClearHasAnAuditedScopeAndOfflineAttemptsFail` | 在隔离 Redis 上先清待办再清全部，核对审计范围和业务记录。断线重试须明确显示不可用，不能误报成功。 |
| TC37 · F04.2 | 自动 | [边界] `tc10And37RejectionRequiresOneToFiveHundredCharactersAndApprovalAllowsNone` | 501 字驳回意见不改变待办，500 字可提交且从数据库回读完整。另单允许不填意见直接通过。 |
| TC38 · F04.2 | 自动 | [并发决定] `managerAndWithdrawalRespectTheCommitOrder` 的两种顺序 | 撤回先提交时经理不得通过。经理先通过时仍可撤回，原审批意见保留。 |
| TC39 · F01.1 | 自动 | [账号与权限] `changedAccountInvalidatesEveryPendingRequest`、`endedBrowserSessionCannotViewQueueOrDecide` | 分别执行退出、会话超时、停用和角色变更，以旧会话查待办和提交审批。均应重新认证，不能返回其他人的计数或写入决定。 |
| TC40 · Q6 | 自动 | [交接] `tc40HistoryKeepsSubmissionIdentityAndRouteButShowsLivePhone` | 同一员工变更姓名、部门、电话并修改模板。旧单仍显示原姓名、部门和步骤，联系方式使用现值。新单采用新档案和新步骤。 |

## 增量业务验收

| 场景 | 操作与判据 | 执行依据 |
| --- | --- | --- |
| 条件审批与签署 | 试算阈值两侧及等值路径。会签少一票不流转，前后加签按次序生效，抄送人只能查看授权摘要。 | [流程]、[审批浏览器] |
| 审批后办理 | 出差关联报销、补正重提、登记付款、分批到货和用印。分别核对原单、办理人、剩余量与重复提交。 | [办理验收](ACCEPTANCE.md)、[业务办理] |
| 会议室预约 | 从日历选房、提交并查看申请。人事退回后检查时段释放，员工从原申请补正，终审通过后查看会议和邀请。再从申请中心预约冲突时段并确认无法重复占用。 | [审批浏览器]、[工作空间] |
| 日历与任务 | 从日历选人预订会议，核对冲突与改期通知。将纪要行动项转为任务，确认流转图与实际日志一致。 | [审批浏览器]、[工作空间]、[任务图] |
| 任务协作与验收 | 三个账号分别创建、负责和协作。验证编辑窗口开关不移动正文，分派及改派子任务后待办随之转移。未完成时阻止送审。协作人完成后，负责人提交，创建人退回，复提并验收通过。核对看板列、时间线和待办同步更新。 | [任务图]、[协作测试] |
| 采购与用印交接 | 分批收货后停用申请人，接手人只登记余量。原保管人停用时按名单转交用印，缺少替补则拦截。 | [交接回归](../src/test/java/com/example/flowoa/ExecutionHandoverTests.java) |
| 任务与会议交接 | 预览验收职责并指定新验收人，原验收要求仍生效。参会人停用后在审预约退回，原有会议不随改签失效而消失。 | [协作测试]、[日程交接](../src/test/java/com/example/flowoa/CalendarHandoverTests.java) |
| 审批卡片 | 催办后只有一张有效卡片，关键词能命中可见事由。分别在两个标签页清理和接收消息，核对后台恢复后的结果。会议过期后不得继续快捷同意。 | [卡片回归](../src/test/java/com/example/flowoa/ApprovalResultChatTests.java)、[消息] |
| 通讯录与消息 | 按部门查看组织图，核对上下游联系人范围。跨账号测试单聊、全员群、可见回执、水印与草稿隔离。 | [组织图]、[消息]、[会话切换] |
| 公告与无刷新导航 | 按发布范围签收、撤回，核对阅读和签收分别记录。切换页面再后退，筛选、焦点和未提交输入应保留。 | [工作空间]、[导航] |
| 统一认证 | 在隔离环境验证本地登录、跨应用免登、双向退出、未绑定和停用账号。 | [SSO 验证](SSO.md#自动化验证)、[统一认证脚本] |
| 邮箱 | 在隔离邮件域验证选人、草稿、跨账号投递、回复、附件内容与已读状态。写信最小化、翻页或阅读时收到新邮件，核对未读数、草稿、选中邮件和滚动位置。模拟接口只能验证页面交互。 | [邮件验收](MAIL.md)、[邮件浏览器]、[五角色收发] |

最后两项需要独立的身份服务和邮件服务，须分别附上实际运行结果。

## 签验记录

按版本建立记录，建议每个场景保留一行，复验追加新行。证据使用受控位置的脱敏链接。失败时记录预期与实际的差异、问题编号和复验版本。

| 用例 | 版本与提交号 | 环境、设备及视口 | 执行时间与时区 | 角色及脱敏单号 | 实际结果与证据 | 问题及复验 | 业务确认 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 待填写 | 待填写 | 待填写 | 待填写 | 待填写 | 待执行 | — | 待确认 |

出现越权审批、重复决定、历史记录被覆盖或跨用户数据混用，应判定验收不通过。所有适用用例达到预期、失败项完成复验且业务用户确认后，再形成验收结论。

[会话]: ../src/test/java/com/example/flowoa/SessionTests.java
[集成]: ../src/test/java/com/example/flowoa/FlowOaIntegrationTests.java
[人员操作]: ../src/test/browser/personnel.cjs
[边界]: ../src/test/java/com/example/flowoa/UatBoundaryTests.java
[申请页面]: ../src/test/java/com/example/flowoa/ApplicationPageTests.java
[金额]: ../src/test/java/com/example/flowoa/ApplicationAmountTests.java
[并发决定]: ../src/test/java/com/example/flowoa/ConcurrentDecisionTests.java
[通知]: ../src/test/java/com/example/flowoa/NotificationCenterTests.java
[待办]: ../src/test/java/com/example/flowoa/TodoTests.java
[审批浏览器]: ../src/test/browser/approval.cjs
[Redis 恢复]: ../src/test/java/com/example/flowoa/RedisRecoveryTests.java
[角色路由]: ../src/test/java/com/example/flowoa/RoleRouteTests.java
[队列顺序]: ../src/test/java/com/example/flowoa/UatOperationsTests.java
[审批导航]: ../src/test/java/com/example/flowoa/ApprovalNavigationTests.java
[员工控制]: ../src/test/java/com/example/flowoa/EmployeeControlTests.java
[组织]: ../src/test/java/com/example/flowoa/OrganizationTests.java
[申请列表]: ../src/test/java/com/example/flowoa/ApplicationListTests.java
[连续审批]: ../src/test/browser/approval-navigation.cjs
[表单校验]: ../src/test/browser/application-validation.cjs
[工作台]: ../src/test/java/com/example/flowoa/WorkspaceHomeTests.java
[流程]: ../src/test/java/com/example/flowoa/WorkflowFeatureTests.java
[业务办理]: ../src/test/java/com/example/flowoa/WorkspaceTests.java
[工作空间]: ../src/test/browser/workspace-regression.cjs
[任务图]: ../src/test/browser/task-flow.cjs
[协作测试]: ../src/test/java/com/example/flowoa/WorkTaskCollaborationTests.java
[组织图]: ../src/test/browser/organization-chart.cjs
[消息]: ../src/test/browser/communications.cjs
[会话切换]: ../src/test/browser/chat-navigation.cjs
[导航]: ../src/test/browser/navigation.cjs
[统一认证脚本]: ../src/test/browser/sso.cjs
[邮件浏览器]: ../src/test/browser/mail.cjs
[五角色收发]: ../src/test/browser/mail-roles.cjs
[交接]: ../src/test/java/com/example/flowoa/UatLifecycleTests.java
[账号与权限]: ../src/test/java/com/example/flowoa/UatAccessTests.java
[双端验收]: ../src/test/browser/acceptance.cjs
