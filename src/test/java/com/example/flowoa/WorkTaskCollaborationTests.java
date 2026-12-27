package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.domain.WorkTask;
import com.example.flowoa.dto.EmployeeChoice;
import com.example.flowoa.dto.EventForm;
import com.example.flowoa.dto.WorkTaskForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.NotificationRepository;
import com.example.flowoa.repository.WorkTaskRepository;
import com.example.flowoa.service.ChatService;
import com.example.flowoa.service.EmployeeService;
import com.example.flowoa.service.EventService;
import com.example.flowoa.service.WorkTaskService;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:task-team;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
class WorkTaskCollaborationTests {
    @Autowired private WorkTaskService tasks;
    @Autowired private WorkTaskRepository records;
    @Autowired private EmployeeRepository employees;
    @Autowired private EmployeeService people;
    @Autowired private NotificationRepository notifications;
    @Autowired private ChatService messages;
    @Autowired private EventService calendar;

    private Long creator, owner, helper, other, admin;

    @BeforeEach
    void actors() {
        creator = person("zhangwei");
        owner = person("wangfang");
        helper = person("finance");
        other = person("hr");
        admin = person("admin");
    }

    private Long person(String username) {
        return employees.findByUsername(username).orElseThrow().getId();
    }

    private WorkTaskForm plan() {
        var form = new WorkTaskForm();
        form.setClientId(UUID.randomUUID().toString());
        form.setAssigneeId(owner);
        form.setTitle("确认本季度交付清单");
        form.setDueDate(LocalDate.now().plusDays(5).toString());
        form.setDueTime("16:30");
        form.setCollaboratorIds(List.of(helper, other, helper, owner, creator));
        form.setReviewRequired(true);
        return form;
    }

    private WorkTask current(Long id) {
        records.flush();
        return records.findById(id).orElseThrow();
    }

    private void act(Long user, Long id, String action, String note, WorkTaskForm form) {
        tasks.change(user, id, current(id).getRevision(), action, note, form);
    }

    private WorkTaskForm subtask(Long id, Long member) {
        var part = new WorkTaskForm();
        part.setSubtaskTitle("确认收货凭证");
        part.setSubtaskAssigneeId(member);
        act(owner, id, "addSubtask", "", part);
        part.setSubtaskId(tasks.detail(owner, id, 0).subtasks().getLast().id());
        return part;
    }

    @Test
    void collaborationAndAcceptanceRequireCurrentRolesAndAFinishedChecklist() {
        var id = tasks.create(creator, plan());
        var view = tasks.detail(helper, id, 0);
        assertThat(view.collaborator()).isTrue();
        assertThat(view.collaborators()).extracting(WorkTaskService.Member::id).containsExactlyInAnyOrder(helper, other);
        assertThat(view.members()).hasSize(4);
        assertThatThrownBy(() -> tasks.detail(admin, id, 0)).isInstanceOf(BusinessException.class);
        act(helper, id, "comment", "已核对产品范围", null);
        assertThatThrownBy(() -> act(helper, id, "complete", "", null)).isInstanceOf(BusinessException.class);
        var part = subtask(id, helper);
        assertThatThrownBy(() -> act(other, id, "toggleSubtask", "", part)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> act(helper, id, "deleteSubtask", "", part)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> act(owner, id, "complete", "", null)).hasMessageContaining("子任务");
        act(helper, id, "toggleSubtask", "", part);
        assertThat(tasks.detail(owner, id, 0).completedCount()).isOne();
        act(owner, id, "complete", "请验收", null);
        assertThat(current(id).getStatus()).isEqualTo("REVIEW");
        assertThatThrownBy(() -> act(helper, id, "toggleSubtask", "", part)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> act(owner, id, "accept", "", null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> act(creator, id, "return", "  ", null)).hasMessageContaining("退回原因");
        act(creator, id, "return", "补交签章", null);
        assertThat(current(id).getStatus()).isEqualTo("DOING");
        act(owner, id, "complete", "签章已齐", null);
        act(creator, id, "accept", "同意", null);
        var done = tasks.detail(helper, id, 0);
        assertThat(done.task().getStatus()).isEqualTo("DONE");
        assertThat(done.flow()).extracting(WorkTaskService.FlowStep::kind)
                .containsExactly("create", "review", "return", "review", "accept");
        assertThat(done.flow().get(2).note()).isEqualTo("补交签章");
    }

    @Test
    void onlyManagersCanEditOpenSubtasksAndReassignmentMovesTheTogglePermission() {
        var id = tasks.create(creator, plan());
        var another = tasks.create(creator, plan());
        var part = subtask(id, helper);
        var original = current(id).getRevision();
        assertThatThrownBy(() -> act(owner, id, "updateSubtask", "", part)).hasMessageContaining("没有变化");
        part.setSubtaskTitle("核对采购签收单");
        assertThatThrownBy(() -> act(helper, id, "updateSubtask", "", part)).hasMessageContaining("无权");
        assertThatThrownBy(() -> act(owner, another, "updateSubtask", "", part)).isInstanceOf(BusinessException.class);
        part.setSubtaskAssigneeId(admin);
        assertThatThrownBy(() -> act(owner, id, "updateSubtask", "", part)).hasMessageContaining("任务成员");
        assertThat(current(id).getRevision()).isEqualTo(original);

        part.setSubtaskAssigneeId(other);
        act(creator, id, "updateSubtask", "", part);
        var assigned = tasks.detail(other, id, 0);
        assertThat(assigned.subtasks()).singleElement().satisfies(item -> {
            assertThat(item.title()).isEqualTo(part.getSubtaskTitle());
            assertThat(item.assigneeId()).isEqualTo(other);
            assertThat(item.canToggle()).isTrue();
        });
        assertThat(assigned.history().getContent().getFirst().getNote()).contains("确认收货凭证", "核对采购签收单");
        assertThatThrownBy(() -> act(helper, id, "toggleSubtask", "", part)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> tasks.change(owner, id, original, "updateSubtask", "", part)).hasMessageContaining("已更新");
        act(other, id, "toggleSubtask", "", part);
        part.setSubtaskTitle("归档签收单");
        assertThatThrownBy(() -> act(owner, id, "updateSubtask", "", part)).hasMessageContaining("重开");
        act(other, id, "toggleSubtask", "", part);
        act(owner, id, "updateSubtask", "", part);
        assertThat(tasks.detail(owner, id, 0).subtasks().getFirst().title()).isEqualTo("归档签收单");
    }

    @Test
    void checklistIdsCannotCrossTasksAndRemovedParticipantsCannotUseOldLinks() {
        var id = tasks.create(creator, plan());
        var second = tasks.create(creator, plan());
        var part = subtask(id, helper);
        assertThatThrownBy(() -> act(owner, second, "toggleSubtask", "", part)).isInstanceOf(BusinessException.class);
        part.setSubtaskAssigneeId(admin);
        assertThatThrownBy(() -> act(owner, id, "addSubtask", "", part)).hasMessageContaining("成员");

        var change = plan();
        change.setCollaboratorIds(List.of());
        change.setTitle("变更后的项目名称");
        change.setAssigneeId(other);
        change.setDueTime("15:00");
        long old = current(id).getRevision();
        act(creator, id, "update", "", change);
        var updated = tasks.detail(other, id, 0);
        assertThat(updated.task().getTitle()).isEqualTo(change.getTitle());
        assertThat(updated.task().getDueAt().getHour()).isEqualTo(15);
        assertThat(updated.task().getStatus()).isEqualTo("OPEN");
        assertThat(updated.flow().getLast().kind()).isEqualTo("transfer");
        assertThat(updated.flow().getLast().note()).contains(" → ").doesNotContain(change.getTitle());
        assertThat(updated.history().getContent().getFirst().getNote()).contains(change.getTitle());
        assertThat(updated.subtasks()).singleElement().satisfies(item -> assertThat(item.assigneeId()).isEqualTo(other));
        assertThatThrownBy(() -> tasks.change(creator, id, old, "update", "", plan())).hasMessageContaining("已更新");
        for (Long removed : List.of(helper, owner)) {
            assertThatThrownBy(() -> tasks.detail(removed, id, 0)).isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> act(removed, id, "comment", "旧链接", null)).isInstanceOf(BusinessException.class);
            assertThat(notifications.findByLinkAndType("/tasks/" + id, NotificationType.SYSTEM))
                    .noneMatch(n -> n.getRecipient().getId().equals(removed));
        }
        act(other, id, "deleteSubtask", "", part);
        assertThat(tasks.detail(other, id, 0).subtasks()).isEmpty();
    }

    @Test
    void privateOriginsAndInvalidEditsCannotInviteThirdPartiesOrPartiallyUpdate() {
        var form = plan();
        form.setMessageId(messages.send(creator, owner, "合同确认", UUID.randomUUID().toString()));
        assertThatThrownBy(() -> tasks.create(creator, form)).isInstanceOf(BusinessException.class);
        form.setCollaboratorIds(List.of());
        var id = tasks.create(creator, form);
        var edit = plan();
        edit.setTitle("待确认合同交接人");
        long old = current(id).getRevision();
        assertThatThrownBy(() -> act(creator, id, "update", "", edit)).isInstanceOf(BusinessException.class);
        assertThat(current(id).getRevision()).isEqualTo(old);
        assertThat(current(id).getTitle()).isEqualTo(form.getTitle());
        assertThatThrownBy(() -> tasks.detail(helper, id, 0)).isInstanceOf(BusinessException.class);
        form.setAssigneeId(creator);
        act(creator, id, "update", "", form);
        assertThat(current(id).isReviewRequired()).isFalse();
        act(creator, id, "complete", "", null);
        assertThat(current(id).getStatus()).isEqualTo("DONE");
    }

    @Test
    @Transactional
    void formerGuestsCanRemainOnExistingWorkButCannotBeInvitedAgain() {
        var form = plan();
        var meeting = new EventForm();
        meeting.setMeeting(true);
        meeting.setTitle("交付评审");
        meeting.setGuestIds(List.of(owner, helper, other));
        var day = LocalDate.parse(form.getDueDate());
        meeting.setStartDate(day);
        meeting.setEndDate(day);
        meeting.setStartTime("09:00");
        meeting.setEndTime("09:30");
        meeting.setLocation("线上会议");
        var event = calendar.save(creator, null, meeting);
        form.setMeetingId(event);
        form.setCollaboratorIds(List.of(helper));
        var id = tasks.create(creator, form);
        calendar.respond(event, helper, calendar.detail(event, creator).event().getRevision(), "DECLINED");
        assertThat(tasks.detail(helper, id, 0).origin().url()).isNull();
        var edit = tasks.detail(creator, id, 0);
        assertThat(edit.origin().allowed()).doesNotContain(helper);
        assertThat(edit.people()).extracting(EmployeeChoice::id).contains(helper);
        form.setCollaboratorIds(List.of(helper, other));
        act(creator, id, "update", "", form);
        form.setCollaboratorIds(List.of(other));
        act(creator, id, "update", "", form);
        assertThatThrownBy(() -> tasks.detail(helper, id, 0)).isInstanceOf(BusinessException.class);
        form.setCollaboratorIds(List.of(helper, other));
        assertThatThrownBy(() -> act(creator, id, "update", "", form)).hasMessageContaining("协作人");
    }

    @Test
    @Transactional
    void disableReviewerPreservesReviewAndReassignsTheirOpenSubtasks() {
        var before = people.handoverPreview(creator, admin).reviews();
        var first = tasks.create(creator, plan());
        var second = tasks.create(creator, plan());
        subtask(second, creator);
        act(owner, first, "complete", "", null);
        assertThat(people.handoverPreview(creator, admin).reviews()).isEqualTo(before + 2);
        assertThatThrownBy(() -> people.toggleEnabled(creator, admin)).hasMessageContaining("接手任务");
        assertThatThrownBy(() -> people.toggleEnabled(creator, admin, true, null, owner))
                .hasMessageContaining("负责人和验收人不能相同");
        assertThat(current(first).getSupervisor().getId()).isEqualTo(creator);
        assertThat(current(first).getStatus()).isEqualTo("REVIEW");
        people.toggleEnabled(creator, admin, true, null, helper);
        assertThat(current(first).getStatus()).isEqualTo("REVIEW");
        assertThat(current(first).isReviewRequired()).isTrue();
        assertThat(current(first).getCreator().getId()).isEqualTo(creator);
        assertThat(current(first).getSupervisor().getId()).isEqualTo(helper);
        assertThat(tasks.detail(helper, first, 0).supervisor()).isTrue();
        assertThat(tasks.detail(helper, first, 0).collaborators())
                .extracting(WorkTaskService.Member::id).doesNotContain(helper);
        assertThat(tasks.list(helper, false, "review", "", 0)).extracting(WorkTask::getId).contains(first);
        assertThat(records.deadlines(helper, LocalDate.now().atStartOfDay(), LocalDate.now().plusDays(10).atStartOfDay()))
                .extracting(WorkTask::getId).contains(first);
        assertThat(records.deadlines(creator, LocalDate.now().atStartOfDay(), LocalDate.now().plusDays(10).atStartOfDay()))
                .extracting(WorkTask::getId).doesNotContain(first);
        assertThat(notifications.findByLinkAndType("/tasks/" + first, NotificationType.SYSTEM))
                .noneMatch(n -> n.getRecipient().getId().equals(creator))
                .anyMatch(n -> n.getRecipient().getId().equals(helper) && n.getTitle().startsWith("转交验收"));
        assertThat(tasks.detail(owner, second, 0).subtasks()).singleElement()
                .satisfies(item -> assertThat(item.assigneeId()).isEqualTo(owner));
        assertThatThrownBy(() -> act(owner, first, "accept", "", null)).isInstanceOf(BusinessException.class);
        act(helper, first, "return", "复核", null);
        act(owner, first, "complete", "", null);
        assertThat(current(first).getStatus()).isEqualTo("REVIEW");
        people.toggleEnabled(creator, admin);
        assertThatThrownBy(() -> tasks.detail(creator, first, 0)).isInstanceOf(BusinessException.class);
        act(helper, first, "accept", "", null);
        assertThat(current(first).getStatus()).isEqualTo("DONE");
    }

    @Test
    @Transactional
    void privateTaskReviewCannotBeDelegatedOutsideConversation() {
        var form = plan();
        form.setMessageId(messages.send(creator, owner, "核对合同", UUID.randomUUID().toString()));
        form.setCollaboratorIds(List.of());
        var id = tasks.create(creator, form);
        assertThat(people.handoverPreview(creator, admin).privateTasks()).isEqualTo(1);
        assertThatThrownBy(() -> people.toggleEnabled(creator, admin, true, null, helper))
                .hasMessageContaining("私人来源");
        assertThatThrownBy(() -> tasks.detail(helper, id, 0)).isInstanceOf(BusinessException.class);
        assertThat(current(id).isReviewRequired()).isTrue();
    }

    @Test
    @Transactional
    void disabledCollaboratorsHandOverOpenItemsAndCompletedItemsKeepTheirHistory() {
        var form = plan();
        var teammate = person("lina");
        form.setCollaboratorIds(List.of(teammate));
        var id = tasks.create(creator, form);
        subtask(id, teammate);
        var finished = subtask(id, teammate);
        act(teammate, id, "toggleSubtask", "", finished);

        people.toggleEnabled(teammate, admin);
        var detail = tasks.detail(owner, id, 0);
        assertThat(detail.collaborators()).isEmpty();
        assertThat(detail.subtasks()).extracting(WorkTaskService.Subtask::assigneeId).containsExactly(owner, teammate);
        act(owner, id, "toggleSubtask", "", finished);
        assertThat(tasks.detail(owner, id, 0).subtasks()).allMatch(item -> !item.done() && owner.equals(item.assigneeId()));

        assertThat(people.handoverPreview(owner, admin).shared()).isPositive();
        assertThatThrownBy(() -> people.toggleEnabled(owner, admin, true, null, creator))
                .hasMessageContaining("负责人和验收人不能相同");
        people.toggleEnabled(owner, admin, true, null, helper);
        var transferred = tasks.detail(helper, id, 0);
        assertThat(transferred.task().isReviewRequired()).isTrue();
        assertThat(transferred.mine()).isTrue();
        assertThat(transferred.subtasks()).allMatch(item -> helper.equals(item.assigneeId()));
    }

    @Test
    @Transactional
    void sharedWorkTransfersInsteadOfClosingAndPersonalRemindersRemainIntact() {
        var assigned = tasks.create(creator, plan());
        var shared = plan();
        shared.setAssigneeId(creator);
        var own = tasks.create(creator, shared);
        var personal = plan();
        personal.setAssigneeId(creator);
        personal.setCollaboratorIds(List.of());
        var reminder = tasks.create(creator, personal);
        var preview = people.handoverPreview(creator, admin);
        assertThat(preview.shared()).isEqualTo(1);
        assertThat(preview.reviews()).isPositive();
        assertThat(preview.candidates()).extracting(e -> e.getId()).contains(helper);
        people.toggleEnabled(creator, admin, true, null, helper);
        assertThat(current(own).getStatus()).isEqualTo("OPEN");
        assertThat(current(own).getCreator().getId()).isEqualTo(creator);
        assertThat(current(own).getSupervisor().getId()).isEqualTo(helper);
        assertThat(current(own).getAssignee().getId()).isEqualTo(helper);
        assertThat(tasks.detail(helper, own, 0).flow().getLast().kind()).isEqualTo("transfer");
        assertThat(current(reminder).getStatus()).isEqualTo("OPEN");
        assertThat(current(reminder).getAssignee().getId()).isEqualTo(creator);
        assertThatThrownBy(() -> tasks.detail(helper, reminder, 0)).isInstanceOf(BusinessException.class);
        people.toggleEnabled(owner, admin, true, null, person("lina"));
        assertThat(current(assigned).isReviewRequired()).isTrue();
        act(person("lina"), assigned, "complete", "", null);
        act(helper, assigned, "accept", "", null);
        assertThat(current(assigned).getStatus()).isEqualTo("DONE");
        people.toggleEnabled(creator, admin);
        assertThatThrownBy(() -> act(creator, assigned, "reopen", "", null)).isInstanceOf(BusinessException.class);
    }

    @Test
    void racingAcceptanceDecisionsCreateOnlyOneTransition() throws Exception {
        var id = tasks.create(creator, plan());
        act(owner, id, "complete", "", null);
        long revision = current(id).getRevision();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var barrier = new CyclicBarrier(2);
            var results = List.of("accept", "return").stream().map(action -> pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                try {
                    tasks.change(creator, id, revision, action, "复核结果", null);
                    return true;
                } catch (BusinessException stale) {
                    assertThat(stale).hasMessageContaining("已更新");
                    return false;
                }
            })).toList();
            assertThat(List.of(results.getFirst().get(15, TimeUnit.SECONDS), results.getLast().get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(tasks.detail(owner, id, 0).flow()).hasSize(3);
    }
}
