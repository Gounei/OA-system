package com.example.flowoa.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import com.example.flowoa.domain.WorkSubtask;

public interface WorkSubtaskRepository extends JpaRepository<WorkSubtask, Long> {
    @EntityGraph(attributePaths = "assignee")
    List<WorkSubtask> findByTaskIdOrderById(Long taskId);
    Optional<WorkSubtask> findByIdAndTaskId(Long id, Long taskId);
    long countByTaskId(Long taskId);
    boolean existsByTaskIdAndDoneFalse(Long taskId);
}
