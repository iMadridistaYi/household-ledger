package com.family.finance.web.lite;

import com.family.finance.service.lite.LiteInventoryService.Kind;
import com.family.finance.service.lite.LiteInventorySummary;
import com.family.finance.service.lite.LiteInventorySummary.Line;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** All views use the same asset denominator. Only the small legend combines rows. */
public record OverviewDistribution(List<Entry> accounts, List<Entry> types, List<Entry> owners,
                                   List<Entry> accountLegend, List<Entry> typeLegend) {
    public record Entry(String label, String owner, BigDecimal amount, BigDecimal percent) {
        public String share() { return percent == null ? "—" : percent.toPlainString() + "%"; }
    }
    private static final Comparator<Entry> ORDER = Comparator.comparing(Entry::amount,
            Comparator.nullsLast(Comparator.reverseOrder()));

    static OverviewDistribution of(List<Line> lines, LiteInventorySummary totals, Map<Long,String> names) {
        var total = totals.assets();
        var accounts = lines.stream().filter(line -> !line.debt())
                .map(line -> entry(line.name(), owner(line.owner(), names), line.amount(), total))
                .sorted(ORDER).toList();
        var types = totals.byType().entrySet().stream()
                .map(e -> entry(Kind.valueOf(e.getKey()).label(), null, e.getValue(), total))
                .sorted(ORDER).toList();
        var owners = totals.byOwner().entrySet().stream()
                .map(e -> entry(owner(e.getKey(), names), null, e.getValue(), total))
                .sorted(ORDER).toList();
        return new OverviewDistribution(accounts, types, owners, legend(accounts, total, " 个账户"),
                legend(types, total, " 类"));
    }

    private static String owner(Long id, Map<Long,String> names) {
        return id == null ? "共同" : names.getOrDefault(id, "历史成员");
    }

    private static Entry entry(String label, String owner, BigDecimal amount, BigDecimal total) {
        return new Entry(label, owner, amount, amount == null || total.signum() == 0 ? null
                : amount.movePointRight(2).divide(total, 1, RoundingMode.HALF_UP));
    }

    private static List<Entry> legend(List<Entry> all, BigDecimal total, String unit) {
        var known = all.stream().filter(row -> row.amount() != null).toList();
        if (known.size() <= 5) return known;
        var result = new ArrayList<>(known.subList(0, 4));
        var other = known.stream().skip(4).map(Entry::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        result.add(entry("其他 " + (known.size() - 4) + unit, null, other, total));
        return List.copyOf(result);
    }
}
