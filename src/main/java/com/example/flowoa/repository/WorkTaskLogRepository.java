package com.example.flowoa.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.example.flowoa.domain.WorkTaskLog;

public interface WorkTaskLogRepository extends JpaRepository<WorkTaskLog, Long> {
    Page<WorkTaskLog> findByTaskIdOrderByIdDesc(Long id, Pageable page);

    List<WorkTaskLog> findByTaskIdAndActionInOrderByIdAsc(Long taskId, Collection<String> actions);
}
