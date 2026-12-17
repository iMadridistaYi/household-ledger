package com.family.finance.web.lite;

import com.family.finance.web.lite.LiteController.OverviewPoint;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class OverviewPointTest {
    private OverviewPoint point(BigDecimal out, long missing, boolean closed, boolean reopened) {
        return new OverviewPoint("2026-01", null, null, BigDecimal.TEN, out, missing, closed, reopened);
    }

    @Test
    void explicitZeroCountsButMissingReopenedAndPartialMonthsDoNot() {
        var zero = point(BigDecimal.ZERO, 0, true, false);
        assertThat(zero.settled()).isTrue();
        assertThat(zero.surplus()).isEqualByComparingTo("10");
        assertThat(point(null, 0, false, false).surplus()).isNull();
        assertThat(point(BigDecimal.ONE, 1, true, false).settled()).isFalse();
        assertThat(point(BigDecimal.ONE, 0, false, false).settled()).isFalse();
        var reopened = point(BigDecimal.ONE, 0, false, true);
        assertThat(reopened.settled()).isFalse();
        assertThat(reopened.surplus()).isNull();
    }
}
