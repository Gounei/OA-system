package com.example.flowoa.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;

import jakarta.persistence.LockModeType;

public interface ApprovalApplicationRepository
        extends JpaRepository<ApprovalApplication, Long>, JpaSpecificationExecutor<ApprovalApplication> {

    @Override
    @EntityGraph(attributePaths = { "applicant", "applicant.department" })
    Page<ApprovalApplication> findAll(Specification<ApprovalApplication> spec, Pageable page);

    @EntityGraph(attributePaths = { "applicant", "applicant.department" })
    @Query("select a from ApprovalApplication a where a.id = :id")
    Optional<ApprovalApplication> findDetailedById(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from ApprovalApplication a where a.id = :id")
    Optional<ApprovalApplication> findByIdForUpdate(@Param("id") Long id);

    @EntityGraph(attributePaths = { "applicant", "applicant.department" })
    List<ApprovalApplication> findTop5ByOrderByCreatedAtDesc();

    @EntityGraph(attributePaths = { "applicant", "applicant.department" })
    List<ApprovalApplication> findTop5ByApplicantIdOrderByCreatedAtDesc(Long applicantId);

    Optional<ApprovalApplication> findByApplicantIdAndSubmissionId(Long applicantId, String submissionId);

    List<ApprovalApplication> findByApplicantIdAndSubmissionIdIsNullAndCreatedAtAfter(Long applicantId, LocalDateTime since);

    @EntityGraph(attributePaths = { "applicant", "applicant.department" })
    List<ApprovalApplication> findTop100ByApplicantNameIsNullOrderByIdAsc();

    interface CurrentStep {
        Long getApplicationId();
        String getName();
        long getVotes();
        long getTotal();
    }

    /** 只汇总当前页申请的生效节点，避免逐条加载全链路和会签人。 */
    @Query("""
            select t.application.id as applicationId, t.stepName as name,
                   sum(case when t.status = com.example.flowoa.domain.TaskStatus.APPROVED then 1 else 0 end) as votes,
                   count(t) as total
            from ApprovalTask t
            where t.application.id in :ids and t.application.status = com.example.flowoa.domain.ApplicationStatus.PENDING
              and t.stepOrder = t.application.currentStep
              and t.status in (com.example.flowoa.domain.TaskStatus.PENDING, com.example.flowoa.domain.TaskStatus.APPROVED)
            group by t.application.id, t.stepName
            """)
    List<CurrentStep> currentSteps(Collection<Long> ids);

    interface StatusCount {
        ApplicationStatus getStatus();
        long getTotal();
    }

    @Query("select a.status as status, count(a) as total from ApprovalApplication a "
            + "where (:owner is null or a.applicant.id = :owner) group by a.status")
    List<StatusCount> countsByStatus(Long owner);

    @Query("select count(a) from ApprovalApplication a where (:owner is null or a.applicant.id = :owner) "
            + "and a.createdAt >= :start and a.createdAt < :end")
    long countNew(Long owner, LocalDateTime start, LocalDateTime end);

    @Query("select count(a) from ApprovalApplication a where (:owner is null or a.applicant.id = :owner) "
            + "and a.status = com.example.flowoa.domain.ApplicationStatus.APPROVED "
            + "and a.completedAt >= :start and a.completedAt < :end")
    long countApproved(Long owner, LocalDateTime start, LocalDateTime end);

    @Query("""
            select coalesce(sum(a.amount), 0)
            from ApprovalApplication a
            where (:owner is null or a.applicant.id = :owner) and a.status = :status
              and a.completedAt >= :from
              and a.completedAt < :to
              and a.type in :types
            """)
    BigDecimal sumApprovedAmount(@Param("owner") Long owner, @Param("status") ApplicationStatus status,
                                 @Param("from") LocalDateTime from,
                                 @Param("to") LocalDateTime to,
                                 @Param("types") Collection<ApplicationType> types);

    Optional<ApprovalApplication> findByPreviousId(Long previousId);

    List<ApprovalApplication> findByApplicantIdAndTypeAndStatusOrderByCompletedAtDesc(
            Long owner, ApplicationType type, ApplicationStatus status);

    List<ApprovalApplication> findByTripIdOrderByCreatedAtDesc(Long tripId);

    boolean existsByReceiptNo(String receiptNo);

    @Query("""
            select a from ApprovalApplication a
            where a.type = com.example.flowoa.domain.ApplicationType.EXPENSE
              and a.status = com.example.flowoa.domain.ApplicationStatus.APPROVED
              and ((:paid = false and a.paidAt is null) or (:paid = true and a.paidAt is not null))
              and (lower(a.title) like :q or lower(a.applicationNo) like :q
                  or lower(a.applicantName) like :q or lower(a.receiptNo) like :q)
            """)
    Page<ApprovalApplication> paymentQueue(boolean paid, String q,
            Pageable pageable);

    @Query("""
            select a from ApprovalApplication a
            where a.applicant.id = :owner and a.startDate <= :last and a.endDate >= :first
              and a.status in (com.example.flowoa.domain.ApplicationStatus.PENDING,
                               com.example.flowoa.domain.ApplicationStatus.APPROVED)
            order by a.startDate, a.id
            """)
    List<ApprovalApplication> agenda(Long owner, java.time.LocalDate first, java.time.LocalDate last);

    @Query("""
            select a from ApprovalApplication a where a.status = :status and a.type = :type
            and (a.applicant.id = :owner or a.executionOwnerId = :owner
                or (:legacyCustodian = true and a.executionOwnerId is null))
            """)
    Page<ApprovalApplication> ledger(Long owner, boolean legacyCustodian, ApplicationType type,
            ApplicationStatus status, Pageable pageable);

    @Query("""
            select count(a) from ApprovalApplication a
            where a.applicant.id = :owner and a.startDate <= :last and a.endDate >= :first
              and a.status in (com.example.flowoa.domain.ApplicationStatus.PENDING,
                               com.example.flowoa.domain.ApplicationStatus.APPROVED)
            """)
    long conflicts(Long owner, java.time.LocalDate first, java.time.LocalDate last);

    String UNFINISHED = """
            from ApprovalApplication a
            where (a.status = com.example.flowoa.domain.ApplicationStatus.PENDING or
                   (a.status = com.example.flowoa.domain.ApplicationStatus.APPROVED and a.executionOpen = true))
            """;
    String TO_HAND_OVER = UNFINISHED + """
            and a.type in (com.example.flowoa.domain.ApplicationType.PROCUREMENT, com.example.flowoa.domain.ApplicationType.SEAL)
            and (a.executionOwnerId = :person or (a.executionOwnerId is null and
                (a.type = com.example.flowoa.domain.ApplicationType.PROCUREMENT and a.applicant.id = :person
                 or a.type = com.example.flowoa.domain.ApplicationType.SEAL and :legacyCustodian = true)))
            order by a.id
            """;

    @Query("select a " + TO_HAND_OVER)
    List<ApprovalApplication> handoverPreview(Long person, boolean legacyCustodian);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a " + TO_HAND_OVER)
    List<ApprovalApplication> lockForHandover(Long person, boolean legacyCustodian);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a " + UNFINISHED + """
            and a.type = com.example.flowoa.domain.ApplicationType.SEAL and a.id > :after order by a.id
            """)
    List<ApprovalApplication> activeSeals(long after, Pageable page);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("""
            select a from ApprovalApplication a
            where a.status = com.example.flowoa.domain.ApplicationStatus.APPROVED
              and a.type in (com.example.flowoa.domain.ApplicationType.PROCUREMENT, com.example.flowoa.domain.ApplicationType.SEAL)
              and a.executionOpen is null order by a.id
            """)
    java.util.List<ApprovalApplication> unindexedExecutions(org.springframework.data.domain.Pageable page);
}
