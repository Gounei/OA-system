package com.example.flowoa.service;

import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;

import com.nlf.calendar.Solar;
import com.nlf.calendar.util.HolidayUtil;

/** 节日与调休分开呈现，未收录放假安排时不推断工作日。 */
public record ChineseCalendar(String lunar, String caption, List<String> festivals, String term,
                              String workMark, String adjustment) {
    public static ChineseCalendar of(LocalDate date) {
        int year = date.getYear(), month = date.getMonthValue(), day = date.getDayOfMonth();
        var solar = Solar.fromYmd(year, month, day);
        var moon = solar.getLunar();
        String lunarMonth = moon.getMonthInChinese() + "月";
        var festivals = new LinkedHashSet<>(moon.getFestivals());
        festivals.addAll(solar.getFestivals());
        String term = moon.getJieQi();
        if ("清明".equals(term)) festivals.add("清明节");
        String label = !festivals.isEmpty() ? festivals.getFirst() : !term.isEmpty() ? term
                : moon.getDay() == 1 ? lunarMonth : moon.getDayInChinese();
        var holiday = HolidayUtil.getHoliday(year, month, day);
        return new ChineseCalendar(lunarMonth + moon.getDayInChinese(), label, List.copyOf(festivals), term,
                holiday == null ? "" : holiday.isWork() ? "班" : "休",
                holiday == null ? "" : holiday.isWork() ? "调休上班" : "放假");
    }
}
