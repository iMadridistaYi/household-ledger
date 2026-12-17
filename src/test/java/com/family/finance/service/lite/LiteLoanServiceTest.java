package com.family.finance.service.lite;

import com.family.finance.repository.LiteExpenseMapper;
import com.family.finance.repository.LiteInventoryMapper;
import com.family.finance.repository.LiteLoanMapper;
import com.family.finance.repository.LiteMonthMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.YearMonth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LiteLoanServiceTest {
    private final LiteLoanMapper loans = mock(LiteLoanMapper.class);
    private final LiteInventoryMapper accounts = mock(LiteInventoryMapper.class);
    private final LiteExpenseMapper expenses = mock(LiteExpenseMapper.class);
    private final LiteMonthMapper calendar = mock(LiteMonthMapper.class);
    private final LiteLoanService service = new LiteLoanService(loans, accounts, expenses, calendar, new LiteMonths(calendar));
    private final YearMonth month = LiteMonths.current().minusMonths(1);
    private final java.time.LocalDate date = month.atDay(1);

    @BeforeEach void setup() {
        when(calendar.lock(1, date)).thenReturn(new LiteMonthMapper.Month(date, 1, null, 2, 1, 4));
        when(accounts.lockAccount(1, 7)).thenReturn(new LiteInventoryMapper.Account(7, 2L, "借款", "LOAN", date,
                null, null, null, "朋友", null, null, null, null));
        when(loans.loan(1, 7)).thenReturn(new LiteLoanMapper.Loan(7, date, new BigDecimal("2000")));
        when(loans.paidPrincipal(1, 7)).thenReturn(BigDecimal.ZERO);
    }

    @Test void repaymentPostsFullExpenseAndOnlyPrincipalReducesTheLoan() {
        doAnswer(call -> {
            call.getArgument(6, LiteLoanMapper.Key.class).id = 31L;
            return null;
        }).when(loans).pay(eq(1L), eq(7L), eq(date), eq(new BigDecimal("1150")), eq(new BigDecimal("50")),
                eq("转账"), any());
        service.repay(1, 2, false, month, 4, 7, date, new BigDecimal("1200"), new BigDecimal("50"), "转账");
        var item = ArgumentCaptor.forClass(LiteExpenseMapper.Item.class);
        verify(expenses).insert(eq(1L), eq(date), eq(2), item.capture());
        assertEquals(new BigDecimal("1200"), item.getValue().amount());
        assertEquals(31L, item.getValue().loanPaymentId());
        assertEquals(2L, item.getValue().confirmedBy());
        assertNotNull(item.getValue().confirmedAt());
        verify(calendar).touchFrom(1, date);
    }

    @Test void adminRepaymentRecordsRealMemberRatherThanOwnerOrPermissionSentinel() {
        service.repay(1, 9, true, month, 4, 7, date, BigDecimal.TEN, null, null);
        var item = ArgumentCaptor.forClass(LiteExpenseMapper.Item.class);
        verify(expenses).insert(eq(1L), eq(date), eq(2), item.capture());
        assertEquals(9L, item.getValue().confirmedBy());
        assertEquals(java.time.LocalDate.now(LiteMonths.ZONE), item.getValue().confirmedAt().toLocalDate());
    }

    @Test void exceedingPrincipalOrChangingAnotherMemberLoanWritesNothing() {
        assertThrows(IllegalArgumentException.class,
                () -> service.repay(1, 2, false, month, 4, 7, date, new BigDecimal("2001"), null, null));
        assertThrows(IllegalArgumentException.class,
                () -> service.repay(1, 3, false, month, 4, 7, date, new BigDecimal("100"), null, null));
        verifyNoInteractions(expenses);
        verify(loans, never()).pay(anyLong(), anyLong(), any(), any(), any(), any(), any());
    }

    @Test void revocationRemovesCurrentExpenseAndKeepsTheHistoryEvent() {
        when(loans.payment(1, 31)).thenReturn(new LiteLoanMapper.Payment(31, 7, date, BigDecimal.ONE, BigDecimal.ZERO, null, null));
        when(expenses.undoLoan(1, date, 2, 31)).thenReturn(1);
        when(loans.revoke(1, 31)).thenReturn(1);
        service.revoke(1, 2, month, 4, 31);
        verify(expenses).undoLoan(1, date, 2, 31);
        verify(loans).revoke(1, 31);
        verify(calendar).touchFrom(1, date);
    }
}
