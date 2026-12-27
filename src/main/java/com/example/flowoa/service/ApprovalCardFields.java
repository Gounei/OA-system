package com.example.flowoa.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Component;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.dto.BusinessDetail;
import com.example.flowoa.exception.BusinessException;

/** 仅提取审批卡片所需字段，联系方式、票据和参会人名单留在原单。 */
@Component
class ApprovalCardFields {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private final RequestDocuments documents;

    ApprovalCardFields(RequestDocuments documents) {
        this.documents = documents;
    }

    public record Field(String label, String value) {}

    List<Field> describe(ApplicationType type, String businessData, BigDecimal amount, LocalDate start,
                         LocalDate end, String roomName, LocalDateTime startsAt, LocalDateTime endsAt, Integer seats) {
        if (type == null) return List.of();
        var fields = new ArrayList<Field>();
        var data = details(businessData);
        switch (type) {
            case LEAVE, TRIP -> {
                boolean leave = type == ApplicationType.LEAVE;
                if (leave) add(fields, "请假类型", data.getCategory());
                else add(fields, "目的地", data.getDestination());
                if (start != null) add(fields, leave ? "开始日期" : "出发日期", start.toString());
                if (end != null) add(fields, leave ? "结束日期" : "返回日期", end.toString());
                if (start != null && end != null && !end.isBefore(start)) {
                    add(fields, "时长", (ChronoUnit.DAYS.between(start, end) + 1) + " 天");
                }
                if (!leave && data.getEstimate() != null && !data.getEstimate().isBlank()) {
                    add(fields, "预估费用", "¥" + data.getEstimate());
                }
            }
            case EXPENSE, PROCUREMENT -> {
                if (amount != null) add(fields, type == ApplicationType.EXPENSE ? "报销金额" : "采购金额",
                        String.format(Locale.CHINA, "¥%,.2f", amount));
                if (data.getLines() != null && !data.getLines().isEmpty()) {
                    add(fields, "明细", data.getLines().size() + " 项");
                }
            }
            case SEAL -> {
                add(fields, "印章类型", data.getCategory());
                add(fields, "文件版本", data.getDocument());
                if (data.getCopies() != null && !data.getCopies().isBlank()) {
                    add(fields, "用印份数", data.getCopies() + " 份");
                }
                add(fields, "接收单位", data.getRecipient());
            }
            case ROOM -> {
                add(fields, "会议室", roomName);
                if (startsAt != null) add(fields, "开始时间", TIME.format(startsAt));
                if (endsAt != null) add(fields, "结束时间", TIME.format(endsAt));
                if (seats != null) add(fields, "参会人数", seats + " 人（含组织者）");
            }
        }
        return List.copyOf(fields);
    }

    private BusinessDetail details(String raw) {
        if (raw != null && !raw.isBlank()) {
            try {
                var data = documents.decode(raw);
                if (data != null) return data;
            } catch (BusinessException ignored) {
                // 旧单的补充信息无法解析时，仍展示日期、金额等独立保存的字段。
            }
        }
        return new BusinessDetail();
    }

    private static void add(List<Field> fields, String label, String value) {
        if (value != null && !value.isBlank()) fields.add(new Field(label, value.strip()));
    }
}
