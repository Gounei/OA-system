package com.example.flowoa.service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalFlow;
import com.example.flowoa.domain.Role;
import com.example.flowoa.security.OaUserDetails;

/** 工作台、应用中心和搜索使用同一份入口清单。各业务接口仍独立鉴权。 */
@Service
public class WorkspaceCatalog {
    public record Entry(String title, String subtitle, String url, String icon, String group) {}
    private final WorkflowService workflows;

    public WorkspaceCatalog(WorkflowService workflows) {
        this.workflows = workflows;
    }

    public List<ApplicationType> enabledTypes() {
        var enabled = workflows.findAll().stream().filter(ApprovalFlow::isEnabled)
                .map(ApprovalFlow::getType).collect(Collectors.toSet());
        return Arrays.stream(ApplicationType.values()).filter(enabled::contains).toList();
    }

    public List<Entry> available(OaUserDetails user) {
        List<Entry> apps = new ArrayList<>();
        for (var type : enabledTypes()) {
            apps.add(new Entry(type.getLabel(), type.getDescription(), "/applications/new/" + type.getSlug(),
                    "quick-" + type.getIcon(), "发起申请"));
        }
        apps.add(new Entry("待办中心", "集中处理审批、补正与日程邀请", "/todos", "inbox", "审批与办理"));
        apps.add(new Entry("我的申请", "跟进审批进度和办理结果", "/applications", "files", "审批与办理"));
        apps.add(new Entry("待办审批", "逐项审阅，处理审批意见", "/approvals", "check-square", "审批与办理"));
        apps.add(new Entry("审批记录", "查询我已处理的审批", "/approvals/history", "clock", "审批与办理"));
        apps.add(new Entry("抄送给我", "查看与我相关的申请", "/copies", "mail", "审批与办理"));
        apps.add(new Entry("草稿箱", "继续填写未提交的申请", "/applications/drafts", "edit", "审批与办理"));
        apps.add(new Entry("办理台账", "查看采购收货和用印记录", "/applications/ledger", "stamp", "审批与办理"));
        if (user.getRole().isPaymentOperator()) {
            apps.add(new Entry("付款台账", "核对已通过的报销，登记付款回执", "/payments", "wallet", "审批与办理"));
        }
        if (user.getRole().isCompanyApplications()) {
            apps.add(new Entry("全部申请", "按类型和状态查询公司申请", "/applications?scope=all", "filter", "审批与办理"));
        }
        apps.add(new Entry("任务中心", "创建、分派和跟进任务", "/tasks", "tasks", "日程与沟通"));
        apps.add(new Entry("我的日历", "查看日程、会议和休假安排", "/calendar", "calendar", "日程与沟通"));
        apps.add(new Entry("新建日程", "安排个人事项或邀请同事", "/calendar/new", "plus", "日程与沟通"));
        apps.add(new Entry("预订会议", "安排会议时间、地点和参会人", "/calendar/new?meeting=true", "users", "日程与沟通"));
        apps.add(new Entry("日程邀请", "查看和回复收到的邀请", "/calendar/invitations", "clock", "日程与沟通"));
        apps.add(new Entry("通讯录", "查找同事和上下游企业", "/contacts", "contacts", "日程与沟通"));
        apps.add(new Entry("消息", "查看全员群动态，与同事一对一沟通", "/chat", "message-circle", "日程与沟通"));
        apps.add(new Entry("邮箱", "收发内部邮件、管理草稿和附件", "/mail", "mail", "日程与沟通"));
        apps.add(new Entry("通知中心", "查看业务通知，阅读和签收公告与制度", "/notifications", "bell", "日程与沟通"));
        apps.add(new Entry("个人中心", "个人资料与密码设置", "/profile", "user", "个人设置"));
        apps.addAll(management(user));
        return List.copyOf(apps);
    }

    public List<Entry> management(OaUserDetails user) {
        if (!user.getRole().isOrganizationManager()) return List.of();
        List<Entry> entries = new ArrayList<>();
        entries.add(new Entry("员工管理", "维护员工档案、所属部门与账号状态", "/employees", "users", "组织管理"));
        entries.add(new Entry("部门管理", "配置部门、负责人和代理人", "/departments", "building", "组织管理"));
        entries.add(new Entry("角色权限", "核对各角色可见数据和在职成员", "/roles", "badge", "组织管理"));
        entries.add(new Entry("审批代理", "安排负责人临时代理和撤销授权", "/delegations", "clock", "组织管理"));
        if (user.getRole() == Role.ADMIN) {
            entries.add(new Entry("审批流程", "设置审批条件、节点和发布版本", "/workflow", "workflow", "业务配置"));
            entries.add(new Entry("会议室管理", "维护会议室容量和预订状态", "/calendar/rooms", "map-pin", "业务配置"));
            entries.add(new Entry("安全设置", "管理全员聊天水印", "/admin/security", "lock", "系统管理"));
            entries.add(new Entry("审计日志", "按操作人和业务记录追溯变更", "/audit", "shield", "系统管理"));
            entries.add(new Entry("缓存管理", "查看缓存状态，按需清理缓存", "/admin/cache", "database", "系统管理"));
        }
        return List.copyOf(entries);
    }
}
