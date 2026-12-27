package com.example.flowoa.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.example.flowoa.domain.Bulletin;

public interface BulletinRepository extends JpaRepository<Bulletin, Long> {
    String RECEIVED = """
            from BulletinRecipient r join r.bulletin b
            where r.employeeId = :employeeId and b.withdrawnAt is null
            """;
    String PENDING = RECEIVED + " and b.signatureRequired = true and r.signedAt is null ";
    String VISIBLE = """
            from Bulletin b where b.withdrawnAt is null
              and (b.publisherId = :employeeId or exists (select rec.id from BulletinRecipient rec
                     where rec.bulletin = b and rec.employeeId = :employeeId))
            """;
    String MATCH = """
             and (lower(b.title) like :term escape '!' or lower(b.publisherName) like :term escape '!')
            """;

    interface Row {
        Long getId();
        String getKind();
        String getTitle();
        String getPublisherName();
        String getAudience();
        LocalDateTime getPublishedAt();
        LocalDateTime getWithdrawnAt();
        boolean getSignatureRequired();
        LocalDateTime getReadAt();
        LocalDateTime getSignedAt();
    }

    String FILTER = """
            from Bulletin b left join BulletinRecipient r on r.bulletin = b and r.employeeId = :employeeId
            where ((:sent = false and r.id is not null and b.withdrawnAt is null
                     and (:state = 'all' or (:state = 'unread' and r.readAt is null)
                          or (:state = 'pending' and b.signatureRequired = true and r.signedAt is null)
                          or (:state = 'signed' and r.signedAt is not null)))
                or (:sent = true and b.publisherId = :employeeId and (:state = 'all'
                    or (:state = 'active' and b.withdrawnAt is null)
                    or (:state = 'withdrawn' and b.withdrawnAt is not null))))
              and (:kind = 'all' or b.kind = :kind)
            """ + MATCH;

    String COLUMNS = """
            select b.id as id, b.kind as kind, b.title as title, b.publisherName as publisherName,
                   b.audience as audience, b.publishedAt as publishedAt, b.withdrawnAt as withdrawnAt,
                   b.signatureRequired as signatureRequired, r.readAt as readAt, r.signedAt as signedAt
            """;

    @Query(COLUMNS + RECEIVED + " and b.id in :ids")
    List<Row> receivedByIds(Long employeeId, List<Long> ids);

    @Query(value = COLUMNS + FILTER + " order by b.publishedAt desc, b.id desc", countQuery = "select count(b) " + FILTER)
    Page<Row> list(Long employeeId, boolean sent, String kind, String state, String term, Pageable pageable);

    boolean existsByPublisherIdAndSubmissionId(Long publisherId, String submissionId);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select b from Bulletin b where b.id = :id")
    Optional<Bulletin> forReading(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Bulletin b where b.id = :id")
    Optional<Bulletin> forWithdrawal(Long id);

    interface DepartmentChoice {
        Long getId();
        String getName();
        long getRevision();
        long getMembers();
        default String getKey() { return getId() + "/" + getRevision(); }
    }

    @Query("""
            select d.id as id, d.name as name, d.revision as revision, count(e.id) as members
            from Department d left join Employee e on e.department = d and e.enabled = true
            group by d.id, d.name, d.revision order by d.id
            """)
    List<DepartmentChoice> choices();

    interface Target {
        Long getId();
        String getName();
        String getEmployeeNo();
        Long getDepartmentId();
        long getDepartmentRevision();
        String getDepartmentName();
    }

    @Query("""
            select e.id as id, e.fullName as name, e.employeeNo as employeeNo, e.department.name as departmentName,
                   e.department.id as departmentId, e.department.revision as departmentRevision
            from Employee e where e.enabled = true and e.department.id in :departments
            order by e.id
            """)
    List<Target> audience(List<Long> departments);

    @Modifying(flushAutomatically = true)
    @Query(value = """
            insert into bulletin_recipients (bulletin_id, employee_id, employee_name, employee_no, department_name)
            select :id, e.id, e.full_name, e.employee_no, d.name
            from employees e join departments d on d.id = e.department_id
            where e.enabled = true order by e.id
            """, nativeQuery = true)
    int snapshotEveryone(Long id);

    // 通知严格使用已冻结的名单和原文发布时间，不再次查询在职人员，也不依赖数据库会话时区。
    @Modifying(flushAutomatically = true)
    @Query(value = """
            insert into notifications (recipient_id, title, content, type, source_type, source_id, link, is_read, created_at)
            select r.employee_id, :title, :content, 'SYSTEM', 'BULLETIN', r.bulletin_id, :link, false, b.published_at
            from bulletin_recipients r join bulletins b on b.id = r.bulletin_id
            where r.bulletin_id = :id order by r.employee_id
            """, nativeQuery = true)
    int notifyRecipients(Long id, String title, String content, String link);

    @Modifying
    @Query("update Notification n set n.read = true where n.sourceType = 'BULLETIN' and n.sourceId = :id and n.recipient.id = :actor and n.read = false")
    int readNotice(Long id, Long actor);

    @Modifying
    @Query("""
            update Notification n set n.read = true, n.link = null, n.title = :title,
                n.content = '原文已撤回，无需继续签收。', n.type = com.example.flowoa.domain.NotificationType.SYSTEM
            where n.sourceType = 'BULLETIN' and n.sourceId = :id
            """)
    void closeNotices(Long id, String title);
}
