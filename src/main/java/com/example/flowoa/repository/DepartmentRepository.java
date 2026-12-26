package com.example.flowoa.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.example.flowoa.domain.Department;

public interface DepartmentRepository extends JpaRepository<Department, Long> {

    // 按固定顺序锁定组织结构，防止并发将两个部门互设为父级。
    @Query(value = "select id from departments order by id for update", nativeQuery = true)
    List<Long> lockHierarchy();

    Optional<Department> findByCode(String code);

    Optional<Department> findByName(String name);

    boolean existsByCodeAndIdNot(String code, Long id);

    boolean existsByNameAndIdNot(String name, Long id);

    @EntityGraph(attributePaths = { "manager", "delegate" })
    List<Department> findAllByOrderByIdAsc();
}
