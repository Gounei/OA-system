package com.example.flowoa.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.example.flowoa.domain.CompanyReadCursor;

public interface CompanyReadCursorRepository extends JpaRepository<CompanyReadCursor, Long> {
    interface Readers {
        long getThrough();
        long getTotal();
    }

    @Query("""
            select c.message.id as through, count(c) as total from CompanyReadCursor c
            where c.employeeId <> :actor and c.employee.enabled = true
            group by c.message.id order by c.message.id desc
            """)
    List<Readers> readers(Long actor);
}
