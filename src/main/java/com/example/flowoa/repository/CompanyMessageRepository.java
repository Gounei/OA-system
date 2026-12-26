package com.example.flowoa.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.example.flowoa.domain.CompanyMessage;

public interface CompanyMessageRepository extends JpaRepository<CompanyMessage, Long> {
    // MySQL 与本地 H2（MySQL 模式）均支持。首条消息自动创建群记录，跨实例并发写入持有同一行锁直到提交。
    @Modifying
    @Query(value = """
            insert into company_chat_rooms (code, last_sent_at) values ('company', :now)
            on duplicate key update last_sent_at = greatest(last_sent_at, :now)
            """, nativeQuery = true)
    void advanceClock(LocalDateTime now);

    @Query("select r.lastSentAt from CompanyChatRoom r where r.code = 'company'")
    LocalDateTime lastSentAt();

    Optional<CompanyMessage> findBySenderIdAndClientId(Long sender, String clientId);

    @EntityGraph(attributePaths = "sender")
    Optional<CompanyMessage> findFirstByOrderByIdDesc();

    @Query("select m from CompanyMessage m join fetch m.sender where m.id < :before order by m.id desc")
    List<CompanyMessage> history(long before, Pageable limit);

    @Query("select m from CompanyMessage m join fetch m.sender where m.id > :after order by m.id")
    List<CompanyMessage> newer(long after, Pageable limit);

    @Query("""
            select m from CompanyMessage m join fetch m.sender
            where m.id < :before and lower(m.body) like :term escape '!' order by m.id desc
            """)
    List<CompanyMessage> search(String term, long before, Pageable limit);

    interface Unread {
        long getTotal();
        Long getFirstId();
    }

    @Query("""
            select count(m) as total, min(m.id) as firstId from CompanyMessage m
            where m.sender.id <> :actor
                and m.sentAt >= (select e.createdAt from Employee e where e.id = :actor)
                and (:since is null or m.sentAt > :since
                or (m.sentAt = :since and m.id > :through))
            """)
    Unread unread(Long actor, LocalDateTime since, long through);
}
