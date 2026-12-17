package com.family.finance.web.lite;

import com.family.finance.service.lite.LiteInventorySummary;
import com.family.finance.service.lite.LiteInventorySummary.Line;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OverviewDistributionTest {
    @Test
    void groupsOnlyLegendTailAndKeepsSameNameAccountsSeparate() {
        var lines = LongStream.rangeClosed(1, 7)
                .mapToObj(id -> new Line(id, "储蓄", "CASH", id == 1 ? null : 1L, false, BigDecimal.valueOf(id)))
                .toList();
        var view = OverviewDistribution.of(lines, LiteInventorySummary.of(lines), Map.of(1L, "甲"));
        assertThat(view.accounts()).hasSize(7);
        assertThat(view.accountLegend()).hasSize(5);
        assertThat(view.accountLegend().get(4).amount()).isEqualByComparingTo("6");
        assertThat(view.accountLegend().get(4).share()).isEqualTo("21.4%");
        assertThat(view.types().getFirst().amount()).isEqualByComparingTo("28");
        assertThat(view.owners()).extracting(OverviewDistribution.Entry::label).containsExactly("甲", "共同");
    }

    @Test
    void excludesDebtsAndDistinguishesMissingBalanceFromZero() {
        var lines = List.of(new Line(1, "余额", "CASH", 2L, false, BigDecimal.ZERO),
                new Line(2, "缺失", "FUND", null, false, null),
                new Line(3, "负债", "LOAN", null, true, BigDecimal.TEN));
        var view = OverviewDistribution.of(lines, LiteInventorySummary.of(lines), Map.of());
        assertThat(view.accounts()).hasSize(2);
        assertThat(view.accounts().getLast().amount()).isNull();
        assertThat(view.accountLegend()).hasSize(1);
        assertThat(view.accountLegend().getFirst().share()).isEqualTo("—");
        assertThat(view.owners().getFirst().label()).isEqualTo("历史成员");
    }
}
