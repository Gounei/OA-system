package com.example.flowoa.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.WorkTask;
import com.example.flowoa.repository.TaskBoardRepository;
import com.example.flowoa.repository.TaskBoardRepository.Progress;

@Service
@Transactional(readOnly = true)
public class TaskBoardService {
    private static final int LIST_SIZE = 12;
    private static final int LANE_SIZE = 8;
    private static final Sort DUE_FIRST = Sort.by("dueAt", "id");
    private static final Sort RECENTLY_DONE = Sort.by("updatedAt", "id").descending();
    private static final List<String> LANES = List.of("OPEN", "DOING", "REVIEW", "DONE");
    private final TaskBoardRepository tasks;

    public TaskBoardService(TaskBoardRepository tasks) {
        this.tasks = tasks;
    }

    private record Filter(Long actor, String scope, LocalDateTime start, LocalDateTime end, String term) {
        static Filter of(Long actor, String scope, String due, String keyword) {
            var now = LocalDateTime.now();
            var today = now.toLocalDate().atStartOfDay();
            var start = "today".equals(due) || "week".equals(due) ? today : null;
            var end = switch (due) {
                case "today" -> today.plusDays(1);
                case "week" -> today.plusDays(7);
                case "late" -> now;
                default -> null;
            };
            var term = "%" + keyword.strip().toLowerCase(Locale.ROOT)
                    .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
            return new Filter(actor, scope, start, end, term);
        }
    }

    public Page<WorkTask> list(Long actor, String scope, String state, String due, String keyword, int page) {
        var states = switch (state) {
            case "done" -> List.of("DONE");
            case "cancelled" -> List.of("CANCELLED");
            case "open" -> List.of("OPEN");
            case "doing" -> List.of("DOING");
            case "review" -> List.of("REVIEW");
            default -> List.of("OPEN", "DOING", "REVIEW");
        };
        if ("late".equals(due) && ("done".equals(state) || "cancelled".equals(state))) due = "all";
        return query(Filter.of(actor, scope, due, keyword), states, page, LIST_SIZE, DUE_FIRST);
    }

    private Page<WorkTask> query(Filter f, List<String> states, int page, int size, Sort order) {
        return tasks.list(f.actor(), f.scope(), states, f.start(), f.end(), f.term(),
                PageRequest.of(Math.clamp(page, 0, 1000000), size, order));
    }

    public record Lane(String state, String title, Page<WorkTask> items) {}
    public record Board(List<Lane> lanes, Map<Long, Progress> progress) {
        public long total() {
            return lanes.stream().mapToLong(lane -> lane.items().getTotalElements()).sum();
        }
    }

    public Board board(Long actor, String scope, String due, String keyword, List<Integer> pages) {
        var filter = Filter.of(actor, scope, due, keyword);
        var lanes = new ArrayList<Lane>();
        for (String state : LANES) {
            int page = pages.get(lanes.size());
            var order = "DONE".equals(state) ? RECENTLY_DONE : DUE_FIRST;
            // 已完成任务不参与逾期筛选。每列独立分页，某列最后一项移出时只回退该列。
            var items = "DONE".equals(state) && "late".equals(due) ? Page.<WorkTask>empty()
                    : query(filter, List.of(state), page, LANE_SIZE, order);
            if (items.isEmpty() && items.getTotalElements() > 0) {
                items = query(filter, List.of(state), items.getTotalPages() - 1, LANE_SIZE, order);
            }
            lanes.add(new Lane(state, WorkTask.label(state), items));
        }
        var ids = lanes.stream().flatMap(lane -> lane.items().stream()).map(WorkTask::getId).toList();
        Map<Long, Progress> progress = ids.isEmpty() ? Map.of() : tasks.progress(ids).stream()
                .collect(Collectors.toMap(Progress::getTaskId, Function.identity()));
        return new Board(lanes, progress);
    }
}
