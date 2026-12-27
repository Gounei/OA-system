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
    String VISIBLE = " from WorkTask w where (w.assignee.id = :employeeId or w.creator.id = :employeeId or "
            + COLLABORATOR + ") ";
    // 同一人即使有多个未完成子项，也只显示一条父任务。验收阶段只提醒创建人。
    String PENDING = " from WorkTask w where ((w.status = 'REVIEW' and w.creator.id = :employeeId) "
            + "or (w.status in ('OPEN','DOING') and (w.assignee.id = :employeeId "
            + "or (exists (select s.id from WorkSubtask s where s.task = w and s.assignee.id = :employeeId "
            + "and s.done = false) and (w.creator.id = :employeeId or " + COLLABORATOR + "))))) ";
    String MATCH = " and lower(w.title) like :term escape '!' ";
    String ASSIGNED = "w.assignee.id = :employeeId and w.creator.id <> :employeeId";

    Optional<WorkTask> findByCreatorIdAndClientId(Long creator, String clientId);

    @EntityGraph(attributePaths = "assignee")
    @Query("select w" + VISIBLE + "and w.meetingId = :id order by w.dueAt, w.id")
    List<WorkTask> actions(Long id, Long employeeId);

    @Query("select w" + PENDING + "and w.dueAt >= :start and w.dueAt < :end")
    List<WorkTask> deadlines(Long employeeId, LocalDateTime start, LocalDateTime end);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from WorkTask w where w.status in ('OPEN','DOING','REVIEW') and ((" + ASSIGNED + ") "
            + "or (w.creator.id = :employeeId and (w.assignee.id <> :employeeId or w.collaborators is not empty)) "
            + "or " + COLLABORATOR + ") order by w.id")
    List<WorkTask> lockAffected(Long employeeId);

    @Override
    @EntityGraph(attributePaths = {"creator", "assignee", "collaborators"})
    Optional<WorkTask> findById(Long id);

    interface Participants {
        Long getCreator();
        Long getAssignee();
    }

    @Query("select w.creator.id as creator, w.assignee.id as assignee" + VISIBLE + "and w.id = :id")
    Optional<Participants> participants(Long id, Long employeeId);

    @Query("select c.id from WorkTask w join w.collaborators c where w.id = :id")
    List<Long> collaboratorIds(Long id);

    @Query("select count(w) from WorkTask w where w.status in ('OPEN','DOING','REVIEW') and " + ASSIGNED)
    long countReturning(Long employeeId);
}
