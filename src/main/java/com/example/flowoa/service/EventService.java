package com.example.flowoa.service;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.CalendarEvent;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.MeetingInvite;
import com.example.flowoa.domain.MeetingRoom;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.RoomBooking;
import com.example.flowoa.dto.EventForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.CalendarEventRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.MeetingInviteRepository;
import com.example.flowoa.repository.MeetingRoomRepository;
import com.example.flowoa.repository.RoomBookingRepository;

@Service
public class EventService {
    private final CalendarEventRepository events;
    private final MeetingInviteRepository invites;
    private final MeetingRoomRepository rooms;
    private final EmployeeRepository employees;
    private final RoomBookingRepository bookings;
    private final NotificationService notifications;
    private final AuditService audit;
    private final ApplicationService applications;

    public EventService(CalendarEventRepository events, MeetingInviteRepository invites, MeetingRoomRepository rooms,
                        EmployeeRepository employees, NotificationService notifications, AuditService audit,
                        RoomBookingRepository bookings, ApplicationService applications) {
        this.applications = applications;
        this.bookings = bookings;
        this.events = events;
        this.invites = invites;
        this.rooms = rooms;
        this.employees = employees;
        this.notifications = notifications;
        this.audit = audit;
    }

    public record Detail(CalendarEvent event, boolean owner, MeetingInvite mine, List<MeetingInvite> guests) {}
    public record Availability(Set<Long> busy, List<Long> occupied) {}
    private record Slot(LocalDateTime start, LocalDateTime end) {}

    private Employee active(Long id) {
        return employees.findById(id).filter(Employee::isEnabled).orElseThrow(() -> new BusinessException("账号不可用"));
    }

    private Employee lockActive(Long id) {
        return employees.findByIdForUpdate(id).filter(Employee::isEnabled)
                .orElseThrow(() -> new BusinessException("账号不可用"));
    }

    private BusinessException denied() { return new BusinessException("该安排不存在或您已无权访问"); }

    @Transactional(readOnly = true)
    public Detail detail(Long id, Long actor) {
        var event = events.findById(id).orElseThrow(this::denied);
        boolean owner = event.getOrganizer().getId().equals(actor);
        var mine = owner ? null : invites.findByEventIdAndEmployeeId(id, actor).orElseThrow(this::denied);
        return new Detail(event, owner, mine, invites.findByEventIdOrderById(id));
    }

    @Transactional(readOnly = true)
    public EventForm edit(Long id, Long actor) {
        var detail = detail(id, actor);
        var e = detail.event();
        if (!detail.owner() || e.isCancelled()) throw denied();
        var form = new EventForm();
        form.setRevision(e.getRevision());
        if (e.isMeeting()) form.setPendingChangeId(bookings.pendingChangeId(id, LocalDateTime.now()).orElse(null));
        form.setMeeting(e.isMeeting());
        form.setAllDay(e.isAllDay());
        form.setTitle(e.getTitle());
        form.setStartDate(e.getStartsAt().toLocalDate());
        form.setEndDate(e.isAllDay() ? e.getLastDay() : e.getEndsAt().toLocalDate());
        form.setStartTime(e.isAllDay() ? "09:00" : e.getStartsAt().toLocalTime().toString());
        form.setEndTime(e.isAllDay() ? "10:00" : e.getEndsAt().toLocalTime().toString());
        form.setRoomId(e.getRoom() == null ? null : e.getRoom().getId());
        form.setLocation(e.getLocation());
        form.setNotes(e.getNotes());
        form.setInviteParticipants(!detail.guests().isEmpty());
        form.setGuestIds(detail.guests().stream().map(i -> i.getEmployee().getId()).toList());
        return form;
    }

    private Slot slot(EventForm form) {
        var first = form.getStartDate();
        var last = form.getEndDate();
        if (first == null || last == null || first.getYear() < 1001 || last.getYear() > 9998
                || last.isBefore(first) || ChronoUnit.DAYS.between(first, last) >= 366) {
            throw new BusinessException("请检查起止日期，一次安排最多跨 366 个自然日");
        }
        if (form.isAllDay() && !form.isMeeting()) return new Slot(first.atStartOfDay(), last.plusDays(1).atStartOfDay());
        var start = first.atTime(time(form.getStartTime()));
        var end = last.atTime(time(form.getEndTime()));
        if (!end.isAfter(start)) throw new BusinessException("结束时间须晚于开始时间");
        return new Slot(start, end);
    }

    private LocalTime time(String raw) {
        try {
            if (raw != null && raw.length() == 5) return LocalTime.parse(raw);
        } catch (DateTimeParseException ignored) { }
        throw new BusinessException("请填写有效时间，例如 09:30");
    }

    private List<Long> guests(EventForm form, Long actor) {
        if ((!form.isMeeting() && !form.isInviteParticipants()) || form.getGuestIds() == null) return List.of();
        var ids = form.getGuestIds().stream().filter(Objects::nonNull).distinct().toList();
        if (ids.size() > 50 || ids.contains(actor)) throw new BusinessException("邀请名单不能包含本人，最多 50 人");
        return ids;
    }

    /** 仅返回忙闲标记，绝不返回受邀者的标题、事由和其他参加人。 */
    @Transactional(readOnly = true)
    public Availability availability(Long actor, Long editing, EventForm form) {
        var slot = slot(form);
        if (editing != null && !detail(editing, actor).owner()) throw denied();
        long exclude = editing == null ? -1 : editing;
        var ids = new ArrayList<>(guests(form, actor));
        ids.add(actor);
        var busy = new HashSet<>(events.hosts(ids, slot.start(), slot.end(), exclude));
        busy.addAll(invites.busy(ids, slot.start(), slot.end(), exclude));
        busy.addAll(invites.travelling(ids, slot.start().toLocalDate(), slot.end().minusNanos(1).toLocalDate()));
        var occupied = new LinkedHashSet<>(events.occupied(slot.start(), slot.end(), exclude));
        occupied.addAll(bookings.occupied(slot.start(), slot.end(), LocalDateTime.now(), exclude));
        return new Availability(busy, List.copyOf(occupied));
    }

    @Transactional(readOnly = true)
    public List<MeetingSuggestions.Option> suggestions(Long actor, Long editing, EventForm form) {
        if (!form.isMeeting() || form.isAllDay()) throw new BusinessException("请先设置会议时间");
        var requested = slot(form);
        var duration = java.time.Duration.between(requested.start(), requested.end());
        if (duration.toMinutes() > 270) throw new BusinessException("超过半天的会议请手动选择时间");
        if (editing != null) {
            var view = detail(editing, actor);
            if (!view.owner() || !view.event().isMeeting() || view.event().isCancelled()) throw denied();
        }
        var ids = new ArrayList<>(guests(form, actor));
        ids.add(actor);
        if (employees.countByEnabledTrueAndIdIn(ids) != ids.size())
            throw new BusinessException("参与人已变更，请重新选择");
        if (form.getRoomId() != null) {
            var room = rooms.findById(form.getRoomId()).filter(MeetingRoom::isEnabled)
                    .orElseThrow(() -> new BusinessException("会议室已停用或不存在"));
            if (room.getCapacity() < ids.size()) throw new BusinessException("请先选择容量足够的会议室");
        }
        var now = LocalDateTime.now();
        var from = requested.start().isAfter(now) ? requested.start() : now;
        var first = from.toLocalDate();
        var until = first.plusWeeks(1).atStartOfDay();
        long exclude = editing == null ? -1L : editing;
        var busy = new ArrayList<>(events.busyPeriods(ids, form.getRoomId(), from, until, exclude));
        if (form.getRoomId() != null) {
            busy.addAll(bookings.busyPeriods(form.getRoomId(), from, until, now, exclude));
            busy.sort(Comparator.comparing(CalendarEventRepository.BusyPeriod::getStartsAt));
        }
        return MeetingSuggestions.find(from, duration, busy, invites.absences(ids, first, first.plusDays(6)));
    }

    private CalendarEvent lock(Long id, Long revision) {
        var event = events.lockById(id).orElseThrow(this::denied);
        if (event.isCancelled() || !Objects.equals(event.getRevision(), revision)) {
            throw new BusinessException("安排已变更或取消，请刷新后重试");
        }
        return event;
    }

    private String clean(String raw, int limit) {
        var value = raw == null ? "" : raw.strip();
        if (value.length() > limit) throw new BusinessException("填写内容超过 " + limit + " 个字符");
        return value;
    }

    private record Plan(CalendarEvent original, Employee organizer, List<Employee> attendees,
                        String title, Slot slot, MeetingRoom room, String location, String notes,
                        boolean meeting, boolean allDay) {}

    boolean requiresApproval(Long actor, Long id, EventForm form) {
        if (form.getRoomId() == null) return false;
        if (!form.isMeeting()) throw new BusinessException("请选择预订会议");
        if (id == null) return true;
        var current = detail(id, actor);
        if (!current.owner() || current.event().isCancelled() || !current.event().isMeeting()) throw denied();
        return reservationChanged(current.event(), form.getRoomId(), slot(form), guests(form, actor), current.guests());
    }

    private boolean reservationChanged(CalendarEvent event, Long room, Slot slot, List<Long> guests,
                                       List<MeetingInvite> invited) {
        return event.getRoom() == null || !event.getRoom().getId().equals(room)
                || !slot.start().equals(event.getStartsAt()) || !slot.end().equals(event.getEndsAt())
                || !invited.stream().map(i -> i.getEmployee().getId()).collect(Collectors.toSet()).equals(Set.copyOf(guests));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long save(Long actor, Long id, EventForm form) {
        return persist(prepare(actor, id, form, false, null), form.getPendingChangeId()).getId();
    }

    RoomBooking prepareBooking(Long actor, Long id, EventForm form) {
        var plan = prepare(actor, id, form, true, null);
        return new RoomBooking(plan.title(), plan.room(), plan.slot().start(), plan.slot().end(),
                plan.location(), plan.notes(), plan.attendees(), plan.original());
    }

    CalendarEvent confirmBooking(Long actor, RoomBooking booking) {
        var plan = prepare(actor, booking.getOriginalEventId(), booking.toForm(), true, booking.getApplicationId());
        return persist(plan, booking.getApplicationId());
    }

    // 提交与终审共用同一套校验和锁顺序，终审只排除本申请的占位。
    private Plan prepare(Long actor, Long id, EventForm form, boolean booking, Long approving) {
        if (booking && (!form.isMeeting() || form.getRoomId() == null)) throw new BusinessException("请选择会议室");
        if (!form.isMeeting() && form.getRoomId() != null) throw new BusinessException("请选择预订会议");
        var slot = slot(form);
        var ids = guests(form, actor);
        var people = new ArrayList<>(ids);
        people.add(actor);
        // 必须先锁员工、再锁日程。停用若先提交，这里将读取到停用后的状态。
        var locked = employees.readCalendarParticipants(people).stream()
                .collect(Collectors.toMap(Employee::getId, person -> person));
        var user = locked.get(actor);
        if (user == null || !user.isEnabled()) throw new BusinessException("账号不可用");
        if (locked.size() != people.size() || locked.values().stream().anyMatch(e -> !e.isEnabled())) {
            throw new BusinessException("有参与人已停用或不存在，请重新选择");
        }
        var attendees = ids.stream().map(locked::get).toList();
        var event = id == null ? null : lock(id, form.getRevision());
        if (id != null && (!event.getOrganizer().getId().equals(actor) || event.isMeeting() != form.isMeeting())) {
            throw denied();
        }
        String title = clean(form.getTitle(), 100);
        if (title.isEmpty()) throw new BusinessException("请填写主题");
        String location = clean(form.getLocation(), 200);
        MeetingRoom room = null;
        if ((form.isMeeting() || !ids.isEmpty()) && !slot.end().isAfter(LocalDateTime.now())) {
            throw new BusinessException("有参与人的日程或会议须在当前时间之后结束");
        }
        if (form.isMeeting()) {
            if (form.isAllDay()) throw new BusinessException("会议需要指定具体时间");
            if (form.getRoomId() != null) {
                if (!booking && (id == null || reservationChanged(event, form.getRoomId(), slot, ids,
                        invites.findByEventIdOrderById(id)))) {
                    throw new BusinessException("请通过会议室预约流程提交申请");
                }
                // 锁定会议室后再查重，避免两个并发请求同时占用空闲时段。
                room = rooms.lockById(form.getRoomId()).filter(MeetingRoom::isEnabled)
                        .orElseThrow(() -> new BusinessException("会议室已停用或不存在"));
                if (room.getCapacity() < ids.size() + 1) throw new BusinessException("参会人数超过会议室容量，人数包含组织者");
            } else if (location.isEmpty()) {
                throw new BusinessException("请选择会议室，或填写其他地点、线上会议链接");
            }
            // 等待人员、日程或会议室锁期间，原会议也可能刚好结束。
            var now = LocalDateTime.now();
            if (event != null && !event.getEndsAt().isAfter(now)) {
                throw new BusinessException("原会议已结束，请新建会议");
            }
            if (booking) {
                if (id != null && approving == null && bookings.pendingChangeId(id, now).isPresent()) {
                    throw new BusinessException("该会议已有改签申请，请先撤回原申请");
                }
                if (!slot.start().isAfter(now)) throw new BusinessException("预约开始时间已过，请调整会议时间");
                if (events.conflicts(room.getId(), slot.start(), slot.end(), id == null ? -1L : id)
                        || bookings.conflicts(room.getId(), slot.start(), slot.end(), approving == null ? -1L : approving, now)) {
                    throw new BusinessException("该会议室在所选时段已被预订，请更换会议室或时间");
                }
            }
        }
        return new Plan(event, user, attendees, title, slot, room, location, clean(form.getNotes(), 1000),
                form.isMeeting(), form.isAllDay());
    }

    private CalendarEvent persist(Plan plan, Long expectedChangeId) {
        boolean editing = plan.original() != null;
        var event = editing ? plan.original() : new CalendarEvent();
        boolean changed = editing && (event.isAllDay() != plan.allDay() || !plan.slot().start().equals(event.getStartsAt())
                || !plan.slot().end().equals(event.getEndsAt()) || !plan.location().equals(Objects.toString(event.getLocation(), ""))
                || !Objects.equals(plan.room() == null ? null : plan.room().getId(),
                    event.getRoom() == null ? null : event.getRoom().getId()));
        var existing = (editing ? invites.findByEventIdOrderById(event.getId()) : List.<MeetingInvite>of())
                .stream().collect(Collectors.toMap(i -> i.getEmployee().getId(), i -> i));
        // 忽略表单换行和名单顺序差异。原样保存不能提升版本、释放改签或重发邀请。
        if (editing && event.isMeeting() && !changed && plan.title().equals(event.getTitle())
                && plan.notes().replace("\r\n", "\n").equals(Objects.toString(event.getNotes(), "").replace("\r\n", "\n"))
                && existing.keySet().equals(plan.attendees().stream().map(Employee::getId).collect(Collectors.toSet()))) {
            return event;
        }
        // 提交改签不会改变原日程版本。旧页面不能在未提示的情况下释放另一标签刚预留的时段。
        if (editing && event.isMeeting() && bookings.pendingChangeId(event.getId(), LocalDateTime.now())
                .filter(id -> !id.equals(expectedChangeId)).isPresent()) {
            throw new BusinessException("有新的改签申请，请先核对改签信息再保存");
        }
        event.setOrganizer(plan.organizer());
        event.setTitle(plan.title());
        event.setStartsAt(plan.slot().start());
        event.setEndsAt(plan.slot().end());
        event.setMeeting(plan.meeting());
        event.setAllDay(plan.allDay());
        event.setLocation(plan.location());
        event.setRoom(plan.room());
        event.setNotes(plan.notes());
        event.setUpdatedAt(LocalDateTime.now());
        events.saveAndFlush(event);
        // 编辑时名单可能变空，需要撤回之前的邀请并立即收回查看权限。
        if (editing || !plan.attendees().isEmpty()) syncGuests(event, plan.attendees(), changed, existing);
        if (event.isMeeting() || !plan.attendees().isEmpty()) {
            String type = event.isMeeting() ? "会议" : "日程";
            String action = editing ? "修改" : event.isMeeting() ? "预订" : "新建";
            audit.record(plan.organizer(), action + type, type, event.getId(), "邀请 " + plan.attendees().size() + " 人");
        }
        return event;
    }

    private void syncGuests(CalendarEvent e, List<Employee> people, boolean changed, Map<Long, MeetingInvite> existing) {
        String type = e.isMeeting() ? "会议" : "日程";
        for (Employee employee : people) {
            var invite = existing.remove(employee.getId());
            boolean added = invite == null;
            if (added) {
                invite = new MeetingInvite();
                invite.setEmployee(employee);
                invite.setEvent(e);
            }
            if (added || changed) invite.reset();
            invites.save(invite);
            notice(employee, e, type + (added ? "邀请" : changed ? "变更，请重新确认" : "信息更新"));
        }
        for (var removed : existing.values()) {
            invites.delete(removed);
            notifications.notifyEmployee(removed.getEmployee(), type + "邀请已撤回",
                    "组织者已将您从参与人名单移除，日历已更新。", NotificationType.SYSTEM, "/calendar");
        }
    }

    void notice(Employee to, CalendarEvent e, String action) {
        String time = e.isAllDay() ? e.getStartsAt().toLocalDate() + " 全天" : e.getStartsAt().toString().replace('T', ' ');
        String place = e.getVenue() == null || e.getVenue().isBlank() ? "" : " · " + e.getVenue();
        notifications.notifyEmployee(to, action + "：" + e.getTitle(),
                e.getOrganizer().getFullName() + " 组织 · " + time + place, NotificationType.SYSTEM, "/calendar/events/" + e.getId());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void respond(Long id, Long actor, long revision, String response) {
        reply(id, actor, revision, response, false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void replyFromInbox(Long id, Long actor, long revision, String response) {
        reply(id, actor, revision, response, true);
    }

    private void reply(Long id, Long actor, long revision, String response, boolean pendingOnly) {
        var user = lockActive(actor);
        var e = lock(id, revision);
        if (!e.getEndsAt().isAfter(LocalDateTime.now())
                || !Set.of("ACCEPTED", "DECLINED").contains(response)) throw new BusinessException("无法回复此邀请");
        var invite = invites.findByEventIdAndEmployeeId(id, actor).orElseThrow(this::denied);
        // 邀请回复不会改变日程版本，另一终端已做出的选择不能被旧待办覆盖。
        if (pendingOnly && !"PENDING".equals(invite.getResponse())) {
            throw new BusinessException("这份邀请已回复，请在日程详情中修改");
        }
        if (response.equals(invite.getResponse())) return;
        invite.setResponse(response);
        invite.setRespondedAt(LocalDateTime.now());
        notice(e.getOrganizer(), e, user.getFullName() + invite.getResponseLabel() + "邀请");
        String type = e.isMeeting() ? "会议" : "日程";
        audit.record(user, "回复" + type, type, id, invite.getResponseLabel());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void cancel(Long id, Long actor, long revision) {
        lockActive(actor);
        var e = lock(id, revision);
        if (!e.getOrganizer().getId().equals(actor)) throw denied();
        var participants = invites.findByEventIdOrderById(id);
        if (!e.isMeeting() && participants.isEmpty()) {
            events.delete(e);
            return;
        }
        if (e.isMeeting()) {
            if (!e.getEndsAt().isAfter(LocalDateTime.now())) throw new BusinessException("会议已结束，无法取消");
            applications.withdrawRoomRequests(bookings.inReviewByOriginal(id), e.getOrganizer(),
                    "原会议已取消，撤回在审改签");
        }
        e.setCancelled(true);
        String type = e.isMeeting() ? "会议" : "日程";
        for (var i : participants) notice(i.getEmployee(), e, type + "已取消");
        audit.record(e.getOrganizer(), "取消" + type, type, id, "已释放时段");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void editRoom(Long actor, Long id, long revision, String name, int capacity) {
        var user = active(actor);
        if (user.getRole() != Role.ADMIN) throw denied();
        var room = rooms.lockById(id).orElseThrow(this::denied);
        if (room.getRevision() != revision) throw new BusinessException("会议室已更新，请核对后再保存");
        var label = clean(name, 60);
        if (label.isEmpty() || rooms.existsByNameAndIdNot(label, id) || capacity < 2 || capacity > 500) {
            throw new BusinessException("请使用未重复的会议室名称，容量须为 2 至 500 人");
        }
        if (capacity < room.getCapacity()) {
            var now = LocalDateTime.now();
            var limit = org.springframework.data.domain.PageRequest.of(0, 3);
            var conflicts = new ArrayList<>(events.overCapacity(id, now, capacity, limit));
            conflicts.addAll(bookings.overCapacity(id, now, capacity, limit));
            if (!conflicts.isEmpty()) {
                var date = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
                String times = conflicts.stream().sorted(Comparator.comparing(CalendarEventRepository.Booking::getStartsAt))
                        .limit(3).map(b -> date.format(b.getStartsAt()) + "（" + b.getSeats() + " 人）")
                        .collect(java.util.stream.Collectors.joining("、"));
                throw new BusinessException("以下预订超过新容量，请先调整预订或保留原容量。" + times);
            }
        }
        var before = room.getName() + "（" + room.getCapacity() + " 人）";
        room.setName(label);
        room.setCapacity(capacity);
        audit.record(user, "编辑会议室", "会议室", id, before + " → " + label + "（" + capacity + " 人）");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void manageRoom(Long actor, Long roomId, String name, int capacity, boolean enabled) {
        var user = active(actor);
        if (user.getRole() != Role.ADMIN) throw denied();
        var room = roomId == null ? new MeetingRoom() : rooms.lockById(roomId).orElseThrow(this::denied);
        if (roomId == null) {
            var label = clean(name, 60);
            if (label.isEmpty() || rooms.existsByName(label) || capacity < 2 || capacity > 500) {
                throw new BusinessException("请使用未重复的会议室名称，容量须为 2 至 500 人");
            }
            room.setName(label);
            room.setCapacity(capacity);
        } else if (!enabled && (events.existsByRoomIdAndCancelledFalseAndEndsAtAfter(roomId, LocalDateTime.now())
                || bookings.hasHold(roomId, LocalDateTime.now()))) {
            throw new BusinessException("仍有未结束的预订，请先处理在审预约、改期或取消会议");
        }
        room.setEnabled(roomId == null || enabled);
        rooms.save(room);
        audit.record(user, "维护会议室", "会议室", room.getId(), room.getName() + (room.isEnabled() ? " 已启用" : " 已停用"));
    }
}
