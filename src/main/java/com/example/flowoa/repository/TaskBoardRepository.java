package com.example.flowoa.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import com.example.flowoa.domain.WorkTask;

/** 列表和看板使用同一套可见范围，分页前在数据库判断成员身份。 */
public interface TaskBoardRepository extends Repository<WorkTask, Long> {
    @EntityGraph(attributePaths = {"creator", "supervisor", "assignee"})
    @Query("""
        select w from WorkTask w
        where ((:scope = 'mine' and w.assignee.id = :employeeId)
            or (:scope = 'created' and coalesce(w.supervisor.id, w.creator.id) = :employeeId)
            or (:scope = 'collaborating' and exists
                (select c.id from WorkTask linked join linked.collaborators c
                 where linked.id = w.id and c.id = :employeeId)))
            and w.status in :states and (:start is null or w.dueAt >= :start)
            and (:end is null or w.dueAt < :end) and lower(w.title) like :term escape '!'
        """)
    Page<WorkTask> list(Long employeeId, String scope, List<String> states, LocalDateTime start,
                        LocalDateTime end, String term, Pageable page);

    interface Progress {
        Long getTaskId();
        long getTotal();
        long getCompleted();
    }

    @Query("""
        select s.task.id as taskId, count(s) as total,
               sum(case when s.done = true then 1 else 0 end) as completed
        from WorkSubtask s where s.task.id in :visibleIds group by s.task.id
        """)
    List<Progress> progress(Collection<Long> visibleIds);
}
