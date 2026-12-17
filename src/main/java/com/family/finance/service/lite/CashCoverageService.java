package com.family.finance.service.lite;

import com.family.finance.repository.CashCoverageMapper;
import com.family.finance.repository.CashCoverageMapper.*;
import com.family.finance.repository.LiteExpenseMapper.Item;
import com.family.finance.service.lite.LiteInventoryService.CashAssets;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class CashCoverageService {
    private final CashCoverageMapper mapper;
    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final BigDecimal THREE = BigDecimal.valueOf(3);
    // Display keys only. Database template IDs are positive.
    private static final long ONCE = 0, REPAYMENT = -1;

    public record Choice(long id, String name, boolean selected, boolean archived,
                         BigDecimal total, BigDecimal average) {
        public String field() { return id == ONCE ? "includeOnce" : id == REPAYMENT ? "includeRepayment" : "templateIds"; }
        public String value() { return id > 0 ? Long.toString(id) : "true"; }
    }
    public record Monthly(YearMonth month, BigDecimal amount) {}
    public record Alert(long id, String name, BigDecimal amount, BigDecimal average, BigDecimal extra,
                        BigDecimal delta, BigDecimal percent, List<Monthly> series) {
        public BigDecimal sum() { return amount.multiply(THREE).subtract(delta); }
        boolean matches(AlertRule rule) {
            return delta.compareTo(rule.minExtra().multiply(THREE)) >= 0
                    && delta.movePointRight(2).compareTo(sum().multiply(rule.minRate())) >= 0;
        }
        public int barHeight(BigDecimal value) {
            var peak = series.stream().map(Monthly::amount).max(BigDecimal::compareTo).orElseThrow();
            return value.multiply(BigDecimal.valueOf(66)).divide(peak,0,RoundingMode.HALF_UP).intValue();
        }
    }
    public record Comparison(AlertRule rule, List<Alert> candidates, List<Alert> alerts, String reason, YearMonth missing) {
        static Comparison unavailable(AlertRule rule, String reason, YearMonth missing) {
            return new Comparison(rule, List.of(), List.of(), rule.enabled() ? reason : "支出异常提醒已关闭",
                    rule.enabled() ? missing : null);
        }
        public AlertRule defaults() { return AlertRule.DEFAULT; }
        public int compared() { return rule.enabled() ? candidates.size() : 0; }
        public List<Alert> top() { return alerts.stream().limit(2).toList(); }
    }
    public record Dashboard(long revision, String fingerprint, List<Choice> choices, List<Monthly> history,
                            String scope, BigDecimal average, BigDecimal duration, String reason,
                            String cashNote, Comparison comparison, String period) {
        public List<Choice> visible() { return choices.stream().filter(c -> !c.archived()).toList(); }
        public List<Choice> archived() { return choices.stream().filter(Choice::archived).toList(); }
    }
    public static class Conflict extends RuntimeException {}

    private Preference preference(long family) {
        return Objects.requireNonNullElse(mapper.preference(family), new Preference("ALL", true, true, 0));
    }

    private static String fingerprint(List<Candidate> candidates) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(candidates.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Transactional
    public void save(long family, YearMonth month, long revision, String fingerprint,
                     List<Long> ids, boolean once, boolean repayment) {
        save(family,month,revision,fingerprint,ids,once,repayment,null);
    }

    public Goal goal(long family, int year) {
        return Objects.requireNonNullElse(mapper.goal(family, year), new Goal(null,0));
    }

    public Standards standards(long family) {
        return Objects.requireNonNullElse(mapper.standards(family), new Standards(30,50,10,100,0));
    }

    public int months(long family) { return Objects.requireNonNullElse(mapper.months(family),3); }

    @Transactional
    public void saveGoal(long family, int year, String input, long revision) {
        var amount = input.isBlank() ? null : AlertRule.threshold(input.trim());
        mapper.lock(family);
        if (goal(family,year).revision()!=revision) throw new Conflict();
        mapper.saveGoal(family,year,amount,Math.incrementExact(revision));
    }

    @Transactional
    public void saveStandards(long family, Standards s) {
        s.validate();
        mapper.lock(family);
        if (standards(family).revision()!=s.revision()) throw new Conflict();
        mapper.saveStandards(family,new Standards(s.saving(),s.debt(),s.liquidity(),s.completeness(),Math.incrementExact(s.revision())));
    }

    @Transactional
    public void save(long family, YearMonth month, long revision, String fingerprint,
                     List<Long> ids, boolean once, boolean repayment, Integer months) {
        if (months!=null && (months<1 || months>120)) throw new IllegalArgumentException("预留月数须在 1 至 120 之间");
        mapper.lock(family);
        var candidates = mapper.candidates(family, month.atDay(1));
        if (revision != preference(family).revision() || !fingerprint(candidates).equals(fingerprint)) throw new Conflict();
        var allowed = candidates.stream().map(Candidate::id).collect(Collectors.toSet());
        if ((!once && !repayment && ids.isEmpty()) || !allowed.containsAll(ids) || new HashSet<>(ids).size()!=ids.size())
            throw new IllegalArgumentException("请选择有效的支出项目");
        boolean all = once && repayment && ids.size() == allowed.size();
        mapper.save(family, new Preference(all ? "ALL" : "CUSTOM", once, repayment, revision + 1));
        if (months!=null) mapper.reserve(family,months);
        mapper.clear(family);
        if (!all && !ids.isEmpty()) mapper.selectTemplates(family, ids);
    }

    private AlertRule rule(long family) {
        return Objects.requireNonNullElse(mapper.rule(family), AlertRule.DEFAULT);
    }

    @Transactional
    public void saveRule(long family, long revision, String enabled, String amount, String rate) {
        if (!"true".equals(enabled) && !"false".equals(enabled))
            throw new IllegalArgumentException("请选择是否开启提醒");
        mapper.lock(family);
        var current = rule(family);
        if (current.revision() != revision) throw new Conflict();
        boolean on = Boolean.parseBoolean(enabled);
        mapper.saveRule(family, new AlertRule(on, on ? AlertRule.threshold(amount) : current.minExtra(),
                on ? AlertRule.threshold(rate) : current.minRate(), Math.incrementExact(revision)));
    }

    public Dashboard dashboard(long family, YearMonth month, CashAssets cash, boolean open, boolean published,
                               List<Item> items) {
        var candidates = mapper.candidates(family, month.atDay(1));
        var preference = preference(family);
        var selected = new HashSet<>(mapper.selected(family));
        var rows = mapper.history(family, month.minusMonths(3).atDay(1), month.atDay(1));
        return calculate(month, cash, open, published, preference, candidates, selected, rows, items, rule(family));
    }

    static Dashboard calculate(YearMonth month, CashAssets cash, boolean open, boolean published, Preference pref,
                               List<Candidate> candidates, Set<Long> ids, List<History> rows, List<Item> items, AlertRule rule) {
        var past = new TreeMap<YearMonth, Map<Long, BigDecimal>>();
        for (var row : rows) {
            var values = past.computeIfAbsent(YearMonth.from(row.monthStart()), k -> new HashMap<>());
            if (row.amount()==null) continue;
            long key = row.loanPaymentId()!=null ? REPAYMENT : row.templateId()==null ? ONCE : row.templateId();
            values.merge(key, row.amount(), BigDecimal::add);
        }
        var duplicates = candidates.stream().collect(Collectors.groupingBy(Candidate::name, Collectors.counting()));
        var names = new HashMap<Long,String>();
        boolean all = "ALL".equals(pref.mode());
        var choices = new ArrayList<Choice>();
        for (var c : candidates) {
            String name = c.name() + (duplicates.get(c.name()) > 1 ? " #" + c.id() : "");
            names.put(c.id(), name);
            choices.add(choice(past, c.id(), name, all || ids.contains(c.id()), !c.active()));
        }
        choices.add(choice(past, REPAYMENT, "借款还款（含利息）", pref.includeRepayment(), false));
        choices.add(choice(past, ONCE, "临时支出", pref.includeOnce(), false));
        var selected = choices.stream().filter(Choice::selected).map(Choice::id).collect(Collectors.toSet());
        var history = new ArrayList<Monthly>();
        for (var entry : past.entrySet()) {
            var total = entry.getValue().entrySet().stream().filter(e -> selected.contains(e.getKey()))
                    .map(Map.Entry::getValue).reduce(ZERO, BigDecimal::add);
            history.add(new Monthly(entry.getKey(), total));
        }
        var sum = history.stream().map(Monthly::amount).reduce(ZERO, BigDecimal::add);
        int n = history.size();
        String reason = !cash.recorded() ? "本月未记录现金归类" : cash.lines().isEmpty() ? "暂无计入现金资产的账户"
                : cash.awaitingBalance() ? "现金余额待录入" : n == 0 ? "前三个月还没有已提交的支出"
                : sum.signum()==0 ? "所选项目月均支出为零" : average(sum,n).signum()==0 ? "月均支出不足一分钱" : null;
        BigDecimal duration = reason == null ? cash.total().multiply(BigDecimal.valueOf(n))
                .divide(sum, 1, RoundingMode.HALF_UP) : null;
        String note = open ? (published ? "盘点已重开 · 沿用上次提交值" : "盘点中 · 暂估") : "盘点已提交";
        if (cash.review()>0) note += " · " + cash.review() + " 个账户待归类";
        if (!cash.awaitingBalance() && cash.lines().stream().anyMatch(c -> c.amount()==null)) note += " · 部分余额缺失";
        if ((!open || published) && (cash.review()>0 || cash.estimated())) note += " · 暂估";
        return new Dashboard(pref.revision(), fingerprint(candidates), choices, history,
                all ? "全部支出" : "自选 " + selected.size() + " 项", average(sum,n), duration, reason, note,
                compare(month, past, names, items, rule), month.minusMonths(3) + " 至 " + month.minusMonths(1));
    }

    private static Choice choice(Map<YearMonth,Map<Long,BigDecimal>> past, long key, String label,
                                 boolean selected, boolean inactive) {
        var amounts = past.values().stream().map(m -> m.get(key)).filter(Objects::nonNull).toList();
        var total = amounts.stream().reduce(ZERO,BigDecimal::add);
        return new Choice(key,label,selected,inactive && amounts.isEmpty(),total,average(total,past.size()));
    }

    private static BigDecimal average(BigDecimal sum, int n) {
        return n == 0 ? null : sum.divide(BigDecimal.valueOf(n), 2, RoundingMode.HALF_UP);
    }

    private static Comparison compare(YearMonth month, Map<YearMonth,Map<Long,BigDecimal>> past,
                                      Map<Long,String> names, List<Item> items, AlertRule rule) {
        if (items.stream().noneMatch(i -> "CONFIRMED".equals(i.status())))
            return Comparison.unavailable(rule, "本月还没有确认的支出", null);
        for (int i=3; i>0; i--) {
            var missing = month.minusMonths(i);
            if (!past.containsKey(missing))
                return Comparison.unavailable(rule, "还缺 " + (3-past.size()) + " 个月的已提交支出", missing);
        }
        var candidates = new ArrayList<Alert>();
        for (var item : items) {
            Long id = item.templateId();
            if (id==null || item.loanPaymentId()!=null || !"CONFIRMED".equals(item.status())) continue;
            var series = new ArrayList<Monthly>();
            for (var e : past.entrySet())
                if (e.getValue().containsKey(id)) series.add(new Monthly(e.getKey(),e.getValue().get(id)));
            if (series.size()!=3) continue;
            var sum = series.stream().map(Monthly::amount).reduce(ZERO,BigDecimal::add);
            if (sum.signum()<=0) continue;
            // Compare before rounding the three-month mean.
            var delta = item.amount().multiply(THREE).subtract(sum);
            series.add(new Monthly(month,item.amount()));
            candidates.add(new Alert(id,names.getOrDefault(id,item.name()),item.amount(),average(sum,3),average(delta,3),delta,
                    delta.movePointRight(2).divide(sum,1,RoundingMode.HALF_UP),series));
        }
        candidates.sort(Comparator.comparing(Alert::delta).reversed().thenComparingLong(Alert::id));
        if (!rule.enabled()) return new Comparison(rule, candidates, List.of(), "支出异常提醒已关闭", null);
        var alerts = candidates.stream().filter(row -> row.matches(rule)).toList();
        return new Comparison(rule, candidates, alerts, candidates.isEmpty() ? "暂无连续三个月可比较的支出项目"
                : alerts.isEmpty() ? "已对比 " + candidates.size() + " 项，未发现明显增加" : null,null);
    }
}
