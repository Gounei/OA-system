package com.example.flowoa.service;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.CalendarEvent;
import com.example.flowoa.domain.MeetingInvite;
import com.example.flowoa.domain.MeetingMinutes;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.CalendarEventRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.MeetingInviteRepository;
import com.example.flowoa.repository.MeetingMinutesRepository;
import com.example.flowoa.repository.MeetingMinutesRepository.Publication;

@Service
public class MeetingMinutesService {
    public static final int MAX_LENGTH = 12000;

    private final MeetingMinutesRepository minutes;
    private final CalendarEventRepository events;
    private final MeetingInviteRepository invites;
    private final EmployeeRepository employees;
    private final NotificationService notifications;
    private final AuditService audit;

    public MeetingMinutesService(MeetingMinutesRepository minutes, CalendarEventRepository events,
            MeetingInviteRepository invites, EmployeeRepository employees, NotificationService notifications,
            AuditService audit) {
        this.minutes = minutes;
        this.events = events;
        this.invites = invites;
        this.employees = employees;
        this.notifications = notifications;
        this.audit = audit;
    }

    public record View(CalendarEvent event, boolean owner, List<Publication> history, int edition,
            String authorName, LocalDateTime updatedAt, String content, long editVersion) {}

    private BusinessException denied() {
        return new BusinessException("会议纪要不存在或您已无权访问");
    }

    private boolean valid(CalendarEvent event) {
        return event.isMeeting() && !event.isCancelled();
    }

    private boolean participating(MeetingInvite invite) {
        return invite != null && invite.getEmployee().isEnabled() && !"DECLINED".equals(invite.getResponse());
    }

    @Transactional(readOnly = true)
    public boolean canOpen(EventService.Detail detail) {
        if (!valid(detail.event())) return false;
        if (detail.owner()) return detail.event().getOrganizer().isEnabled();
        return participating(detail.mine()) && minutes.existsByEventIdAndPublishedTrue(detail.event().getId());
    }

    @Transactional(readOnly = true)
    public View read(Long meetingId, Long actorId, Integer version) {
        var event = events.findById(meetingId).filter(this::valid).orElseThrow(this::denied);
        boolean owner = event.getOrganizer().getId().equals(actorId) && event.getOrganizer().isEnabled();
        if (!owner) {
            invites.findByEventIdAndEmployeeId(meetingId, actorId).filter(this::participating).orElseThrow(this::denied);
        }
        var history = minutes.history(meetingId);
        long editVersion = 0;
        if (owner && version == null) {
            var latest = minutes.findFirstByEventIdOrderByEditionDesc(meetingId).orElse(null);
            if (latest != null) {
                editVersion = latest.getEditVersion();
                // 交接只移交正式版本，前任组织者的未公开文字不能自动进入新组织者的编辑器。
                if (latest.isPublished() || latest.getAuthor().getId().equals(actorId)) {
                    return view(event, true, history, latest, editVersion);
                }
            }
            if (history.isEmpty()) return new View(event, true, history, 0, null, null, "", editVersion);
        }
        if (history.isEmpty()) throw denied();
        int selected = version == null ? history.getFirst().getEdition() : version;
        var revision = minutes.findByEventIdAndEditionAndPublishedTrue(meetingId, selected).orElseThrow(this::denied);
        return view(event, owner, history, revision, editVersion);
    }

    private View view(CalendarEvent event, boolean owner, List<Publication> history, MeetingMinutes revision,
            long editVersion) {
        return new View(event, owner, history, revision.isPublished() ? revision.getEdition() : 0,
                revision.getAuthorName(), revision.getUpdatedAt(), revision.getBody(), editVersion);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    @CacheEvict(cacheNames = CacheNames.UNREAD_COUNTS, allEntries = true, condition = "#publish")
    public int save(Long meetingId, Long actorId, long eventRevision, long editVersion, String content, boolean publish) {
        // 与会议改期、取消、账号停用使用同一加锁顺序。会议锁也串行化第一版的并发创建。
        var actor = employees.findByIdForUpdate(actorId).filter(e -> e.isEnabled()).orElseThrow(this::denied);
        var event = events.lockById(meetingId).filter(this::valid)
                .filter(e -> e.getOrganizer().getId().equals(actorId)).orElseThrow(this::denied);
        var latest = minutes.findFirstByEventIdOrderByEditionDesc(meetingId).orElse(null);
        if (event.getRevision() != eventRevision || (latest == null ? 0 : latest.getEditVersion()) != editVersion) {
            throw new BusinessException("会议或纪要已更新，请复制本次修改后重新打开最新版本");
        }
        String text = content == null ? "" : content.replace("\r\n", "\n").replace('\r', '\n').strip();
        if (text.isBlank()) throw new BusinessException("请填写会议纪要");
        if (text.length() > MAX_LENGTH) throw new BusinessException("会议纪要不能超过 12000 字");
        var current = latest == null ? new MeetingMinutes(event, 1, 0) : latest.isPublished()
                ? new MeetingMinutes(event, latest.getEdition() + 1, editVersion) : latest;
        if (publish && current.getEdition() > 1) {
            var prior = minutes.findByEventIdAndEditionAndPublishedTrue(meetingId, current.getEdition() - 1)
                    .orElseThrow(this::denied);
            if (prior.getBody().equals(text)) throw new BusinessException("内容与当前发布版本相同，无需重复发布");
        }
        current.write(actor, text, publish);
        minutes.saveAndFlush(current);
        int number = current.getEdition();
        String action = publish ? (number == 1 ? "发布会议纪要" : "修订会议纪要") : "保存纪要草稿";
        audit.record(actor, action, "会议", meetingId, "纪要第 " + number + " 版");
        if (publish) {
            for (var invite : invites.findByEventIdOrderById(meetingId)) {
                if (!participating(invite)) continue;
                notifications.notifyEmployee(invite.getEmployee(), (number == 1 ? "会议纪要已发布" : "会议纪要已修订")
                        + "：" + event.getTitle(), actor.getFullName() + " 发布了第 " + number + " 版会议纪要。",
                        NotificationType.SYSTEM, "/calendar/events/" + meetingId + "/minutes?version=" + number);
            }
        }
        return number;
    }
}
