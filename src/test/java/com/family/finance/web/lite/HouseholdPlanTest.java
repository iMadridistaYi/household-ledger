package com.family.finance.web.lite;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import com.family.finance.service.lite.CashCoverageService.*;
import com.family.finance.service.lite.LiteInventoryService.*;
import com.family.finance.service.lite.LiteInventorySummary;
import com.family.finance.repository.CashCoverageMapper.Standards;
import static org.assertj.core.api.Assertions.assertThat;
import static java.math.BigDecimal.*;
import static com.family.finance.web.lite.HouseholdPlan.*;

class HouseholdPlanTest {
    @Test void goalUsesPublishedGrowth() {
        var p = progress(valueOf(240000),valueOf(222800),valueOf(250000));
        assertThat(p.percent()).isEqualByComparingTo("89.1");
        assertThat(p.difference()).isEqualByComparingTo("-27200");
        assertThat(progress(ONE,null,ONE)).isNull();
        assertThat(progress(ONE,TEN,ONE).width()).isEqualByComparingTo("100");
        assertThat(progress(ONE,TEN.negate(),ONE).width()).isEqualByComparingTo("0");
    }
    @Test void reserveBoundary() {
        var r = reserve(valueOf(86300),valueOf(17900),3);
        assertThat(r.left()).isEqualByComparingTo("32600");
        assertThat(r.freeMonths()).isEqualByComparingTo("1.8");
        assertThat(r.other()).isEqualByComparingTo("37.8");
        var gap = reserve(valueOf(86300),valueOf(17900),6);
        assertThat(gap.left()).isEqualByComparingTo("-21100");
        assertThat(gap.freeMonths()).isEqualByComparingTo("0");
        assertThat(reserve(TEN,ONE,10).shortfall()).isFalse();
        assertThat(reserve(ZERO,ONE,3).share()).isEqualByComparingTo("0");
        assertThat(reserve(ONE,ZERO,3)).isNull();
    }
    @Test void settledScoreAndReopen() {
        var rules = new Standards(30,50,10,100,1);
        var amount = valueOf(86300);
        var cash = new CashAssets(amount,List.of(new CashLine("卡",amount,"已提交")),0,false,true,false);
        var totals = new LiteInventorySummary(amount,ZERO,amount,0,true,true,true,Map.of(),Map.of());
        var past = java.util.stream.IntStream.rangeClosed(9,11)
                .mapToObj(i -> new Monthly(java.time.YearMonth.of(2026,i),valueOf(17900))).toList();
        var data = new Dashboard(0,"",List.of(),past,"",valueOf(17900),valueOf(4.8),null,"",null,"");
        assertThat(health(rules,3,data,cash,totals,false,TEN,TEN,10,12).score()).isEqualTo(96);
        assertThat(health(rules,3,data,cash,totals,true,TEN,TEN,10,12).score()).isNull();
        assertThat(health(rules,3,data,cash,totals,false,null,null,0,12).score()).isNull();
    }

    @Test void scoreBeforeRounding() {
        assertThat(metric("",TEN,valueOf(12),100,false,false).points()).isEqualTo(16);
        assertThat(metric("",ZERO,ONE,50,true,false).points()).isEqualTo(20);
        assertThat(metric("",ONE,ONE,50,true,false).points()).isEqualTo(10);
        assertThat(metric("",valueOf(29999),valueOf(100000),30,false,false).points()).isEqualTo(19);
        assertThat(metric("",ONE,ZERO,30,false,false).points()).isNull();
        assertThat(metric("",ONE.negate(),TEN,30,false,false).points()).isZero();
    }
}
