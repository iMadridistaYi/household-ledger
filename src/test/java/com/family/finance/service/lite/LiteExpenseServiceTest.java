package com.family.finance.service.lite;

import com.family.finance.repository.LiteExpenseMapper;
import com.family.finance.repository.LiteExpenseMapper.Item;
import com.family.finance.repository.LiteExpenseMapper.Template;
import com.family.finance.repository.LiteMonthMapper;
import com.family.finance.repository.LiteMonthMapper.Month;
import com.family.finance.service.lite.LiteExpenseService.Change;
import com.family.finance.service.member.MemberDirectory;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class LiteExpenseServiceTest {
    private final LiteExpenseMapper expenses = mock(LiteExpenseMapper.class);
    private final LiteMonthMapper months = mock(LiteMonthMapper.class);
    private final MemberDirectory members = mock(MemberDirectory.class);
    private final LiteExpenseService service = new LiteExpenseService(expenses, months, new LiteMonths(months), members);
    private final YearMonth month = YearMonth.of(2025, 1);
    private final Month draft = new Month(month.atDay(1), 1, null, 2, 1, 3);
    private final Template fixed = new Template(1, month.atDay(1), null, "房贷", BigDecimal.TEN, "MONTHLY", "", true, "FIXED");
    private final Template card = new Template(2, month.atDay(1), null, "信用卡", null, "MONTHLY", "", true, "VARIABLE");
    private final Template other = new Template(3, month.atDay(1), null, "信用卡", null, "MONTHLY", "", true, "VARIABLE");
    private final Item zero = new Item(0, 2L, null, null, "信用卡", BigDecimal.ZERO, "CONFIRMED");

    @BeforeEach
    void setup() {
        when(members.nameMap(1)).thenReturn(java.util.Map.of(9L, "成员甲"));
        when(months.lock(1, month.atDay(1))).thenReturn(draft);
        when(months.get(1, month.atDay(1))).thenReturn(draft);
        when(expenses.templates(1, month.atDay(1))).thenReturn(List.of(fixed, card, other));
    }

    @Test
    void matchesByTemplateAcrossYearAndKeepsBlankDistinctFromZero() {
        var december = month.minusMonths(1).atDay(1);
        when(months.get(1, december)).thenReturn(new Month(december, 1, null, 2, 1, 7));
        when(expenses.items(1, december, 1)).thenReturn(List.of(zero));
        var rows = service.bills(1, month, service.view(1, month));
        assertThat(rows).extracting(LiteExpenseService.Bill::amount).containsExactly(BigDecimal.TEN, null, null);
        assertThat(rows).extracting(LiteExpenseService.Bill::previous).containsExactly(null, BigDecimal.ZERO, null);
        assertThatThrownBy(() -> service.publish(1, month, 3, false)).isInstanceOf(IllegalArgumentException.class);
        verify(months, never()).publishExpenses(anyLong(), any());
    }

    @Test
    void requiresConfirmationForAnEmptyMonth() {
        when(expenses.templates(1, month.atDay(1))).thenReturn(List.of());
        assertThatThrownBy(() -> service.publish(1, month, 3, false)).hasMessageContaining("0 元");
        verify(months, never()).publishExpenses(anyLong(), any());
        service.publish(1, month, 3, true);
        verify(months).publishExpenses(1, month.atDay(1));
    }

    @Test
    void batchRejectsDuplicateForeignAndInvalidBeforeWriting() {
        var change = new Change(1, BigDecimal.ONE, false, false);
        for (var invalid : List.of(change, new Change(4, BigDecimal.ONE, false, false),
                new Change(2, null, false, false), new Change(3, new BigDecimal("1.001"), false, false))) {
            assertThatThrownBy(() -> service.batch(1, 9, month, 3, List.of(change, invalid)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        verify(expenses, never()).insert(anyLong(), any(), anyInt(), any());
        verify(months, never()).touch(anyLong(), any());
    }

    @Test
    void correctedFixedAmountZeroAndSkipTouchRevisionOnce() {
        var corrected = new Item(0, 1L, null, null, "房贷", BigDecimal.ONE, "CONFIRMED");
        var skipped = new Item(0, 3L, null, null, "信用卡", BigDecimal.ZERO, "SKIPPED");
        when(expenses.items(1, month.atDay(1), 2)).thenReturn(List.of()).thenReturn(List.of(corrected, zero, skipped));
        when(months.get(1, month.atDay(1))).thenReturn(new Month(month.atDay(1), 1, null, 2, 1, 4));
        var result = service.batch(1, 9, month, 3, List.of(new Change(1, BigDecimal.ONE, false, false),
                new Change(2, BigDecimal.ZERO, false, false), new Change(3, null, true, false)));
        assertThat(result.revision()).isEqualTo(4);
        assertThat(result.total()).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(result.remaining()).isZero();
        assertThat(result.confirmer()).isEqualTo("成员甲");
        var saved = ArgumentCaptor.forClass(Item.class);
        verify(expenses, times(3)).insert(eq(1L), eq(month.atDay(1)), eq(2), saved.capture());
        var stamp = saved.getValue().confirmedAt();
        assertThat(stamp).isNotNull();
        assertThat(result.confirmedAt()).isEqualTo(stamp.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));
        assertThat(saved.getAllValues()).usingRecursiveFieldByFieldElementComparatorIgnoringFields("confirmedBy","confirmedAt")
                .containsExactly(corrected, zero, skipped);
        assertThat(saved.getAllValues()).allMatch(item -> item.confirmedBy() == 9 && item.confirmedAt().equals(stamp));
        verify(months).touch(1, month.atDay(1));
    }

    @Test
    void editOfOneOffExpenseUsesEditingMemberAndCurrentTime() {
        when(expenses.edit(eq(1L), eq(month.atDay(1)), eq(2), any())).thenReturn(1);
        var start = java.time.LocalDateTime.now(LiteMonths.ZONE).withNano(0);
        service.saveItem(1, 4, month, 3, 8L, null, "交通", BigDecimal.TEN);
        var saved = ArgumentCaptor.forClass(Item.class);
        verify(expenses).edit(eq(1L), eq(month.atDay(1)), eq(2), saved.capture());
        assertThat(saved.getValue().confirmedBy()).isEqualTo(4L);
        assertThat(saved.getValue().confirmedAt()).isBetween(start, java.time.LocalDateTime.now(LiteMonths.ZONE));
    }

    @Test
    void undoDoesNotReturnAConfirmation() {
        when(expenses.items(1, month.atDay(1), 2)).thenReturn(List.of(zero)).thenReturn(List.of());
        var result = service.batch(1, 9, month, 3, List.of(new Change(2, null, false, true)));
        verify(expenses).undo(1, month.atDay(1), 2, 2);
        assertThat(result.confirmer()).isNull();
        assertThat(result.confirmedAt()).isNull();
    }

    @Test
    void reopeningPreservesOriginalMemberAndTime() {
        var item = new Item(9, null, null, null, "保险", BigDecimal.ONE, "CONFIRMED", null,
                42L, month.atDay(7).atTime(8, 40));
        when(months.lock(1, month.atDay(1))).thenReturn(new Month(month.atDay(1), 1, null, 2, 2, 3));
        when(expenses.items(1, month.atDay(1), 2)).thenReturn(List.of(item, zero));
        service.reopen(1, month, 3);
        verify(expenses).insert(1, month.atDay(1), 3, item);
        verify(expenses).insert(1, month.atDay(1), 3, zero);
    }

    @Test
    void halfYearCadenceAndStaleRevision() {
        assertThat(LiteRules.due(month, month.plusMonths(6), LiteRules.Cycle.HALF_YEARLY, Set.of())).isTrue();
        assertThat(LiteRules.due(month, month.plusMonths(5), LiteRules.Cycle.HALF_YEARLY, Set.of())).isFalse();
        assertThatThrownBy(() -> service.batch(1, 9, month, 2, List.of(new Change(1, BigDecimal.ONE, false, false))))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        verifyNoInteractions(expenses);
    }
}
