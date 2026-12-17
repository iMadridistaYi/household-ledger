package com.family.finance.web.lite;

import com.family.finance.repository.LiteInventoryMapper.AssetTotal;
import com.family.finance.repository.LiteInventoryMapper.Balance;
import com.family.finance.repository.LiteLoanMapper.Repayment;
import com.family.finance.repository.LiteMonthMapper.Month;
import com.family.finance.web.lite.LiteController.OverviewPoint;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import static java.math.BigDecimal.valueOf;
import static org.assertj.core.api.Assertions.assertThat;

class OverviewInsightsTest {
    private static final YearMonth DEC = YearMonth.of(2026, 12);

    private AssetTotal snapshot(int monthsAgo, long net) {
        return new AssetTotal(DEC.minusMonths(monthsAgo).atDay(1), valueOf(net + 100), valueOf(100));
    }

    @Test void growthUsesPreviousDecemberEvenWhenCurrentSelectionIsDecember() {
        var result = OverviewInsights.growth(DEC, List.of(snapshot(0, 462800), snapshot(1, 436400),
                snapshot(12, 240000), snapshot(13, 999999), snapshot(-1, 999999)), Map.of());
        assertThat(result.basis()).isEqualTo("年初");
        assertThat(result.increase()).isEqualByComparingTo("222800");
        assertThat(result.average()).isEqualByComparingTo("18566.67");
        assertThat(result.rows().getLast().delta()).isEqualByComparingTo("26400");
        assertThat(result.rows().get(10).delta()).isNull();
    }

    @Test void missingDecemberUsesFirstPublicationAndKeepsGaps() {
        var date = DEC.atDay(1);
        var result = OverviewInsights.growth(DEC, List.of(snapshot(0, 0), snapshot(4, 100)),
                Map.of(date, new Month(date, 2, 1, 1, null, 1)));
        assertThat(result.basis()).isEqualTo("8 月起点");
        assertThat(result.average()).isEqualByComparingTo("-25");
        assertThat(result.rows().getLast().reopened()).isTrue();
        assertThat(result.rows().getLast().delta()).isNull();
        assertThat(result.rows().getLast().cumulative()).isEqualByComparingTo("-100");
    }

    @Test void missingSecondValueAndNegativeStartingPointDoNotInventRates() {
        assertThat(OverviewInsights.growth(DEC, List.of(), Map.of()).increase()).isNull();
        assertThat(OverviewInsights.growth(DEC, List.of(snapshot(0, 100)), Map.of()).increase()).isNull();
        var result = OverviewInsights.growth(DEC, List.of(snapshot(2, -10), snapshot(0, 50)), Map.of());
        assertThat(result.increase()).isEqualByComparingTo("60");
        assertThat(result.percent()).isEqualTo("—");
    }

    @Test void zeroIncomeCountsAsEnteredButCannotBeADenominator() {
        var zero = point(0, 500, 0, false);
        assertThat(zero.settled()).isTrue();
        assertThat(zero.savingRate()).isEqualTo("—");
        assertThat(point(37000, 18000, 0, false).savingRate()).isEqualTo("51.4%");
        assertThat(point(100, 125, 0, false).savingRate()).isEqualTo("-25.0%");
        assertThat(point(100, 10, 1, false).savingRate()).isEqualTo("—");
        assertThat(point(100, 10, 0, true).savingRate()).isEqualTo("—");
    }

    private OverviewPoint point(int income, int spending, long missing, boolean reopened) {
        return new OverviewPoint(DEC.toString(), null, null, valueOf(income), valueOf(spending), missing, true, reopened);
    }

    @Test void repaymentProgressIncludesClosedLoansAndWeightsByOpening() {
        assertThat(OverviewInsights.summarize(List.of()).progress()).isEqualTo("—");
        var loans = OverviewInsights.summarize(List.of(
                new Repayment(1, "A", valueOf(10000), valueOf(10000), valueOf(8000)),
                new Repayment(2, "B", valueOf(30000), valueOf(0), valueOf(0))));
        assertThat(loans.closed()).isEqualTo(1);
        assertThat(loans.remaining()).isEqualByComparingTo("30000");
        assertThat(loans.year()).isEqualByComparingTo("8000");
        assertThat(loans.progress()).isEqualTo("25.0%");
    }

    private Balance cash(long id, long owner, int amount) {
        return new Balance(id, owner, "Account", "CASH", valueOf(amount), true, null, null, null, null, null,
                null, null, null, null, null);
    }

    @Test void changedOwnerKeepsContinuityButNewAndAbsentAccountsHaveNoDelta() {
        var rows = OverviewInsights.compare(List.of(cash(1, 2, 100), cash(3, 1, 200)),
                List.of(cash(1, 1, 90), cash(2, 1, 300)));
        assertThat(rows.getFirst().delta()).isEqualByComparingTo("-10");
        assertThat(rows.get(1).note()).isEqualTo("新增");
        assertThat(rows.get(2).note()).isEqualTo("本月未列入");
        assertThat(rows.get(1).delta()).isNull();
        assertThat(rows.get(2).delta()).isNull();
    }
}
