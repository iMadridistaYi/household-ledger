package com.family.finance.service.lite;

import com.family.finance.repository.LiteExpenseMapper;
import com.family.finance.repository.LiteInventoryMapper;
import com.family.finance.repository.LiteLoanMapper;
import com.family.finance.repository.LiteMonthMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class LiteLoanService {
    public record Choice(long id, String name, String creditor, BigDecimal remaining) {}
    private final LiteLoanMapper loans;
    private final LiteInventoryMapper inventory;
    private final LiteExpenseMapper expenses;
    private final LiteMonthMapper months;
    private final LiteMonths calendar;

    public Map<Long, BigDecimal> balances(long family, YearMonth month) {
        return loans.balances(family, month.atEndOfMonth()).stream()
                .collect(Collectors.toMap(LiteLoanMapper.Balance::accountId, LiteLoanMapper.Balance::remaining));
    }

    public List<LiteLoanMapper.Payment> history(long family) {
        return loans.payments(family);
    }

    public List<Choice> choices(long family, long actor, YearMonth month) {
        var balances = balances(family, month);
        return inventory.active(family, month.atDay(1)).stream()
                .filter(a -> allowed(a, actor) && balances.getOrDefault(a.id(), BigDecimal.ZERO).signum() > 0)
                .map(a -> new Choice(a.id(), a.name(), a.counterparty(), balances.get(a.id()))).toList();
    }

    public LiteLoanMapper.Loan opening(long family, long id) {
        return loans.loan(family, id);
    }

    String accountFingerprint(long family, long id) {
        var checks = loans.deletionChecks(family, id);
        return checks.size() == 1 ? checks.getFirst().fingerprint() : null;
    }

    // The account save and its initial principal share the account transaction.
    public void open(long family, long id, YearMonth month, LocalDate date, BigDecimal amount) {
        if (date == null || !YearMonth.from(date).equals(month) || date.isAfter(LocalDate.now(LiteMonths.ZONE))) {
            throw new IllegalArgumentException("请填写所选月份内的借款登记日期");
        }
        ensureNoLaterSnapshot(family, month);
        loans.open(family, id, date, LiteMonths.decimal(amount, 2, 16, true, "尚欠本金"));
    }

    @Transactional
    public void repay(long family, long actor, boolean admin, YearMonth month, long revision, long id, LocalDate date,
                      BigDecimal amount, BigDecimal interest, String note) {
        var state = writable(family, month, revision);
        var account = inventory.lockAccount(family, id);
        var loan = opening(family, id);
        if (!allowed(account, admin ? 0 : actor) || loan == null || state.monthStart().isBefore(account.firstMonth())
                || inventory.isPaused(family, id, state.monthStart())
                || account.inactiveMonth() != null && !state.monthStart().isBefore(account.inactiveMonth())) {
            throw new IllegalArgumentException("请选择可操作的借款账户");
        }
        if (date == null || !YearMonth.from(date).equals(month) || date.isBefore(loan.openedOn())
                || date.isAfter(LocalDate.now(LiteMonths.ZONE))) {
            throw new IllegalArgumentException("请选择本账期内且不早于借款登记的实际付款日");
        }
        var paid = LiteMonths.decimal(amount, 2, 16, true, "实付金额");
        var interestPaid = interest == null ? BigDecimal.ZERO : LiteMonths.money(interest);
        var principal = paid.subtract(interestPaid);
        if (principal.signum() < 0) throw new IllegalArgumentException("利息不能超过实付金额");
        var remaining = loan.opening().subtract(loans.paidPrincipal(family, id));
        if (remaining.signum() <= 0 || principal.compareTo(remaining) > 0) {
            throw new IllegalArgumentException("归还本金不能超过剩余欠款");
        }
        var key = new LiteLoanMapper.Key();
        loans.pay(family, id, date, principal, interestPaid, LiteMonths.text(note, 120, false), key);
        var name = account.name();
        int length = Math.min(name.codePointCount(0, name.length()), 74);
        var item = new LiteExpenseMapper.Item(0, null, null, null,
                name.substring(0, name.offsetByCodePoints(0, length)) + " · 还款", paid, "CONFIRMED", key.id,
                actor, LocalDateTime.now(LiteMonths.ZONE).withNano(0));
        expenses.insert(family, state.monthStart(), state.expenseDraft(), item);
        months.touchFrom(family, state.monthStart());
    }

    @Transactional
    public void revoke(long family, long actor, YearMonth month, long revision, long paymentId) {
        var state = writable(family, month, revision);
        var payment = loans.payment(family, paymentId);
        if (payment == null || payment.revoked() || !YearMonth.from(payment.paidOn()).equals(month)
                || !allowed(inventory.lockAccount(family, payment.accountId()), actor)) {
            throw new IllegalArgumentException("这笔还款无法撤销");
        }
        if (expenses.undoLoan(family, state.monthStart(), state.expenseDraft(), paymentId) != 1
                || loans.revoke(family, paymentId) != 1) {
            throw new IllegalArgumentException("还款已经变化，请刷新后核对");
        }
        months.touchFrom(family, state.monthStart());
    }

    private LiteMonthMapper.Month writable(long family, YearMonth month, long revision) {
        var state = calendar.lock(family, month, revision);
        if (!state.expensesOpen() || !state.assetsOpen()) {
            throw new IllegalArgumentException("请先重开该月支出和资产盘点，再登记或撤销还款");
        }
        ensureNoLaterSnapshot(family, month);
        return state;
    }

    private void ensureNoLaterSnapshot(long family, YearMonth month) {
        if (months.laterPublishedAssets(family, month.atDay(1)) > 0) {
            throw new IllegalArgumentException("之后月份已有盘点快照，请在当前开放账期处理");
        }
    }

    private static boolean allowed(LiteInventoryMapper.Account account, long actor) {
        return account != null && account.kind().equals("LOAN")
                && (actor == 0 || account.ownerId() == null || account.ownerId() == actor);
    }
}
