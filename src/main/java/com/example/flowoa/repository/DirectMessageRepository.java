package com.example.flowoa.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.example.flowoa.domain.DirectMessage;

public interface DirectMessageRepository extends JpaRepository<DirectMessage, Long> {
    String PAIR = " ((m.sender.id = :actor and m.recipient.id = :peer) or "
            + "(m.sender.id = :peer and m.recipient.id = :actor)) ";

    Optional<DirectMessage> findBySenderIdAndClientId(Long sender, String clientId);
    long countByRecipientIdAndReadAtIsNull(Long recipient);

    @Query("select m from DirectMessage m where " + PAIR + " and m.id < :before order by m.id desc")
    List<DirectMessage> history(Long actor, Long peer, long before, Pageable limit);

    @Query("select m from DirectMessage m where " + PAIR + " and m.id > :after order by m.id")
    List<DirectMessage> newer(Long actor, Long peer, long after, Pageable limit);

    @Query("select m from DirectMessage m where " + PAIR + " and m.id = :id")
    Optional<DirectMessage> inConversation(Long actor, Long peer, long id);

    @Query("select m from DirectMessage m where " + PAIR
            + " and m.id < :before and lower(m.body) like :term escape '!' order by m.id desc")
    List<DirectMessage> search(Long actor, Long peer, String term, long before, Pageable limit);

    Optional<DirectMessage> findByIdAndSenderIdAndRecipientId(Long id, Long sender, Long recipient);

    Optional<DirectMessage> findFirstBySenderIdAndRecipientIdOrderByIdDesc(Long sender, Long recipient);

    // 每个方向最多一行，再按时间倒序合并同一会话。
    @Query("""
            select m from DirectMessage m join fetch m.sender join fetch m.recipient
            where m.id in (select max(t.id) from DirectMessage t
                where t.sender.id = :actor or t.recipient.id = :actor
                group by t.sender.id, t.recipient.id)
            order by m.id desc
            """)
    List<DirectMessage> latest(Long actor);

    interface Unread {
        Long getPeer();
        long getTotal();
        long getFirstId();
    }

    @Query("""
            select m.sender.id as peer, count(m) as total, min(m.id) as firstId from DirectMessage m
            where m.recipient.id = :actor and m.readAt is null group by m.sender.id
            """)
    List<Unread> unread(Long actor);

    @Query("""
            select coalesce(max(m.id), 0) from DirectMessage m
            where m.sender.id = :actor and m.recipient.id = :peer and m.readAt is not null
            """)
    long readThrough(Long actor, Long peer);

    @Modifying
    @Query("""
            update DirectMessage m set m.readAt = :now where m.sender.id = :peer
            and m.recipient.id = :actor and m.readAt is null and m.id <= :through and m.sentAt <= :sent
            """)
    int markRead(Long actor, Long peer, long through, LocalDateTime sent, LocalDateTime now);
}
