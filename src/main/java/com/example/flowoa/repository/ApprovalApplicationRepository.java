package com.example.flowoa.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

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

    long countByStatus(ApplicationStatus status);

    long countByApplicantId(Long applicantId);

    long countByApplicantIdAndStatus(Long applicantId, ApplicationStatus status);

    long countByCreatedAtGreaterThanEqualAndCreatedAtLessThan(LocalDateTime from, LocalDateTime to);

    long countByStatusAndCompletedAtGreaterThanEqualAndCompletedAtLessThan(
            ApplicationStatus status, LocalDateTime from, LocalDateTime to);

    @Query("""
            select coalesce(sum(a.amount), 0)
            from ApprovalApplication a
            where a.status = :status
              and a.completedAt >= :from
              and a.completedAt < :to
              and a.type in :types
            """)
    BigDecimal sumApprovedAmount(@Param("status") ApplicationStatus status,
                                 @Param("from") LocalDateTime from,
                                 @Param("to") LocalDateTime to,
                                 @Param("types") Collection<ApplicationType> types);
}
