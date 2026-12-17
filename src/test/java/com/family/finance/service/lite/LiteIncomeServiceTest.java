package com.family.finance.service.lite;

import com.family.finance.domain.member.Member;
import com.family.finance.repository.LiteIncomeMapper;
import com.family.finance.repository.LiteIncomeMapper.*;
import com.family.finance.repository.LiteMonthMapper;
import com.family.finance.service.lite.LiteIncomeService.*;
import com.family.finance.service.member.MemberDirectory;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LiteIncomeServiceTest {
    private final LiteIncomeMapper mapper = mock(LiteIncomeMapper.class);
    private final LiteMonthMapper months = mock(LiteMonthMapper.class);
    private final MemberDirectory directory = mock(MemberDirectory.class);
    private final LiteIncomeService service = new LiteIncomeService(mapper, months, directory);
    private final Member member = Member.builder().id(8L).displayName("林").build();
    private final Input salary = new Input(1, "10000", "9000", "0", "1500");
    private final Input bonus = new Input(13, "5000", "4000", "", "");
    private final Batch batch = new Batch("林", 2020, List.of(bonus, salary));

    @Test void calculatesWithDoubleFundAndKeepsZeroDistinctFromBlank() {
        var row = LiteIncomeService.calculate(2020, salary, 0);
        assertEquals(new BigDecimal("11500"), row.gross());
        assertEquals(new BigDecimal("12000"), row.net());
        assertEquals(BigDecimal.ZERO, LiteIncomeService.calculate(2020,new Input(2,"0","","",""),0).net());
        for (var input : List.of(new Input(1,"","","",""), new Input(13,"1","1","1",""),
                new Input(2,"0.003","","",""),new Input(3,"","","","9999999999999999")))
            assertThrows(IllegalArgumentException.class, () -> LiteIncomeService.calculate(2020,input,0));
        assertThrows(IllegalArgumentException.class, () -> LiteIncomeService.calculate(2900,salary,0));
    }

    @Test void rejectsOutOfFamilyDuplicateMonthAndAmbiguousName() {
        assertThrows(IllegalArgumentException.class, () -> service.save(1,7,new Edit(99,2020,0,salary),false));
        verifyNoInteractions(months);
        when(directory.listAll(1)).thenReturn(List.of(member,member));
        assertThrows(IllegalArgumentException.class, () -> service.preview(1,7,batch));
        when(directory.listAll(1)).thenReturn(List.of(member));
        assertThrows(IllegalArgumentException.class, () -> service.preview(1,7,new Batch("林",2020,List.of(salary,salary))));
    }

    @Test void sortsByMonthAndBindsVersionActorAndToken() {
        when(directory.listAll(1)).thenReturn(List.of(member));
        when(mapper.lockMember(1,8)).thenReturn("林");
        when(mapper.bonuses(1,2020)).thenReturn(List.of(new Bonus(8,BigDecimal.ONE,BigDecimal.ONE,5,8,2020,null)));
        var plan = service.preview(1,7,batch);
        assertEquals(List.of(1,13),plan.lines().stream().map(Line::item).toList());
        assertThrows(IllegalArgumentException.class, () -> service.confirm(1,8,plan,plan.token()));
        assertThrows(IllegalArgumentException.class, () -> service.confirm(1,7,plan, UUID.randomUUID()));
        when(mapper.insert(eq(1L),any())).thenReturn(1);
        var conflict = assertThrows(ResponseStatusException.class, () -> service.confirm(1,7,plan,plan.token()));
        assertEquals(409, conflict.getStatusCode().value());
        verify(mapper).insert(eq(1L),argThat(r -> r.recordedBy()==7 && r.memberId()==8));
        verify(mapper).updateBonus(1,2020,new Bonus(8,new BigDecimal("5000"),new BigDecimal("4000"),5,7,2020,null));
    }

    @Test void paidBonusFollowsPaymentAcrossYearsAndDoesNotStandInForSalary() {
        var jan = YearMonth.of(2020,1);
        when(directory.listAll(1)).thenReturn(List.of(member));
        var paid = new Bonus(8,BigDecimal.valueOf(5000),BigDecimal.valueOf(4000),1,7,2019,jan.atDay(1));
        when(mapper.paid(eq(1L),any(),any())).thenReturn(List.of(paid));
        var summary=service.summary(1,jan);
        assertTrue(summary.present());
        assertEquals(1,summary.missing());
        assertEquals(BigDecimal.valueOf(4000),summary.net());
        assertEquals(List.of(paid),service.book(1,jan).bonuses());
        var normal = new Income(jan.atDay(1),8,BigDecimal.TEN,BigDecimal.valueOf(8000),2,null,null,null,null,null);
        when(mapper.range(eq(1L),any(),any())).thenReturn(List.of(normal));
        assertEquals(BigDecimal.valueOf(12000),service.summary(1,jan).net());
        assertFalse(service.trend(1,jan,2).getFirst().present());
        assertThrows(IllegalArgumentException.class,()->LiteIncomeService.calculate(2020,
                new Input(13,"5000","4000","","","2099-12"),0));
    }

    @Test void loadsOnceAcrossYearAndPreservesLegacyTotalsWithoutBonusInMonthlySummary() {
        var jan = YearMonth.of(2020,1);
        var old = new Income(jan.atDay(1),8,BigDecimal.TEN,BigDecimal.ONE,2,null,null,null,null,null);
        var award = new Bonus(8,BigDecimal.ONE,BigDecimal.ONE,1,7,2020,null);
        when(mapper.range(eq(1L),any(),any())).thenReturn(List.of(old));
        when(mapper.bonuses(1,2020)).thenReturn(List.of(award));
        var book = service.book(1,jan);
        verify(mapper).range(1,jan.minusMonths(11).atDay(1),jan.withMonth(12).atDay(1));
        assertEquals(List.of(award),book.bonuses());
        assertEquals(BigDecimal.ONE,service.summary(1,jan).net());
        assertTrue(service.trend(1,jan,2).getFirst().entries().isEmpty());
    }
}
