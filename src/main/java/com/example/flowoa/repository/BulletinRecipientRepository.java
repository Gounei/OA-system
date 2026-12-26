package com.example.flowoa.repository;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import com.example.flowoa.domain.BulletinRecipient;

public interface BulletinRecipientRepository extends JpaRepository<BulletinRecipient, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from BulletinRecipient r where r.bulletin.id = :id and r.employeeId = :actor")
    Optional<BulletinRecipient> lock(Long id, Long actor);

    interface Progress {
        long getTotal();
        long getSeen();
        long getSigned();
    }

    @Query("""
            select count(r) as total, count(r.readAt) as seen, count(r.signedAt) as signed
            from BulletinRecipient r where r.bulletin.id = :id
            """)
    Progress progress(Long id);

    @Query("""
            select r from BulletinRecipient r where r.bulletin.id = :id
            and (:state = 'all' or (:state = 'unread' and r.readAt is null)
                or (:state = 'pending' and r.signedAt is null) or (:state = 'signed' and r.signedAt is not null))
            order by r.departmentName, r.employeeName, r.employeeId
            """)
    Page<BulletinRecipient> progressRows(Long id, String state, Pageable page);

    @Query("select r.employeeId from BulletinRecipient r where r.bulletin.id = :id and r.readAt is not null")
    List<Long> readers(Long id);
}
