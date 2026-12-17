package com.family.finance.web.lite;

import com.family.finance.repository.CashCoverageMapper.Standards;
import com.family.finance.service.lite.CashCoverageService.Dashboard;
import com.family.finance.service.lite.LiteInventoryService.CashAssets;
import com.family.finance.service.lite.LiteInventorySummary;
import java.math.BigDecimal;
import java.util.List;
import static java.math.BigDecimal.*;
import static java.math.RoundingMode.FLOOR;
import static java.math.RoundingMode.HALF_UP;

public final class HouseholdPlan {
    private HouseholdPlan() {}

    public record Progress(BigDecimal baseTarget, BigDecimal percent, BigDecimal difference) {
        public BigDecimal width() { return percent.max(ZERO).min(valueOf(100)); }
    }

    static Progress progress(BigDecimal base, BigDecimal growth, BigDecimal goal) {
        if (goal==null || base==null || growth==null) return null;
        return new Progress(base.add(goal), growth.movePointRight(2).divide(goal,1,HALF_UP), growth.subtract(goal));
    }

    public record Reserve(BigDecimal target, BigDecimal left, BigDecimal freeMonths, BigDecimal share) {
        public boolean shortfall() { return left.signum()<0; }
        public BigDecimal other() { return valueOf(100).subtract(share); }
    }

    static Reserve reserve(BigDecimal cash, BigDecimal average, int months) {
        if (average==null || average.signum()<=0) return null;
        var target = average.multiply(valueOf(months));
        var left = cash.subtract(target);
        return new Reserve(target,left,left.max(ZERO).divide(average,1,HALF_UP),
                cash.min(target).movePointRight(2).divide(cash.max(target),1,HALF_UP));
    }

    public record Metric(String name, String actual, String standard, Integer points) {}
    public record Health(List<Metric> items, Integer score, String reason) {}

    static Metric metric(String name, BigDecimal numerator, BigDecimal denominator, int target,
                         boolean maximum, boolean months) {
        String unit = months ? " 个月" : "%";
        String standard = (maximum ? "至多 " : "至少 ") + target + unit;
        if (numerator==null || denominator==null || denominator.signum()<=0)
            return new Metric(name,"待补齐",standard,null);
        var actual = months ? numerator : numerator.movePointRight(2);
        var required = denominator.multiply(valueOf(target));
        // Score before rounding the displayed ratio. A debt-free household meets the cap.
        int points = maximum
                ? actual.compareTo(required)<=0 ? 20 : required.multiply(valueOf(20)).divide(actual,0,FLOOR).intValueExact()
                : actual.max(ZERO).min(required).multiply(valueOf(20)).divide(required,0,FLOOR).intValueExact();
        return new Metric(name,actual.divide(denominator,1,HALF_UP)+unit,standard,points);
    }

    static Health health(Standards rules, int months, Dashboard data, CashAssets cash, LiteInventorySummary totals,
                         boolean open, BigDecimal surplus, BigDecimal income, int settled, int elapsed) {
        boolean balance = !open && totals.missing()==0 && totals.showAssets();
        boolean ready = balance && cash.recorded() && !cash.estimated() && cash.review()==0
                && !cash.awaitingBalance() && !cash.lines().isEmpty() && cash.lines().stream().allMatch(l -> l.amount()!=null);
        var assets = balance ? totals.assets() : null;
        var liquid = ready ? cash.total() : null;
        // Compare the exact three-month average without rounding a repeating decimal to cents.
        var sum = data.history().stream().map(entry -> entry.amount()).reduce(ZERO,BigDecimal::add);
        var items = List.of(
            metric("现金保障",data.history().size()==3 && ready ? liquid.multiply(valueOf(3)) : null,sum,months,false,true),
            metric("家庭储蓄率",surplus,income,rules.saving(),false,false),
            metric("资产负债率",totals.debts(),assets,rules.debt(),true,false),
            metric("现金资产占比",liquid,assets,rules.liquidity(),false,false),
            metric("收支完整度",valueOf(settled),valueOf(elapsed),rules.completeness(),false,false));
        String reason = open ? "本月盘点提交后评分" : !balance ? "请补齐账户余额"
                : !ready ? "请核对现金归类与余额" : data.history().size()<3 ? "需要前三个月已提交的支出"
                : data.reason()!=null ? data.reason()
                : totals.assets().signum()<=0 ? "总资产须大于零"
                : income==null || income.signum()<=0 ? "需要已核对月份的正收入" : null;
        return new Health(items,reason==null ? items.stream().mapToInt(Metric::points).sum() : null,reason);
    }
}
