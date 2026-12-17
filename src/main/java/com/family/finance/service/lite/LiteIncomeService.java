package com.family.finance.service.lite;

import com.family.finance.repository.LiteIncomeMapper;
import com.family.finance.repository.LiteIncomeMapper.Income;
import com.family.finance.repository.LiteMonthMapper;
import com.family.finance.service.member.MemberDirectory;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.*;
import java.time.Instant;
import com.family.finance.repository.LiteIncomeMapper.Bonus;
import org.springframework.dao.DuplicateKeyException;
import java.util.stream.IntStream;

@Service
@RequiredArgsConstructor
public class LiteIncomeService {
    public record Summary(YearMonth month, List<Income> entries, BigDecimal gross, BigDecimal net,
                          List<Long> expected, List<Long> missingIds, List<Bonus> awards) {
        public boolean present() { return !entries.isEmpty() || !awards.isEmpty(); }
        public long missing() { return missingIds.size(); }
    }

    private final LiteIncomeMapper income;
    private final LiteMonthMapper months;
    private final MemberDirectory members;

    public Summary summary(long family, YearMonth month) {
        return trend(family, month, 1).getFirst();
    }

    public List<Summary> trend(long family, YearMonth month, int length) {
        LiteMonths.valid(month);
        var start = month.minusMonths(length - 1L);
        var rows = income.range(family, start.atDay(1), month.atDay(1));
        var awards = income.paid(family, start.atDay(1), month.atDay(1));
        var directory = members.listAll(family);
        // 代录可以早于成员注册。从最早一笔月收入起，之后的空月也应提示缺报。
        var starts = income.starts(family).stream().collect(java.util.stream.Collectors.toMap(
                LiteIncomeMapper.Start::memberId, LiteIncomeMapper.Start::firstMonth));
        return IntStream.range(0, length).mapToObj(start::plusMonths).map(item -> {
            var entries = rows.stream().filter(row -> row.monthStart().equals(item.atDay(1))).toList();
            var paid = awards.stream().filter(b -> item.atDay(1).equals(b.paidMonth())).toList();
            var expected = directory.stream()
                    .filter(member -> member.getCreatedAt() == null
                            || paid.stream().anyMatch(b -> b.memberId() == member.getId())
                            || !starts.getOrDefault(member.getId(), java.time.LocalDate.MAX).isAfter(item.atEndOfMonth())
                            || !member.getCreatedAt().toLocalDate().isAfter(item.atEndOfMonth()))
                    .filter(member -> member.getArchivedAt() == null
                            || !member.getArchivedAt().toLocalDate().isBefore(item.atDay(1)))
                    .map(member -> member.getId()).toList();
            var missing = expected.stream().filter(id -> entries.stream().noneMatch(row -> row.memberId() == id)).toList();
            return new Summary(item, entries, java.util.stream.Stream.concat(entries.stream().map(Income::gross), paid.stream().map(Bonus::gross)).reduce(BigDecimal.ZERO, BigDecimal::add),
                    java.util.stream.Stream.concat(entries.stream().map(Income::net), paid.stream().map(Bonus::net)).reduce(BigDecimal.ZERO, BigDecimal::add), expected, missing, paid);
        }).toList();
    }

    public record Book(List<Income> rows, List<Bonus> bonuses) {}

    public List<Bonus> undated(long family, int year) {
        return income.bonuses(family, year).stream().filter(b -> b.paidMonth() == null).toList();
    }

    public Book book(long family, YearMonth selected) {
        LiteMonths.valid(selected);
        var bonuses = new ArrayList<>(income.bonuses(family, selected.getYear()));
        income.paid(family, selected.minusMonths(11).atDay(1), selected.withMonth(12).atDay(1)).stream()
                .filter(b -> b.bonusYear() != selected.getYear()).forEach(bonuses::add);
        return new Book(income.range(family, selected.minusMonths(11).atDay(1),
                selected.withMonth(12).atDay(1)), bonuses);
    }

    // Items 1–12 are calendar months. Item 13 identifies the award independently of its payment month.
    public record Input(int item, String salaryGross, String salaryNet, String otherIncome, String employerFund, String paidMonth) {
        public Input(int item,String a,String b,String c,String d) { this(item,a,b,c,d,null); }
    }
    public record Edit(long memberId, int year, long version, Input row) {}
    public record Batch(String name, int year, List<Input> rows) {}
    public record Line(int item, long version, BigDecimal salaryGross, BigDecimal salaryNet, BigDecimal otherIncome,
                       BigDecimal employerFund, BigDecimal gross, BigDecimal net, java.time.LocalDate paidMonth) {}
    public record Preview(UUID token, Instant expires, long family, long actor, long memberId, String name,
                          int year, List<Line> lines) {}

    private static BigDecimal parseAmount(String text) {
        if (text == null || text.isBlank()) return BigDecimal.ZERO;
        if (!text.matches("[0-9]{1,16}(\\.[0-9]{1,2})?"))
            throw new IllegalArgumentException("请填写非负金额，最多两位小数");
        return new BigDecimal(text);
    }

    static Line calculate(int year, Input r, long version) {
        if (r == null || r.item < 1 || r.item > 13 || version < 0)
            throw new IllegalArgumentException("请检查月份与版本");
        boolean bonus = r.item == 13;
        try {
            if (year < 1900 || year > LiteMonths.current().getYear())
                throw new IllegalArgumentException("年份无效");
            if (!bonus) LiteMonths.valid(YearMonth.of(year, r.item));
            if (Arrays.asList(r.salaryGross,r.salaryNet,r.otherIncome,r.employerFund).stream()
                    .allMatch(v -> v == null || v.isBlank()))
                throw new IllegalArgumentException("请填写金额，无收入请填 0");
            var a = parseAmount(r.salaryGross);
            var b = parseAmount(r.salaryNet);
            var c = parseAmount(r.otherIncome);
            var d = parseAmount(r.employerFund);
            if (bonus && (c.signum() != 0 || d.signum() != 0 || r.salaryGross == null || r.salaryGross.isBlank()
                    || r.salaryNet == null || r.salaryNet.isBlank()))
                throw new IllegalArgumentException("年终奖仅填税前、到手两项，二者必填");
            java.time.LocalDate paid = null;
            if (bonus && r.paidMonth != null && !r.paidMonth.isBlank()) {
                try { paid = LiteMonths.valid(YearMonth.parse(r.paidMonth)).atDay(1); }
                catch (RuntimeException bad) { throw new IllegalArgumentException("请检查到账月份，不能晚于本月"); }
            }
            return new Line(r.item, version, a, b, c, d, LiteMonths.money(a.add(c).add(d)),
                    LiteMonths.money(b.add(c).add(d).add(d)), paid);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException((bonus ? "年终奖" : r.item + " 月") + " · " + e.getMessage());
        }
    }

    private long resolve(long family, String name) {
        var matched = members.listAll(family).stream()
                .filter(m -> m.getArchivedAt() == null && m.getDisplayName().equals(name)).toList();
        if (matched.isEmpty()) throw new IllegalArgumentException("姓名未匹配本家庭启用的成员");
        if (matched.size() > 1) throw new IllegalArgumentException("家庭中有同名成员，请改用手动录入");
        return matched.getFirst().getId();
    }

    public Preview preview(long family, long actor, Batch batch) {
        if (batch == null || batch.rows == null || batch.rows.isEmpty() || batch.rows.size() > 13)
            throw new IllegalArgumentException("请选择 1 至 13 行收入");
        var name = LiteMonths.text(batch.name, 80, true);
        long member = resolve(family, name);
        var sorted = new TreeMap<Integer, Input>();
        for (var row : batch.rows) {
            calculate(batch.year, row, 0);
            if (sorted.put(row.item, row) != null)
                throw new IllegalArgumentException(row.item == 13 ? "年终奖重复" : row.item + " 月重复");
        }
        var versions = new HashMap<Integer, Long>();
        var first = YearMonth.of(batch.year, 1);
        income.range(family, first.atDay(1), first.withMonth(12).atDay(1)).stream()
                .filter(r -> r.memberId() == member)
                .forEach(r -> versions.put(r.monthStart().getMonthValue(), r.version()));
        income.bonuses(family, batch.year).stream().filter(r -> r.memberId() == member)
                .forEach(r -> versions.put(13, r.version()));
        return new Preview(UUID.randomUUID(), Instant.now().plusSeconds(900), family, actor, member, name, batch.year,
                sorted.values().stream().map(r -> calculate(batch.year, r, versions.getOrDefault(r.item, 0L))).toList());
    }

    @Transactional
    public void confirm(long family, long actor, Preview plan, UUID token) {
        if (plan == null || plan.family != family || plan.actor != actor || !plan.token.equals(token)
                || !Instant.now().isBefore(plan.expires) || resolve(family, plan.name) != plan.memberId)
            throw new IllegalArgumentException("预览已失效，请重新核对");
        write(family, actor, plan.memberId, plan.year, plan.lines);
    }

    @Transactional
    public void save(long family, long actor, Edit edit, boolean bonus) {
        if (edit == null || edit.row == null || (edit.row.item == 13) != bonus)
            throw new IllegalArgumentException("请选择工资月份或年终奖");
        write(family, actor, edit.memberId, edit.year, List.of(calculate(edit.year, edit.row, edit.version)));
    }

    private void write(long family, long actor, long member, int year, List<Line> rows) {
        if (income.lockMember(family, member) == null)
            throw new IllegalArgumentException("请选择本家庭启用的成员");
        for (var r : rows) {
            int changed;
            try {
                if (r.item == 13) {
                    var bonus = new Bonus(member, r.gross, r.net, r.version, actor, year, r.paidMonth);
                    changed = r.version == 0 ? income.insertBonus(family, year, bonus) : income.updateBonus(family, year, bonus);
                } else {
                    var date = YearMonth.of(year, r.item).atDay(1);
                    months.ensure(family, date);
                    months.lock(family, date);
                    var data = new Income(date, member, r.gross, r.net, r.version, r.salaryGross,
                            r.salaryNet, r.otherIncome, r.employerFund, actor);
                    changed = r.version == 0 ? income.insert(family, data) : income.update(family, data);
                }
            } catch (DuplicateKeyException stale) {
                changed = 0;
            }
            if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT,
                    (r.item == 13 ? "年终奖" : r.item + " 月") + "已改动，本次未保存，请刷新或重新预览");
        }
    }
}
