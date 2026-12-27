package com.example.flowoa.web;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriUtils;

import com.example.flowoa.domain.WorkTask;
import com.example.flowoa.domain.WorkTaskLog;
import com.example.flowoa.dto.WorkTaskForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.TaskBoardService;
import com.example.flowoa.service.WorkTaskService;
import com.example.flowoa.service.WorkTaskSources;

@Controller
@RequestMapping("/tasks")
public class WorkTaskController {
    private final WorkTaskService tasks;
    private final WorkTaskSources sources;
    private final TaskBoardService boardService;

    public WorkTaskController(WorkTaskService tasks, WorkTaskSources sources, TaskBoardService boardService) {
        this.tasks = tasks;
        this.sources = sources;
        this.boardService = boardService;
    }

    public record Filter(String key, String label) {}

    private static final List<Filter> FILTERS = List.of(new Filter("active", "未完成"), new Filter("open", "待开始"),
            new Filter("doing", "进行中"), new Filter("review", "待验收"),
            new Filter("done", "已完成"), new Filter("cancelled", "已取消"));

    // 只传递白名单内的筛选字段。列表页码与详情中的进展页码独立，不接收任意返回地址。
    public record Selection(String scope, String state, String due, String keyword, Integer listPage,
                            String view, String lanes) {
        private static final String FIRST = "0.0.0.0";

        public Selection {
            if (!"created".equals(scope) && !"collaborating".equals(scope)) scope = "mine";
            view = "board".equals(view) ? "board" : "list";
            if (lanes == null || !lanes.matches("[0-9]{1,6}([.][0-9]{1,6}){3}")) lanes = FIRST;
            if ("late".equals(state)) due = "late"; // 兼容旧版逾期筛选链接
            String selected = state;
            if (FILTERS.stream().noneMatch(f -> f.key().equals(selected))) state = "active";
            if (due == null || !Set.of("today", "week", "late").contains(due)) due = "all";
            if ("late".equals(due) && ("done".equals(state) || "cancelled".equals(state))) {
                if ("board".equals(view)) state = "active";
                else due = "all";
            }
            keyword = keyword == null ? "" : keyword.strip();
            if (keyword.codePointCount(0, keyword.length()) > 120) {
                keyword = keyword.substring(0, keyword.offsetByCodePoints(0, 120));
            }
            if (listPage != null) listPage = Math.clamp(listPage, 0, 1000000);
        }

        public boolean board() {
            return "board".equals(view);
        }

        public boolean filtered() {
            return (!board() && !"active".equals(state)) || !"all".equals(due) || !keyword.isEmpty();
        }

        private String params() {
            return "?scope=" + scope + "&state=" + state + "&due=" + due
                    + "&keyword=" + UriUtils.encode(keyword, StandardCharsets.UTF_8)
                    + (board() ? "&view=board" + (FIRST.equals(lanes) ? "" : "&lanes=" + lanes) : "");
        }

        public List<Integer> lanePages() {
            return Arrays.stream(lanes.split("[.]")).map(Integer::valueOf).toList();
        }

        public String lanePath(int index, int page) {
            var numbers = lanes.split("[.]");
            numbers[index] = Integer.toString(page);
            return new Selection(scope, state, due, keyword, 0, view, String.join(".", numbers)).listPath();
        }

        public String listPath() {
            return "/tasks" + params() + (board() || listPage == null ? "" : "&page=" + listPage);
        }

        private String editorParams() {
            if (board()) return params();
            if (listPage == null || (listPage == 0 && "mine".equals(scope) && !filtered())) return "";
            return params() + "&listPage=" + listPage;
        }

        public String newPath() {
            return "/tasks/new" + editorParams();
        }

        public String createPath() {
            return "/tasks" + editorParams();
        }

        public String detailPath(Long id) {
            return "/tasks/" + id + (listPage == null && !board() ? "" : params() + "&listPage=" + (listPage == null ? 0 : listPage));
        }
    }

    public record BoardDecision(WorkTask task, String operation, String note, boolean retry,
                                String message, WorkTaskLog latest) {}

    // 失败后重新核对权限和进展。只在本次响应中回显草稿，重试仍须提交用户核对过的版本。
    private BoardDecision decision(Long actor, Long id, long revision, String operation, String note, String error) {
        var detail = tasks.detail(actor, id, 0);
        var task = detail.task();
        boolean retry = "return".equals(operation) ? detail.supervisor() && task.isReview()
                : detail.mine() && task.isEditable() && task.isReviewRequired()
                && detail.completedCount() == detail.subtasks().size();
        boolean stale = revision != task.getRevision();
        var message = !retry ? "任务已变更，无法继续提交。可复制下方内容。" :
                stale ? "任务有更新，请核对最新进展后重新提交。" : error;
        var latest = stale ? detail.history().stream().findFirst().orElse(null) : null;
        return new BoardDecision(task, operation, note, retry, message, latest);
    }

    @GetMapping
    public String list(@AuthenticationPrincipal OaUserDetails user, Model model,
                       @ModelAttribute("selection") Selection selection,
                       @RequestParam(defaultValue = "0") int page) {
        model.addAttribute("today", LocalDate.now());
        if (selection.board()) {
            var board = boardService.board(user.getId(), selection.scope(), selection.due(),
                    selection.keyword(), selection.lanePages());
            var positions = board.lanes().stream().map(lane -> String.valueOf(lane.items().getNumber())).toList();
            model.addAttribute("board", board);
            model.addAttribute("selection", new Selection(selection.scope(), selection.state(), selection.due(),
                    selection.keyword(), 0, "board", String.join(".", positions)));
            model.addAttribute("total", board.total());
        } else {
            var items = boardService.list(user.getId(), selection.scope(), selection.state(),
                    selection.due(), selection.keyword(), page);
            if (items.isEmpty() && items.getTotalPages() > 0) {
                items = boardService.list(user.getId(), selection.scope(), selection.state(), selection.due(),
                        selection.keyword(), items.getTotalPages() - 1);
            }
            model.addAttribute("items", items);
            model.addAttribute("pages", PageSupport.numbers(items));
            model.addAttribute("filters", FILTERS);
            model.addAttribute("selection", new Selection(selection.scope(), selection.state(), selection.due(),
                    selection.keyword(), items.getNumber(), "list", null));
            model.addAttribute("total", items.getTotalElements());
        }
        return "tasks/list";
    }

    @GetMapping("/new")
    public String editor(@AuthenticationPrincipal OaUserDetails user, Model model,
                         @ModelAttribute("selection") Selection selection, @RequestParam(required = false) LocalDate date,
                         @RequestParam(required = false) Long meetingId, @RequestParam(required = false) Long messageId,
                         @RequestParam(required = false) Long applicationId) {
        var form = new WorkTaskForm();
        form.setClientId(UUID.randomUUID().toString());
        form.setAssigneeId(user.getId());
        form.setMeetingId(meetingId);
        form.setMessageId(messageId);
        form.setApplicationId(applicationId);
        var now = LocalDateTime.now();
        var day = date != null && !date.isBefore(now.toLocalDate()) ? date : now.toLocalDate().plusDays(1);
        var due = day.atTime(18, 0);
        if (!due.isAfter(now)) due = now.plusHours(1).withSecond(0).withNano(0);
        form.setDueDate(due.toLocalDate().toString());
        form.setDueTime(due.toLocalTime().toString());
        var editor = sources.editor(user.getId(), form);
        form.setTitle(editor.origin().suggestion());
        model.addAttribute("form", form);
        return render(editor, model);
    }

    private String render(WorkTaskSources.Editor editor, Model model) {
        model.addAttribute("origin", editor.origin());
        model.addAttribute("people", editor.people());
        return "tasks/form";
    }

    @PostMapping
    public String create(@AuthenticationPrincipal OaUserDetails user, @ModelAttribute("form") WorkTaskForm form,
                         BindingResult binding, @ModelAttribute("selection") Selection selection,
                         Model model, RedirectAttributes flash) {
        if (binding.hasErrors()) throw new BusinessException("请检查负责人和任务来源");
        try {
            Long id = tasks.create(user.getId(), form);
            flash.addFlashAttribute("success", "任务已创建");
            return "redirect:" + selection.detailPath(id);
        } catch (BusinessException ex) {
            model.addAttribute("error", ex.getMessage());
            return render(sources.editor(user.getId(), form), model);
        }
    }

    @GetMapping("/{id}")
    public String detail(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id,
                         @ModelAttribute("selection") Selection selection,
                         @RequestParam(defaultValue = "0") int page, Model model) {
        return renderDetail(tasks.detail(user.getId(), id, page), model);
    }

    private String renderDetail(WorkTaskService.Detail detail, Model model) {
        var task = detail.task();
        var form = new WorkTaskForm();
        form.setTitle(task.getTitle());
        form.setDetails(task.getDetails());
        form.setAssigneeId(task.getAssignee().getId());
        form.setDueDate(task.getDueAt().toLocalDate().toString());
        form.setDueTime(task.getDueAt().toLocalTime().toString());
        form.setCollaboratorIds(detail.collaborators().stream().map(person -> person.id()).toList());
        form.setReviewRequired(task.isReviewRequired());
        form.setApplicationId(task.getApplicationId());
        model.addAttribute("form", form);
        model.addAttribute("task", task);
        model.addAttribute("detail", detail);
        model.addAttribute("origin", detail.origin());
        model.addAttribute("taskFlow", detail.flow());
        model.addAttribute("flowHistory", detail.flow().reversed());
        model.addAttribute("people", detail.people());
        model.addAttribute("pages", PageSupport.numbers(detail.history()));
        return "tasks/detail";
    }

    @PostMapping("/{id}")
    public String change(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id,
                         @RequestParam long revision, @RequestParam String operation,
                         @RequestParam(defaultValue = "") String note, WorkTaskForm form,
                         @RequestParam(defaultValue = "false") boolean fromBoard,
                         @ModelAttribute("selection") Selection selection, Model model, RedirectAttributes flash) {
        boolean board = fromBoard && selection.board();
        try {
            tasks.change(user.getId(), id, revision, operation, note, form);
        } catch (BusinessException ex) {
            if (board) {
                if ("return".equals(operation) || ("complete".equals(operation) && !note.isBlank())) {
                    model.addAttribute("decision", decision(user.getId(), id, revision, operation, note, ex.getMessage()));
                    return list(user, model, selection, 0);
                }
                flash.addFlashAttribute("error", ex.getMessage());
                return "redirect:" + selection.listPath();
            }
            // 重新校验当前成员。任务已转交或成员被移除后，不回显无权访问的任务内容。
            var detail = tasks.detail(user.getId(), id, 0);
            var task = detail.task();
            boolean stale = revision != task.getRevision();
            String view = renderDetail(detail, model);
            if ("comment".equals(operation)) {
                model.addAttribute("progressDraft", note);
                model.addAttribute("progressError", task.isActive()
                        ? stale ? "任务有更新，请核对最新进展后重新提交。" : ex.getMessage()
                        : "任务已结束，以下内容未提交，可复制保存。");
                return view;
            }
            String dialog = null;
            if (("edit".equals(operation) || "update".equals(operation)) && detail.supervisor() && task.isEditable()) {
                var draft = (WorkTaskForm) model.getAttribute("form");
                if ("update".equals(operation)) {
                    draft = form;
                    draft.setApplicationId(task.getApplicationId());
                    model.addAttribute("form", draft);
                    if (detail.origin().allowed() == null) {
                        model.addAttribute("people", sources.choices(detail.origin(), draft.getAssigneeId(),
                                draft.getCollaboratorIds()));
                    }
                } else {
                    draft.setTitle(form.getTitle());
                    draft.setDetails(form.getDetails());
                }
                dialog = "taskEditor";
            } else if (("addSubtask".equals(operation) || "updateSubtask".equals(operation))
                    && task.isEditable() && (detail.mine() || detail.supervisor())) {
                model.addAttribute("subtaskDraft", form);
                dialog = "subtaskEditor";
            } else if ("return".equals(operation) && detail.supervisor() && task.isReview()) {
                model.addAttribute("decisionDraft", note);
                dialog = "returnTask";
            } else if ("complete".equals(operation) && detail.mine() && task.isEditable() && task.isReviewRequired()) {
                model.addAttribute("decisionDraft", note);
                dialog = "submitReview";
            }
            if (dialog == null) {
                model.addAttribute("error", ex.getMessage());
            } else {
                model.addAttribute("openDialog", dialog);
                model.addAttribute("dialogError", ex.getMessage());
                model.addAttribute("stale", stale);
            }
            return view;
        }
        flash.addFlashAttribute("success", switch (operation) {
            case "accept" -> "验收通过";
            case "return" -> "已退回修改";
            case "addSubtask" -> "已添加子任务";
            case "updateSubtask" -> "子任务已更新";
            case "deleteSubtask" -> "已删除子任务";
            case "comment" -> "已更新进展";
            default -> "任务已更新";
        });
        return "redirect:" + (board ? selection.listPath() : selection.detailPath(id));
    }
}
