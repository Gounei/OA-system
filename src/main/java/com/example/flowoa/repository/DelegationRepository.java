package com.example.flowoa.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import com.example.flowoa.domain.ApprovalDelegation;
import com.example.flowoa.domain.Department;

public interface DelegationRepository extends JpaRepository<ApprovalDelegation, Long> {
    @Query("""
            select d from Department d join fetch d.manager m join fetch d.delegate e
            where m.enabled = true and e.enabled = true and m.id <> e.id
              and m.role = com.example.flowoa.domain.Role.MANAGER
              and e.role = com.example.flowoa.domain.Role.MANAGER
            order by d.id
            """)
    List<Department> choices();

    // 即使该部门还没有任何规则，也能串行化两个同时创建的请求。
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from Department d where d.id = :id")
    Optional<Department> lockDepartment(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select e.id from Employee e where e.id in :ids and e.enabled = true
              and e.role = com.example.flowoa.domain.Role.MANAGER order by e.id
            """)
    List<Long> lockManagers(List<Long> ids);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from ApprovalDelegation r where r.id = :id")
    Optional<ApprovalDelegation> lockRule(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select r from ApprovalDelegation r where r.departmentId = :department
            and r.revokedAt is null and r.endsAt > :now order by r.id
            """)
    List<ApprovalDelegation> openForDepartment(Long department, LocalDateTime now);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select r from ApprovalDelegation r where (r.managerId = :employee or r.delegateId = :employee)
            and r.revokedAt is null and r.endsAt > :now order by r.id
            """)
    List<ApprovalDelegation> openForEmployee(Long employee, LocalDateTime now);

    @Query("""
            select count(r) > 0 from ApprovalDelegation r where r.departmentId = :department
            and r.managerId = :manager and r.delegateId = :delegate and r.revokedAt is null
            and r.startsAt <= :now and r.endsAt > :now
            """)
    boolean active(Long department, Long manager, Long delegate, LocalDateTime now);

    @Query("""
            select r from ApprovalDelegation r
            order by case when r.revokedAt is not null or r.endsAt <= :now then 2
                          when r.startsAt > :now then 1 else 0 end,
                     case when r.revokedAt is null and r.endsAt > :now then r.startsAt end,
                     r.id desc
            """)
    Page<ApprovalDelegation> history(LocalDateTime now, Pageable pageable);
}
