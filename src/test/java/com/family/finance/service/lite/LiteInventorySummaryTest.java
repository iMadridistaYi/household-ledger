package com.family.finance.service.lite;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LiteInventorySummaryTest {
    @Test
    void balancesKeepAssetsDebtsAndMemberGroupsSeparate() {
        var summary = LiteInventorySummary.of(List.of(
                new LiteInventorySummary.Line(1L, "储蓄卡", "CASH", 7L, false, new BigDecimal("75")),
                new LiteInventorySummary.Line(2L, "共同现金", "CASH", null, false, new BigDecimal("25")),
                new LiteInventorySummary.Line(3L, "房贷", "MORTGAGE", 7L, true, new BigDecimal("30")),
                new LiteInventorySummary.Line(4L, "其他", "OTHER", 7L, false, null),
                new LiteInventorySummary.Line(5L, "明确为零", "OTHER", 7L, false, BigDecimal.ZERO)));
        assertThat(summary.assets()).isEqualByComparingTo("100");
        assertThat(summary.debts()).isEqualByComparingTo("30");
        assertThat(summary.net()).isEqualByComparingTo("70");
        assertThat(summary.missing()).isEqualTo(1);
        assertThat(summary.byOwner().get(7L)).isEqualByComparingTo("75");
        assertThat(summary.byOwner().get(null)).isEqualByComparingTo("25");
        assertThat(summary.byType().get("CASH")).isEqualByComparingTo("100");
    }
}
