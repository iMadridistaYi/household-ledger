package com.family.finance.service.lite;

import com.family.finance.repository.CashCoverageMapper;
import com.family.finance.repository.CashCoverageMapper.*;
import com.family.finance.repository.LiteExpenseMapper.Item;
import com.family.finance.service.lite.LiteInventoryService.CashAssets;
import com.family.finance.service.lite.LiteInventoryService.CashLine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.*;

import static java.math.BigDecimal.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CashCoverageServiceTest {
    private final YearMonth month = YearMonth.of(2026,1);
    private final List<Candidate> candidates = List.of(new Candidate(1,"餐饮",true),new Candidate(2,"餐饮",false));
    private final Preference all = new Preference("ALL",true,true,0);
    private final CashAssets cash = balance(86300);
    private final List<History> rows = new ArrayList<>();
    private final List<Item> items = new ArrayList<>();

    private CashAssets balance(long v) {
        return new CashAssets(valueOf(v),List.of(new CashLine("卡",valueOf(v),"已核对")),0,false,true,false);
    }

    private void history(int i, Long id, Long payment, long amount) {
        rows.add(new History(month.minusMonths(i).atDay(1),id,payment,valueOf(amount)));
    }

    private void item(Long id, String amount, String status) {
        items.add(new Item(1,id,null,null,"旧名称",new BigDecimal(amount),status));
    }

    private CashCoverageService.Dashboard result(CashAssets funds) {
        return CashCoverageService.calculate(month,funds,true,false,all,candidates,Set.of(),rows,items,AlertRule.DEFAULT);
    }

    @Test void selectedScopeAndRepaymentDoNotAffectAlerts() {
        for(int i=1;i<=3;i++){
            history(i,1L,null,2200);
            history(i,2L,null,600);
            history(i,null,8L,13300);
            history(i,null,null,1800);
        }
        item(1L,"3000","CONFIRMED");
        item(2L,"1050","CONFIRMED");
        item(null,"80000","CONFIRMED");
        var full = result(cash);
        assertEquals("4.8", full.duration().toString());
        assertEquals("17900.00",full.average().toString());
        assertEquals(YearMonth.of(2025,10),full.history().getFirst().month());
        var custom = CashCoverageService.calculate(month,cash,true,true,
                new Preference("CUSTOM",false,true,2),candidates,Set.of(1L,2L),rows,items,AlertRule.DEFAULT);
        assertEquals("5.4",custom.duration().toString());
        assertEquals(full.comparison(),custom.comparison());
        assertTrue(custom.cashNote().contains("上次提交"));
        assertEquals(List.of("餐饮 #1","餐饮 #2"),custom.comparison().alerts().stream()
                .map(CashCoverageService.Alert::name).toList());
        assertEquals("800.00",custom.comparison().alerts().getFirst().extra().toString());
        assertEquals("75.0",custom.comparison().alerts().getLast().percent().toString());
    }

    @Test void customThresholdsAndDisabledPreview() {
        for (int i=1; i<=3; i++) {
            history(i,1L,null,2000);
            history(i,2L,null,2000);
        }
        item(1L,"2600","CONFIRMED");
        item(2L,"2599.99","CONFIRMED");
        var mapper = mock(CashCoverageMapper.class);
        when(mapper.history(eq(1L),any(),any())).thenReturn(rows);
        when(mapper.rule(1)).thenReturn(new AlertRule(true,valueOf(600),valueOf(30),1),
                new AlertRule(false,valueOf(600),valueOf(30),2),
                new AlertRule(true,valueOf(500),valueOf(29),3));
        var service = new CashCoverageService(mapper);
        var match = service.dashboard(1,month,cash,true,false,items).comparison();
        assertEquals(1,match.alerts().size());
        assertEquals(1,match.alerts().getFirst().id());
        var off = service.dashboard(1,month,cash,true,false,items).comparison();
        assertTrue(off.alerts().isEmpty());
        assertEquals(2,off.candidates().size());
        assertEquals(2,service.dashboard(1,month,cash,true,false,items).comparison().alerts().size());
        assertEquals(AlertRule.DEFAULT,service.dashboard(2,month,cash,true,false,items).comparison().rule());
    }

    @Test void alertRuleValidationAndConcurrentSaves() {
        var mapper = mock(CashCoverageMapper.class);
        var service = new CashCoverageService(mapper);
        for (String v : List.of("0","-1","","1e2","1.001","99999999999999999","NaN")) {
            assertThrows(IllegalArgumentException.class,()->service.saveRule(1,0,"true",v,"1"));
            assertThrows(IllegalArgumentException.class,()->service.saveRule(1,0,"true","1",v));
        }
        assertThrows(IllegalArgumentException.class,()->service.saveRule(1,0,"other","1","1"));
        verify(mapper,never()).saveRule(anyLong(),any());
        service.saveRule(1,0,"true","0.01","125.50");
        var saved = new AlertRule(true,new BigDecimal("0.01"),new BigDecimal("125.50"),1);
        verify(mapper).saveRule(1,saved);
        when(mapper.rule(1)).thenReturn(saved);
        assertThrows(CashCoverageService.Conflict.class,()->service.saveRule(1,0,"false",null,null));
        service.saveRule(1,1,"false","100","30");
        verify(mapper).saveRule(1,new AlertRule(false,saved.minExtra(),saved.minRate(),2));
    }

    @Test void preciseBoundariesAndUndo() {
        for(int i=1;i<=3;i++){
            history(i,1L,null,1000);
            history(i,2L,null,2000);
        }
        item(1L,"1300.00","CONFIRMED");
        item(2L,"2599.99","CONFIRMED");
        assertEquals(1,result(cash).comparison().alerts().size());
        items.clear();
        item(1L,"1299.99","CONFIRMED");
        item(2L,"5000","SKIPPED");
        assertEquals(1,result(cash).comparison().compared());
        assertTrue(result(cash).comparison().alerts().isEmpty());
        items.clear();
        assertEquals(0,result(cash).comparison().compared());
    }

    @Test void missingSkippedAndZeroMonthsDiffer() {
        item(1L,"5000","CONFIRMED");
        assertNull(result(cash).duration());
        history(1,1L,null,1000);
        assertEquals("86.3",result(cash).duration().toString());
        assertEquals(month.minusMonths(3),result(cash).comparison().missing());
        rows.add(new History(month.minusMonths(2).atDay(1),null,null,null));
        history(3,1L,null,0);
        assertEquals(0,result(cash).comparison().compared());
        assertEquals("258.9",result(cash).duration().toString());
        assertEquals("0.0",result(balance(0)).duration().toString());
        assertNull(result(new CashAssets(ZERO,List.of(),0,false,false,false)).duration());
        assertNull(result(new CashAssets(ZERO,List.of(new CashLine("卡",null,"待录入")),0,true,true,true)).duration());
        rows.clear();
        for(int i=1;i<=3;i++) history(i,1L,null,0);
        assertNull(result(cash).duration());
        assertEquals(0,result(cash).comparison().compared());
    }

    @Test void avoidsRoundingBeforeThresholdOrDivision() {
        for (int i=1;i<=3;i++) {
            rows.add(new History(month.minusMonths(i).atDay(1),1L,null,new BigDecimal(i==1?"1000.01":"1000.00")));
            history(i,2L,null,100);
        }
        item(1L,"1300","CONFIRMED");
        item(2L,"399.99","CONFIRMED");
        assertTrue(result(cash).comparison().alerts().isEmpty());
        assertEquals("1.4", result(balance(1595)).duration().toString());
    }

    @Test void validatesScopeAndRejectsStalePages() {
        var mapper = mock(CashCoverageMapper.class);
        when(mapper.candidates(1, month.atDay(1))).thenReturn(candidates);
        var service = new CashCoverageService(mapper);
        var key = result(cash).fingerprint();
        assertThrows(IllegalArgumentException.class,()->service.save(1,month,0,key,List.of(3L),true,true));
        assertThrows(IllegalArgumentException.class,()->service.save(1,month,0,key,List.of(),false,false));
        assertThrows(CashCoverageService.Conflict.class,()->service.save(1,month,0,"old",List.of(),true,true));
        verify(mapper,never()).clear(anyLong());
        service.save(1,month,0,key,List.of(1L),false,true);
        verify(mapper).selectTemplates(1,List.of(1L));
        when(mapper.preference(1)).thenReturn(new Preference("CUSTOM",false,true,1));
        assertThrows(CashCoverageService.Conflict.class,()->service.save(1,month,0,key,List.of(),true,true));
        service.save(1,month,1,key,List.of(1L,2L),true,true);
        verify(mapper).save(1,new Preference("ALL",true,true,2));
    }
}
