package com.example.flowoa.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;
import com.example.flowoa.dto.EmployeeChoice;

public interface EmployeeRepository extends JpaRepository<Employee, Long>, JpaSpecificationExecutor<Employee> {

    // 会话检查和人员列表只需要部门名称，避免递归加载负责人、代理及其所在部门。
    @EntityGraph(attributePaths = "department.name")
    Optional<Employee> findSessionById(Long id);

    @Override
    @EntityGraph(attributePaths = "department.name")
    Page<Employee> findAll(Specification<Employee> specification, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Employee e where e.id = :id")
    Optional<Employee> findByIdForUpdate(Long id);

    /** 日程写入和停用使用同一顺序，避免组织者和参与人交叉加锁。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Employee e where e.id in :ids order by e.id")
    List<Employee> lockParticipants(List<Long> ids);

    // 日程保存和终审只读取在职状态。共享锁仍阻止并发停用，且与通知外键的共享锁兼容。
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select e from Employee e where e.id in :ids order by e.id")
    List<Employee> readCalendarParticipants(List<Long> ids);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Employee e where e.id = :applicant or e.username in :names order by e.id")
    List<Employee> lockSealParticipants(Long applicant, Collection<String> names);

    List<Employee> findByUsernameInAndEnabledTrue(Collection<String> names);

    Optional<Employee> findByUsername(String username);

    boolean existsByUsername(String username);

    boolean existsByEmail(String email);

    boolean existsByEmailAndIdNot(String email, Long id);

    List<Employee> findByRoleAndEnabledTrueOrderByIdAsc(Role role);

    long countByEnabledTrue();
    long countByEnabledTrueAndIdIn(List<Long> ids);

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

    String MATCH = """
            (lower(e.fullName) like :term escape '!' or lower(e.employeeNo) like :term escape '!'
               or lower(e.position) like :term escape '!' or lower(e.department.name) like :term escape '!'
               or lower(e.email) like :term escape '!')
            """;
    String DIRECTORY = "select e from Employee e where e.enabled = true and " + MATCH;
    String DIRECTORY_ORDER = " order by e.department.id, e.fullName, e.id";

    @EntityGraph(attributePaths = "department")
    @Query(DIRECTORY + " and (:department is null or e.department.id = :department)" + DIRECTORY_ORDER)
    Page<Employee> colleagues(Long department, String term, Pageable page);

    @EntityGraph(attributePaths = "department")
    @Query(DIRECTORY + " and e.department.id in :departments" + DIRECTORY_ORDER)
    Page<Employee> colleaguesIn(List<Long> departments, String term, Pageable page);

    int PICKER_SIZE = 25;
    String CHOICE = """
            select new com.example.flowoa.dto.EmployeeChoice(e.id, e.fullName, e.employeeNo, e.department.name, e.position)
              from Employee e where e.enabled = true
            """;

    @Query(CHOICE + " and " + MATCH + " and (:dept is null or e.department.id = :dept) and e.id not in :exclude" + DIRECTORY_ORDER)
    Slice<EmployeeChoice> candidates(Long dept, String term, List<Long> exclude, Pageable page);

    @Query(CHOICE + " and " + MATCH + " and e.id in :ids and e.id not in :exclude" + DIRECTORY_ORDER)
    Slice<EmployeeChoice> selectedCandidates(List<Long> ids, String term, List<Long> exclude, Pageable page);

    @Query(CHOICE + " and (:term is null or " + MATCH + ") order by e.fullName, e.id")
    Slice<EmployeeChoice> picker(String term, Pageable page);

    default Slice<EmployeeChoice> firstChoices() {
        return picker(null, PageRequest.of(0, PICKER_SIZE));
    }

    @Query(CHOICE + " and e.id in :ids order by e.fullName, e.id")
    List<EmployeeChoice> choicesFor(Collection<Long> ids);

    @EntityGraph(attributePaths = "department")
    List<Employee> findByEnabledTrueAndIdInAndIdNot(List<Long> ids, Long actor);

    interface Unit {
        Long getId();
        String getName();
    }

    @Query("select distinct e.department.id as id, e.department.name as name from Employee e " +
            "where e.enabled = true and e.id <> :actor order by e.department.id")
    List<Unit> activeUnits(Long actor);

    interface RoleCount {
        Role getRole();
        long getTotal();
    }

    @Query("select e.role as role, count(e) as total from Employee e where e.enabled = true group by e.role")
    List<RoleCount> activeByRole();
}
