package com.family.finance.service.lite;

import com.family.finance.backup.BackupFiles;
import com.family.finance.repository.LiteInventoryMapper;
import com.family.finance.repository.LiteLoanMapper;
import com.family.finance.repository.LiteLoanMapper.Deletion;
import com.family.finance.repository.LiteMonthMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LoanDeletionServiceTest {
    private final LiteLoanMapper loans = mock(LiteLoanMapper.class);
    private final LiteInventoryMapper inventory = mock(LiteInventoryMapper.class);
    private final LiteMonthMapper months = mock(LiteMonthMapper.class);
    private final BackupFiles backups = mock(BackupFiles.class);
    private final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
    private final TransactionStatus status = mock(TransactionStatus.class);
    private final LoanDeletionService service = new LoanDeletionService(loans, inventory, months,
            new LiteMonths(months), backups, new TransactionTemplate(tx));
    private final java.time.YearMonth month = LiteMonths.current();
    private final java.time.LocalDate start = month.minusMonths(2).atDay(1);
    private final Deletion clear = new Deletion(7, start, "stamp", true, false, false, false, false);

    @BeforeEach void setup() {
        var state = new LiteMonthMapper.Month(month.atDay(1), 1, null, 1, null, 5);
        when(months.get(1, month.atDay(1))).thenReturn(state);
        when(months.lock(1, month.atDay(1))).thenReturn(state);
        when(tx.getTransaction(any())).thenReturn(status);
        when(inventory.lockAccount(1, 7)).thenReturn(new LiteInventoryMapper.Account(7, null, "模拟", "LOAN",
                start, start, null, null, "朋友", null, null, null, null));
        when(loans.deletionChecks(1, 7L)).thenReturn(List.of(clear));
        when(loans.deleteOpening(1, 7)).thenReturn(1);
        when(loans.deleteAccount(1, 7)).thenReturn(1);
    }

    private void delete() {
        service.delete(1, month, 5, 7, "stamp");
    }

    @Test void inactiveLoanRequiresBackupAndDeletesOnlySelectedId() {
        delete();
        var order = inOrder(backups, tx, inventory, loans, months);
        order.verify(backups).beforeLoanDeletion();
        order.verify(tx).getTransaction(any());
        order.verify(inventory).lockAccount(1, 7);
        order.verify(loans).deletionChecks(1, 7L);
        order.verify(loans).deleteOpening(1, 7);
        order.verify(loans).deleteAccount(1, 7);
        order.verify(months).touchFrom(1, start);
        order.verify(tx).commit(status);
    }

    @Test void existingReferenceBlocksBeforeBackup() {
        for (int i = 0; i < 4; i++) {
            var linked = new Deletion(7, start, "stamp", true, i == 0, i == 1, i == 2, i == 3);
            when(loans.deletionChecks(1, 7L)).thenReturn(List.of(linked));
            assertThrows(IllegalArgumentException.class, this::delete);
        }
        verifyNoInteractions(backups, tx);
    }

    @Test void wrongScopeStalePageAndMismatchedAccountCannotDelete() {
        assertThrows(IllegalArgumentException.class, () -> service.delete(2, month, 0, 7, "stamp"));
        assertThrows(IllegalArgumentException.class, () -> service.delete(1, month, 4, 7, "stamp"));
        assertThrows(IllegalArgumentException.class, () -> service.delete(1, month, 5, 7, "old"));
        assertThrows(IllegalArgumentException.class, () -> service.delete(1, month, 5, 8, "stamp"));
        verifyNoInteractions(backups, tx);
    }

    @Test void failedBackupStopsAllWrites() {
        doThrow(new IllegalArgumentException("备份失败")).when(backups).beforeLoanDeletion();
        assertThrows(IllegalArgumentException.class, this::delete);
        verifyNoInteractions(tx);
        verify(loans, never()).deleteOpening(anyLong(), anyLong());
    }

    @Test void postBackupChangeAbortsAndRollsBack() {
        when(loans.deletionChecks(1, 7L)).thenReturn(List.of(clear)).thenReturn(List.of());
        assertThrows(IllegalArgumentException.class, this::delete);
        verify(tx).rollback(status);
        verify(loans, never()).deleteOpening(anyLong(), anyLong());
    }

    @Test void missingParentRollsBackOpeningDeletion() {
        when(loans.deleteAccount(1, 7)).thenReturn(0);
        assertThrows(IllegalArgumentException.class, this::delete);
        verify(loans).deleteOpening(1, 7);
        verify(tx).rollback(status);
    }

    @Test void legacyLoanWithoutOpeningCanBeRemoved() {
        when(loans.deletionChecks(1, 7L)).thenReturn(List.of(
                new Deletion(7, start, "stamp", false, false, false, false, false)));
        delete();
        verify(loans, never()).deleteOpening(anyLong(), anyLong());
        verify(tx).commit(status);
    }
}
