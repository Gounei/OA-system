package com.example.flowoa.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalFlow;

import jakarta.persistence.LockModeType;

public interface ApprovalFlowRepository extends JpaRepository<ApprovalFlow, Long> {

    Optional<ApprovalFlow> findByType(ApplicationType type);

    List<ApprovalFlow> findAllByOrderByIdAsc();

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select f from ApprovalFlow f where f.type = :type")
    Optional<ApprovalFlow> readForSubmission(ApplicationType type);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from ApprovalFlow f where f.type = :type")
    Optional<ApprovalFlow> lockByType(ApplicationType type);
}
