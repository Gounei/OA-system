package com.example.flowoa.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.example.flowoa.domain.CompanyReadCursor;

public interface CompanyReadCursorRepository extends JpaRepository<CompanyReadCursor, Long> {
    interface Readers {
        long getFirstId();
        long getThrough();
        long getTotal();
    }

    // 已读区间为 [入群后的第一条, 已读游标]。依靠 (sent_at, id) 索引取起点，
    // 只向客户端发送合并后的区间和人数，不暴露个人入职时间或身份。
    @Query(value = """
            select r.first_id as firstId, r.message_id as through, count(*) as total
            from (
                select c.message_id,
                    (select m.id from company_messages m where m.sent_at >= e.created_at
                     order by m.sent_at, m.id limit 1) as first_id
                from company_read_cursors c join employees e on e.id = c.employee_id
                where c.employee_id <> :actor and e.enabled = true
            ) r
            where r.first_id <= r.message_id
            group by r.message_id, r.first_id
            order by r.message_id desc, r.first_id
            """, nativeQuery = true)
    List<Readers> readers(Long actor);
}
