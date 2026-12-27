package com.example.flowoa.config;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.core.env.Environment;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.ApprovalFlow;
import com.example.flowoa.domain.ApprovalFlowStep;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.Department;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Notification;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.domain.Priority;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.ApprovalFlowRepository;
import com.example.flowoa.repository.ApprovalFlowStepRepository;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.DepartmentRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.NotificationRepository;

/**
 * 演示数据仅用于本机 H2 演示或测试库。其他空库通过环境变量创建首个管理员。
 * 仅在员工表为空时执行，重复启动不会覆盖已有数据。
 */
@Component
public class DataInitializer implements CommandLineRunner {

    // 仅绑定仍在使用预置凭据的本机演示账号，避免用公开的认证中心密码进入已改密的文件库账号。
    public static final Map<String, String> DEMO_SSO_PASSWORDS = Map.of(
            "zhangwei", "123456", "admin", "admin123", "manager", "manager123");

    private static final DateTimeFormatter NUMBER_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final DepartmentRepository departmentRepository;
    private final EmployeeRepository employeeRepository;
    private final ApprovalFlowRepository flowRepository;
    private final ApprovalFlowStepRepository stepRepository;
    private final ApprovalApplicationRepository applicationRepository;
    private final ApprovalTaskRepository taskRepository;
    private final NotificationRepository notificationRepository;
    private final Environment environment;
    private final PasswordEncoder passwordEncoder;

    public DataInitializer(DepartmentRepository departmentRepository, EmployeeRepository employeeRepository,
                           ApprovalFlowRepository flowRepository, ApprovalFlowStepRepository stepRepository,
                           ApprovalApplicationRepository applicationRepository,
                           ApprovalTaskRepository taskRepository,
                           NotificationRepository notificationRepository,
                           PasswordEncoder passwordEncoder, Environment environment) {
        this.environment = environment;
        this.departmentRepository = departmentRepository;
        this.employeeRepository = employeeRepository;
        this.flowRepository = flowRepository;
        this.stepRepository = stepRepository;
        this.applicationRepository = applicationRepository;
        this.taskRepository = taskRepository;
        this.notificationRepository = notificationRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional
    public void run(String... args) {
        if (employeeRepository.count() > 0) {
            seedRoomFlowIfMissing();
            return;
        }

        boolean demo = environment.matchesProfiles("(demo | test) & !mysql & !prod")
                && environment.getRequiredProperty("spring.datasource.url").startsWith("jdbc:h2:");
        if (!demo) {
            bootstrap();
            return;
        }

        Map<String, Department> departments = seedDepartments();
        Map<String, Employee> employees = seedEmployees(departments);
        for (Department department : departments.values()) {
            boolean market = "MKT".equals(department.getCode());
            department.setManager(employees.get(market ? "manager2" : "manager"));
            department.setDelegate(employees.get(market ? "manager" : "manager2"));
        }
        departmentRepository.saveAll(departments.values());

        seedFlows();
        seedApplications(employees);
    }

    private void bootstrap() {
        String password = environment.getProperty("OA_BOOTSTRAP_PASSWORD");
        if (password == null || password.isBlank() || password.length() < 12 || password.length() > 64) {
            throw new IllegalStateException("首次启动空库请设置 12 至 64 位的 OA_BOOTSTRAP_PASSWORD");
        }
        Department office = departmentRepository.findByCode("GM")
                .orElseGet(() -> department("GM", "总经办", "组织管理"));
        Employee admin = employee("admin", password, "系统管理员", "admin@flowoa.local", null,
                "系统管理员", Role.ADMIN, office);
        admin.setPasswordChangeRequired(true);
        if (flowRepository.count() == 0) seedFlows();
        else seedRoomFlowIfMissing();
    }

    private Map<String, Department> seedDepartments() {
        Map<String, Department> departments = new HashMap<>();
        departments.put("GM", department("GM", "总经办", "统筹公司战略、经营计划与跨部门协同"));
        departments.put("HR", department("HR", "人力资源部", "负责招聘、员工关系、绩效与组织发展"));
        departments.put("TECH", department("TECH", "技术部", "负责产品研发、系统交付与技术支撑"));
        departments.put("MKT", department("MKT", "市场部", "负责品牌传播、市场活动与渠道拓展"));
        departments.put("FIN", department("FIN", "财务部", "负责预算、核算、报销与资金管理"));
        departments.put("PROD", department("PROD", "产品部", "负责产品规划、需求分析与体验设计"));
        return departments;
    }

    private Department department(String code, String name, String description) {
        Department department = new Department();
        department.setCode(code);
        department.setName(name);
        department.setDescription(description);
        return departmentRepository.save(department);
    }

    private Map<String, Employee> seedEmployees(Map<String, Department> departments) {
        Map<String, Employee> employees = new HashMap<>();
        employees.put("admin", employee("admin", DEMO_SSO_PASSWORDS.get("admin"), "陈明远", "admin@flowoa.local", "13800000001",
                "系统管理员", Role.ADMIN, departments.get("GM")));
        employees.put("admin2", employee("admin2", "admin123", "顾清和", "admin2@flowoa.local", "13800000009",
                "系统管理员", Role.ADMIN, departments.get("GM")));
        employees.put("hr", employee("hr", "hr123", "林晓雯", "hr@flowoa.local", "13800000002",
                "人事专员", Role.HR, departments.get("HR")));
        employees.put("hr2", employee("hr2", "hr123", "苏婉清", "hr2@flowoa.local", "13800000010",
                "人事专员", Role.HR, departments.get("HR")));
        employees.put("manager", employee("manager", DEMO_SSO_PASSWORDS.get("manager"), "周启航", "manager@flowoa.local", "13800000003",
                "技术部经理", Role.MANAGER, departments.get("TECH")));
        employees.put("manager2", employee("manager2", "manager123", "赵文博", "manager2@flowoa.local", "13800000004",
                "市场部经理", Role.MANAGER, departments.get("MKT")));
        employees.put("finance", employee("finance", "finance123", "沈静怡", "finance@flowoa.local", "13800000005",
                "财务专员", Role.FINANCE, departments.get("FIN")));
        employees.put("finance2", employee("finance2", "finance123", "方致远", "finance2@flowoa.local", "13800000011",
                "财务专员", Role.FINANCE, departments.get("FIN")));
        employees.put("zhangwei", employee("zhangwei", DEMO_SSO_PASSWORDS.get("zhangwei"), "张伟", "zhangwei@flowoa.local", "13800000006",
                "Java 开发工程师", Role.EMPLOYEE, departments.get("TECH")));
        employees.put("lina", employee("lina", "123456", "李娜", "lina@flowoa.local", "13800000007",
                "市场策划专员", Role.EMPLOYEE, departments.get("MKT")));
        employees.put("wangfang", employee("wangfang", "123456", "王芳", "wangfang@flowoa.local", "13800000008",
                "产品经理", Role.EMPLOYEE, departments.get("PROD")));
        return employees;
    }

    private Employee employee(String username, String rawPassword, String fullName, String email, String phone,
                              String position, Role role, Department department) {
        Employee employee = new Employee();
        employee.setUsername(username);
        employee.setPasswordHash(passwordEncoder.encode(rawPassword));
        employee.setFullName(fullName);
        employee.setEmail(email);
        employee.setPhone(phone);
        employee.setPosition(position);
        employee.setRole(role);
        employee.setDepartment(department);
        employee.setEnabled(true);
        employeeRepository.saveAndFlush(employee);
        employee.setEmployeeNo(String.format("EMP%04d", employee.getId()));
        employeeRepository.saveAndFlush(employee);
        return employee;
    }

    private void seedFlows() {
        flow(ApplicationType.LEAVE, "请假审批流", "员工请假需经直属经理审批、人事复核后生效。",
                step("直属经理审批", Role.MANAGER),
                step("人事复核", Role.HR));
        flow(ApplicationType.EXPENSE, "费用报销审批流", "费用报销需经部门经理确认业务真实性、财务审核票据与金额。",
                step("部门经理审批", Role.MANAGER),
                step("财务审核", Role.FINANCE));
        flow(ApplicationType.TRIP, "出差审批流", "出差申请需经部门经理审批，并提交人事备案。",
                step("部门经理审批", Role.MANAGER),
                step("人事备案", Role.HR));
        flow(ApplicationType.PROCUREMENT, "采购审批流", "采购申请需经部门经理、财务预算审核与总经理审批。",
                step("部门经理审批", Role.MANAGER),
                step("财务预算审核", Role.FINANCE),
                step("总经理审批", Role.ADMIN));
        flow(ApplicationType.SEAL, "用印审批流", "用印申请需经部门经理确认业务用途，由行政用印审批人复核。",
                step("部门经理审批", Role.MANAGER),
                step("行政用印审批", Role.ADMIN));
        seedRoomFlowIfMissing();
    }

    private void seedRoomFlowIfMissing() {
        if (flowRepository.findByType(ApplicationType.ROOM).isEmpty()) {
            flow(ApplicationType.ROOM, "会议室预约审批流", "人事行政复核会议室、时段与参会人数，审批通过后发送会议邀请。",
                    step("人事行政复核", Role.HR));
        }
    }

    private void flow(ApplicationType type, String name, String description, FlowStep... steps) {
        ApprovalFlow flow = new ApprovalFlow();
        flow.setType(type);
        flow.setName(name);
        flow.setDescription(description);
        flow.setEnabled(true);
        flowRepository.save(flow);
        List<ApprovalFlowStep> entities = new ArrayList<>();
        for (int i = 0; i < steps.length; i++) {
            ApprovalFlowStep entity = new ApprovalFlowStep();
            entity.setFlow(flow);
            entity.setStepOrder(i + 1);
            entity.setStepName(steps[i].name());
            entity.setApproverRole(steps[i].role());
            entities.add(entity);
        }
        stepRepository.saveAll(entities);
    }

    private FlowStep step(String name, Role role) {
        return new FlowStep(name, role);
    }

    private void seedApplications(Map<String, Employee> users) {
        LocalDateTime now = LocalDateTime.now();
        Employee zhangwei = users.get("zhangwei");
        Employee lina = users.get("lina");
        Employee wangfang = users.get("wangfang");
        Employee manager = users.get("manager");
        Employee manager2 = users.get("manager2");
        Employee hr = users.get("hr");
        Employee finance = users.get("finance");
        Employee admin = users.get("admin");

        LocalDate leaveStart = LocalDate.now().plusDays(7);
        LocalDate leaveEnd = leaveStart.plusDays(2);
        Long leaveId = seedApplication(zhangwei, ApplicationType.LEAVE, "年假申请",
                "与家人计划短途旅行，申请休年假三天，手头工作已与同组同事完成交接。",
                null, leaveStart, leaveEnd, Priority.NORMAL, ApplicationStatus.APPROVED, 2,
                now.minusDays(6), now.minusDays(4), List.of(
                        new TaskSeed("直属经理审批", Role.MANAGER, manager, TaskStatus.APPROVED,
                                "同意，注意做好工作交接。", now.minusDays(5)),
                        new TaskSeed("人事复核", Role.HR, hr, TaskStatus.APPROVED,
                                "年假余额核验无误，同意。", now.minusDays(4))));

        Long expenseId = seedApplication(zhangwei, ApplicationType.EXPENSE, "客户现场差旅报销",
                "赴客户现场支持系统上线，报销往返高铁票及两晚住宿费用，票据已整理归档。",
                new BigDecimal("1860.50"), null, null, Priority.NORMAL, ApplicationStatus.PENDING, 2,
                now.minusDays(2), null, List.of(
                        new TaskSeed("部门经理审批", Role.MANAGER, manager, TaskStatus.APPROVED,
                                "费用属实，同意。", now.minusDays(1)),
                        new TaskSeed("财务审核", Role.FINANCE, null, TaskStatus.PENDING, null, null)));

        Long procurementId = seedApplication(lina, ApplicationType.PROCUREMENT, "市场活动物料采购",
                "秋季品牌路演活动需要定制展架、宣传册及客户伴手礼，用于现场展示与客户回访。",
                new BigDecimal("4800.00"), null, null, Priority.URGENT, ApplicationStatus.PENDING, 1,
                now.minusHours(8), null, List.of(
                        new TaskSeed("部门经理审批", Role.MANAGER, manager2, TaskStatus.PENDING, null, null),
                        new TaskSeed("财务预算审核", Role.FINANCE, null, TaskStatus.WAITING, null, null),
                        new TaskSeed("总经理审批", Role.ADMIN, null, TaskStatus.WAITING, null, null)));

        Long sealId = seedApplication(lina, ApplicationType.SEAL, "合同用印申请",
                "与华东渠道商签署年度框架合作协议，需加盖公司合同专用章，文件已完成法务审核。",
                null, null, null, Priority.NORMAL, ApplicationStatus.REJECTED, 2,
                now.minusDays(3), now.minusDays(2), List.of(
                        new TaskSeed("部门经理审批", Role.MANAGER, manager2, TaskStatus.APPROVED,
                                "业务条款无异议，同意提交。", now.minusDays(2).minusHours(8)),
                        new TaskSeed("行政用印审批", Role.ADMIN, admin, TaskStatus.REJECTED,
                                "申请说明中的合同编号与法务登记编号不一致，请核对后重新提交。", now.minusDays(2))));

        LocalDate tripStart = LocalDate.now().plusDays(3);
        Long tripId = seedApplication(wangfang, ApplicationType.TRIP, "上海客户需求调研",
                "前往上海拜访重点客户，收集下一版本产品需求并输出调研记录。",
                null, tripStart, tripStart.plusDays(2), Priority.NORMAL, ApplicationStatus.PENDING, 1,
                now.minusHours(3), null, List.of(
                        new TaskSeed("部门经理审批", Role.MANAGER, manager, TaskStatus.PENDING, null, null),
                        new TaskSeed("人事备案", Role.HR, null, TaskStatus.WAITING, null, null)));

        notification(zhangwei, "申请已通过：年假申请",
                "您提交的「年假申请」已全部审批通过（共 2 级审批）。", NotificationType.APPROVAL,
                leaveId, true, now.minusDays(4));
        notification(zhangwei, "审批进度更新：客户现场差旅报销",
                "您提交的「客户现场差旅报销」已通过「部门经理审批」，正在等待「财务审核」处理。",
                NotificationType.APPROVAL, expenseId, false, now.minusDays(1));

        notification(lina, "审批进度更新：合同用印申请",
                "您提交的「合同用印申请」已通过「部门经理审批」，正在等待「行政用印审批」处理。",
                NotificationType.APPROVAL, sealId, true, now.minusDays(3));
        notification(lina, "申请被驳回：合同用印申请",
                "您提交的「合同用印申请」在「行政用印审批」节点被驳回，审批意见：申请说明中的合同编号与法务登记编号不一致，请核对后重新提交。",
                NotificationType.APPROVAL, sealId, false, now.minusDays(2));

        notification(manager2, "待办审批：李娜的市场活动物料采购",
                "李娜的「市场活动物料采购」已提交，当前节点：「部门经理审批」，请及时处理。",
                NotificationType.TODO, procurementId, false, now.minusHours(8));
        notification(finance, "待办审批：张伟的费用报销",
                "张伟的「客户现场差旅报销」已通过「部门经理审批」，当前节点：「财务审核」，请及时处理。",
                NotificationType.TODO, expenseId, false, now.minusDays(1));
        notification(manager, "待办审批：王芳的出差申请",
                "王芳的「上海客户需求调研」已提交，当前节点：「部门经理审批」，请及时处理。",
                NotificationType.TODO, tripId, false, now.minusHours(3));
    }

    private Long seedApplication(Employee applicant, ApplicationType type, String title, String reason,
                                 BigDecimal amount, LocalDate startDate, LocalDate endDate, Priority priority,
                                 ApplicationStatus status, int currentStep, LocalDateTime createdAt,
                                 LocalDateTime completedAt, List<TaskSeed> taskSeeds) {
        ApprovalApplication application = new ApprovalApplication();
        application.setType(type);
        application.setTitle(title);
        application.setReason(reason);
        application.setAmount(amount);
        application.setStartDate(startDate);
        application.setEndDate(endDate);
        application.setPriority(priority);
        application.setStatus(status);
        application.setCurrentStep(currentStep);
        application.setTotalSteps(taskSeeds.size());
        application.setApplicant(applicant);
        application.setCreatedAt(createdAt);
        application.setSubmittedAt(createdAt);
        application.setCompletedAt(completedAt);
        applicationRepository.saveAndFlush(application);
        application.setApplicationNo("OA" + NUMBER_DATE.format(createdAt)
                + String.format("%05d", application.getId()));
        applicationRepository.save(application);

        List<ApprovalTask> tasks = new ArrayList<>();
        for (int i = 0; i < taskSeeds.size(); i++) {
            TaskSeed seed = taskSeeds.get(i);
            ApprovalTask task = new ApprovalTask();
            task.setApplication(application);
            task.setStepOrder(i + 1);
            task.setStepName(seed.stepName());
            task.setApproverRole(seed.role());
            task.setApprover(seed.approver());
            task.setStatus(seed.status());
            task.setComment(seed.comment());
            task.setCreatedAt(createdAt);
            task.setHandledAt(seed.handledAt());
            tasks.add(task);
        }
        taskRepository.saveAll(tasks);
        return application.getId();
    }

    private void notification(Employee recipient, String title, String content, NotificationType type,
                              Long applicationId, boolean read, LocalDateTime createdAt) {
        Notification notification = new Notification();
        notification.setRecipient(recipient);
        notification.setTitle(title);
        notification.setContent(content);
        notification.setType(type);
        Long taskId = type == NotificationType.TODO
                ? taskRepository.findByApplicationIdOrderByStepOrderAsc(applicationId).stream()
                    .filter(t -> t.getStatus() == TaskStatus.PENDING).map(ApprovalTask::getId).findFirst().orElseThrow()
                : null;
        notification.source("APPLICATION", applicationId, taskId);
        notification.setLink("/applications/" + applicationId);
        notification.setRead(read);
        notification.setCreatedAt(createdAt);
        notificationRepository.save(notification);
    }

    private record FlowStep(String name, Role role) {
    }

    private record TaskSeed(String stepName, Role role, Employee approver, TaskStatus status,
                            String comment, LocalDateTime handledAt) {
    }
}
