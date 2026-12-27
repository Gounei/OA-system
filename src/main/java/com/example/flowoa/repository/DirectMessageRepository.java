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

    @Query(ChatLine.SELECT + "DirectMessage m where " + PAIR + " and m.id < :before order by m.id desc")
    List<ChatLine> history(Long actor, Long peer, long before, Pageable limit);

    @Query(ChatLine.SELECT + "DirectMessage m where " + PAIR + " and m.id > :after order by m.id")
    List<ChatLine> newer(Long actor, Long peer, long after, Pageable limit);

    @Query(ChatLine.SELECT + "DirectMessage m where " + PAIR + " and m.id = :id")
    Optional<ChatLine> inConversation(Long actor, Long peer, long id);

    @Query(ChatLine.SELECT + "DirectMessage m where " + PAIR
            + " and m.id < :before and lower(m.body) like :term escape '!' order by m.id desc")
    List<ChatLine> search(Long actor, Long peer, String term, long before, Pageable limit);

    Optional<DirectMessage> findByIdAndSenderIdAndRecipientId(Long id, Long sender, Long recipient);

    Optional<DirectMessage> findFirstBySenderIdAndRecipientIdOrderByIdDesc(Long sender, Long recipient);

    interface Latest {
        Long getPeer();
        String getName();
        String getDepartment();
        String getPosition();
        boolean getEnabled();
        Long getAuthor();
        String getBody();
        LocalDateTime getSent();
    }

    // 每个方向最多一行，再按时间倒序合并同一会话。
    @Query("""
            select p.id as peer, p.fullName as name, p.department.name as department,
                   p.position as position, p.enabled as enabled, m.sender.id as author,
                   m.body as body, m.sentAt as sent
            from DirectMessage m join Employee p on p.id =
                case when m.sender.id = :actor then m.recipient.id else m.sender.id end
            where m.id in (select max(t.id) from DirectMessage t
                where t.sender.id = :actor or t.recipient.id = :actor
                group by t.sender.id, t.recipient.id)
            order by m.id desc
            """)
    List<Latest> latest(Long actor);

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

    interface Progress {
        long getReadThrough();
        long getSeenThrough();
    }

    @Query("""
            select coalesce(max(case when m.sender.id = :actor then m.id end), 0) as readThrough,
                   coalesce(max(case when m.sender.id = :peer then m.id end), 0) as seenThrough
            from DirectMessage m where m.readAt is not null and
            """ + PAIR)
    Progress progress(Long actor, Long peer);

    @Modifying
    @Query("""
            update DirectMessage m set m.readAt = :now where m.sender.id = :peer
            and m.recipient.id = :actor and m.readAt is null and m.id <= :through and m.sentAt <= :sent
            """)
    int markRead(Long actor, Long peer, long through, LocalDateTime sent, LocalDateTime now);
}
