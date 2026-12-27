package com.example.flowoa.repository;

import java.time.LocalDateTime;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.TaskStatus;

/** 权限条件同时约束结果与计数。只查询列表字段，不加载正文、附件或账号凭据。 */
public interface WorkspaceSearchRepository extends Repository<ApprovalApplication, Long> {

    interface ApplicationHit {
        Long getId();
        String getTitle();
        String getApplicationNo();
        String getApplicantName();
        ApplicationType getApplicationType();
        ApplicationStatus getApplicationStatus();
    }

    // 对齐 ApplicationService.detail，待办资格复用审批队列条件，历史节点只认实际经办人。
    String APPLICATIONS = """
            from ApprovalApplication a
            where (lower(a.title) like :term escape '!' or lower(a.applicationNo) like :term escape '!'
                or lower(a.applicantName) like :term escape '!')
            and (:privileged = true or a.applicant.id = :employeeId
                or (a.status = com.example.flowoa.domain.ApplicationStatus.APPROVED
                    and (a.executionOwnerId = :employeeId or (a.executionOwnerId is null and :custodian = true
                         and a.type = com.example.flowoa.domain.ApplicationType.SEAL)))
                or exists (select h.id from ApprovalTask h where h.application = a
                    and h.approver.id = :employeeId and h.status in (
                        com.example.flowoa.domain.TaskStatus.APPROVED,
                        com.example.flowoa.domain.TaskStatus.REJECTED,
                        com.example.flowoa.domain.TaskStatus.RETURNED))
                or exists (select t.id """ + " " + ApprovalTaskRepository.ELIGIBLE + " and t.application = a))";

    @Query(value = """
            select a.id as id, a.title as title, a.applicationNo as applicationNo,
                   a.applicantName as applicantName, a.type as applicationType, a.status as applicationStatus
            """ + APPLICATIONS + " order by a.createdAt desc, a.id desc",
            countQuery = "select count(a) " + APPLICATIONS)
    Page<ApplicationHit> applications(String term, Long employeeId, Role role, TaskStatus status,
                                      boolean privileged, boolean custodian, Pageable page);

    interface PersonHit {
        Long getId();
        String getFullName();
        String getDepartmentName();
        String getPosition();
        String getEmail();
    }

    @Query("""
            select e.id as id, e.fullName as fullName, e.department.name as departmentName,
                   e.position as position, e.email as email
            from Employee e where e.enabled = true
              and (lower(e.fullName) like :term escape '!' or lower(e.employeeNo) like :term escape '!'
                or lower(e.position) like :term escape '!' or lower(e.department.name) like :term escape '!'
                or lower(e.email) like :term escape '!')
            order by e.fullName, e.id
            """)
    Page<PersonHit> people(String term, Pageable page);

    interface EventHit {
        Long getId();
        String getTitle();
        LocalDateTime getStartsAt();
        boolean getAllDay();
        boolean getMeeting();
        String getVenue();
    }

    // 与 CalendarEventRepository.visible 保持一致，管理员也不能查看他人的私人日程。
    String EVENTS = """
            from CalendarEvent e left join e.room r
            where e.cancelled = false and (e.organizer.id = :person or exists (
                select i.id from MeetingInvite i where i.event = e and i.employee.id = :person
                and i.response <> 'DECLINED'))
            and (lower(e.title) like :term escape '!' or lower(coalesce(r.name, e.location)) like :term escape '!')
            """;

    @Query(value = """
            select e.id as id, e.title as title, e.startsAt as startsAt, e.allDay as allDay,
                   e.meeting as meeting, coalesce(r.name, e.location) as venue
            """ + EVENTS + " order by e.startsAt desc, e.id desc",
            countQuery = "select count(e) " + EVENTS)
    Page<EventHit> events(String term, Long person, Pageable page);

    interface CollaborationHit {
        Long getId();
        String getTitle();
        String getPerson();
        LocalDateTime getTime();
        String getCategory();
    }

    @Query(value = "select w.id as id, w.title as title, w.assignee.fullName as person, "
            + "w.dueAt as time, w.status as category " + WorkTaskRepository.VISIBLE + WorkTaskRepository.MATCH
            + " order by w.updatedAt desc, w.id desc",
            countQuery = "select count(w)" + WorkTaskRepository.VISIBLE + WorkTaskRepository.MATCH)
    Page<CollaborationHit> tasks(String term, Long employeeId, Pageable page);

    @Query(value = "select b.id as id, b.title as title, b.publisherName as person, "
            + "b.publishedAt as time, b.kind as category " + BulletinRepository.VISIBLE + BulletinRepository.MATCH
            + " order by b.publishedAt desc, b.id desc",
            countQuery = "select count(b) " + BulletinRepository.VISIBLE + BulletinRepository.MATCH)
    Page<CollaborationHit> bulletins(String term, Long employeeId, Pageable page);
}
