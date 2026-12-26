package com.example.flowoa.repository;

import java.util.Collection;
import java.util.List;
import java.util.Set;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.example.flowoa.domain.ExecutionEntry;

/** 仅投影当前页面需要的办理数量和已处理申请编号，不读取回执或附件。 */
public interface FulfillmentRepository extends Repository<ExecutionEntry, Long> {
    interface LineTotal {
        Long getApplicationId();
        int getLineIndex();
        long getQuantity();
    }

    @Query("""
            select e.applicationId as applicationId, e.lineIndex as lineIndex, sum(e.quantity) as quantity
            from ExecutionEntry e where e.applicationId in :ids
            group by e.applicationId, e.lineIndex
            """)
    List<LineTotal> totals(@Param("ids") Collection<Long> ids);

    @Query("""
            select distinct t.application.id from ApprovalTask t
            where t.application.id in :ids and t.approver.id = :actor
              and t.status in (com.example.flowoa.domain.TaskStatus.APPROVED,
                               com.example.flowoa.domain.TaskStatus.REJECTED,
                               com.example.flowoa.domain.TaskStatus.RETURNED)
            """)
    Set<Long> handled(@Param("ids") Collection<Long> ids, @Param("actor") Long actor);
}
