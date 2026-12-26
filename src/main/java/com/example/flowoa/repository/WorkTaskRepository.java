package com.example.flowoa.repository;

import java.util.List;
import java.util.Optional;
import java.time.LocalDateTime;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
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

    String PENDING = " from WorkTask w where w.assignee.id = :employeeId and w.status in ('OPEN','DOING') ";
    String VISIBLE = " from WorkTask w where (w.assignee.id = :employeeId or w.creator.id = :employeeId) ";
    String MATCH = " and lower(w.title) like :term escape '!' ";

    Optional<WorkTask> findByCreatorIdAndClientId(Long creator, String clientId);

    @EntityGraph(attributePaths = {"creator", "assignee"})
    @Query("select w from WorkTask w where "
            + "((:mine = true and w.assignee.id = :employeeId) or (:mine = false and w.creator.id = :employeeId)) "
            + "and w.status in :states and (:start is null or w.dueAt >= :start) "
            + "and (:end is null or w.dueAt < :end)" + MATCH
            + " order by w.dueAt, w.id")
    Page<WorkTask> list(Long employeeId, boolean mine, List<String> states, LocalDateTime start,
                        LocalDateTime end, String term, Pageable page);

    @EntityGraph(attributePaths = "assignee")
    @Query("select w" + VISIBLE + "and w.meetingId = :id order by w.dueAt, w.id")
    List<WorkTask> actions(Long id, Long employeeId);

    @Query("select w" + PENDING + "and w.dueAt >= :start and w.dueAt < :end")
    List<WorkTask> deadlines(Long employeeId, LocalDateTime start, LocalDateTime end);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w" + PENDING + "and w.creator.id <> :employeeId order by w.id")
    List<WorkTask> lockAssigned(Long employeeId);

    @Override
    @EntityGraph(attributePaths = {"creator", "assignee"})
    Optional<WorkTask> findById(Long id);

    interface Participants {
        Long getCreator();
        Long getAssignee();
    }

    @Query("select w.creator.id as creator, w.assignee.id as assignee" + VISIBLE + "and w.id = :id")
    Optional<Participants> participants(Long id, Long employeeId);

    @Query("select count(w)" + PENDING + "and w.creator.id <> :employeeId")
    long countReturning(Long employeeId);
}
