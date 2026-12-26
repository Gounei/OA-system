package com.example.flowoa.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.flowoa.domain.ExecutionEntry;

public interface ExecutionEntryRepository extends JpaRepository<ExecutionEntry, Long> {
    List<ExecutionEntry> findByApplicationIdOrderByIdDesc(Long id);
}
