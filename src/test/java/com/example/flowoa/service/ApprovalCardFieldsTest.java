package com.example.flowoa.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.dto.BusinessDetail;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.service.ApprovalCardFields.Field;

class ApprovalCardFieldsTest {
    private final RequestDocuments documents = mock(RequestDocuments.class);
    private final ApprovalCardFields cards = new ApprovalCardFields(documents);
    private final LocalDate day = LocalDate.of(2026, 10, 7);

    @Test
    void leaveAndTravelCountBothDatesAndOmitContactDetails() {
        var data = new BusinessDetail();
        data.setCategory("事假");
        data.setContact("交接人联系方式");
        data.setDestination("上海");
        data.setEstimate("520.50");
        when(documents.decode("period")).thenReturn(data);
        assertThat(cards.describe(ApplicationType.LEAVE, "period", null, day, day, null, null, null, null))
                .containsExactly(new Field("请假类型", "事假"), new Field("开始日期", "2026-10-07"),
                        new Field("结束日期", "2026-10-07"), new Field("时长", "1 天"));
        assertThat(cards.describe(ApplicationType.TRIP, "period", null, day, day.plusDays(2), null, null, null, null))
                .containsExactly(new Field("目的地", "上海"), new Field("出发日期", "2026-10-07"),
                        new Field("返回日期", "2026-10-09"), new Field("时长", "3 天"), new Field("预估费用", "¥520.50"));
    }

    @Test
    void financialCardsShowTotalsAndLineCountsWithoutInvoices() {
        var data = new BusinessDetail();
        var line = new BusinessDetail.Line();
        line.setInvoice("票据编号");
        data.setLines(List.of(line, new BusinessDetail.Line()));
        when(documents.decode("lines")).thenReturn(data);
        var amount = new BigDecimal("1234.5");
        for (var type : List.of(ApplicationType.EXPENSE, ApplicationType.PROCUREMENT)) {
            String label = type == ApplicationType.EXPENSE ? "报销金额" : "采购金额";
            assertThat(cards.describe(type, "lines", amount, null, null, null, null, null, null))
                    .containsExactly(new Field(label, "¥1,234.50"), new Field("明细", "2 项"));
        }
    }

    @Test
    void sealAndRoomShowDocumentAndBookingDetails() {
        var data = new BusinessDetail();
        data.setCategory("合同章");
        data.setDocument("终稿");
        data.setCopies("2");
        data.setRecipient("采购部");
        when(documents.decode("seal")).thenReturn(data);
        assertThat(cards.describe(ApplicationType.SEAL, "seal", null, null, null, null, null, null, null))
                .containsExactly(new Field("印章类型", "合同章"), new Field("文件版本", "终稿"),
                        new Field("用印份数", "2 份"), new Field("接收单位", "采购部"));
        assertThat(cards.describe(ApplicationType.ROOM, null, null, null, null, "会议室一",
                day.atTime(8, 30), day.atTime(10, 0), 3))
                .containsExactly(new Field("会议室", "会议室一"), new Field("开始时间", "2026-10-07 08:30"),
                        new Field("结束时间", "2026-10-07 10:00"), new Field("参会人数", "3 人（含组织者）"));
    }

    @Test
    void missingOrUnreadableDetailsDoNotHideIndependentFields() {
        for (var type : ApplicationType.values()) {
            assertThat(cards.describe(type, null, null, null, null, null, null, null, null)).isEmpty();
        }
        when(documents.decode("legacy")).thenThrow(new BusinessException("无法读取旧单"));
        assertThat(cards.describe(ApplicationType.LEAVE, "legacy", null, day, null, null, null, null, null))
                .containsExactly(new Field("开始日期", "2026-10-07"));
    }
}
