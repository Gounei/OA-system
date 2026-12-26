package com.example.flowoa.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import com.example.flowoa.domain.PartnerContact;

import jakarta.persistence.LockModeType;

public interface PartnerContactRepository extends JpaRepository<PartnerContact, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from PartnerContact e where e.id = :id")
    Optional<PartnerContact> lockById(Long id);

    @Query("""
            select c from PartnerContact c where c.direction = :direction and c.archived = :archived
            and (c.owner.id = :actor or c.visibility = 'COMPANY'
                or (c.visibility = 'DEPARTMENT' and c.departmentId = :department))
            and (lower(c.company) like :keyword or lower(c.name) like :keyword
                or lower(c.email) like :keyword or c.phone like :keyword or lower(c.position) like :keyword)
            order by c.company, c.name, c.id
            """)
    Page<PartnerContact> search(String direction, boolean archived, Long actor, Long department,
                                String keyword, Pageable pageable);

    interface Recipient {
        String getCompany();
        String getName();
        String getEmail();
    }

    @Query("""
            select c.company as company, c.name as name, c.email as email from PartnerContact c
            where c.archived = false and c.email <> ''
            and (c.owner.id = :actor or c.visibility = 'COMPANY'
                or (c.visibility = 'DEPARTMENT' and c.departmentId = :department))
            order by c.company, c.name
            """)
    List<Recipient> recipients(Long actor, Long department);
}
