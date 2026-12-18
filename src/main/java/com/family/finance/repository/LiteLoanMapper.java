package com.family.finance.repository;

import org.apache.ibatis.annotations.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface LiteLoanMapper {
    record Loan(long accountId, LocalDate openedOn, BigDecimal opening) {}
    record Balance(long accountId, BigDecimal remaining) {}
    record Payment(long id, long accountId, LocalDate paidOn, BigDecimal principal, BigDecimal interest,
                   String note, LocalDateTime revokedAt) {
        public BigDecimal total() { return principal.add(interest); }
        public boolean revoked() { return revokedAt != null; }
    }
    record Repayment(long id, String name, BigDecimal opening, BigDecimal paid, BigDecimal thisYear) {
        public BigDecimal remaining() { return opening.subtract(paid); }
    }

    @Select("""
        SELECT l.account_id AS id, a.name, l.opening, COALESCE(SUM(p.principal),0) AS paid,
               COALESCE(SUM(CASE WHEN p.paid_on>=#{start} THEN p.principal ELSE 0 END),0) AS this_year
        FROM lite_loan l JOIN lite_account a ON a.family_id=l.family_id AND a.id=l.account_id
        LEFT JOIN lite_loan_payment p ON p.family_id=l.family_id AND p.account_id=l.account_id
            AND p.paid_on<=#{end} AND p.revoked_at IS NULL
        WHERE l.family_id=#{family} AND l.opened_on<=#{end} AND a.first_month<=#{end}
          AND (a.inactive_month IS NULL OR a.inactive_month>#{end})
          AND NOT EXISTS (SELECT 1 FROM lite_account_pause gap WHERE gap.family_id=a.family_id
              AND gap.account_id=a.id AND gap.paused_from<=#{end} AND gap.resumed_from>#{end})
        GROUP BY l.account_id,a.name,l.opening ORDER BY l.account_id
        """)
    List<Repayment> repayments(long family, LocalDate start, LocalDate end);

    record Deletion(long id, LocalDate firstMonth, String fingerprint, boolean registered,
                    boolean hasBalances, boolean hasPayments, boolean hasExpenses, boolean hasGold) {
        public String reason() {
            if (hasExpenses) return "这笔借款已关联家庭支出，删除会影响历史账目。";
            if (hasPayments) return "这笔借款有还款记录，已撤销的还款也需要保留。";
            if (hasBalances) return "该账户有盘点记录或草稿，删除会影响盘点数据。";
            if (hasGold) return "该账户另有关联记录，暂不能删除。";
            return null;
        }
    }

    // No date, status or version filters on references: even revoked payments and older drafts matter.
    @Select("""
        SELECT a.id, a.first_month,
          SHA2(JSON_ARRAY(a.family_id, a.id, a.kind, a.name, a.owner_id, a.first_month, a.inactive_month,
              a.cash_rule,a.channel,a.fee_percent,a.benefit_date,a.benefit_amount,
              (SELECT MAX(g.resumed_from) FROM lite_account_pause g WHERE g.family_id=a.family_id AND g.account_id=a.id),
              a.counterparty, a.annual_interest_percent, a.next_payment_date, l.opened_on, l.opening),256) AS fingerprint,
          l.account_id IS NOT NULL AS registered,
          EXISTS(SELECT 1 FROM lite_balance b WHERE b.family_id=a.family_id AND b.account_id=a.id) AS has_balances,
          EXISTS(SELECT 1 FROM lite_loan_payment p WHERE p.family_id=a.family_id AND p.account_id=a.id) AS has_payments,
          EXISTS(SELECT 1 FROM lite_loan_payment p JOIN lite_expense_item e
                 ON e.family_id=p.family_id AND e.loan_payment_id=p.id
                 WHERE p.family_id=a.family_id AND p.account_id=a.id) AS has_expenses,
          EXISTS(SELECT 1 FROM lite_gold_event g WHERE g.family_id=a.family_id AND g.account_id=a.id) AS has_gold
        FROM lite_account a LEFT JOIN lite_loan l ON l.family_id=a.family_id AND l.account_id=a.id
        WHERE a.family_id=#{family} AND (#{id} IS NULL OR a.id=#{id})
        """)
    List<Deletion> deletionChecks(long family, Long id);

    @Delete("DELETE FROM lite_loan WHERE family_id=#{family} AND account_id=#{id}")
    int deleteOpening(long family, long id);

    @Delete("DELETE FROM lite_account WHERE family_id=#{family} AND id=#{id}")
    int deleteAccount(long family, long id);

    class Key { public Long id; }

    @Select("SELECT account_id,opened_on,opening FROM lite_loan WHERE family_id=#{family} AND account_id=#{id}")
    Loan loan(long family, long id);

    @Insert("INSERT INTO lite_loan(family_id,account_id,opened_on,opening) VALUES(#{family},#{id},#{date},#{amount})")
    void open(long family, long id, LocalDate date, BigDecimal amount);

    @Select("""
        SELECT l.account_id,l.opening-COALESCE(SUM(p.principal),0) AS remaining
        FROM lite_loan l LEFT JOIN lite_loan_payment p ON p.family_id=l.family_id AND p.account_id=l.account_id
            AND p.paid_on<=#{date} AND p.revoked_at IS NULL
        WHERE l.family_id=#{family} AND l.opened_on<=#{date}
        GROUP BY l.account_id,l.opening
        """)
    List<Balance> balances(long family, LocalDate date);

    @Select("""
        SELECT COALESCE(SUM(principal),0) FROM lite_loan_payment
        WHERE family_id=#{family} AND account_id=#{id} AND revoked_at IS NULL
        """)
    BigDecimal paidPrincipal(long family, long id);

    @Select("""
        SELECT id,account_id,paid_on,principal,interest,note,revoked_at FROM lite_loan_payment
        WHERE family_id=#{family} ORDER BY paid_on DESC,id DESC
        """)
    List<Payment> payments(long family);

    @Select("""
        SELECT id,account_id,paid_on,principal,interest,note,revoked_at FROM lite_loan_payment
        WHERE family_id=#{family} AND id=#{id}
        """)
    Payment payment(long family, long id);

    @Insert("""
        INSERT INTO lite_loan_payment(family_id,account_id,paid_on,principal,interest,note)
        VALUES(#{family},#{id},#{date},#{principal},#{interest},#{note})
        """)
    @Options(useGeneratedKeys=true, keyProperty="key.id")
    void pay(long family, long id, LocalDate date, BigDecimal principal, BigDecimal interest, String note, Key key);

    @Update("""
        UPDATE lite_loan_payment SET revoked_at=CURRENT_TIMESTAMP(3)
        WHERE family_id=#{family} AND id=#{id} AND revoked_at IS NULL
        """)
    int revoke(long family, long id);
}
