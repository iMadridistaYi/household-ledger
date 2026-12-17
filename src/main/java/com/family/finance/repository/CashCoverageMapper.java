package com.family.finance.repository;

import org.apache.ibatis.annotations.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Mapper
public interface CashCoverageMapper {
    record Goal(BigDecimal amount, long revision) {}
    record Standards(int saving, int debt, int liquidity, int completeness, long revision) {
        public void validate() {
            for (int value : new int[]{saving,debt,liquidity,completeness})
                if (value < 1 || value > 100) throw new IllegalArgumentException("百分比须在 1 至 100 之间");
        }
    }

    @Select("SELECT months FROM lite_cash_reserve WHERE family_id=#{family}")
    Integer months(long family);

    @org.apache.ibatis.annotations.Insert("INSERT INTO lite_cash_reserve VALUES(#{family},#{months}) ON DUPLICATE KEY UPDATE months=#{months}")
    void reserve(long family, int months);

    @Select("SELECT amount,revision FROM lite_growth_goal WHERE family_id=#{family} AND goal_year=#{year}")
    Goal goal(long family, int year);

    @org.apache.ibatis.annotations.Insert("""
        INSERT INTO lite_growth_goal(family_id,goal_year,amount,revision) VALUES(#{family},#{year},#{amount},#{revision})
        ON DUPLICATE KEY UPDATE amount=#{amount},revision=#{revision}
        """)
    void saveGoal(long family, int year, BigDecimal amount, long revision);

    @Select("SELECT saving,debt,liquidity,completeness,revision FROM lite_health_rule WHERE family_id=#{family}")
    Standards standards(long family);

    @org.apache.ibatis.annotations.Insert("""
        INSERT INTO lite_health_rule(family_id,saving,debt,liquidity,completeness,revision)
        VALUES(#{family},#{s.saving},#{s.debt},#{s.liquidity},#{s.completeness},#{s.revision})
        ON DUPLICATE KEY UPDATE saving=#{s.saving},debt=#{s.debt},liquidity=#{s.liquidity},
            completeness=#{s.completeness},revision=#{s.revision}
        """)
    void saveStandards(long family, Standards s);

    record Preference(String mode, boolean includeOnce, boolean includeRepayment, long revision) {}
    record AlertRule(boolean enabled, BigDecimal minExtra, BigDecimal minRate, long revision) {
        public static final AlertRule DEFAULT = new AlertRule(true, BigDecimal.valueOf(300), BigDecimal.valueOf(30), 0);

        public static BigDecimal threshold(String text) {
            if (text == null || !text.matches("[0-9]{1,16}([.][0-9]{1,2})?"))
                throw new IllegalArgumentException("金额和涨幅最多 16 位整数及两位小数");
            var value = new BigDecimal(text);
            if (value.signum() <= 0) throw new IllegalArgumentException("金额和涨幅须大于零");
            return value;
        }

        public String amountText() { return minExtra.stripTrailingZeros().toPlainString(); }
        public String rateText() { return minRate.stripTrailingZeros().toPlainString(); }
    }

    @Select("SELECT enabled,min_extra,min_rate,revision FROM lite_expense_alert_rule WHERE family_id=#{family}")
    AlertRule rule(long family);

    @Insert("""
            INSERT INTO lite_expense_alert_rule(family_id,enabled,min_extra,min_rate,revision)
            VALUES(#{family},#{p.enabled},#{p.minExtra},#{p.minRate},#{p.revision})
            ON DUPLICATE KEY UPDATE enabled=#{p.enabled},min_extra=#{p.minExtra},
                min_rate=#{p.minRate},revision=#{p.revision}
            """)
    void saveRule(@Param("family") long family, @Param("p") AlertRule rule);

    record Candidate(long id, String name, boolean active) {}
    record History(LocalDate monthStart, Long templateId, Long loanPaymentId, BigDecimal amount) {}

    // Keep a submitted month even when it has no confirmed items.
    @Select("""
            SELECT m.month_start, i.template_id, i.loan_payment_id, i.amount
              FROM lite_month m
              LEFT JOIN lite_expense_item i ON i.family_id=m.family_id AND i.month_start=m.month_start
                  AND i.version=m.expense_published AND i.status='CONFIRMED'
                  AND (i.loan_payment_id IS NULL OR EXISTS (
                      SELECT 1 FROM lite_loan_payment p WHERE p.family_id=m.family_id
                        AND p.id=i.loan_payment_id AND p.revoked_at IS NULL))
             WHERE m.family_id=#{family} AND m.month_start>=#{start} AND m.month_start<#{end}
               AND m.expense_draft=m.expense_published
             ORDER BY m.month_start, i.id
            """)
    List<History> history(@Param("family") long family, @Param("start") LocalDate start, @Param("end") LocalDate end);

    @Select("""
            SELECT template_id, name, (enabled AND effective_month<=#{month}) AS active
            FROM (SELECT v.*, ROW_NUMBER() OVER (PARTITION BY template_id ORDER BY
                      (effective_month<=#{month}) DESC, effective_month DESC) AS rn
                  FROM lite_expense_template_version v WHERE family_id=#{family}) ranked
            WHERE rn=1 ORDER BY template_id
            """)
    List<Candidate> candidates(@Param("family") long family, @Param("month") LocalDate month);

    @Select("SELECT id FROM family WHERE id=#{family} FOR UPDATE")
    long lock(long family);

    @Select("SELECT mode,include_once,include_repayment,revision FROM lite_cash_coverage WHERE family_id=#{family}")
    Preference preference(long family);

    @Select("SELECT template_id FROM lite_cash_coverage_template WHERE family_id=#{family}")
    List<Long> selected(long family);

    @Insert("""
            INSERT INTO lite_cash_coverage(family_id,mode,include_once,include_repayment,revision)
            VALUES(#{family},#{p.mode},#{p.includeOnce},#{p.includeRepayment},#{p.revision})
            ON DUPLICATE KEY UPDATE mode=#{p.mode},include_once=#{p.includeOnce},
                include_repayment=#{p.includeRepayment},revision=#{p.revision}
            """)
    void save(@Param("family") long family, @Param("p") Preference p);

    @Delete("DELETE FROM lite_cash_coverage_template WHERE family_id=#{family}")
    void clear(long family);

    @Insert("""
            <script>
            INSERT INTO lite_cash_coverage_template(family_id,template_id) VALUES
            <foreach collection="ids" item="id" separator=",">(#{family},#{id})</foreach>
            </script>
            """)
    void selectTemplates(@Param("family") long family, @Param("ids") List<Long> ids);
}
