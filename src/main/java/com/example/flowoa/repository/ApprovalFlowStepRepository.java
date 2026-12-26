package com.example.flowoa.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.flowoa.domain.ApprovalFlowStep;

public interface ApprovalFlowStepRepository extends JpaRepository<ApprovalFlowStep, Long> {

    List<ApprovalFlowStep> findByFlowIdOrderByStepOrderAsc(Long flowId);

    @Query("select s from ApprovalFlowStep s join fetch s.flow order by s.flow.id, s.stepOrder")
    List<ApprovalFlowStep> findAllWithFlow();

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from ApprovalFlowStep s where s.flow.id = :flowId")
    void deleteByFlowId(@Param("flowId") Long flowId);
}
