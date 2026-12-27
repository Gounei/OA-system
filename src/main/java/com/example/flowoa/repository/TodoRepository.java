package com.example.flowoa.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;

import org.springframework.stereotype.Repository;

import com.example.flowoa.domain.CalendarEvent;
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
              and not exists (select b.applicationId from RoomBooking b join b.originalEvent e
                where b.applicationId = a.id
                  and (e.cancelled = true or e.endsAt <= :now or e.organizer.id <> :employeeId))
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

    private static final String OPEN = """
            from ApprovalApplication a where a.executionOpen = true
              and a.status = com.example.flowoa.domain.ApplicationStatus.APPROVED
            """;
    private static final String RECEIPT = """
            (a.type = com.example.flowoa.domain.ApplicationType.PROCUREMENT and a.applicant.id = :employeeId)
            """;
    private static final String SEAL = """
            (a.type = com.example.flowoa.domain.ApplicationType.SEAL and :custodian = true
                and a.applicant.id <> :employeeId)
            """;

    private <T> TypedQuery<T> bind(TypedQuery<T> query, OaUserDetails user, LocalDateTime now, boolean custodian) {
        return query.setParameter("employeeId", user.getId())
                .setParameter("role", user.getRole())
                .setParameter("status", TaskStatus.PENDING)
                .setParameter("custodian", custodian)
                .setParameter("finance", user.getRole() == Role.FINANCE)
                .setParameter("now", now);
    }

    public record Counts(Long approval, Long correction, Long payment, Long invitation, Long task, Long bulletin,
                         Long receipt, Long seal) {}

    public Counts counts(OaUserDetails user, LocalDateTime now, boolean custodian) {
        String hql = "select (select count(t) " + ApprovalTaskRepository.ELIGIBLE
                + "), (select count(a) " + CORRECTION + "), (select count(a) " + PAYMENT
                + "), (select count(i) " + INVITATION + "), (select count(w) " + WorkTaskRepository.PENDING
                + "), (select count(r) " + BulletinRepository.PENDING
                + "), (select count(a) " + OPEN + " and " + RECEIPT
                + "), (select count(a) " + OPEN + " and " + SEAL + ")";
        return bind(em.createQuery(hql, Counts.class), user, now, custodian).getSingleResult();
    }

    public record Entry(String kind, Long id, String title, String person, String details,
                        LocalDateTime time, Integer urgent) {}

    // 在数据库统一排序再分页，避免各队列分别翻页导致跨页漏项或重复。
    private static final String SOURCES = """
            from (
                select 'approval' as source, t.application.id as ref, t.application.title as title,
                       t.application.applicantName as person, t.stepName as details,
                       coalesce(t.activatedAt, t.createdAt) as since,
                       case when t.application.priority = 'URGENT' then 1 else 0 end as urgency, t.id as rowId,
                       t.application.applicationNo as numberText
            """ + ApprovalTaskRepository.ELIGIBLE + """
                union all
                select 'correction', a.id, a.title, a.applicantName, a.applicationNo,
                       coalesce(a.completedAt, a.createdAt),
                       case when a.priority = 'URGENT' then 1 else 0 end, a.id, a.applicationNo
            """ + CORRECTION + """
                union all
                select 'payment', a.id, a.title, a.applicantName, a.applicationNo,
                       coalesce(a.completedAt, a.createdAt),
                       case when a.priority = 'URGENT' then 1 else 0 end, a.id, a.applicationNo
            """ + PAYMENT + """
                union all
                select case when a.type = 'SEAL' then 'seal' else 'receipt' end,
                       a.id, a.title, a.applicantName, a.applicationNo,
                       coalesce(a.completedAt, a.createdAt),
                       case when a.priority = 'URGENT' then 1 else 0 end, a.id, a.applicationNo
            """ + OPEN + " and (" + RECEIPT + " or " + SEAL + ") " + """
                union all
                select 'invitation', i.event.id, i.event.title, i.event.organizer.fullName,
                       case when i.event.meeting = true then '会议' else '日程' end, i.event.startsAt, 0, i.id, null
            """ + INVITATION + """
                union all
                select 'task', w.id, w.title,
                       case when w.status = 'REVIEW' or w.assignee.id <> :employeeId
                            then w.assignee.fullName else w.creator.fullName end,
                       case when w.status <> 'REVIEW' and w.assignee.id <> :employeeId
                            then 'SUBTASK' else w.status end, w.dueAt,
                       case when w.dueAt < :now then 1 else 0 end, w.id, null
            """ + WorkTaskRepository.PENDING + """
                union all
                select 'bulletin', b.id, b.title, b.publisherName, b.kind, b.publishedAt, 0, b.id, null
            """ + BulletinRepository.PENDING + """
            ) q
            """;

    public record Total(String kind, Long amount) {}

    /** 关键词、时间和优先级限定均作用于有权限的行，计数、排序与翻页使用相同条件。 */
    public record Criteria(String keyword, String focus, String sort) {
        public Criteria {
            keyword = keyword == null ? "" : keyword.strip();
            if (keyword.codePointCount(0, keyword.length()) > 80) {
                keyword = keyword.substring(0, keyword.offsetByCodePoints(0, 80));
            }
            if (!"urgent".equals(focus) && !"today".equals(focus)) focus = "all";
            if (!"asc".equals(sort) && !"desc".equals(sort)) sort = "priority";
        }

        public boolean narrowed() { return !keyword.isEmpty() || !focus.equals("all"); }

        private String where() {
            String clause = switch (focus) {
                case "urgent" -> " where q.urgency = 1 ";
                case "today" -> " where q.since >= :first and q.since < :tomorrow ";
                default -> " where 1 = 1 ";
            };
            if (!keyword.isEmpty()) clause += """
                    and (lower(q.title) like :term escape '!' or lower(q.person) like :term escape '!'
                         or lower(q.numberText) like :term escape '!')
                    """;
            return clause;
        }

        private String order() {
            return switch (sort) {
                case "desc" -> " order by q.since desc";
                case "asc" -> " order by q.since asc";
                default -> " order by q.urgency desc, q.since asc";
            } + ", q.source asc, q.rowId asc";
        }
    }

    private <T> TypedQuery<T> filtered(String hql, Class<T> type, OaUserDetails user,
                                       LocalDateTime now, boolean custodian, Criteria criteria) {
        var query = bind(em.createQuery(hql, type), user, now, custodian);
        if (criteria.focus().equals("today")) {
            query.setParameter("first", now.toLocalDate().atStartOfDay())
                    .setParameter("tomorrow", now.toLocalDate().plusDays(1).atStartOfDay());
        }
        if (!criteria.keyword().isEmpty()) {
            var keyword = criteria.keyword().toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_");
            query.setParameter("term", "%" + keyword + "%");
        }
        return query;
    }

    public List<Total> matching(OaUserDetails user, LocalDateTime now, boolean custodian, Criteria criteria) {
        String hql = "select q.source, count(q.ref) " + SOURCES + criteria.where() + " group by q.source";
        return filtered(hql, Total.class, user, now, custodian, criteria).getResultList();
    }

    public List<Entry> rows(OaUserDetails user, LocalDateTime now, boolean custodian, Criteria criteria,
                            String kind, int offset, int limit) {
        String hql = "select q.source, q.ref, q.title, q.person, q.details, q.since, q.urgency "
                + SOURCES + criteria.where() + " and (:kind = 'all' or q.source = :kind)" + criteria.order();
        return filtered(hql, Entry.class, user, now, custodian, criteria)
                .setParameter("kind", kind)
                .setFirstResult(offset)
                .setMaxResults(limit)
                .getResultList();
    }

    // 只取本页待办的补充信息，不把说明、地址等大字段放进跨模块的排序与计数。
    public record TaskNote(Long id, Long revision, String title, String details, LocalDateTime dueAt) {}

    public List<TaskNote> notes(Long employeeId, List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        // 待办还包括验收和分派给我的子任务。只有能直接办结主任务的负责人可使用快捷完成。
        return em.createQuery("""
                select w.id, w.revision, w.title, w.details, w.dueAt from WorkTask w
                where w.id in :ids and w.assignee.id = :employeeId and w.status in ('OPEN','DOING')
                  and coalesce(w.reviewRequired, false) = false
                  and not exists (select s.id from WorkSubtask s where s.task = w and s.done = false)
                """, TaskNote.class)
                .setParameter("employeeId", employeeId).setParameter("ids", ids).getResultList();
    }

    public List<CalendarEvent> meetings(Long employeeId, List<Long> ids, LocalDateTime now) {
        if (ids.isEmpty()) return List.of();
        return em.createQuery("""
                select e from CalendarEvent e left join fetch e.room
                where e.id in :ids and e.id in (select i.event.id
                """ + INVITATION + ")", CalendarEvent.class)
                .setParameter("employeeId", employeeId).setParameter("ids", ids)
                .setParameter("now", now).getResultList();
    }
}
