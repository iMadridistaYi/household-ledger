package com.family.finance.service.lite;

import com.family.finance.repository.LiteInventoryMapper;
import com.family.finance.repository.LiteInventoryMapper.Account;
import com.family.finance.repository.LiteInventoryMapper.Balance;
import com.family.finance.repository.LiteInventoryMapper.Form;
import com.family.finance.repository.LiteMonthMapper;
import com.family.finance.repository.LiteMonthMapper.Month;
import com.family.finance.service.member.MemberDirectory;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class LiteInventoryService {
    public enum Kind {
        CASH("银行卡／现金"), STOCK("股票"), FUND("基金"), PROPERTY("房产"),
        INSURANCE("生存金／年金保险"), GOLD("黄金"), WEALTH_GOLD("浙商银行财富金"),
        RECEIVABLE("应收借款"), OTHER("其他资产"), MORTGAGE("房贷"), CAR_LOAN("车贷"),
        CREDIT_CARD("信用卡欠款"), LOAN("借款");

        private final String label;

        Kind(String label) { this.label = label; }
        public String label() { return label; }
        public boolean debt() { return this == LOAN || this == MORTGAGE || this == CAR_LOAN || this == CREDIT_CARD; }
        public boolean gold() { return this == GOLD || this == WEALTH_GOLD; }
    }

    public record Row(Account account, Balance draft, boolean confirmed, Balance previous, BigDecimal loanBalance) {
        private static String digest(String value) {
            return org.springframework.util.DigestUtils.md5DigestAsHex(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        public String scope(Month state) {
            return digest(state.monthStart()+"|"+state.assetDraft()+"|"+account+"|"+previous+"|"+loanBalance);
        }
        public String stamp() { return digest(String.valueOf(draft)); }
        public Balance balance() { return draft == null ? previous : draft; }
        public BigDecimal overviewAmount() {
            var available = balance();
            return available != null ? available.amount() : null;
        }
        public boolean canCarry() {
            return loanBalance == null && draft == null && previous != null && !Kind.valueOf(account.kind()).gold();
        }
    }
    public record Saved(String id, String amount, String note, String checker, String checkedAt, String stamp) {}
    public record Progress(long revision, long pending, List<Saved> saved, List<Saved> confirmedRows, String assets, String debts, String net, CashAssets cash, String basis) {}

    public record CashLine(String name, BigDecimal amount, String basis) {}
    public record CashAssets(BigDecimal total, List<CashLine> lines, long review, boolean estimated, boolean recorded, boolean awaitingBalance) {}

    public static CashAssets cashAssets(View view, boolean published) {
        var lines = new java.util.ArrayList<CashLine>();
        long review = 0;
        boolean estimated = false;
        boolean recorded = !published;
        if (published) {
            for (var entry : view.published()) {
                recorded |= entry.cashRule() != null;
                if (Kind.valueOf(entry.kind()).debt()) continue;
                if ("IN".equals(entry.cashRule())) lines.add(new CashLine(entry.name(), entry.amount(), "已提交"));
                else if (!"OUT".equals(entry.cashRule())) review++;
            }
        } else {
            for (var row : view.rows()) {
                var account = row.account();
                if (Kind.valueOf(account.kind()).debt()) continue;
                if ("IN".equals(account.cashRule())) {
                    var balance = row.balance();
                    var basis = row.confirmed() ? "已核对" : row.draft() != null ? "本月待核对"
                            : balance == null ? "待录入" : "上月参考";
                    lines.add(new CashLine(account.name(), balance == null ? null : balance.amount(), basis));
                    estimated |= !row.confirmed();
                } else if (!"OUT".equals(account.cashRule())) review++;
            }
        }
        var total = lines.stream().map(CashLine::amount).filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new CashAssets(total, List.copyOf(lines), review, estimated, recorded,
                !lines.isEmpty() && lines.stream().allMatch(line -> line.amount() == null));
    }

    public static List<LiteInventorySummary.Line> lines(View view, boolean published) {
        if (published) return view.published().stream().map(b -> new LiteInventorySummary.Line(
                b.accountId(), b.name(), b.kind(), b.ownerId(), Kind.valueOf(b.kind()).debt(), b.amount())).toList();
        return view.rows().stream().map(row -> new LiteInventorySummary.Line(row.account().id(),
                row.account().name(), row.account().kind(), row.account().ownerId(),
                Kind.valueOf(row.account().kind()).debt(), row.overviewAmount())).toList();
    }

    public static LiteInventorySummary summary(View view) {
        return LiteInventorySummary.of(lines(view, !view.month().assetsOpen()));
    }

    public static class Conflict extends RuntimeException {
        public final Progress latest;
        Conflict(Progress latest) { this.latest=latest; }
    }

    @Transactional
    public Progress saveInline(long family,long actor,YearMonth month,long revision,long id,
                               BigDecimal amount,String note,BigDecimal reference,String scope,String stamp) {
        if (scope==null || stamp==null)
            return saveBalance(family,actor,month,revision,id,amount,note,null,reference);
        var state=calendar.lockCurrent(family,month);
        var row=inventory(family,month).rows().stream().filter(r->r.account().id()==id)
                .findFirst().orElseThrow(LiteInventoryService::notFound);
        if (!state.assetsOpen() || !row.scope(state).equals(scope) || Kind.valueOf(row.account().kind()).gold())
            throw new ResponseStatusException(HttpStatus.CONFLICT,"盘点状态、账户或参考余额已变更，请保留输入后刷新");
        if (!row.stamp().equals(stamp)) {
            if (row.confirmed()) throw new Conflict(progress(family,month,List.of(row.draft())));
            throw new ResponseStatusException(HttpStatus.CONFLICT,"本行已变更，请刷新核对");
        }
        return saveBalance(family,actor,month,state.revision(),id,amount,note,null,reference);
    }

    private Progress progress(long family, YearMonth month, List<Balance> saved) {
        var view = inventory(family, month);
        var totals = summary(view);
        var names = members.nameMap(family);
        var confirmedRows = view.rows().stream().filter(Row::confirmed).map(row -> {
            var b = row.draft();
            return new Saved(Long.toString(b.accountId()), b.amount().toPlainString(), b.note(),
                    b.confirmedBy()==null?null:names.get(b.confirmedBy()), b.confirmationTime(),row.stamp());
        }).toList();
        return new Progress(view.month().revision(), view.pending(), saved.stream().map(b ->
                new Saved(Long.toString(b.accountId()), b.amount().toPlainString(), b.note(),
                        names.get(b.confirmedBy()), b.confirmationTime(), Row.digest(String.valueOf(b)))).toList(),confirmedRows,
                totals.showAssets() ? totals.assets().toPlainString() : null,
                totals.showDebts() ? totals.debts().toPlainString() : null,
                totals.showNet() ? totals.net().toPlainString() : null, cashAssets(view, false), view.basis());
    }
    public record View(Month month, List<Row> rows, List<Balance> published, long pending) {
        public String basis() {
            if (!month.assetsOpen()) return "本月盘点已提交";
            if (rows.isEmpty()) return "暂无账户";
            if (pending == 0) return "全部已核对 · 待提交";
            long carried = rows.stream().filter(row -> row.draft() == null && row.previous() != null).count();
            long missing = rows.stream().filter(row -> row.overviewAmount() == null).count();
            return "暂估 · " + pending + " 个待核对"
                    + (carried == 0 ? "" : " · " + carried + " 个沿用上月")
                    + (missing == 0 ? "" : " · " + missing + " 个缺余额未计入");
        }
    }
    public record Quote(BigDecimal price, LocalDateTime time, boolean observed) {}

    private final LiteInventoryMapper inventory;
    private final LiteMonthMapper months;
    private final LiteMonths calendar;
    private final LiteGoldService gold;
    private final MemberDirectory members;
    private final LiteLoanService loans;

    public View inventory(long family, YearMonth month) {
        Month state = calendar.view(family, month);
        var date = state.monthStart();
        var current = byAccount(inventory.balances(family, date, state.assetDraft()));
        var previous = state.assetsOpen() ? byAccount(inventory.previous(family, date)) : Map.<Long, Balance>of();
        var published = state.assetPublished() == null ? List.<Balance>of()
                : inventory.balances(family, date, state.assetPublished());
        var loanBalances = state.assetsOpen() ? loans.balances(family, month) : Map.<Long, BigDecimal>of();
        var rows = inventory.active(family, date).stream().map(account -> {
            var saved = current.get(account.id());
            boolean confirmed = saved != null && saved.confirmed();
            var loanBalance = loanBalances.get(account.id());
            if (loanBalance != null) {
                confirmed = confirmed && saved.amount().compareTo(loanBalance) == 0;
                saved = new Balance(account.id(), account.ownerId(), account.name(), account.kind(),
                        loanBalance, confirmed, saved == null ? null : saved.note(),
                        null, null, null, null, null, null, null,
                        confirmed ? saved.confirmedBy() : null, confirmed ? saved.confirmedAt() : null);
            }
            if (confirmed && state.assetsOpen() && Kind.valueOf(account.kind()).gold()) {
                var position = gold.position(family, account.id(), month);
                confirmed = saved.goldGrams() != null && saved.goldCost() != null
                        && saved.goldGrams().compareTo(position.grams()) == 0
                        && saved.goldCost().compareTo(LiteRules.cents(position.cost())) == 0;
            }
            return new Row(account, saved, confirmed, previous.get(account.id()), loanBalance);
        }).toList();
        return new View(state, rows, published, rows.stream().filter(row -> !row.confirmed()).count());
    }

    private static Map<Long, Balance> byAccount(List<Balance> balances) {
        return balances.stream().collect(Collectors.toMap(Balance::accountId, Function.identity()));
    }

    @Transactional
    public void saveAccount(long family, long member, YearMonth month, long revision, Long id, Form input,
                            BigDecimal opening, LocalDate openedOn, String cashRule) {
        var state = open(family, month, revision);
        Account existing = id == null ? null : managedAccount(family, member, state, id);
        Kind kind = Kind.valueOf(existing == null ? input.kind() : existing.kind());
        if (input.ownerId() != null && (existing == null || !input.ownerId().equals(existing.ownerId()))
                && members.listAll(family).stream().noneMatch(candidate ->
                input.ownerId().equals(candidate.getId()) && !candidate.isArchived())) {
            throw new IllegalArgumentException("请选择本家庭中的启用成员");
        }
        String channel = kind == Kind.WEALTH_GOLD ? LiteMonths.text(input.channel(), 45, true) : null;
        BigDecimal fee = kind == Kind.WEALTH_GOLD ? percent(input.feePercent()) : null;
        var form = new Form(input.ownerId(), LiteMonths.text(input.name(), 80, true), kind.name(),
                channel, fee, kind.debt() ? LiteMonths.text(input.counterparty(), 80,
                        kind == Kind.LOAN && (id == null || opening != null)) : null,
                kind.debt() ? percent(input.annualInterestPercent()) : null,
                kind.debt() ? input.nextPaymentDate() : null, kind == Kind.INSURANCE ? input.benefitDate() : null,
                kind == Kind.INSURANCE && input.benefitAmount() != null ? LiteMonths.money(input.benefitAmount()) : null);
        boolean cashChanged = !kind.debt() && cashRule != null && (existing == null || !cashRule.equals(existing.cashRule()));
        if (cashChanged && !Set.of("IN", "OUT", "REVIEW").contains(cashRule)) {
            throw new IllegalArgumentException("请选择有效的现金资产归类");
        }
        if (id == null) {
            var key = new LiteInventoryMapper.AccountKey();
            inventory.create(family, state.monthStart(), form, key);
            if (cashChanged) inventory.setCashRule(family, key.id, cashRule);
            if (kind == Kind.LOAN) loans.open(family, key.id, month, openedOn, opening);
        } else {
            var previous = new Form(existing.ownerId(), existing.name(), existing.kind(), existing.channel(),
                    existing.feePercent(), existing.counterparty(), existing.annualInterestPercent(),
                    existing.nextPaymentDate(), existing.benefitDate(), existing.benefitAmount());
            boolean accountChanged = !form.equals(previous);
            if (accountChanged) inventory.edit(family, id, form);
            if (cashChanged) inventory.setCashRule(family, id, cashRule);
            boolean openingChanged = kind == Kind.LOAN && (opening != null || openedOn != null);
            if (openingChanged) {
                if (loans.opening(family, id) != null) throw new IllegalArgumentException("已登记的借款本金不能直接覆盖");
                loans.open(family, id, month, openedOn, opening);
            }
            if (accountChanged || openingChanged) inventory.deleteDraft(family, state.monthStart(), state.assetDraft(), id);
        }
        if (kind == Kind.LOAN || cashChanged) months.touchFrom(family, state.monthStart());
        else months.touch(family, state.monthStart());
    }

    private static BigDecimal percent(BigDecimal amount) {
        if (amount == null) return null;
        if (amount.compareTo(BigDecimal.valueOf(100)) > 0) throw new IllegalArgumentException("百分比不能超过 100");
        return LiteMonths.decimal(amount, 4, 3, false, "百分比");
    }

    @Transactional
    public void deactivate(long family, long member, YearMonth month, long revision, long id) {
        var state = open(family, month, revision);
        var account = managedAccount(family, member, state, id);
        var date = state.monthStart();
        // Extend the next pause backwards without losing its planned resumption.
        var next = inventory.nextPause(family, id, date);
        checkPublished(family, date, next == null ? account.inactiveMonth() : next.pausedFrom());
        if (next == null) {
            inventory.setInactiveMonth(family, id, date);
        } else {
            inventory.removePause(family, id, next.pausedFrom());
            inventory.addPause(family, id, date, next.resumedFrom());
        }
        inventory.deleteDraft(family, date, state.assetDraft(), id);
        months.touchFrom(family, date);
    }

    private void checkPublished(long family, LocalDate date, LocalDate until) {
        var conflict = inventory.firstPublished(family, date, until);
        if (conflict != null) throw new IllegalArgumentException(
                "此操作会改变 " + YearMonth.from(conflict) + " 已提交的盘点，请选择更晚的月份。");
    }

    @Transactional
    public void resume(long family, YearMonth month, long revision, long id, String fingerprint) {
        var state = open(family, month, revision);
        var date = state.monthStart();
        var account = inventory.lockAccount(family, id);
        if (account == null || !Kind.valueOf(account.kind()).debt() || date.isBefore(account.firstMonth()))
            throw notFound();
        var stamp = loans.accountFingerprint(family, id);
        if (stamp == null || !stamp.equals(fingerprint))
            throw new IllegalArgumentException("账户已变化，请刷新后重试。");
        var next = inventory.nextPause(family, id, date);
        LocalDate start;
        if (next != null && !next.pausedFrom().isAfter(date)) {
            start = next.pausedFrom();
            checkPublished(family, date, next.resumedFrom());
            inventory.removePause(family, id, start);
        } else {
            start = account.inactiveMonth();
            if (start == null || date.isBefore(start)) throw new IllegalArgumentException("该月账户未停用。");
            checkPublished(family, date, null);
            inventory.setInactiveMonth(family, id, null);
        }
        if (start.isBefore(date)) inventory.addPause(family, id, start, date);
        inventory.requireReview(family, id, date, state.assetDraft());
        months.touchFrom(family, date);
    }

    @Transactional
    public Progress saveBalance(long family, long checker, YearMonth month, long revision, long id,
                            BigDecimal amount, String note, Quote quote, BigDecimal reference) {
        var state = open(family, month, revision);
        var account = activeAccount(family, state, id);
        var kind = Kind.valueOf(account.kind());
        if (kind == Kind.LOAN) {
            var balance = loans.balances(family, month).get(id);
            if (balance != null && (amount == null || balance.compareTo(amount) != 0)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "借款余额按还款记录带入，请刷新核对");
            }
        }
        if (!kind.gold() && amount == null && reference != null) {
            var row = inventory(family, month).rows().stream().filter(r -> r.account().id() == id)
                    .findFirst().orElseThrow(LiteInventoryService::notFound);
            amount = checkedReference(row, reference);
        }
        var position = kind.gold() ? gold.position(family, id, month) : null;
        if (quote != null) {
            if (!kind.gold()) throw new IllegalArgumentException("仅黄金账户可录入报价");
            LiteMonths.decimal(quote.price(), 4, 14, true, "每克价格");
            if (quote.time() == null || quote.time().isAfter(LocalDateTime.now(LiteMonths.ZONE))
                    || !YearMonth.from(quote.time()).equals(month)) {
                throw new IllegalArgumentException("请输入本盘点月内的报价或查阅时间");
            }
            amount = LiteRules.estimate(position, quote.price(), account.feePercent()).value();
        } else if (kind == Kind.WEALTH_GOLD && position.grams().signum() > 0) {
            throw new IllegalArgumentException("请输入实际持有渠道的赎回价");
        } else if (kind == Kind.WEALTH_GOLD) {
            amount = BigDecimal.ZERO;
        }
        var saved = new Balance(id, account.ownerId(), account.name(), account.kind(), LiteMonths.money(amount), true,
                        LiteMonths.text(note, 255, false), quote == null ? null : quote.price(),
                        quote == null ? null : quote.time(),
                        quote == null ? null : quote.observed() ? "OBSERVED" : "QUOTED",
                        quote == null ? null : account.channel(), position == null ? null : position.grams(),
                        position == null ? null : LiteRules.cents(position.cost()),
                        null, checker, LocalDateTime.now(LiteMonths.ZONE).withNano(0));
        inventory.save(family, state.monthStart(), state.assetDraft(), saved);
        months.touch(family, state.monthStart());
        return progress(family, month, List.of(saved));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void publish(long family, YearMonth month, long revision) {
        var state = open(family, month, revision);
        // Gold events serialize on the same account lock used by saving a balance.
        for (var account : inventory.active(family, state.monthStart())) {
            if (Kind.valueOf(account.kind()).gold()) inventory.lockAccount(family, account.id());
        }
        var view = inventory(family, month);
        if (view.pending() != 0) throw new IllegalArgumentException("还有账户待核对");
        var activeIds = view.rows().stream().map(row -> row.account().id()).collect(Collectors.toSet());
        for (var balance : inventory.balances(family, state.monthStart(), state.assetDraft())) {
            if (!activeIds.contains(balance.accountId())) {
                inventory.deleteDraft(family, state.monthStart(), state.assetDraft(), balance.accountId());
            }
        }
        inventory.snapshotCashRules(family, state.monthStart(), state.assetDraft());
        months.publishAssets(family, state.monthStart());
    }

    private static BigDecimal checkedReference(Row row, BigDecimal expected) {
        if (!row.canCarry() || expected == null || row.previous().amount().compareTo(expected) != 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "参考余额已变化，请刷新后重新核对");
        }
        return row.previous().amount();
    }

    @Transactional
    public Progress confirmUnchanged(long family, long checker, YearMonth month, long revision,
                                     List<Long> ids, List<BigDecimal> references) {
        if (ids.isEmpty() || ids.size() != references.size() || ids.stream().distinct().count() != ids.size()
                || ids.stream().anyMatch(java.util.Objects::isNull)) {
            throw new IllegalArgumentException("请选择有效且不重复的账户");
        }
        var state = open(family, month, revision);
        var rows = inventory(family, month).rows().stream()
                .collect(Collectors.toMap(row -> row.account().id(), Function.identity()));
        var selected = new java.util.TreeMap<Long, BigDecimal>();
        for (int i = 0; i < ids.size(); i++) selected.put(ids.get(i), references.get(i));
        var saved = new java.util.ArrayList<Balance>();
        var checkedAt = LocalDateTime.now(LiteMonths.ZONE).withNano(0);
        for (var item : selected.entrySet()) {
            var a = activeAccount(family, state, item.getKey());
            var row = rows.get(a.id());
            if (row == null || Kind.valueOf(a.kind()).gold()) throw notFound();
            saved.add(new Balance(a.id(), a.ownerId(), a.name(), a.kind(), checkedReference(row, item.getValue()),
                    true, null, null, null, null, null, null, null, null, checker, checkedAt));
        }
        saved.forEach(b -> inventory.save(family, state.monthStart(), state.assetDraft(), b));
        months.touch(family, state.monthStart());
        return progress(family, month, saved);
    }

    @Transactional
    public void reopen(long family, YearMonth month, long revision) {
        var state = calendar.lock(family, month, revision);
        if (state.assetsOpen()) throw new IllegalArgumentException("本月盘点已经可以编辑");
        months.reopenAssets(family, state.monthStart());
        for (var balance : inventory.balances(family, state.monthStart(), state.assetPublished())) {
            inventory.save(family, state.monthStart(), state.assetDraft() + 1, balance);
        }
    }

    public List<LiteInventoryMapper.AssetTotal> trend(long family, YearMonth month) {
        // The plot still uses 12 points. December also needs last year's closing balance.
        return inventory.trend(family, month.minusMonths(12).atDay(1), month.atDay(1));
    }

    public List<Account> accounts(long family, YearMonth month) {
        LiteMonths.valid(month);
        var pauses = inventory.paused(family, month.atDay(1)).stream().collect(Collectors.toMap(
                LiteInventoryMapper.Pause::accountId, LiteInventoryMapper.Pause::pausedFrom));
        return inventory.all(family).stream().map(a -> !pauses.containsKey(a.id()) ? a :
                new Account(a.id(), a.ownerId(), a.name(), a.kind(), a.firstMonth(), pauses.get(a.id()),
                        a.channel(), a.feePercent(), a.counterparty(), a.annualInterestPercent(),
                        a.nextPaymentDate(), a.benefitDate(), a.benefitAmount(), a.cashRule())).toList();
    }

    private Month open(long family, YearMonth month, long revision) {
        var state = calendar.lock(family, month, revision);
        if (!state.assetsOpen()) throw new IllegalArgumentException("请先重开本月盘点");
        return state;
    }

    // Reconciliation is shared by the family. Profile changes keep the owner check.
    private Account managedAccount(long family, long member, Month state, long id) {
        var account = activeAccount(family, state, id);
        if (member != 0 && account.ownerId() != null && account.ownerId() != member) throw notFound();
        return account;
    }

    private Account activeAccount(long family, Month state, long id) {
        var account = inventory.lockAccount(family, id);
        if (account == null || state.monthStart().isBefore(account.firstMonth())
                || inventory.isPaused(family, id, state.monthStart())
                || (account.inactiveMonth() != null && !state.monthStart().isBefore(account.inactiveMonth()))) throw notFound();
        return account;
    }

    static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
