package com.example.flowoa.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Stream;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;

import org.springframework.stereotype.Repository;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.security.OaUserDetails;

/** 只读工作队列。沿用审批池的可办理条件，所有查询均独立于消息和已读状态。 */
@Repository
public class TodoRepository {
    private final EntityManager em;

    public TodoRepository(EntityManager em) {
        this.em = em;
    }

    private static final String CORRECTION = """
            from ApprovalApplication a where a.applicant.id = :employeeId
              and a.status = com.example.flowoa.domain.ApplicationStatus.RETURNED
              and not exists (select child.id from ApprovalApplication child where child.previousId = a.id)
            """;
    private static final String PAYMENT = """
            from ApprovalApplication a where :finance = true and a.applicant.id <> :employeeId
              and a.type = com.example.flowoa.domain.ApplicationType.EXPENSE
              and a.status = com.example.flowoa.domain.ApplicationStatus.APPROVED
              and a.paidAt is null and a.businessData is not null and a.applicationNo is not null
            """;
    private static final String INVITATION = """
            from MeetingInvite i where i.employee.id = :employeeId and i.response = 'PENDING'
              and i.event.cancelled = false and i.event.endsAt > :now
            """;

    private <T> TypedQuery<T> bind(TypedQuery<T> query, OaUserDetails user, LocalDateTime now) {
        return query.setParameter("employeeId", user.getId())
                .setParameter("role", user.getRole())
                .setParameter("status", TaskStatus.PENDING)
                .setParameter("finance", user.getRole() == Role.FINANCE)
                .setParameter("now", now);
    }

    public record Counts(Long approval, Long correction, Long payment, Long invitation, Long task, Long bulletin) {}

    public Counts counts(OaUserDetails user, LocalDateTime now) {
        String hql = "select (select count(t) " + ApprovalTaskRepository.ELIGIBLE
                + "), (select count(a) " + CORRECTION + "), (select count(a) " + PAYMENT
                + "), (select count(i) " + INVITATION + "), (select count(w) " + WorkTaskRepository.PENDING
                + "), (select count(r) " + BulletinRepository.PENDING + ")";
        return bind(em.createQuery(hql, Counts.class), user, now).getSingleResult();
    }

    public record Balance(Long id, ApplicationType type, String data, Integer lineIndex, Long used) {}

    /** 批准数量保存在申请明细 JSON 中，仅流式投影本人可办理的单据，按行统计已登记数量。 */
    public Stream<Balance> balances(Long employeeId, boolean custodian) {
        return em.createQuery("""
                select a.id, a.type, a.businessData, e.lineIndex, sum(e.quantity)
                from ApprovalApplication a left join ExecutionEntry e on e.applicationId = a.id
                where a.status = com.example.flowoa.domain.ApplicationStatus.APPROVED
                  and a.businessData is not null
                  and ((a.type = com.example.flowoa.domain.ApplicationType.PROCUREMENT and a.applicant.id = :employeeId)
                    or (a.type = com.example.flowoa.domain.ApplicationType.SEAL and :custodian = true
                        and a.applicant.id <> :employeeId))
                group by a.id, a.type, a.businessData, e.lineIndex
                order by a.id
                """, Balance.class)
                .setParameter("employeeId", employeeId)
                .setParameter("custodian", custodian)
                .setHint("org.hibernate.fetchSize", 100)
                .getResultStream();
    }

    public record Entry(String kind, Long id, String title, String person, String details,
                        LocalDateTime time, Integer urgent) {}

    // 在数据库统一排序再分页，避免各队列分别翻页导致跨页漏项或重复。
    private static final String ROWS = """
            select q.source, q.ref, q.title, q.person, q.details, q.since, q.urgency
            from (
                select 'approval' as source, t.application.id as ref, t.application.title as title,
                       t.application.applicantName as person, t.stepName as details,
                       coalesce(t.activatedAt, t.createdAt) as since,
                       case when t.application.priority = 'URGENT' then 1 else 0 end as urgency, t.id as rowId
            """ + ApprovalTaskRepository.ELIGIBLE + """
                union all
                select 'correction', a.id, a.title, a.applicantName, a.applicationNo,
                       coalesce(a.completedAt, a.createdAt),
                       case when a.priority = 'URGENT' then 1 else 0 end, a.id
            """ + CORRECTION + """
                union all
                select 'payment', a.id, a.title, a.applicantName, a.applicationNo,
                       coalesce(a.completedAt, a.createdAt),
                       case when a.priority = 'URGENT' then 1 else 0 end, a.id
            """ + PAYMENT + """
                union all
                select case when a.type = 'SEAL' then 'seal' else 'receipt' end,
                       a.id, a.title, a.applicantName, a.applicationNo,
                       coalesce(a.completedAt, a.createdAt),
                       case when a.priority = 'URGENT' then 1 else 0 end, a.id
                from ApprovalApplication a where a.id in :openIds
                union all
                select 'invitation', i.event.id, i.event.title, i.event.organizer.fullName,
                       case when i.event.meeting = true then '会议' else '日程' end, i.event.startsAt, 0, i.id
            """ + INVITATION + """
                union all
                select 'task', w.id, w.title, w.creator.fullName, w.status, w.dueAt,
                       case when w.dueAt < :now then 1 else 0 end, w.id
            """ + WorkTaskRepository.PENDING + """
                union all
                select 'bulletin', b.id, b.title, b.publisherName, b.kind, b.publishedAt, 0, b.id
            """ + BulletinRepository.PENDING + """
            ) q where (:kind = 'all' or q.source = :kind)
            order by q.urgency desc, q.since asc, q.source asc, q.rowId asc
            """;

    public List<Entry> rows(OaUserDetails user, LocalDateTime now, List<Long> openIds,
                            String kind, int offset, int limit) {
        return bind(em.createQuery(ROWS, Entry.class), user, now)
                .setParameter("openIds", openIds)
                .setParameter("kind", kind)
                .setFirstResult(offset)
                .setMaxResults(limit)
                .getResultList();
    }
}
