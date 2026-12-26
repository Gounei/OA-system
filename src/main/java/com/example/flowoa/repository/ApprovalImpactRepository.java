package com.example.flowoa.repository;

import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.TaskStatus;

/** 预检仅需单号、节点和人员编号，不读取申请正文和附件。 */
public interface ApprovalImpactRepository extends Repository<ApprovalTask, Long> {
    interface Step {
        String getNumber();
        Long getDepartmentId();
        Long getApplicantId();
        String getStepName();
        TaskStatus getStatus();
        Long getApproverId();
        Boolean getJoint();
        String getAddPosition();
    }

    @Query("""
            select a.applicationNo as number, a.applicantDepartmentId as departmentId,
                a.applicant.id as applicantId, t.stepName as stepName, t.status as status,
                t.approver.id as approverId, t.jointReview as joint, t.addPosition as addPosition
            from ApprovalTask t join t.application a
            where (:department is null or a.applicantDepartmentId = :department)
              and ((t.approverRole = :role and t.status in :live)
                or (t.status = com.example.flowoa.domain.TaskStatus.APPROVED and exists (
                    select 1 from ApprovalTask n where n.application = a and n.approverRole = :role
                      and n.status in :live)))
            order by a.id, t.stepOrder, t.id
            """)
    List<Step> inFlight(Role role, Long department, List<TaskStatus> live);
}
