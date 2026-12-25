package com.example.flowoa.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.flowoa.domain.AuditLog;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    @Query(value = """
            select l from AuditLog l
            left join l.actor a
            where (:keyword is null or :keyword = ''
                   or lower(coalesce(l.detail, '')) like lower(concat('%', :keyword, '%'))
                   or lower(l.action) like lower(concat('%', :keyword, '%'))
                   or lower(coalesce(a.fullName, '')) like lower(concat('%', :keyword, '%')))
              and (:action is null or :action = '' or l.action = :action)
            order by l.createdAt desc
            """,
            countQuery = """
            select count(l) from AuditLog l
            left join l.actor a
            where (:keyword is null or :keyword = ''
                   or lower(coalesce(l.detail, '')) like lower(concat('%', :keyword, '%'))
                   or lower(l.action) like lower(concat('%', :keyword, '%'))
                   or lower(coalesce(a.fullName, '')) like lower(concat('%', :keyword, '%')))
              and (:action is null or :action = '' or l.action = :action)
            """)
    Page<AuditLog> search(@Param("keyword") String keyword,
                          @Param("action") String action,
                          Pageable pageable);
}
