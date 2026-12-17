package com.family.finance.web.lite;

import com.family.finance.repository.LiteInventoryMapper;
import com.family.finance.repository.LiteInventoryMapper.AssetTotal;
import com.family.finance.repository.LiteInventoryMapper.Balance;
import com.family.finance.repository.LiteLoanMapper;
import com.family.finance.repository.LiteLoanMapper.Repayment;
import com.family.finance.repository.LiteMonthMapper.Month;
import com.family.finance.service.lite.LiteIncomeService.Summary;
import com.family.finance.service.lite.LiteInventoryService.Kind;
import com.family.finance.web.lite.LiteController.OverviewPoint;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
@RequiredArgsConstructor
public class OverviewInsights {
    private final LiteLoanMapper loans;
    private final LiteInventoryMapper inventory;

    static String rate(BigDecimal amount, BigDecimal base) {
        if (amount == null || base == null || base.signum() <= 0) return "—";
        return amount.movePointRight(2).divide(base, 1, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    public record LoanRow(Repayment loan, String progress) {}
    public record Loans(List<LoanRow> rows, BigDecimal original, BigDecimal paid, BigDecimal year, long closed) {
        public BigDecimal remaining() { return original.subtract(paid); }
        public String progress() { return rate(paid, original); }
    }

    Loans repayments(long family, YearMonth month) {
        return summarize(loans.repayments(family, month.withMonth(1).atDay(1), month.atEndOfMonth()));
    }

    static Loans summarize(List<Repayment> items) {
        var rows = items.stream().map(item -> new LoanRow(item,
                item.remaining().signum() == 0 ? "已结清" : rate(item.paid(), item.opening()))).toList();
        return new Loans(rows, items.stream().map(Repayment::opening).reduce(BigDecimal.ZERO, BigDecimal::add),
                items.stream().map(Repayment::paid).reduce(BigDecimal.ZERO, BigDecimal::add),
                items.stream().map(Repayment::thisYear).reduce(BigDecimal.ZERO, BigDecimal::add),
                items.stream().filter(i -> i.remaining().signum() == 0).count());
    }

    public record GrowthRow(YearMonth month, BigDecimal net, BigDecimal delta, BigDecimal cumulative,
                            boolean reopened, int height) {}
    public record Growth(YearMonth start, BigDecimal base, YearMonth end, BigDecimal last,
                         BigDecimal increase, BigDecimal average, List<GrowthRow> rows) {
        public String percent() { return rate(increase, base); }
        public String basis() { return start == null ? "起点" : start.getMonthValue() == 12
                && end.getYear() != start.getYear() ? "年初" : start.getMonthValue() + " 月起点"; }
    }

    // Only published snapshots are supplied. Never derive a growth figure from a draft estimate.
    static Growth growth(YearMonth selected, List<AssetTotal> history, Map<LocalDate, Month> periods) {
        var floor = selected.withMonth(1).minusMonths(1);
        var values = new TreeMap<YearMonth, BigDecimal>();
        for (var item : history) {
            var date = YearMonth.from(item.monthStart());
            if (!date.isBefore(floor) && !date.isAfter(selected))
                values.put(date, item.assets().subtract(item.debts()));
        }
        var start = values.isEmpty() ? null : values.firstKey();
        var end = values.isEmpty() ? null : values.lastKey();
        var base = start == null ? null : values.get(start);
        var last = end == null ? null : values.get(end);
        long duration = start == null ? 0 : ChronoUnit.MONTHS.between(start, end);
        var increase = duration == 0 ? null : last.subtract(base);
        var avg = duration == 0 ? null : increase.divide(BigDecimal.valueOf(duration), 2, RoundingMode.HALF_UP);
        var max = values.values().stream().map(BigDecimal::abs).max(BigDecimal::compareTo).orElse(BigDecimal.ZERO);
        var rows = new ArrayList<GrowthRow>();
        for (int i = 1; i <= selected.getMonthValue(); i++) {
            var date = selected.withMonth(i);
            var net = values.get(date);
            var prev = values.get(date.minusMonths(1));
            var state = periods.get(date.atDay(1));
            int height = net == null || max.signum() == 0 ? 0 :
                    net.abs().movePointRight(2).divide(max, 0, RoundingMode.HALF_UP).intValue();
            rows.add(new GrowthRow(date, net, net == null || prev == null ? null : net.subtract(prev),
                    net == null || date.equals(start) ? null : net.subtract(base),
                    state != null && state.assetsReopened(), height));
        }
        return new Growth(start, base, end, last, increase, avg, rows);
    }

    public record Movement(String name, boolean debt, BigDecimal previous, BigDecimal current,
                           BigDecimal delta, String note) {}

    List<Movement> changes(long family, Month previous, List<Balance> current) {
        return compare(inventory.balances(family, previous.monthStart(), previous.assetPublished()), current);
    }

    static List<Movement> compare(List<Balance> previous, List<Balance> current) {
        var old = new LinkedHashMap<Long,Balance>();
        var now = new LinkedHashMap<Long,Balance>();
        previous.forEach(item -> old.put(item.accountId(), item));
        current.forEach(item -> now.put(item.accountId(), item));
        var ids = new LinkedHashSet<>(now.keySet());
        ids.addAll(old.keySet());
        var rows = new ArrayList<Movement>();
        for (long id : ids) {
            var a = old.get(id);
            var b = now.get(id);
            var label = b == null ? a : b;
            BigDecimal left = a == null ? null : a.amount(), right = b == null ? null : b.amount();
            var delta = left == null || right == null ? null : right.subtract(left);
            rows.add(new Movement(label.name(), Kind.valueOf(label.kind()).debt(), left, right, delta,
                    a == null ? "新增" : b == null ? "本月未列入" : delta == null ? "缺余额" : ""));
        }
        rows.sort(Comparator.comparing((Movement row) -> row.delta() == null ? null : row.delta().abs(),
                Comparator.nullsLast(Comparator.reverseOrder())));
        return rows;
    }

    public record Cell(String label, String path, String month) {
        public boolean done() { return "完成".equals(label); }
    }
    public record Track(String title, List<Cell> cells) {}
    public record CalendarRow(int first, List<Track> tracks) {}

    static List<CalendarRow> calendar(List<Summary> salaries, List<OverviewPoint> flows,
                                      Map<LocalDate,Month> periods, Map<Long,String> names) {
        var tracks = new ArrayList<Track>();
        for (var person : names.entrySet()) {
            long id = person.getKey();
            var cells = new ArrayList<Cell>();
            for (var salary : salaries) {
                boolean present = salary.entries().stream().anyMatch(item -> item.memberId() == id);
                String status = present ? "完成" : salary.expected().contains(id) ? "待填" : "—";
                cells.add(new Cell(status, "/income", salary.month().toString()));
            }
            if (cells.stream().anyMatch(cell -> !cell.label().equals("—")))
                tracks.add(new Track(person.getValue() + "收入", cells));
        }
        var bills = new ArrayList<Cell>();
        var assets = new ArrayList<Cell>();
        var complete = new ArrayList<Cell>();
        for (var flow : flows) {
            var state = periods.get(YearMonth.parse(flow.month()).atDay(1));
            boolean submitted = state != null && !state.assetsOpen();
            bills.add(new Cell(flow.reopened() ? "重开" : flow.submitted() ? "完成" :
                    flow.spending() == null ? "待填" : "待交", "/expenses", flow.month()));
            assets.add(new Cell(submitted ? "完成" : state != null && state.assetsReopened() ? "重开" : "待核",
                    "/inventory", flow.month()));
            complete.add(new Cell(flow.settled() && submitted ? "完成" : "未齐", null, flow.month()));
        }
        tracks.add(new Track("家庭支出", bills));
        tracks.add(new Track("资产盘点", assets));
        tracks.add(new Track("整月完成", complete));
        var halves = new ArrayList<CalendarRow>();
        for (int start : List.of(0, 6)) {
            int from = Math.min(start, flows.size());
            var rows = new ArrayList<Track>();
            for (var track : tracks) {
                var cells = new ArrayList<>(track.cells().subList(from, Math.min(start + 6, flows.size())));
                while (cells.size() < 6) cells.add(new Cell("—", null, null));
                rows.add(new Track(track.title(), cells));
            }
            halves.add(new CalendarRow(start + 1, rows));
        }
        return halves;
    }

    static String brief(List<String> labels) {
        return String.join("、", labels.stream().limit(2).toList()) + (labels.size() > 2 ? " 等 " + labels.size() + " 项" : "");
    }
}
