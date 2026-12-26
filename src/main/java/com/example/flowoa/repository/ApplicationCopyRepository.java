package com.example.flowoa.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import com.example.flowoa.domain.ApplicationCopy;

import jakarta.persistence.LockModeType;

public interface ApplicationCopyRepository extends JpaRepository<ApplicationCopy, Long> {
    List<ApplicationCopy> findByApplicationIdOrderById(Long appId);

    List<ApplicationCopy> findByApplicationIdAndSenderIdOrderById(Long appId, Long sender);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<ApplicationCopy> findByIdAndRecipientId(Long id, Long recipientId);

    @Query("""
            select c from ApplicationCopy c where c.recipientId = :recipient
              and (:unread = false or c.readAt is null)
              and (lower(c.application.title) like :q or lower(c.application.applicationNo) like :q
                   or lower(c.application.applicantName) like :q or lower(c.senderName) like :q)
            order by c.id desc
            """)
    Page<ApplicationCopy> inbox(Long recipient, boolean unread, String q, Pageable page);
}
