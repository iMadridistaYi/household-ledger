package com.family.finance.service.lite;

import com.family.finance.repository.LiteExpenseMapper;
import com.family.finance.repository.LiteExpenseMapper.*;
import com.family.finance.repository.LiteMonthMapper;
import com.family.finance.repository.LiteMonthMapper.Month;
import com.family.finance.service.member.MemberDirectory;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class LiteExpenseService {
    public record View(Month month, List<Item> items, List<Template> pending, List<Template> templates,
                       List<Category> categories, BigDecimal total, List<Item> publishedItems,
                       BigDecimal publishedTotal) {}

    public enum Mode { FIXED, VARIABLE }
    public record Change(long templateId, BigDecimal amount, boolean skip, boolean undo) {}
    public record Batch(long revision, BigDecimal total, int remaining, String confirmer, String confirmedAt) {}
    private static final DateTimeFormatter CONFIRMATION_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    public record Bill(Long templateId, Long itemId, String name, Long categoryId, String mode,
                       BigDecimal previous, BigDecimal amount, String status, boolean canUndo, Long loanPaymentId,
                       Item item) {}

    public List<Bill> bills(long family, YearMonth month, View current) {
        var previous = months.get(family, month.minusMonths(1).atDay(1));
        var lastAmounts = new HashMap<Long, BigDecimal>();
        if (previous != null) {
            int version = previous.expensePublished() == null ? previous.expenseDraft() : previous.expensePublished();
            for (var item : expenses.items(family, previous.monthStart(), version)) {
                if (item.templateId() != null && "CONFIRMED".equals(item.status())) {
                    lastAmounts.put(item.templateId(), item.amount());
                }
            }
        }
        var resolved = current.items().stream().filter(i -> i.templateId() != null)
                .collect(Collectors.toMap(Item::templateId, i -> i));
        var rows = new ArrayList<Bill>();
        for (var t : current.templates()) {
            var item = resolved.get(t.id());
            boolean active = current.month().expensesOpen() && due(t, month);
            if (item == null && !active) continue;
            rows.add(new Bill(t.id(), null, item == null ? t.name() : item.name(), t.categoryId(),
                    t.entryMode(), lastAmounts.get(t.id()), item == null ? t.amount() : item.amount(),
                    item == null ? "PENDING" : item.status(), active, null, item));
        }
        for (var item : current.items()) {
            if (item.templateId() == null) rows.add(new Bill(null, item.id(), item.name(), item.categoryId(),
                    item.loanPaymentId() == null ? "ONCE" : "REPAYMENT", null, item.amount(), item.status(), false,
                    item.loanPaymentId(), item));
        }
        return rows;
    }

    private final LiteExpenseMapper expenses;
    private final LiteMonthMapper months;
    private final LiteMonths calendar;
    private final MemberDirectory members;

    public View view(long family, YearMonth month) {
        var state = calendar.view(family, month);
        var date = state.monthStart();
        var items = expenses.items(family, date, state.expenseDraft());
        var templates = expenses.templates(family, date);
        var resolved = items.stream().map(Item::templateId).filter(Objects::nonNull).collect(Collectors.toSet());
        var pending = state.expensesOpen()
                ? templates.stream().filter(row -> !resolved.contains(row.id()) && due(row, month)).toList()
                : List.<Template>of();
        var published = state.expensePublished() == null ? List.<Item>of()
                : state.expensePublished() == state.expenseDraft() ? items
                : expenses.items(family, date, state.expensePublished());
        return new View(state, items, pending, templates, expenses.categories(family), total(items),
                published, state.expensePublished() == null ? null : total(published));
    }

    private static BigDecimal total(List<Item> items) {
        return items.stream().filter(item -> "CONFIRMED".equals(item.status())).map(Item::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static boolean due(Template template, YearMonth month) {
        return template.enabled() && LiteRules.due(YearMonth.from(template.cycleStart()), month,
                LiteRules.Cycle.valueOf(template.cycle()),
                com.family.finance.service.fixedflow.FixedFlowSchedule.parseMonths(template.customMonths()));
    }

    @Transactional
    public void category(long family, YearMonth month, long revision, String name) {
        var state = open(family, month, revision);
        expenses.category(family, LiteMonths.text(name, 80, true));
        months.touch(family, state.monthStart());
    }

    @Transactional
    public void saveItem(long family, long actor, YearMonth month, long revision, Long id, Long category,
                         String name, BigDecimal amount) {
        var state = open(family, month, revision);
        var row = new Item(id == null ? 0 : id, null, category, categoryName(family, category),
                LiteMonths.text(name, 80, true), LiteMonths.money(amount), "CONFIRMED", null,
                actor, LocalDateTime.now(LiteMonths.ZONE).withNano(0));
        int updated = id == null ? expenses.insert(family, state.monthStart(), state.expenseDraft(), row)
                : expenses.edit(family, state.monthStart(), state.expenseDraft(), row);
        if (updated == 0) throw LiteInventoryService.notFound();
        months.touch(family, state.monthStart());
    }

    @Transactional
    public void saveTemplate(long family, YearMonth month, long revision, Long id, Long category, String name,
                             BigDecimal amount, LiteRules.Cycle cycle, String custom, boolean enabled, Mode mode) {
        var state = open(family, month, revision);
        categoryName(family, category);
        var date = state.monthStart();
        var selectedMonths = com.family.finance.service.fixedflow.FixedFlowSchedule.parseMonths(custom);
        if (cycle == LiteRules.Cycle.CUSTOM && selectedMonths.isEmpty()) {
            throw new IllegalArgumentException("请填写 1 到 12 的月份，用逗号分隔");
        }
        var value = mode == Mode.VARIABLE ? null : LiteMonths.money(amount);
        var label = LiteMonths.text(name, 80, true);
        var normalized = cycle == LiteRules.Cycle.CUSTOM
                ? com.family.finance.service.fixedflow.FixedFlowSchedule.formatMonths(selectedMonths) : "";
        Template previous = null;
        long identity;
        if (id == null) {
            var key = new TemplateKey();
            expenses.template(family, key);
            identity = key.id;
        } else {
            previous = template(family, month, id);
            identity = previous.id();
        }
        var start = previous != null && previous.cycle().equals(cycle.name()) ? previous.cycleStart() : date;
        expenses.templateVersion(family, date,
                new Template(identity, start, category, label, value, cycle.name(), normalized, enabled, mode.name()));
        months.touch(family, date);
    }

    @Transactional
    public void resolve(long family, long actor, YearMonth month, long revision, long templateId, BigDecimal amount,
                        boolean skip) {
        batch(family, actor, month, revision, List.of(new Change(templateId, amount, skip, false)));
    }

    @Transactional
    public Batch batch(long family, long actor, YearMonth month, long revision, List<Change> changes) {
        if (changes == null || changes.isEmpty()) throw new IllegalArgumentException("请选择支出项目");
        var state = open(family, month, revision);
        var date = state.monthStart();
        var version = state.expenseDraft();
        var templates = expenses.templates(family, date).stream().collect(Collectors.toMap(Template::id, t -> t));
        var resolved = expenses.items(family, date, version).stream().filter(i -> i.templateId() != null)
                .collect(Collectors.toMap(Item::templateId, i -> i));
        var categories = expenses.categories(family).stream().collect(Collectors.toMap(Category::id, Category::name));
        var seen = new HashSet<Long>();
        var updates = new ArrayList<Item>();
        var removals = new ArrayList<Long>();
        var confirmedAt = LocalDateTime.now(LiteMonths.ZONE).withNano(0);
        for (var change : changes) {
            if (change == null || !seen.add(change.templateId())) throw new IllegalArgumentException("项目重复或为空");
            var id = change.templateId();
            var t = templates.get(id);
            var old = resolved.get(id);
            if (t == null || (old == null && !due(t, month))) throw new IllegalArgumentException("本月没有该项目");
            if (change.undo()) {
                if (change.skip() || old == null || !due(t, month)) throw new IllegalArgumentException("此项无法撤销");
                removals.add(id);
            } else {
                updates.add(new Item(0, id, old == null ? t.categoryId() : old.categoryId(),
                        old == null ? categories.get(t.categoryId()) : old.categoryName(),
                        old == null ? t.name() : old.name(),
                        change.skip() ? BigDecimal.ZERO : LiteMonths.money(change.amount()),
                        change.skip() ? "SKIPPED" : "CONFIRMED", null, actor, confirmedAt));
            }
        }
        for (var id : removals) expenses.undo(family, date, version, id);
        for (var item : updates) expenses.insert(family, date, version, item);
        months.touch(family, date);
        var result = view(family, month);
        return new Batch(result.month().revision(), result.total(), result.pending().size(),
                updates.isEmpty() ? null : members.nameMap(family).get(actor),
                updates.isEmpty() ? null : confirmedAt.format(CONFIRMATION_TIME));
    }

    @Transactional
    public void publish(long family, YearMonth month, long revision, boolean confirmZero) {
        var state = open(family, month, revision);
        var draft = view(family, month);
        if (!draft.pending().isEmpty()) throw new IllegalArgumentException("请先确认或跳过本月待办支出");
        if (draft.total().signum() == 0 && !confirmZero) throw new IllegalArgumentException("请确认本月支出为 0 元后再提交");
        months.publishExpenses(family, state.monthStart());
    }

    @Transactional
    public void reopen(long family, YearMonth month, long revision) {
        var state = calendar.lock(family, month, revision);
        if (state.expensesOpen()) throw new IllegalArgumentException("本月支出已经可以编辑");
        months.reopenExpenses(family, state.monthStart());
        for (var item : expenses.items(family, state.monthStart(), state.expensePublished())) {
            expenses.insert(family, state.monthStart(), state.expenseDraft() + 1, item);
        }
    }

    public List<Total> trend(long family, YearMonth month, int length) {
        return expenses.trend(family, month.minusMonths(length - 1L).atDay(1), month.atDay(1));
    }

    public List<Total> recordedTotals(long family, YearMonth month, int length) {
        return expenses.recordedTotals(family, month.minusMonths(length - 1L).atDay(1), month.atDay(1));
    }

    public List<ProjectTotal> projectTrend(long family, YearMonth month, int length) {
        return expenses.projectTrend(family, month.minusMonths(length - 1L).atDay(1), month.atDay(1));
    }

    private Template template(long family, YearMonth month, long id) {
        return expenses.templates(family, month.atDay(1)).stream().filter(template -> template.id() == id)
                .findFirst().orElseThrow(LiteInventoryService::notFound);
    }

    private String categoryName(long family, Long category) {
        if (category == null) return null;
        return expenses.categories(family).stream().filter(row -> row.id() == category)
                .findFirst().orElseThrow(LiteInventoryService::notFound).name();
    }

    private Month open(long family, YearMonth month, long revision) {
        var state = calendar.lock(family, month, revision);
        if (!state.expensesOpen()) throw new IllegalArgumentException("请先重开本月支出");
        return state;
    }
}
