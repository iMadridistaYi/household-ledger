package com.family.finance.web.lite;

import com.family.finance.auth.MemberPrincipal;
import com.family.finance.repository.LiteInventoryMapper;
import com.family.finance.repository.LiteMonthMapper;
import com.family.finance.service.lite.LiteExpenseService;
import com.family.finance.service.lite.CashCoverageService;
import com.family.finance.service.lite.LiteGoldMarket;
import com.family.finance.service.lite.LiteGoldService;
import com.family.finance.service.lite.LiteIncomeService;
import com.family.finance.service.lite.LiteInventoryService;
import com.family.finance.service.lite.LiteInventoryService.Kind;
import com.family.finance.service.lite.LiteInventorySummary;
import com.family.finance.service.lite.LiteMonths;
import com.family.finance.service.lite.LiteLoanService;
import com.family.finance.service.lite.LiteRules;
import com.family.finance.service.member.MemberDirectory;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.EnumMap;
import java.util.List;
import java.util.stream.Collectors;

@Controller
@RequiredArgsConstructor
class LiteController {
    private final LiteInventoryService inventory;
    private final LiteIncomeService income;
    private final LiteExpenseService expenses;
    private final LiteGoldService gold;
    private final LiteGoldMarket goldMarket;
    private final MemberDirectory members;
    private final LiteLoanService loans;
    private final LiteMonthMapper months;
    private final OverviewInsights insights;
    private final CashCoverageService coverage;

    @PostMapping("/overview/expense-alert-rule")
    @ResponseBody
    org.springframework.http.ResponseEntity<Void> saveAlertRule(@AuthenticationPrincipal MemberPrincipal me,
            @RequestParam String month, @RequestParam long revision, @RequestParam String enabled,
            @RequestParam(required=false) String amount, @RequestParam(required=false) String rate) {
        if (month.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        parse(month);
        try {
            coverage.saveRule(me.getFamilyId(), revision, enabled, amount, rate);
            return org.springframework.http.ResponseEntity.noContent().build();
        } catch (CashCoverageService.Conflict ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "提醒规则已变化，请重新加载");
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
    }

    @PostMapping("/overview/cash-coverage")
    @ResponseBody
    org.springframework.http.ResponseEntity<Void> saveCoverage(@AuthenticationPrincipal MemberPrincipal me,
            @RequestParam String month, @RequestParam long revision, @RequestParam String fingerprint,
            @RequestParam(required=false) List<Long> templateIds, @RequestParam(defaultValue="false") boolean includeOnce,
            @RequestParam(defaultValue="false") boolean includeRepayment, @RequestParam(required=false) Integer months) {
        if (month.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        try {
            coverage.save(me.getFamilyId(), parse(month), revision, fingerprint,
                    templateIds == null ? List.of() : templateIds, includeOnce, includeRepayment, months);
            return org.springframework.http.ResponseEntity.noContent().build();
        } catch (CashCoverageService.Conflict ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "设置或支出项目已变化，请刷新后核对");
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
    }

    @PostMapping("/overview/growth-goal")
    String goal(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String month, @RequestParam String amount,
                @RequestParam long revision, RedirectAttributes redirect) {
        var date = parse(month);
        return save("/overview#year-growth",date,redirect,() -> coverage.saveGoal(me.getFamilyId(),date.getYear(),amount,revision));
    }

    @PostMapping("/overview/health-rule")
    String health(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String month, @RequestParam long revision,
                  @RequestParam int saving, @RequestParam int debt, @RequestParam int liquidity,
                  @RequestParam int completeness, RedirectAttributes redirect) {
        var rules = new com.family.finance.repository.CashCoverageMapper.Standards(saving,debt,liquidity,completeness,revision);
        return save("/overview#health",parse(month),redirect,() -> coverage.saveStandards(me.getFamilyId(),rules));
    }

    @GetMapping("/overview")
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    String overview(@AuthenticationPrincipal MemberPrincipal me,
                    @RequestParam(required = false) String month, Model model) {
        var selected = page(model, "overview", "家庭总览", month);
        long family = me.getFamilyId();
        var inv = inventory.inventory(family, selected);
        boolean published = inv.month().assetPublished() != null;
        var lines = LiteInventoryService.lines(inv, published);
        var totals = LiteInventorySummary.of(lines);
        var spending = expenses.view(family, selected);
        model.addAttribute("assets", totals);
        var cash = LiteInventoryService.cashAssets(inv, published);
        model.addAttribute("cashAssets", cash);
        var dashboard = coverage.dashboard(family, selected, cash, inv.month().assetsOpen(), published, spending.items());
        model.addAttribute("coverage",dashboard);
        int reserveMonths = coverage.months(family);
        model.addAttribute("reserveMonths",reserveMonths);
        model.addAttribute("reserve",dashboard.reason()==null ? HouseholdPlan.reserve(cash.total(),dashboard.average(),reserveMonths) : null);
        model.addAttribute("missingDebts", lines.stream().filter(line -> line.debt() && line.amount() == null).count());
        model.addAttribute("estimatedDebts", !published && inv.rows().stream().anyMatch(row ->
                Kind.valueOf(row.account().kind()).debt() && !row.confirmed() && row.overviewAmount() != null));
        var names = members.nameMap(family);
        model.addAttribute("distribution", OverviewDistribution.of(lines, totals, names));
        model.addAttribute("inventoryOpen", inv.month().assetsOpen());
        model.addAttribute("lines", lines);
        var history = inventory.trend(family, selected);
        var assetMonths = new java.util.TreeMap<LocalDate, LiteInventoryMapper.AssetTotal>();
        history.forEach(point -> assetMonths.put(point.monthStart(), point));
        if (!published && lines.stream().anyMatch(line -> line.amount() != null)) {
            var date = selected.atDay(1);
            assetMonths.put(date, new LiteInventoryMapper.AssetTotal(date, totals.assets(), totals.debts()));
        }
        var salaries = income.trend(family, selected, 12);
        var outflows = expenses.recordedTotals(family, selected, 12).stream().collect(Collectors.toMap(
                row -> row.monthStart(), row -> row.amount()));
        var periods = months.range(family, selected.minusMonths(12).atDay(1), selected.atDay(1))
                .stream().collect(Collectors.toMap(LiteMonthMapper.Month::monthStart, state -> state));
        var points = salaries.stream().map(salary -> {
            var date = salary.month().atDay(1);
            var assets = assetMonths.get(date);
            var state = periods.get(date);
            return new OverviewPoint(salary.month().toString(), assets == null ? null : assets.assets(),
                    assets == null ? null : assets.assets().subtract(assets.debts()),
                    salary.present() ? salary.net() : null, outflows.get(date), salary.missing(),
                    state != null && !state.expensesOpen(), state != null && state.expensesReopened());
        }).toList();
        model.addAttribute("overviewPoints", points);
        var yearPoints = points.subList(points.size() - selected.getMonthValue(), points.size());
        model.addAttribute("yearFlows", yearPoints);
        var yearIncome = totalOf(yearPoints, OverviewPoint::income);
        var pendingAwards = income.undated(family, selected.getYear());
        if (selected.getMonthValue()==12 && !pendingAwards.isEmpty())
            yearIncome = pendingAwards.stream().map(a->a.net()).reduce(yearIncome==null?BigDecimal.ZERO:yearIncome, BigDecimal::add);
        model.addAttribute("undatedCount",pendingAwards.size());
        model.addAttribute("undatedNet",pendingAwards.stream().map(a->a.net()).reduce(BigDecimal.ZERO,BigDecimal::add));
        model.addAttribute("yearIncome", yearIncome);
        model.addAttribute("yearSpending", totalOf(yearPoints, OverviewPoint::spending));
        var settled = yearPoints.stream().filter(OverviewPoint::settled).toList();
        model.addAttribute("incomeMonths", yearPoints.stream().filter(p -> p.income() != null).count());
        model.addAttribute("expenseMonths", yearPoints.stream().filter(p -> p.spending() != null).count());
        var matchedIncome = totalOf(settled, OverviewPoint::income);
        var yearSurplus = totalOf(settled, OverviewPoint::surplus);
        model.addAttribute("matchedIncome", matchedIncome);
        model.addAttribute("annualRate", OverviewInsights.rate(yearSurplus, matchedIncome));
        var growth = OverviewInsights.growth(selected, history, periods);
        var goal = coverage.goal(family,selected.getYear());
        var standards = coverage.standards(family);
        model.addAttribute("growth",growth);
        model.addAttribute("goal",goal);
        model.addAttribute("progress",HouseholdPlan.progress(growth.base(),growth.increase(),goal.amount()));
        model.addAttribute("standards",standards);
        model.addAttribute("health",HouseholdPlan.health(standards,reserveMonths,dashboard,cash,totals,
                inv.month().assetsOpen(),yearSurplus,matchedIncome,settled.size(),yearPoints.size()));
        model.addAttribute("repayments", insights.repayments(family, selected));
        model.addAttribute("calendarRows", OverviewInsights.calendar(
                salaries.subList(salaries.size() - yearPoints.size(), salaries.size()), yearPoints, periods, names));
        model.addAttribute("missingNames", OverviewInsights.brief(
                salaries.getLast().missingIds().stream().map(names::get).toList()));
        model.addAttribute("pendingBills", OverviewInsights.brief(
                spending.pending().stream().map(item -> item.name()).toList()));
        model.addAttribute("pendingAccounts", OverviewInsights.brief(inv.rows().stream()
                .filter(row -> !row.confirmed()).map(row -> row.account().name()).toList()));
        model.addAttribute("matchedSpending", totalOf(settled, OverviewPoint::spending));
        model.addAttribute("yearSurplus", yearSurplus);
        model.addAttribute("surplusMonths", settled.size());
        var current = points.getLast();
        model.addAttribute("currentFlow", current);
        model.addAttribute("monthSurplus", current.surplus());
        model.addAttribute("assetBasis", inv.basis());
        model.addAttribute("assetReopened", inv.month().assetsReopened());
        if (inv.month().assetsReopened()) model.addAttribute("draftNet", LiteInventoryService.summary(inv).net());
        var previousDate = selected.minusMonths(1).atDay(1);
        var previous = assetMonths.get(previousDate);
        if (!inv.month().assetsOpen() && previous != null && !periods.get(previousDate).assetsOpen()) {
            var previousNet = previous.assets().subtract(previous.debts());
            var change = totals.net().subtract(previousNet);
            model.addAttribute("previousNet", previousNet);
            model.addAttribute("assetChange", totals.assets().subtract(previous.assets()));
            model.addAttribute("netChange", change);
            model.addAttribute("debtChange", totals.debts().subtract(previous.debts()));
            model.addAttribute("changes", insights.changes(family, periods.get(previousDate), inv.published()));
            if (current.settled()) {
                var linked = spending.publishedItems().stream().filter(item -> "CONFIRMED".equals(item.status()))
                        .map(item -> item.loanPaymentId()).filter(java.util.Objects::nonNull).collect(Collectors.toSet());
                var principal = loans.history(family).stream()
                        .filter(payment -> !payment.revoked() && linked.contains(payment.id())
                                && YearMonth.from(payment.paidOn()).equals(selected))
                        .map(payment -> payment.principal()).reduce(BigDecimal.ZERO, BigDecimal::add);
                model.addAttribute("principal", principal);
                model.addAttribute("residual", change.subtract(current.surplus()).subtract(principal));
            }
        } else {
            model.addAttribute("changeHint", inv.month().assetsOpen() ? "本月盘点待提交"
                    : previous == null ? "缺少上月盘点，本月作为基准" : "上月盘点已重开，待重新提交");
        }
        model.addAttribute("accountCount", inv.rows().size());
        model.addAttribute("assetPublished", published);
        model.addAttribute("pendingCount", inv.pending());
        model.addAttribute("income", salaries.getLast());
        model.addAttribute("spending", spending);
        model.addAttribute("confirmedExpenses", (spending.publishedTotal() == null ? spending.items() : spending.publishedItems())
                .stream().filter(item -> "CONFIRMED".equals(item.status())).toList());
        return "lite/overview";
    }

    public record OverviewPoint(String month, BigDecimal assets, BigDecimal net, BigDecimal income, BigDecimal spending,
                                long missing, boolean submitted, boolean reopened) {
        public boolean settled() {
            return income != null && missing == 0 && spending != null && submitted && !reopened;
        }
        public String status() {
            var reasons = new java.util.ArrayList<String>();
            if (income == null) reasons.add("缺收入");
            else if (missing > 0) reasons.add(missing + " 人未填收入");
            if (reopened) reasons.add("支出已重开");
            else if (spending == null) reasons.add("缺支出");
            else if (!submitted) reasons.add("支出待提交");
            else if (spending.signum() == 0) reasons.add("已提交零支出");
            return reasons.isEmpty() ? "已核对" : String.join(" · ", reasons);
        }
        public String savingRate() {
            return settled() ? OverviewInsights.rate(surplus(), income) : "—";
        }
        public BigDecimal surplus() {
            return income == null || spending == null || reopened ? null : income.subtract(spending);
        }
    }

    private static BigDecimal totalOf(List<OverviewPoint> months,
                                      java.util.function.Function<OverviewPoint, BigDecimal> amount) {
        return months.stream().map(amount).filter(java.util.Objects::nonNull).reduce(BigDecimal::add).orElse(null);
    }

    @GetMapping("/income")
    String income(@AuthenticationPrincipal MemberPrincipal me,
                  @RequestParam(required = false) String month, @RequestParam(defaultValue = "6") int range,
                  @RequestParam(defaultValue = "net") String basis, Model model) {
        var selected = page(model, "income", "收入", month);
        long family = me.getFamilyId();
        model.addAttribute("basis", "gross".equals(basis) ? "gross" : "net");
        model.addAttribute("range", range == 12 ? 12 : 6);
        model.addAttribute("book", income.book(family, selected));
        model.addAttribute("directory", members.listAll(family));
        model.addAttribute("viewerId", me.getMemberId());
        return "lite/income";
    }

    @GetMapping("/expenses")
    String expenses(@AuthenticationPrincipal MemberPrincipal me, @RequestParam(required = false) String month,
                    @RequestParam(defaultValue = "6") int range, Model model) {
        var selected = page(model, "expenses", "支出", month);
        long family = me.getFamilyId();
        int length = range == 12 ? 12 : 6;
        model.addAttribute("range", length);
        var spending = expenses.view(family, selected);
        model.addAttribute("spending", spending);
        var categoryCounts = new java.util.HashMap<Long, Integer>();
        for (var template : spending.templates()) {
            if (template.categoryId() != null) categoryCounts.merge(template.categoryId(), 1, Integer::sum);
        }
        model.addAttribute("expenseCategoryCounts", categoryCounts);
        model.addAttribute("names", members.nameMap(family));
        model.addAttribute("bills", expenses.bills(family, selected, spending));
        model.addAttribute("loanChoices", loans.choices(family, me.isAdmin() ? 0 : me.getMemberId(), selected));
        model.addAttribute("loanToday", LocalDate.now(LiteMonths.ZONE));
        model.addAttribute("loanFirstDay", selected.atDay(1));
        model.addAttribute("loanLastDay", selected.equals(LiteMonths.current())
                ? LocalDate.now(LiteMonths.ZONE) : selected.atEndOfMonth());
        model.addAttribute("loanPayments", loans.history(family).stream().filter(p -> YearMonth.from(p.paidOn()).equals(selected))
                .collect(Collectors.toMap(com.family.finance.repository.LiteLoanMapper.Payment::id, p -> p)));
        model.addAttribute("history", expenses.trend(family, selected, 12));
        model.addAttribute("projects", expenses.projectTrend(family, selected, 12));
        return "lite/expenses";
    }

    @PostMapping("/expenses/item")
    String expenseItem(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String month,
                       @RequestParam long revision, @RequestParam(required = false) Long id,
                       @RequestParam(required = false) Long category, @RequestParam String name,
                       @RequestParam BigDecimal amount, RedirectAttributes redirect) {
        var selected = parse(month);
        return save("/expenses", selected, redirect,
                () -> expenses.saveItem(me.getFamilyId(), me.getMemberId(), selected, revision, id, category, name, amount));
    }

    @PostMapping("/expenses/loan/repay")
    String repayLoan(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String month,
                     @RequestParam long revision, @RequestParam long accountId,
                     @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate paidOn,
                     @RequestParam BigDecimal amount, @RequestParam(required = false) BigDecimal interest,
                     @RequestParam(required = false) String note, RedirectAttributes redirect) {
        var selected = parse(month);
        return save("/expenses", selected, redirect, () -> loans.repay(me.getFamilyId(), me.getMemberId(), me.isAdmin(),
                selected, revision, accountId, paidOn, amount, interest, note));
    }

    @PostMapping("/expenses/loan/revoke")
    String revokeLoan(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String month,
                      @RequestParam long revision, @RequestParam long paymentId, RedirectAttributes redirect) {
        var selected = parse(month);
        return save("/expenses", selected, redirect, () -> loans.revoke(me.getFamilyId(), me.isAdmin() ? 0 : me.getMemberId(),
                selected, revision, paymentId));
    }

    @PostMapping("/expenses/category")
    String expenseCategory(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String month,
                           @RequestParam long revision, @RequestParam String name, RedirectAttributes redirect) {
        var selected = parse(month);
        return save("/expenses", selected, redirect,
                () -> expenses.category(me.getFamilyId(), selected, revision, name));
    }

    @PostMapping("/expenses/template")
    String expenseTemplate(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String month,
                           @RequestParam long revision, @RequestParam(required = false) Long id,
                           @RequestParam(required = false) Long category, @RequestParam String name,
                           @RequestParam(required = false) BigDecimal amount, @RequestParam LiteRules.Cycle cycle,
                           @RequestParam(defaultValue = "FIXED") LiteExpenseService.Mode entryMode,
                           @RequestParam(required = false) String custom,
                           @RequestParam(defaultValue = "false") boolean enabled, RedirectAttributes redirect) {
        var selected = parse(month);
        return save("/expenses", selected, redirect, () -> expenses.saveTemplate(me.getFamilyId(),
                selected, revision, id, category, name, amount, cycle, custom, enabled, entryMode));
    }

    @PostMapping("/expenses/occurrence")
    String expenseOccurrence(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String month,
                             @RequestParam long revision, @RequestParam long templateId,
                             @RequestParam(required = false) BigDecimal amount,
                             @RequestParam(defaultValue = "false") boolean skip, RedirectAttributes redirect) {
        var selected = parse(month);
        return save("/expenses", selected, redirect,
                () -> expenses.resolve(me.getFamilyId(), me.getMemberId(), selected, revision, templateId, amount, skip));
    }

    @PostMapping("/expenses/batch")
    @ResponseBody
    LiteExpenseService.Batch expenseBatch(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String month,
                                         @RequestParam long revision, @RequestBody List<LiteExpenseService.Change> changes) {
        try {
            return expenses.batch(me.getFamilyId(), me.getMemberId(), parse(month), revision, changes);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @PostMapping({"/expenses/publish", "/expenses/reopen"})
    String expenseVersion(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String month,
                          @RequestParam(defaultValue = "false") boolean confirmZero,
                          @RequestParam long revision, HttpServletRequest request, RedirectAttributes redirect) {
        var selected = parse(month);
        return save("/expenses", selected, redirect, () -> {
            if (request.getServletPath().endsWith("/reopen")) { requireAdmin(me); expenses.reopen(me.getFamilyId(), selected, revision); }
            else expenses.publish(me.getFamilyId(), selected, revision, confirmZero);
        });
    }

    @GetMapping("/inventory")
    String inventory(@AuthenticationPrincipal MemberPrincipal me, @RequestParam(required = false) String month,
                     @RequestParam(defaultValue = "") String from, Model model) {
        model.addAttribute("fromOverview", "overview".equals(from));
        var selected = page(model, "inventory", "资产盘点", month);
        long family = me.getFamilyId();
        var view = inventory.inventory(family, selected);
        model.addAttribute("inventory", view);
        model.addAttribute("inventoryGroups", view.rows().stream().collect(Collectors.groupingBy(
                row -> InventoryGroup.of(Kind.valueOf(row.account().kind())),
                () -> new EnumMap<>(InventoryGroup.class), Collectors.toList())));
        model.addAttribute("me", me.getMemberId());
        model.addAttribute("invTotals", LiteInventoryService.summary(view));
        model.addAttribute("cashAssets", LiteInventoryService.cashAssets(view, !view.month().assetsOpen()));
        model.addAttribute("names", members.nameMap(family));
        model.addAttribute("members", members.listAll(family).stream().filter(m -> !m.isArchived()).toList());
        model.addAttribute("kinds", Kind.values());
        var goldRows = view.rows().stream().filter(row -> Kind.valueOf(row.account().kind()).gold()).toList();
        var market = goldRows.isEmpty() ? null : goldMarket.current();
        model.addAttribute("onlineGold", goldMarket.online());
        model.addAttribute("market", market);
        model.addAttribute("marketStale", goldMarket.stale(market));
        model.addAttribute("positions", goldRows.stream().collect(Collectors.toMap(row -> row.account().id(),
                row -> gold.position(family, row.account().id(), selected))));
        model.addAttribute("goldEvents", goldRows.stream().collect(Collectors.toMap(row -> row.account().id(),
                row -> gold.events(family, row.account().id(), selected))));
        if (market != null && market.price() != null && selected.equals(LiteMonths.current())) {
            model.addAttribute("marketEstimates", goldRows.stream().filter(row -> Kind.GOLD.name().equals(row.account().kind()))
                    .collect(Collectors.toMap(row -> row.account().id(), row -> LiteRules.estimate(
                            gold.position(family, row.account().id(), selected), market.price(), null))));
        } else {
            model.addAttribute("marketEstimates", java.util.Map.of());
        }
        model.addAttribute("goldValuations", goldRows.stream().filter(LiteInventoryService.Row::confirmed)
                .filter(row -> row.balance().quotePrice() != null).collect(Collectors.toMap(row -> row.account().id(),
                        row -> LiteRules.estimate(new LiteRules.Position(row.balance().goldGrams(), row.balance().goldCost()),
                                row.balance().quotePrice(), row.account().feePercent()))));
        return "lite/inventory";
    }

    public enum InventoryGroup {
        CASH("银行与现金"), INVESTMENT("股票与基金"), DEBT("负债"),
        INSURANCE("保险与年金"), OTHER("房产及其他资产"), GOLD("");

        private final String label;

        InventoryGroup(String label) { this.label = label; }
        public String label() { return label; }
        public boolean gold() { return this == GOLD; }

        static InventoryGroup of(Kind kind) {
            return switch (kind) {
                case CASH -> CASH;
                case STOCK, FUND -> INVESTMENT;
                case LOAN, MORTGAGE, CAR_LOAN, CREDIT_CARD -> DEBT;
                case INSURANCE -> INSURANCE;
                case PROPERTY, RECEIVABLE, OTHER -> OTHER;
                case GOLD, WEALTH_GOLD -> GOLD;
            };
        }
    }

    @PostMapping("/inventory/balance")
    String balance(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String month, @RequestParam long revision,
                   @RequestParam long id, @RequestParam(required = false) BigDecimal amount,
                   @RequestParam(required = false) String note, @RequestParam(required = false) BigDecimal quote,
                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime quoteTime,
                   @RequestParam(defaultValue = "false") boolean observed, @RequestParam(required = false) BigDecimal reference,
                   @RequestParam(defaultValue = "") String from, RedirectAttributes redirect) {
        if ("overview".equals(from)) redirect.addAttribute("from", "overview");
        var selected = parse(month);
        var input = quote == null ? null : new LiteInventoryService.Quote(quote, quoteTime, observed);
        return save("/inventory", selected, redirect, () ->
                inventory.saveBalance(me.getFamilyId(), me.getMemberId(), selected, revision, id, amount, note, input, reference));
    }

    @PostMapping(value = "/inventory/balance", headers = "X-Requested-With=XMLHttpRequest")
    org.springframework.http.ResponseEntity<?> balanceInline(@AuthenticationPrincipal MemberPrincipal me,
            @RequestParam String month, @RequestParam long revision, @RequestParam long id,
            @RequestParam(required = false) BigDecimal amount, @RequestParam(required = false) String note,
            @RequestParam(required = false) BigDecimal reference,
            @RequestParam(required = false) String scope, @RequestParam(required = false) String stamp) {
        try {
            return inventoryResult(() -> inventory.saveInline(me.getFamilyId(), me.getMemberId(),
                    parse(month), revision, id, amount, note, reference, scope, stamp));
        } catch (LiteInventoryService.Conflict conflict) {
            return org.springframework.http.ResponseEntity.status(409).body(conflict.latest);
        }
    }

    @PostMapping("/inventory/confirm-unchanged")
    org.springframework.http.ResponseEntity<?> carry(@AuthenticationPrincipal MemberPrincipal me,
            @RequestParam String month, @RequestParam long revision, @RequestParam List<Long> id,
            @RequestParam List<BigDecimal> reference) {
        return inventoryResult(() -> inventory.confirmUnchanged(me.getFamilyId(), me.getMemberId(),
                parse(month), revision, id, reference));
    }

    private static org.springframework.http.ResponseEntity<?> inventoryResult(
            java.util.function.Supplier<LiteInventoryService.Progress> operation) {
        try {
            return org.springframework.http.ResponseEntity.ok(operation.get());
        } catch (IllegalArgumentException ex) {
            return org.springframework.http.ResponseEntity.badRequest().body(java.util.Map.of("message", ex.getMessage()));
        } catch (ResponseStatusException ex) {
            return org.springframework.http.ResponseEntity.status(ex.getStatusCode())
                    .body(java.util.Map.of("message", ex.getReason() == null ? "账户不可用，请刷新后重试" : ex.getReason()));
        }
    }

    @PostMapping({"/inventory/publish", "/inventory/reopen"})
    String inventoryVersion(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String month,
                            @RequestParam long revision, HttpServletRequest request, RedirectAttributes redirect) {
        var selected = parse(month);
        long family = me.getFamilyId();
        boolean reopen = request.getServletPath().endsWith("/reopen");
        boolean fromOverview = "overview".equals(request.getParameter("from"));
        var result = save("/inventory", selected, redirect, () -> {
            if (reopen) { requireAdmin(me); inventory.reopen(family, selected, revision); }
            else inventory.publish(family, selected, revision);
        });
        if (fromOverview && !reopen && redirect.getFlashAttributes().containsKey("success")) {
            return "redirect:/overview";
        }
        if (fromOverview) redirect.addAttribute("from", "overview");
        return result;
    }

    @PostMapping("/inventory/gold")
    String gold(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String month, @RequestParam long id,
                @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                @RequestParam BigDecimal grams, @RequestParam(required = false) BigDecimal cost,
                @RequestParam(defaultValue = "false") boolean reduction,
                @RequestParam(defaultValue = "") String from, RedirectAttributes redirect) {
        if ("overview".equals(from)) redirect.addAttribute("from", "overview");
        var selected = parse(month);
        return save("/inventory", selected, redirect,
                () -> gold.change(me.getFamilyId(), me.getMemberId(), id, date, grams, cost, reduction));
    }

    private static YearMonth page(Model model, String active, String title, String rawMonth) {
        var selected = parse(rawMonth);
        model.addAttribute("section", active);
        model.addAttribute("title", title);
        model.addAttribute("month", selected);
        return selected;
    }

    private static YearMonth parse(String value) {
        try {
            return value == null || value.isBlank() ? LiteMonths.current() : LiteMonths.valid(YearMonth.parse(value));
        } catch (java.time.DateTimeException | IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择本月或过去的月份");
        }
    }

    private String save(String path, YearMonth month, RedirectAttributes redirect, Runnable operation) {
        try {
            operation.run();
            redirect.addFlashAttribute("success", "已保存");
        } catch (CashCoverageService.Conflict ex) {
            redirect.addFlashAttribute("problem", "家人已修改设置，请核对最新值后再保存");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("problem", ex.getMessage());
        } catch (ResponseStatusException ex) {
            if (ex.getStatusCode() != HttpStatus.CONFLICT) throw ex;
            redirect.addFlashAttribute("problem", ex.getReason());
        }
        redirect.addAttribute("month", month.toString());
        return "redirect:" + path;
    }

    private static void requireAdmin(MemberPrincipal me) {
        if (!me.isAdmin()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
}
