package com.example.flowoa.service;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.example.flowoa.domain.AuditLog;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.repository.AuditLogRepository;
import com.example.flowoa.repository.EmployeeRepository;

import jakarta.servlet.http.HttpServletRequest;

@Service
public class AuditService {

    public static final List<String> ACTIONS = List.of(
            "登录", "提交申请", "审批通过", "审批驳回", "撤回申请", "退回补正", "催办", "下载附件", "登记付款", "采购收货", "用印登记", "转交收货", "转交用印",
            "新建员工", "编辑员工", "启用账号", "停用账号", "重置密码", "修改密码",
            "设置审批代理", "撤销审批代理", "转交会议", "转交日程", "取消日程", "撤回日程邀请",
            "预订会议", "修改会议", "取消会议", "回复会议", "维护会议室", "新建联系人", "编辑联系人", "归档联系人", "恢复联系人",
            "发布公告", "发布制度", "签收公告", "签收制度", "撤回公告", "撤回制度",
            "保存纪要草稿", "发布会议纪要", "修订会议纪要",
            "新建任务", "修改任务", "开始任务", "完成任务", "重开任务", "取消任务", "更新进展", "调整期限", "转交任务", "转交验收", "收回任务",
            "新建部门", "编辑部门", "删除部门", "更新审批流程", "前加签", "后加签", "会签通过", "抄送申请", "已阅抄送", "清空缓存",
            "聊天水印设置");

    private final AuditLogRepository auditLogRepository;
    private final EmployeeRepository employeeRepository;

    public AuditService(AuditLogRepository auditLogRepository, EmployeeRepository employeeRepository) {
        this.auditLogRepository = auditLogRepository;
        this.employeeRepository = employeeRepository;
    }

    @Transactional
    public void record(Employee actor, String action, String targetType, Long targetId, String detail) {
        AuditLog log = new AuditLog();
        if (actor != null) {
            log.setActor(employeeRepository.getReferenceById(actor.getId()));
        }
        log.setAction(truncate(action, 40));
        log.setTargetType(truncate(targetType, 40));
        log.setTargetId(targetId);
        log.setDetail(truncate(detail, 1000));
        log.setIpAddress(truncate(resolveClientIp(), 64));
        auditLogRepository.save(log);
    }

    @Transactional(readOnly = true)
    public Page<AuditLog> search(String keyword, String action, int page) {
        String normalizedKeyword = keyword == null ? null : keyword.trim();
        String normalizedAction = action == null ? null : action.trim();
        return auditLogRepository.search(normalizedKeyword, normalizedAction,
                PageRequest.of(Math.max(page, 0), 15));
    }

    private String resolveClientIp() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            return "system";
        }
        HttpServletRequest request = attributes.getRequest();
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }

    private String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        if (value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }
}
