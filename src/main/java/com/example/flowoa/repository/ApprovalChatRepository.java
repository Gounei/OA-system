package com.example.flowoa.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.Notification;
import com.example.flowoa.domain.TaskStatus;

/** 同一条通知在会话内的投影。普通进度、抄送和无法确定审批任务的旧通知不参与。 */
public interface ApprovalChatRepository extends Repository<Notification, Long> {
    String RESULT = "APPROVAL_RESULT";
    String RECIPIENT = """
            n.recipient.id = :employeeId and n.sourceType in ('APPLICATION', 'APPROVAL_RESULT')
            and n.approvalTaskId is not null
            """;
    // 通知中心保留每次催办，会话按收件人及签署任务折叠，只投递最新卡片。兼容已有重复提醒。
    String SCOPE = RECIPIENT + """
            and (n.sourceType <> 'APPLICATION' or not exists (
                select newer.id from Notification newer
                where newer.sourceType = 'APPLICATION' and newer.sourceId = n.sourceId
                    and newer.approvalTaskId = n.approvalTaskId and newer.recipient.id = :employeeId
                    and newer.id > n.id))
            """;

    interface Summary {
        Long getLatest();
        long getTotal();
        Long getFirstUnread();
        long getUnread();
        long getClosed();
    }

    @Query("select count(n) from Notification n where n.read = false and " + SCOPE)
    long unread(Long employeeId);

    @Query("""
            select max(n.id) as latest, count(n) as total,
                min(case when n.read = false then n.id end) as firstUnread,
                count(case when n.read = false then 1 end) as unread,
                count(case when n.sourceType = 'APPLICATION' and n.type = com.example.flowoa.domain.NotificationType.APPROVAL
                           then 1 end) as closed
            from Notification n where
            """ + SCOPE)
    Summary summary(Long employeeId);

    interface Preview {
        String getTitle();
        LocalDateTime getCreatedAt();
    }

    @Query("select n.title as title, n.createdAt as createdAt from Notification n where n.id = :id and " + SCOPE)
    Optional<Preview> preview(Long employeeId, Long id);

    interface Row extends Preview {
        Long getId();
        String getSource();
        String getContent();
        Long getApplicationId();
        ApplicationType getCategory();
        String getSubject();
        String getApplicant();
        String getReason();
        BigDecimal getAmount();
        LocalDate getStartDate();
        LocalDate getEndDate();
        String getBusinessData();
        String getRoomName();
        LocalDateTime getStartsAt();
        LocalDateTime getEndsAt();
        Integer getSeats();
        Long getTaskId();
        String getStepName();
        String getComment();
        TaskStatus getTaskStatus();
        Long getApproverId();
        boolean getActionable();
        boolean getReminded();
    }

    // 搜索和呈现共用可见范围，已被转交或他人办结的摘要不能通过关键词探测原单事由。
    String ACTIONABLE = """
            n.type = com.example.flowoa.domain.NotificationType.TODO
            and a.status = com.example.flowoa.domain.ApplicationStatus.PENDING
            and t.status = com.example.flowoa.domain.TaskStatus.PENDING and t.stepOrder = a.currentStep
            and n.recipient.enabled = true and n.recipient.role = t.approverRole
            """ + ApprovalTaskRepository.ASSIGNMENT;

    String CARDS = """
            select n.id as id, n.createdAt as createdAt, n.title as title, n.content as content,
                n.sourceType as source, a.id as applicationId,
                a.type as category, a.title as subject, a.applicantName as applicant, a.reason as reason,
                a.amount as amount, a.startDate as startDate, a.endDate as endDate, a.businessData as businessData,
                b.roomName as roomName, b.startsAt as startsAt, b.endsAt as endsAt, b.seats as seats,
                t.id as taskId, t.stepName as stepName, t.comment as comment, t.status as taskStatus,
                t.approver.id as approverId,
                case when t.remindedAt is not null then true else false end as reminded,
                case when
            """ + ACTIONABLE + """
                    then true else false end as actionable
            from Notification n join ApprovalTask t on t.id = n.approvalTaskId
            join t.application a left join RoomBooking b on b.applicationId = a.id
            where a.id = n.sourceId and (n.sourceType <> 'APPROVAL_RESULT' or a.applicant.id = :employeeId) and
            """ + SCOPE;

    @Query(CARDS + " and n.id < :before order by n.id desc")
    List<Row> history(Long employeeId, long before, Pageable limit);

    @Query(CARDS + " and n.id > :after order by n.id")
    List<Row> newer(Long employeeId, long after, Pageable limit);

    @Query(CARDS + " and n.id in :ids")
    List<Row> byIds(Long employeeId, List<Long> ids);

    @Query(CARDS + " and n.id = :id")
    Optional<Row> line(Long employeeId, long id);

    @Query(CARDS + """
            and n.id < :before and (lower(n.title) like :term escape '!' or lower(n.content) like :term escape '!'
                or (n.sourceType = 'APPROVAL_RESULT' and lower(t.comment) like :term escape '!')
                or ((lower(a.reason) like :term escape '!' or lower(a.title) like :term escape '!')
                    and (n.sourceType = 'APPROVAL_RESULT' or (
            """ + ACTIONABLE + """
                    ))))
            order by n.id desc
            """)
    List<Row> search(Long employeeId, String term, long before, Pageable limit);

    @Query("select count(n) > 0 from Notification n where n.id = :through and " + SCOPE)
    boolean received(Long employeeId, long through);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    // 阅读最新卡片时同步确认此前的催办，不能只标记投影出来的这一条。
    @Query("update Notification n set n.read = true where n.read = false and n.id <= :through and " + RECIPIENT)
    int markRead(Long employeeId, long through);
}
