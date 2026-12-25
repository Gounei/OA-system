package com.example.flowoa.web;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

import org.springframework.stereotype.Component;

/**
 * Thymeleaf 模板中使用的展示格式化工具，模板内通过 ${@fmt.xxx(...)} 调用。
 */
@Component("fmt")
public class TemplateFormat {

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter SHORT_TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter MONTH_DAY_TIME = DateTimeFormatter.ofPattern("M月d日 HH:mm");
    private static final DateTimeFormatter YEAR_MONTH_DAY = DateTimeFormatter.ofPattern("yyyy年M月d日");

    public String dateTime(LocalDateTime value) {
        return value == null ? "-" : DATE_TIME.format(value);
    }

    public String date(LocalDate value) {
        return value == null ? "-" : DATE.format(value);
    }

    public String dateCn(LocalDateTime value) {
        return value == null ? "-" : YEAR_MONTH_DAY.format(value);
    }

    public String smartTime(LocalDateTime value) {
        if (value == null) {
            return "-";
        }
        LocalDate today = LocalDate.now();
        LocalDate day = value.toLocalDate();
        if (day.equals(today)) {
            return "今天 " + SHORT_TIME.format(value);
        }
        if (day.equals(today.minusDays(1))) {
            return "昨天 " + SHORT_TIME.format(value);
        }
        if (day.getYear() == today.getYear()) {
            return MONTH_DAY_TIME.format(value);
        }
        return DATE_TIME.format(value);
    }

    public String relative(LocalDateTime value) {
        if (value == null) {
            return "-";
        }
        Duration duration = Duration.between(value, LocalDateTime.now());
        long seconds = duration.getSeconds();
        if (seconds < 0) {
            return smartTime(value);
        }
        if (seconds < 60) {
            return "刚刚";
        }
        long minutes = seconds / 60;
        if (minutes < 60) {
            return minutes + " 分钟前";
        }
        long hours = minutes / 60;
        if (hours < 24) {
            return hours + " 小时前";
        }
        long days = hours / 24;
        if (days < 7) {
            return days + " 天前";
        }
        return smartTime(value);
    }

    public String greeting() {
        int hour = LocalDateTime.now().getHour();
        if (hour < 6) {
            return "夜深了";
        }
        if (hour < 12) {
            return "上午好";
        }
        if (hour < 18) {
            return "下午好";
        }
        return "晚上好";
    }

    public String todayCn() {
        LocalDate today = LocalDate.now();
        return today.getMonthValue() + "月" + today.getDayOfMonth() + "日 " + weekdayLabel(today.getDayOfWeek());
    }

    private String weekdayLabel(DayOfWeek day) {
        return switch (day) {
            case MONDAY -> "星期一";
            case TUESDAY -> "星期二";
            case WEDNESDAY -> "星期三";
            case THURSDAY -> "星期四";
            case FRIDAY -> "星期五";
            case SATURDAY -> "星期六";
            case SUNDAY -> "星期日";
        };
    }

    public long days(LocalDate start, LocalDate end) {
        if (start == null || end == null || end.isBefore(start)) {
            return 0;
        }
        return ChronoUnit.DAYS.between(start, end) + 1;
    }

    public String initials(String name) {
        if (name == null || name.isBlank()) {
            return "U";
        }
        return name.trim().substring(0, 1).toUpperCase(Locale.ROOT);
    }

    public String money(BigDecimal value) {
        if (value == null) {
            return "0.00";
        }
        return new DecimalFormat("#,##0.00").format(value);
    }
}
