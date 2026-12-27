package com.example.flowoa.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import com.example.flowoa.domain.WorkTask;

import jakarta.persistence.LockModeType;

public interface WorkTaskRepository extends JpaRepository<WorkTask, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from WorkTask e where e.id = :id")
    Optional<WorkTask> lockById(Long id);

    String COLLABORATOR = "exists (select c.id from WorkTask parent join parent.collaborators c "
            + "where parent.id = w.id and c.id = :employeeId)";
    String SUPERVISOR = "coalesce(w.supervisor.id, w.creator.id)";
    String MANAGED = SUPERVISOR + " = :employeeId";
    String VISIBLE = " from WorkTask w where (w.assignee.id = :employeeId or " + MANAGED + " or "
            + COLLABORATOR + ") ";
    // 同一人即使有多个未完成子项，也只显示一条父任务。验收阶段只提醒当前验收人。
    String PENDING = " from WorkTask w where ((w.status = 'REVIEW' and " + MANAGED + ") "
            + "or (w.status in ('OPEN','DOING') and (w.assignee.id = :employeeId "
            + "or (exists (select s.id from WorkSubtask s where s.task = w and s.assignee.id = :employeeId "
            + "and s.done = false) and (" + MANAGED + " or " + COLLABORATOR + "))))) ";
    String MATCH = " and lower(w.title) like :term escape '!' ";
    String MANAGEMENT = " ("
            + MANAGED + " and (w.assignee.id <> :employeeId or w.collaborators is not empty)) "
            + "or (w.assignee.id = :employeeId and " + SUPERVISOR + " <> :employeeId)";
    String ACTIVE = " where w.status in ('OPEN','DOING','REVIEW') and ";

    Optional<WorkTask> findByCreatorIdAndClientId(Long creator, String clientId);

    @EntityGraph(attributePaths = "assignee")
    @Query("select w" + VISIBLE + "and w.meetingId = :id order by w.dueAt, w.id")
    List<WorkTask> actions(Long id, Long employeeId);

    @Query("select w" + PENDING + "and w.dueAt >= :start and w.dueAt < :end")
    List<WorkTask> deadlines(Long employeeId, LocalDateTime start, LocalDateTime end);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from WorkTask w" + ACTIVE + "(" + MANAGEMENT + " or " + COLLABORATOR + ") order by w.id")
    List<WorkTask> lockAffected(Long employeeId);

    @Override
    @EntityGraph(attributePaths = {"creator", "supervisor", "assignee", "collaborators"})
    Optional<WorkTask> findById(Long id);

    interface Participants {
        Long getSupervisor();
        Long getAssignee();
    }

    @Query("select " + SUPERVISOR + " as supervisor, w.assignee.id as assignee" + VISIBLE + "and w.id = :id")
    Optional<Participants> participants(Long id, Long employeeId);

    @Query("select c.id from WorkTask w join w.collaborators c where w.id = :id")
    List<Long> collaboratorIds(Long id);

    interface Impact extends Participants {
        boolean getReview();
        boolean getAvailable();
        boolean getRestricted();
    }

    // 预览不载入任务正文。取交接双方的状态，和实际停用共用相同的分派规则。
    @Query("select " + SUPERVISOR + " as supervisor, w.assignee.id as assignee, "
            + "coalesce(w.reviewRequired, false) as review, coalesce(s.enabled, w.creator.enabled) as available, "
            + "case when w.messageId is not null or w.applicationId is not null then true else false end as restricted "
            + "from WorkTask w left join w.supervisor s" + ACTIVE + "(" + MANAGEMENT + ")")
    List<Impact> impact(Long employeeId);
}
