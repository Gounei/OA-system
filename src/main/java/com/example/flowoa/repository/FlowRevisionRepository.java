package com.example.flowoa.repository;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import com.example.flowoa.domain.FlowRevision;

public interface FlowRevisionRepository extends JpaRepository<FlowRevision, Long> {
    List<FlowRevision> findTop20ByFlowIdOrderByRevisionDesc(Long id);
}
