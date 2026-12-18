package com.family.finance.service.lite;

import com.family.finance.backup.BackupFiles;
import com.family.finance.repository.LiteInventoryMapper;
import com.family.finance.repository.LiteLoanMapper;
import com.family.finance.repository.LiteLoanMapper.Deletion;
import com.family.finance.repository.LiteMonthMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.YearMonth;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class LoanDeletionService {
    private final LiteLoanMapper loans;
    private final LiteInventoryMapper inventory;
    private final LiteMonthMapper months;
    private final LiteMonths calendar;
    private final BackupFiles backups;
    private final TransactionTemplate transaction;

    public Map<Long, Deletion> previews(long family) {
        return loans.deletionChecks(family, null).stream().collect(Collectors.toMap(Deletion::id, Function.identity()));
    }

    private static IllegalArgumentException stale() {
        return new IllegalArgumentException("账户或账期已变化，请刷新后重新确认。");
    }

    private Deletion check(long family, long id, String fingerprint) {
        var matches = loans.deletionChecks(family, id);
        if (matches.size() != 1) throw stale();
        var target = matches.getFirst();
        if (target.id() != id || !target.fingerprint().equals(fingerprint)) throw stale();
        if (target.reason() != null) throw new IllegalArgumentException(target.reason());
        return target;
    }

    // HouseholdSecurity holds the ledger write lock across preflight, backup and commit.
    // Keep backup records outside the deletion transaction, even if either delete fails.
    public void delete(long family, YearMonth month, long revision, long id, String fingerprint) {
        delete(family, month, revision, id, fingerprint, true);
    }

    public void delete(long family, YearMonth month, long revision, long id, String fingerprint, boolean loanOnly) {
        if (calendar.view(family, month).revision() != revision) throw stale();
        check(family, id, fingerprint);
        backups.beforeLoanDeletion();
        transaction.executeWithoutResult(status -> {
            calendar.lock(family, month, revision);
            var account = inventory.lockAccount(family, id);
            if (account == null || (loanOnly && !"LOAN".equals(account.kind()))) throw stale();
            var target = check(family, id, fingerprint);
            if (target.registered() && loans.deleteOpening(family, id) != 1) throw stale();
            inventory.removePauses(family, id);
            if (loans.deleteAccount(family, id) != 1) throw stale();
            months.touchFrom(family, target.firstMonth());
        });
    }
}
