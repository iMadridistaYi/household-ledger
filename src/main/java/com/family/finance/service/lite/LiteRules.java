package com.family.finance.service.lite;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;

public final class LiteRules {
    public enum Cycle { MONTHLY, QUARTERLY, HALF_YEARLY, YEARLY, CUSTOM }

    public record GoldChange(BigDecimal gramsDelta, BigDecimal unitCost) {}
    public record Position(BigDecimal grams, BigDecimal cost) {}
    public record Valuation(BigDecimal value, BigDecimal profit, BigDecimal net) {}

    private LiteRules() {}

    public static boolean due(YearMonth start, YearMonth month, Cycle cycle, Set<Integer> custom) {
        long elapsed = ChronoUnit.MONTHS.between(start, month);
        if (elapsed < 0) return false;
        return switch (cycle) {
            case MONTHLY -> true;
            case QUARTERLY -> elapsed % 3 == 0;
            case HALF_YEARLY -> elapsed % 6 == 0;
            case YEARLY -> elapsed % 12 == 0;
            case CUSTOM -> custom.contains(month.getMonthValue());
        };
    }

    public static Position position(List<GoldChange> events) {
        BigDecimal grams = BigDecimal.ZERO;
        BigDecimal cost = BigDecimal.ZERO;
        for (GoldChange event : events) {
            BigDecimal delta = event.gramsDelta();
            BigDecimal remaining = grams.add(delta);
            if (remaining.signum() < 0) throw new IllegalArgumentException("减少克数超过当时持有量");
            if (delta.signum() > 0) {
                if (event.unitCost() == null || event.unitCost().signum() <= 0) {
                    throw new IllegalArgumentException("买入单价必须大于零");
                }
                cost = cost.add(delta.multiply(event.unitCost()));
            } else if (delta.signum() < 0) {
                cost = remaining.signum() == 0 ? BigDecimal.ZERO
                        : cost.multiply(remaining).divide(grams, MathContext.DECIMAL128);
            } else {
                throw new IllegalArgumentException("克数必须大于零");
            }
            grams = remaining;
        }
        return new Position(grams, cost);
    }

    public static Valuation estimate(Position position, BigDecimal redemptionPrice, BigDecimal feePercent) {
        if (redemptionPrice.signum() <= 0) throw new IllegalArgumentException("赎回价必须大于零");
        BigDecimal gross = position.grams().multiply(redemptionPrice);
        BigDecimal net = null;
        if (feePercent != null) {
            if (feePercent.signum() < 0 || feePercent.compareTo(BigDecimal.valueOf(100)) > 0) {
                throw new IllegalArgumentException("费率须在 0% 到 100% 之间");
            }
            net = cents(gross.multiply(BigDecimal.ONE.subtract(feePercent.movePointLeft(2))));
        }
        return new Valuation(cents(gross), cents(gross.subtract(position.cost())), net);
    }

    public static BigDecimal cents(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP);
    }
}
