package com.example.flowoa.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.domain.Notification;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    @Query("""
            select n from Notification n
            where n.recipient.id = :recipientId
              and (:readFlag is null or n.read = :readFlag)
              and (:type is null or n.type = :type)
              and (lower(n.title) like :term escape '!' or lower(n.content) like :term escape '!')
            order by n.createdAt desc, n.id desc
            """)
    Page<Notification> inbox(Long recipientId, Boolean readFlag, NotificationType type, String term, Pageable pageable);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update Notification n set n.read = true
            where n.recipient.id = :recipientId and n.read = false and n.id in :ids
            """)
    int markRead(Long recipientId, List<Long> ids);

    List<Notification> findByLinkAndType(String link, NotificationType type);

    @Query("""
            select n from Notification n
            where n.type = com.example.flowoa.domain.NotificationType.TODO
              and n.sourceType = 'APPLICATION' and n.sourceId = :appId
              and (:taskId is null or n.approvalTaskId is null or n.approvalTaskId = :taskId)
            """)
    List<Notification> approvalReminders(Long appId, Long taskId);

    List<Notification> findFirst100BySourceTypeIsNullAndLinkIsNotNullOrderById();

    long countByRecipientIdAndReadFalse(Long recipientId);

    Optional<Notification> findByIdAndRecipientId(Long id, Long recipientId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Notification n set n.read = true where n.recipient.id = :recipientId and n.read = false")
    int markAllRead(@Param("recipientId") Long recipientId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    // 仍可办理的卡片与通知共享记录。完成、撤回或转交时 closeTodos 会把它转为可清理的 APPROVAL。
    @Query("""
            delete from Notification n where n.recipient.id = :recipientId and n.read = true
              and (n.approvalTaskId is null or n.sourceType is null or n.sourceType <> 'APPLICATION'
                   or n.type <> com.example.flowoa.domain.NotificationType.TODO)
            """)
    int deleteAllRead(@Param("recipientId") Long recipientId);

    @Modifying
    @Query("update Notification n set n.read = true, n.link = null where n.recipient.id = :employeeId and n.sourceType = 'TASK' and n.sourceId = :taskId")
    void closeTaskLinks(Long employeeId, Long taskId);
}
