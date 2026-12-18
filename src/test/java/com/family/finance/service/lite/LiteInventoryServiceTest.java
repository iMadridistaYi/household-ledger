package com.family.finance.service.lite;

import com.family.finance.repository.LiteInventoryMapper;
import com.family.finance.repository.LiteInventoryMapper.Account;
import com.family.finance.repository.LiteInventoryMapper.Balance;
import com.family.finance.repository.LiteMonthMapper;
import com.family.finance.repository.LiteMonthMapper.Month;
import com.family.finance.service.member.MemberDirectory;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.Test;
import java.time.LocalDateTime;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LiteInventoryServiceTest {
    private final LiteInventoryMapper inventory = mock(LiteInventoryMapper.class);
    private final LiteMonthMapper months = mock(LiteMonthMapper.class);
    private final LiteLoanService loans = mock(LiteLoanService.class);
    private final MemberDirectory members = mock(MemberDirectory.class);
    private final LiteInventoryService service = new LiteInventoryService(inventory, months, new LiteMonths(months),
            mock(LiteGoldService.class), members, loans);
    private final YearMonth month = YearMonth.of(2024, 4);
    private final Month state = new Month(month.atDay(1), 1, null, 1, null, 5);

    private Account account(long id, Long owner, String kind) {
        var account = new Account(id, owner, "账户", kind, month.minusMonths(1).atDay(1),
                null, null, null, null, null, null, null, null);
        when(members.nameMap(1)).thenReturn(Map.of(2L,"核对成员"));
        when(inventory.lockAccount(1, id)).thenReturn(account);
        when(months.lock(1, state.monthStart())).thenReturn(state);
        when(months.get(1, state.monthStart())).thenReturn(state);
        return account;
    }

    private Balance value(long id, int amount) {
        return new Balance(id, null, "账户", "CASH", BigDecimal.valueOf(amount), true,
                null, null, null, null, null, null, null);
    }

    @Test void explicitZeroStaysSeparateFromPreviousBalance() {
        var cash = account(7, null, "CASH");
        when(inventory.active(1, state.monthStart())).thenReturn(List.of(cash));
        when(inventory.previous(1, state.monthStart())).thenReturn(List.of(value(7, 120)));
        when(inventory.balances(1, state.monthStart(), 1)).thenReturn(List.of(value(7, 0)));
        when(months.get(1, state.monthStart())).thenReturn(new Month(state.monthStart(), 1, null, 1, null, 6));
        var progress = service.saveBalance(1, 2, month, 5, 7, BigDecimal.ZERO, null, null, BigDecimal.valueOf(120));
        assertEquals(6, progress.revision());
        assertEquals(0, progress.pending());
        assertEquals("0", progress.net());
        verify(inventory).save(eq(1L), eq(state.monthStart()), eq(1), argThat(b ->
                b.accountId() == 7 && b.amount().signum() == 0 && b.ownerId() == null
                        && b.confirmedBy() == 2 && b.confirmedAt() != null));
        var row = service.inventory(1, month).rows().getFirst();
        assertEquals(value(7, 120), row.previous());
        assertFalse(row.canCarry());
    }

    @Test void onlyPreviewedSharedRowIsSaved() {
        var cash = account(7, null, "CASH");
        var second = account(8, 2L, "CASH");
        when(inventory.active(1, state.monthStart())).thenReturn(List.of(cash, second));
        when(inventory.previous(1, state.monthStart())).thenReturn(List.of(value(7, 0), value(8, 120)));
        service.confirmUnchanged(1, 2, month, 5, List.of(7L), List.of(BigDecimal.ZERO));
        verify(inventory).save(eq(1L), eq(state.monthStart()), eq(1), argThat(b ->
                b.accountId() == 7 && b.amount().signum() == 0 && b.ownerId() == null
                        && b.confirmedBy() == 2 && b.confirmedAt() != null));
        verify(inventory, times(1)).save(anyLong(), any(), anyInt(), any());
        verify(months).touch(1, state.monthStart());
    }

    @Test void singleAndBulkChecksUseCurrentAccountOwnerEvenIfPreviousBalanceWasShared() {
        var cash = account(7, 3L, "CASH");
        var second = account(8, 4L, "CASH");
        when(inventory.active(1, state.monthStart())).thenReturn(List.of(cash, second));
        when(inventory.previous(1, state.monthStart())).thenReturn(List.of(value(8, 120)));
        service.saveBalance(1, 2, month, 5, 7, BigDecimal.TEN, " 核对 ", null, null);
        service.confirmUnchanged(1, 2, month, 5, List.of(8L), List.of(BigDecimal.valueOf(120)));
        var captures = ArgumentCaptor.forClass(Balance.class);
        verify(inventory, times(2)).save(eq(1L), eq(state.monthStart()), eq(1), captures.capture());
        var first = captures.getAllValues().getFirst();
        var last = captures.getAllValues().getLast();
        assertEquals(3L, first.ownerId());
        assertEquals("核对", first.note());
        assertEquals(BigDecimal.TEN, first.amount());
        assertEquals(4L, last.ownerId());
        assertEquals(BigDecimal.valueOf(120), last.amount());
        assertEquals(2L, first.confirmedBy());
        assertEquals(2L, last.confirmedBy());
    }

    @Test void bulkUsesOneCurrentTimeAndDoesNotCopyPreviousChecker() {
        var cash = account(7, 3L, "CASH");
        var shared = account(8, null, "CASH");
        var old = new Balance(7, 3L, "账户", "CASH", BigDecimal.TEN, true, null, null, null,
                null, null, null, null, "IN", 3L, LocalDateTime.of(2024, 3, 25, 12, 15));
        when(inventory.active(1, state.monthStart())).thenReturn(List.of(cash, shared));
        when(inventory.previous(1, state.monthStart())).thenReturn(List.of(old, value(8, 120)));
        var start = LocalDateTime.now(LiteMonths.ZONE).withNano(0);
        var result = service.confirmUnchanged(1, 2, month, 5, List.of(7L, 8L), List.of(BigDecimal.TEN, BigDecimal.valueOf(120)));
        var captures = ArgumentCaptor.forClass(Balance.class);
        verify(inventory, times(2)).save(eq(1L), eq(state.monthStart()), eq(1), captures.capture());
        var stamp = captures.getValue().confirmedAt();
        assertFalse(stamp.isBefore(start));
        assertFalse(stamp.isAfter(LocalDateTime.now(LiteMonths.ZONE)));
        for (var b : captures.getAllValues()) {
            assertEquals(stamp, b.confirmedAt());
            assertEquals(2L, b.confirmedBy());
        }
        for (var saved : result.saved()) {
            assertEquals("核对成员", saved.checker());
            assertEquals(captures.getValue().confirmationTime(), saved.checkedAt());
        }
    }

    @Test void reopenCopiesPublishedConfirmationAndLegacyNulls() {
        var published = new Month(state.monthStart(), 1, 1, 1, null, 5);
        when(months.lock(1, state.monthStart())).thenReturn(published);
        var checked = new Balance(7, 3L, "账户", "CASH", BigDecimal.TEN, true, null, null, null,
                null, null, null, null, "IN", 2L, LocalDateTime.of(2024, 4, 26, 9, 5, 38));
        assertEquals("2024-04-26 09:05", checked.confirmationTime());
        when(inventory.balances(1, state.monthStart(), 1)).thenReturn(List.of(checked, value(8, 80)));
        service.reopen(1, month, 5);
        verify(inventory).save(1, state.monthStart(), 2, checked);
        verify(inventory).save(1, state.monthStart(), 2, value(8, 80));
    }

    @Test void autoLoanPreservesCheckerOnlyWhileThePrincipalMatches() {
        var loan = account(7, 3L, "LOAN");
        when(inventory.active(1, state.monthStart())).thenReturn(List.of(loan));
        var checked = new Balance(7, 3L, "账户", "LOAN", BigDecimal.TEN, true, null, null, null,
                null, null, null, null, null, 2L, LocalDateTime.of(2024, 4, 26, 9, 5));
        when(inventory.balances(1, state.monthStart(), 1)).thenReturn(List.of(checked));
        when(loans.balances(1, month)).thenReturn(Map.of(7L, BigDecimal.TEN));
        assertEquals(2L, service.inventory(1, month).rows().getFirst().draft().confirmedBy());
        when(loans.balances(1, month)).thenReturn(Map.of(7L, BigDecimal.ONE));
        var row = service.inventory(1, month).rows().getFirst();
        assertFalse(row.confirmed());
        assertNull(row.draft().confirmedAt());
        assertNull(row.draft().confirmedBy());
    }

    @Test void outsideFamilyInactiveFutureAndPublishedAccountsStayProtected() {
        account(7, 3L, "CASH");
        var date = state.monthStart();
        when(inventory.lockAccount(1, 8)).thenReturn(new Account(8, 3L, "停用", "CASH", date.minusMonths(1),
                date, null, null, null, null, null, null, null));
        when(inventory.lockAccount(1, 9)).thenReturn(new Account(9, 3L, "下月", "CASH", date.plusMonths(1),
                null, null, null, null, null, null, null, null));
        for (long id : List.of(8L, 9L, 10L)) {
            var error = assertThrows(ResponseStatusException.class, () ->
                    service.saveBalance(1, 2, month, 5, id, BigDecimal.TEN, null, null, null));
            assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
        }
        assertThrows(ResponseStatusException.class, () -> service.deactivate(1, 2, month, 5, 7));
        verify(inventory, never()).setInactiveMonth(anyLong(), anyLong(), any());
        when(months.lock(1, date)).thenReturn(new Month(date, 1, 1, 1, null, 5));
        assertThrows(IllegalArgumentException.class, () ->
                service.saveBalance(1, 2, month, 5, 7, BigDecimal.TEN, null, null, null));
        verify(inventory, never()).save(anyLong(), any(), anyInt(), any());
    }

    @Test void familyCheckCannotOverrideCalculatedPrincipalOrCarryOverAnEditedRow() {
        var loan = account(7, 3L, "LOAN");
        var cash = account(8, 3L, "CASH");
        when(loans.balances(1, month)).thenReturn(Map.of(7L, BigDecimal.TEN));
        when(inventory.active(1, state.monthStart())).thenReturn(List.of(loan, cash));
        when(inventory.previous(1, state.monthStart())).thenReturn(List.of(value(7, 12), value(8, 15)));
        when(inventory.balances(1, state.monthStart(), 1)).thenReturn(List.of(value(8, 14)));
        assertThrows(ResponseStatusException.class, () ->
                service.saveBalance(1, 2, month, 5, 7, BigDecimal.ONE, null, null, null));
        for (long id : List.of(7L, 8L)) {
            assertThrows(ResponseStatusException.class, () ->
                    service.confirmUnchanged(1, 2, month, 5, List.of(id), List.of(BigDecimal.valueOf(id == 7 ? 12 : 15))));
        }
        verify(inventory, never()).save(anyLong(), any(), anyInt(), any());
    }

    @Test void invalidSelectionsFailBeforeAnyWrite() {
        var cash = account(7, null, "CASH");
        var gold = account(8, null, "GOLD");
        when(inventory.lockAccount(1, 9)).thenReturn(null); // Outside the family.
        when(inventory.active(1, state.monthStart())).thenReturn(List.of(cash, gold));
        when(inventory.previous(1, state.monthStart())).thenReturn(List.of(value(7, 0), value(8, 0)));
        for (long id : List.of(8L, 9L)) {
            assertThrows(ResponseStatusException.class, () -> service.confirmUnchanged(1, 2, month, 5,
                    List.of(7L, id), List.of(BigDecimal.ZERO, BigDecimal.ZERO)));
        }
        assertThrows(IllegalArgumentException.class, () -> service.confirmUnchanged(1, 2, month, 5,
                List.of(7L, 7L), List.of(BigDecimal.ZERO, BigDecimal.ZERO)));
        var mismatch = assertThrows(ResponseStatusException.class, () ->
                service.confirmUnchanged(1, 2, month, 5, List.of(7L), List.of(BigDecimal.ONE)));
        assertEquals(HttpStatus.CONFLICT, mismatch.getStatusCode());
        var stale = assertThrows(ResponseStatusException.class, () ->
                service.saveBalance(1, 2, month, 4, 7, BigDecimal.ONE, null, null, null));
        assertEquals(HttpStatus.CONFLICT, stale.getStatusCode());
        verify(inventory, never()).save(anyLong(), any(), anyInt(), any());
    }

    @Test void laterPublishedMonthAndStalePreviewProtectInactiveAccount() {
        var old = account(7, null, "MORTGAGE");
        var date = state.monthStart();
        when(inventory.lockAccount(1,7)).thenReturn(new Account(7,null,old.name(),old.kind(),
                old.firstMonth(),old.firstMonth(),null,null,null,null,null,null,null));
        when(loans.accountFingerprint(1,7)).thenReturn("current");
        assertThrows(IllegalArgumentException.class, () -> service.resume(1,month,5,7,"stale"));
        when(inventory.firstPublished(1,date,null)).thenReturn(date.plusMonths(1));
        var failure = assertThrows(IllegalArgumentException.class, () -> service.resume(1,month,5,7,"current"));
        assertTrue(failure.getMessage().contains(month.plusMonths(1).toString()));
        verify(inventory,never()).setInactiveMonth(anyLong(), anyLong(), any());
        verify(inventory,never()).addPause(anyLong(),anyLong(),any(),any());
    }

    @Test void cannotResumeAnAssetOrAnActiveDebt() {
        account(7, null, "CASH");
        assertThrows(ResponseStatusException.class, () -> service.resume(1,month,5,7,"stamp"));
        account(7, null, "CREDIT_CARD");
        when(loans.accountFingerprint(1,7)).thenReturn("stamp");
        assertThrows(IllegalArgumentException.class, () -> service.resume(1,month,5,7,"stamp"));
        verify(months, never()).touchFrom(anyLong(), any());
    }

    @Test void partialResumeDoesNotRemoveLaterPause() {
        account(7, null, "LOAN");
        var date = state.monthStart();
        when(loans.accountFingerprint(1,7)).thenReturn("stamp");
        when(inventory.nextPause(1,7,date)).thenReturn(
                new LiteInventoryMapper.Pause(7,date.minusMonths(1),date.plusMonths(2)));
        service.resume(1,month,5,7,"stamp");
        verify(inventory).removePause(1,7,date.minusMonths(1));
        verify(inventory).addPause(1,7,date.minusMonths(1),date);
        verify(inventory,never()).setInactiveMonth(anyLong(),anyLong(),any());
        verify(inventory).requireReview(1,7,date,1);
    }
}
