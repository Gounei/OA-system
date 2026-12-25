package com.example.flowoa.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.TaskStatus;

import jakarta.persistence.LockModeType;

public interface ApprovalTaskRepository extends JpaRepository<ApprovalTask, Long> {

    @Query("select t.application.id from ApprovalTask t where t.id = :taskId")
    Optional<Long> findApplicationIdByTaskId(@Param("taskId") Long taskId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from ApprovalTask t where t.id = :id")
    Optional<ApprovalTask> findByIdForUpdate(@Param("id") Long id);

    @EntityGraph(attributePaths = { "approver" })
    List<ApprovalTask> findByApplicationIdOrderByStepOrderAsc(Long applicationId);

    Optional<ApprovalTask> findByApplicationIdAndStepOrder(Long applicationId, int stepOrder);

    @EntityGraph(attributePaths = { "application", "application.applicant",
            "application.applicant.department", "approver" })
    @Query(value = """
            select t from ApprovalTask t
            where t.status = :status
              and (
                    t.approver.id = :employeeId
                    or (t.approver is null and t.approverRole = :role
                        and t.application.applicant.id <> :employeeId)
              )
            order by t.application.priority desc, t.createdAt asc
            """,
            countQuery = """
            select count(t) from ApprovalTask t
            where t.status = :status
              and (
                    t.approver.id = :employeeId
                    or (t.approver is null and t.approverRole = :role
                        and t.application.applicant.id <> :employeeId)
              )
            """)
    Page<ApprovalTask> findPendingForUser(@Param("status") TaskStatus status,
                                          @Param("employeeId") Long employeeId,
                                          @Param("role") Role role,
                                          Pageable pageable);

    @Query("""
            select count(t) from ApprovalTask t
            where t.status = :status
              and (
                    t.approver.id = :employeeId
                    or (t.approver is null and t.approverRole = :role
                        and t.application.applicant.id <> :employeeId)
              )
            """)
    long countPendingForUser(@Param("status") TaskStatus status,
                             @Param("employeeId") Long employeeId,
                             @Param("role") Role role);

    @EntityGraph(attributePaths = { "application", "application.applicant",
            "application.applicant.department", "approver" })
    Page<ApprovalTask> findByApproverIdAndStatusIn(Long approverId,
                                                   Collection<TaskStatus> statuses,
                                                   Pageable pageable);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update ApprovalTask t
               set t.approver = null
             where t.approver.id = :employeeId
               and t.status = :status
            """)
    int releasePendingTasks(@Param("employeeId") Long employeeId, @Param("status") TaskStatus status);
}
