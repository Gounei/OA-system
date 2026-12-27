package com.example.flowoa.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.TaskStatus;

import jakarta.persistence.LockModeType;

public interface ApprovalTaskRepository extends JpaRepository<ApprovalTask, Long> {

    boolean existsByApplicationApplicantDepartmentIdAndApproverRoleAndStatusIn(
            Long departmentId, Role role, Collection<TaskStatus> statuses);

    // 只读不可变的人员快照，避免在加锁前将申请或日程实体载入持久化上下文。
    interface RequestRef {
        Long getApplicationId();
        Long getApplicantId();
        String getBookingGuests();
        ApplicationType getCategory();
    }

    @Query("""
            select t.application.id as applicationId, t.application.applicant.id as applicantId,
                   b.guestIds as bookingGuests, t.application.type as category
            from ApprovalTask t left join RoomBooking b on b.applicationId = t.application.id
            where t.id = :taskId
            """)
    Optional<RequestRef> requestForTask(Long taskId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from ApprovalTask t where t.id = :id")
    Optional<ApprovalTask> findByIdForUpdate(@Param("id") Long id);

    @EntityGraph(attributePaths = { "approver" })
    List<ApprovalTask> findByApplicationIdOrderByStepOrderAsc(Long applicationId);

    List<ApprovalTask> findByApplicationIdAndStepOrderOrderById(Long applicationId, int stepOrder);

    boolean existsByApproverIdAndStatusInAndAddPositionIsNotNull(Long id, Collection<TaskStatus> statuses);
    boolean existsByApproverIdAndStatusInAndJointReviewTrue(Long id, Collection<TaskStatus> statuses);

    // 待办队列与消息卡片共用指派、回避和角色池规则，执行操作时仍由审批服务加锁复核。
    String ASSIGNMENT = """
              and t.application.applicant.id <> :employeeId
              and (t.approver.id = :employeeId or (t.approver is null
                   and t.approverRole <> com.example.flowoa.domain.Role.MANAGER))
              and not exists (select prev.id from ApprovalTask prev
                  where prev.application = t.application and prev.approver.id = :employeeId
                    and prev.status = com.example.flowoa.domain.TaskStatus.APPROVED)
            """;

    String ELIGIBLE = "from ApprovalTask t where t.status = :status and t.approverRole = :role " + ASSIGNMENT;

    // 未指名的角色池按 ELIGIBLE 的申请人、历史处理人条件排除，只查 ID。
    @Query("""
            select e.id from Employee e where e.enabled = true and e.role = :role and e.id <> :applicantId
              and not exists (select prev.id from ApprovalTask prev where prev.application.id = :applicationId
                  and prev.approver.id = e.id and prev.status = com.example.flowoa.domain.TaskStatus.APPROVED)
            """)
    List<Long> poolMemberIds(Long applicationId, Role role, Long applicantId);

    String QUEUE_ORDER = " order by t.application.priority desc, t.createdAt asc, t.id asc";

    @Query("select t.id " + ELIGIBLE + QUEUE_ORDER)
    List<Long> previewIds(@Param("status") TaskStatus status, @Param("employeeId") Long employeeId,
                          @Param("role") Role role, Pageable pageable);

    @EntityGraph(attributePaths = { "application", "application.applicant",
            "application.applicant.department", "approver" })
    @Query(value = "select t " + ELIGIBLE + QUEUE_ORDER,
            countQuery = "select count(t) " + ELIGIBLE)
    Page<ApprovalTask> findPendingForUser(TaskStatus status, Long employeeId, Role role, Pageable pageable);

    String MATCH = """
             and (lower(t.application.title) like :term or lower(t.application.applicationNo) like :term
                  or lower(t.application.applicantName) like :term or lower(t.stepName) like :term)
            """;

    @Query(value = "select t " + ELIGIBLE + MATCH + QUEUE_ORDER,
            countQuery = "select count(t) " + ELIGIBLE + MATCH)
    Page<ApprovalTask> searchPending(TaskStatus status, Long employeeId, Role role, String term, Pageable pageable);

    @Query("select count(t) " + ELIGIBLE)
    long countPendingForUser(TaskStatus status, Long employeeId, Role role);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t " + ELIGIBLE + """
            and not exists (select n.id from Notification n
                where n.recipient.id = :employeeId and n.type = com.example.flowoa.domain.NotificationType.TODO
                and n.sourceType = 'APPLICATION' and n.sourceId = t.application.id
                and (n.approvalTaskId is null or n.approvalTaskId = t.id))
            order by t.id
            """)
    List<ApprovalTask> pendingWithoutNotice(Long employeeId, Role role, TaskStatus status);

    @Query("select t.approver.id from ApprovalTask t where t.application.id = :applicationId "
            + "and t.status = com.example.flowoa.domain.TaskStatus.APPROVED")
    List<Long> previousApprovers(Long applicationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<ApprovalTask> findByStatusAndApproverRoleOrderById(TaskStatus status, Role role);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select t from ApprovalTask t
            where t.status = com.example.flowoa.domain.TaskStatus.WAITING
              and t.approverRole = :role and t.jointReview = true and t.approver is null
              and t.application.applicant.id <> :employeeId
              and not exists (select p.id from ApprovalTask p where p.application = t.application
                  and p.status = com.example.flowoa.domain.TaskStatus.APPROVED and p.approver.id = :employeeId)
            order by t.id
            """)
    List<ApprovalTask> waitingJointReviews(Role role, Long employeeId);

    @EntityGraph(attributePaths = { "application", "application.applicant",
            "application.applicant.department", "approver" })
    Page<ApprovalTask> findByApproverIdAndStatusIn(Long approverId,
                                                   Collection<TaskStatus> statuses,
                                                   Pageable pageable);
}
