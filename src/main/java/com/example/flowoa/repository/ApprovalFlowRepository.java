package com.example.flowoa.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalFlow;

public interface ApprovalFlowRepository extends JpaRepository<ApprovalFlow, Long> {

    Optional<ApprovalFlow> findByType(ApplicationType type);

    List<ApprovalFlow> findAllByOrderByIdAsc();
}
