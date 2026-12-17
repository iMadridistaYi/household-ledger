package com.family.finance.service.lite;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LiteRulesTest {
    @Test
    void quarterFollowsTheFirstMonthAcrossYears() {
        var november = YearMonth.of(2026, 11);
        assertThat(LiteRules.due(november, november.plusMonths(3), LiteRules.Cycle.QUARTERLY, Set.of())).isTrue();
        assertThat(LiteRules.due(november, november.plusMonths(2), LiteRules.Cycle.QUARTERLY, Set.of())).isFalse();
        assertThat(LiteRules.due(november, november.minusMonths(3), LiteRules.Cycle.QUARTERLY, Set.of())).isFalse();
    }

    @Test
    void chosenMonthsAndAnnualOccurrenceRespectStart() {
        var start = YearMonth.of(2026, 11);
        assertThat(LiteRules.due(start, start.plusMonths(12), LiteRules.Cycle.YEARLY, Set.of())).isTrue();
        assertThat(LiteRules.due(start, start.plusMonths(2), LiteRules.Cycle.CUSTOM, Set.of(1))).isTrue();
        assertThat(LiteRules.due(start, start.plusMonths(1), LiteRules.Cycle.CUSTOM, Set.of(1))).isFalse();
    }

    @Test
    void wealthGoldUsesWeightedCostAndTheEnteredRedemptionQuote() {
        var position = LiteRules.position(List.of(buy("10", "500"), buy("10", "700"), sell("5")));
        assertThat(position.grams()).isEqualByComparingTo("15");
        assertThat(position.cost()).isEqualByComparingTo("9000");
        var valuation = LiteRules.estimate(position, decimal("650"), null);
        assertThat(valuation.value()).isEqualByComparingTo("9750");
        assertThat(valuation.profit()).isEqualByComparingTo("750");
        assertThat(valuation.net()).isNull();
        assertThat(LiteRules.estimate(position, decimal("650"), decimal("0.4")).net())
                .isEqualByComparingTo("9711");
    }

    @Test
    void completeDisposalClearsCostAndOversellingIsRejected() {
        assertThat(LiteRules.position(List.of(buy("0.103", "512"), sell("0.103"))).cost()).isZero();
        assertThatThrownBy(() -> LiteRules.position(List.of(buy("10", "500"), sell("10.01"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static LiteRules.GoldChange buy(String grams, String unitPrice) {
        return new LiteRules.GoldChange(decimal(grams), decimal(unitPrice));
    }

    private static LiteRules.GoldChange sell(String grams) {
        return new LiteRules.GoldChange(decimal(grams).negate(), null);
    }

    private static BigDecimal decimal(String value) {
        return new BigDecimal(value);
    }
}
