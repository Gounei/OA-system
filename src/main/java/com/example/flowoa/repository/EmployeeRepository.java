package com.example.flowoa.repository;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;

public interface EmployeeRepository extends JpaRepository<Employee, Long>, JpaSpecificationExecutor<Employee> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Employee e where e.id = :id")
    Optional<Employee> findByIdForUpdate(Long id);

    Optional<Employee> findByUsername(String username);

    boolean existsByUsername(String username);

    boolean existsByUsernameAndIdNot(String username, Long id);

    boolean existsByEmail(String email);

    boolean existsByEmailAndIdNot(String email, Long id);

    List<Employee> findByRoleAndEnabledTrueOrderByIdAsc(Role role);

    List<Employee> findByRoleAndEnabledTrueAndIdNotOrderByIdAsc(Role role, Long id);

    long countByEnabledTrue();

    interface DepartmentCount {
        Long getDepartmentId();
        long getTotal();
    }

    @Query("select e.department.id as departmentId, count(e) as total from Employee e group by e.department.id")
    List<DepartmentCount> countsByDepartment();

    long countByDepartmentId(Long departmentId);

    long countByRoleAndEnabledTrue(Role role);

    List<Employee> findByRoleAndEnabledTrueOrderByFullNameAsc(Role role);

    @Query("select e from Employee e join fetch e.department where e.enabled = true order by e.fullName, e.id")
    List<Employee> directory();
}
