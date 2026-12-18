package com.family.finance.repository;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.format.annotation.DateTimeFormat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface LiteInventoryMapper {
    class AccountKey { public Long id; }
    String ACCOUNT_COLUMNS = "id,owner_id,name,kind,first_month,inactive_month,channel,fee_percent,"
            + "counterparty,annual_interest_percent,next_payment_date,benefit_date,benefit_amount,cash_rule";
    String BALANCE_COLUMNS = "account_id,owner_id,name,kind,amount,confirmed,note,quote_price,quote_time,"
            + "quote_time_type,quote_channel,gold_grams,gold_cost,cash_rule,confirmed_by,confirmed_at";

    record Account(long id, Long ownerId, String name, String kind, LocalDate firstMonth, LocalDate inactiveMonth,
                   String channel, BigDecimal feePercent, String counterparty, BigDecimal annualInterestPercent,
                   LocalDate nextPaymentDate, LocalDate benefitDate, BigDecimal benefitAmount, String cashRule) {
        @org.apache.ibatis.annotations.AutomapConstructor
        public Account {}
        public Account(long id, Long ownerId, String name, String kind, LocalDate firstMonth, LocalDate inactiveMonth,
                       String channel, BigDecimal feePercent, String counterparty, BigDecimal annualInterestPercent,
                       LocalDate nextPaymentDate, LocalDate benefitDate, BigDecimal benefitAmount) {
            this(id, ownerId, name, kind, firstMonth, inactiveMonth, channel, feePercent, counterparty,
                    annualInterestPercent, nextPaymentDate, benefitDate, benefitAmount, null);
        }
    }

    record Form(Long ownerId, String name, String kind, String channel, BigDecimal feePercent, String counterparty,
                BigDecimal annualInterestPercent, @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate nextPaymentDate,
                @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate benefitDate, BigDecimal benefitAmount) {}

    record Balance(long accountId, Long ownerId, String name, String kind, BigDecimal amount, boolean confirmed,
                   String note, BigDecimal quotePrice, LocalDateTime quoteTime, String quoteTimeType, String quoteChannel,
                   BigDecimal goldGrams, BigDecimal goldCost, String cashRule, Long confirmedBy, LocalDateTime confirmedAt) {
        @org.apache.ibatis.annotations.AutomapConstructor
        public Balance {}
        public String confirmationTime() {
            return confirmedAt == null ? null : confirmedAt.format(CONFIRMATION_TIME);
        }
        private static final java.time.format.DateTimeFormatter CONFIRMATION_TIME =
                java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
        public Balance(long accountId, Long ownerId, String name, String kind, BigDecimal amount, boolean confirmed,
                       String note, BigDecimal quotePrice, LocalDateTime quoteTime, String quoteTimeType,
                       String quoteChannel, BigDecimal goldGrams, BigDecimal goldCost) {
            this(accountId, ownerId, name, kind, amount, confirmed, note, quotePrice, quoteTime, quoteTimeType,
                    quoteChannel, goldGrams, goldCost, null, null, null);
        }
    }

    record AssetTotal(LocalDate monthStart, BigDecimal assets, BigDecimal debts) {}


    @Select("SELECT " + ACCOUNT_COLUMNS + " FROM lite_account WHERE family_id=#{familyId} "
            + "AND first_month<=#{month} AND (inactive_month IS NULL OR inactive_month>#{month}) "
            + "AND NOT EXISTS (SELECT 1 FROM lite_account_pause p WHERE p.family_id=lite_account.family_id "
            + "AND p.account_id=lite_account.id AND #{month}>=p.paused_from AND #{month}<p.resumed_from) ORDER BY id")
    List<Account> active(@Param("familyId") long familyId, @Param("month") LocalDate month);

    record Pause(long accountId, LocalDate pausedFrom, LocalDate resumedFrom) {}

    @Select("SELECT account_id,paused_from,resumed_from FROM lite_account_pause WHERE family_id=#{family} "
            + "AND account_id=#{id} AND resumed_from>#{month} ORDER BY paused_from LIMIT 1")
    Pause nextPause(long family, long id, LocalDate month);

    @Select("SELECT account_id,paused_from,resumed_from FROM lite_account_pause WHERE family_id=#{family} "
            + "AND paused_from<=#{month} AND resumed_from>#{month}")
    List<Pause> paused(long family, LocalDate month);

    default boolean isPaused(long family, long id, LocalDate month) {
        var pause = nextPause(family,id,month);
        return pause != null && !pause.pausedFrom().isAfter(month);
    }

    @Select("SELECT MIN(month_start) FROM lite_month WHERE family_id=#{family} AND month_start>#{month} "
            + "AND (#{until} IS NULL OR month_start<#{until}) AND asset_published IS NOT NULL")
    LocalDate firstPublished(long family, LocalDate month, LocalDate until);

    @Insert("INSERT INTO lite_account_pause(family_id,account_id,paused_from,resumed_from) "
            + "VALUES(#{family},#{id},#{start},#{end})")
    void addPause(long family, long id, LocalDate start, LocalDate end);

    @Delete("DELETE FROM lite_account_pause WHERE family_id=#{family} AND account_id=#{id} AND paused_from=#{start}")
    void removePause(long family, long id, LocalDate start);

    @Delete("DELETE FROM lite_account_pause WHERE family_id=#{family} AND account_id=#{id}")
    void removePauses(long family, long id);

    @Select("SELECT " + ACCOUNT_COLUMNS + " FROM lite_account WHERE family_id=#{familyId} ORDER BY id")
    List<Account> all(@Param("familyId") long familyId);

    @Select("SELECT " + ACCOUNT_COLUMNS + " FROM lite_account WHERE family_id=#{familyId} AND id=#{id} FOR UPDATE")
    Account lockAccount(@Param("familyId") long familyId, @Param("id") long id);

    @Insert("""
            INSERT INTO lite_account(family_id,owner_id,name,kind,first_month,channel,fee_percent,counterparty,
              annual_interest_percent,next_payment_date,benefit_date,benefit_amount)
            VALUES(#{familyId},#{f.ownerId},#{f.name},#{f.kind},#{month},#{f.channel},#{f.feePercent},
              #{f.counterparty},#{f.annualInterestPercent},#{f.nextPaymentDate},#{f.benefitDate},#{f.benefitAmount})
            """)
    @org.apache.ibatis.annotations.Options(useGeneratedKeys = true, keyProperty = "key.id")
    int create(@Param("familyId") long familyId, @Param("month") LocalDate month, @Param("f") Form form,
               @Param("key") AccountKey key);

    @Update("""
            UPDATE lite_account SET owner_id=#{f.ownerId},name=#{f.name},channel=#{f.channel},
              fee_percent=#{f.feePercent},counterparty=#{f.counterparty},annual_interest_percent=#{f.annualInterestPercent},
              next_payment_date=#{f.nextPaymentDate},benefit_date=#{f.benefitDate},benefit_amount=#{f.benefitAmount}
            WHERE family_id=#{familyId} AND id=#{id}
            """)
    int edit(@Param("familyId") long familyId, @Param("id") long id, @Param("f") Form form);

    @Update("UPDATE lite_account SET cash_rule=#{rule} WHERE family_id=#{familyId} AND id=#{id}")
    void setCashRule(@Param("familyId") long familyId, @Param("id") long id, @Param("rule") String rule);

    @Update("""
            UPDATE lite_balance b JOIN lite_account a ON a.family_id=b.family_id AND a.id=b.account_id
            SET b.cash_rule=COALESCE(a.cash_rule,'REVIEW')
            WHERE b.family_id=#{familyId} AND b.month_start=#{month} AND b.version=#{version}
            """)
    void snapshotCashRules(@Param("familyId") long familyId, @Param("month") LocalDate month,
                           @Param("version") int version);

    @Update("UPDATE lite_account SET inactive_month=#{month} WHERE family_id=#{familyId} AND id=#{id}")
    int setInactiveMonth(@Param("familyId") long familyId, @Param("id") long id, @Param("month") LocalDate month);

    @Select("SELECT " + BALANCE_COLUMNS + " FROM lite_balance WHERE family_id=#{familyId} "
            + "AND month_start=#{month} AND version=#{version} ORDER BY account_id")
    List<Balance> balances(@Param("familyId") long familyId, @Param("month") LocalDate month,
                           @Param("version") int version);

    @Update("UPDATE lite_balance SET confirmed=0,confirmed_by=NULL,confirmed_at=NULL "
            + "WHERE family_id=#{family} AND account_id=#{id} AND month_start=#{date} AND version=#{version}")
    void requireReview(long family, long id, LocalDate date, int version);

    @Delete("DELETE FROM lite_balance WHERE family_id=#{familyId} AND month_start=#{month} "
            + "AND version=#{version} AND account_id=#{id}")
    int deleteDraft(@Param("familyId") long familyId, @Param("month") LocalDate month,
                    @Param("version") int version, @Param("id") long id);

    @Select("""
            SELECT b.account_id,b.owner_id,b.name,b.kind,b.amount,b.confirmed,b.note,b.quote_price,b.quote_time,
                   b.quote_time_type,b.quote_channel,b.gold_grams,b.gold_cost,b.cash_rule,b.confirmed_by,b.confirmed_at
            FROM lite_month m JOIN lite_balance b ON b.family_id=m.family_id AND b.month_start=m.month_start
              AND b.version=m.asset_published
            WHERE m.family_id=#{familyId} AND m.month_start=DATE_SUB(#{month}, INTERVAL 1 MONTH)
            """)
    List<Balance> previous(@Param("familyId") long familyId, @Param("month") LocalDate month);

    @Insert("""
            INSERT INTO lite_balance(family_id,month_start,version,account_id,owner_id,name,kind,amount,confirmed,note,
              quote_price,quote_time,quote_time_type,quote_channel,gold_grams,gold_cost,cash_rule,confirmed_by,confirmed_at)
            VALUES(#{familyId},#{month},#{version},#{b.accountId},#{b.ownerId},#{b.name},#{b.kind},#{b.amount},
              #{b.confirmed},#{b.note},#{b.quotePrice},#{b.quoteTime},#{b.quoteTimeType},#{b.quoteChannel},
              #{b.goldGrams},#{b.goldCost},#{b.cashRule},#{b.confirmedBy},#{b.confirmedAt})
            ON DUPLICATE KEY UPDATE owner_id=VALUES(owner_id),name=VALUES(name),kind=VALUES(kind),
              amount=VALUES(amount),confirmed=VALUES(confirmed),note=VALUES(note),quote_price=VALUES(quote_price),
              quote_time=VALUES(quote_time),quote_time_type=VALUES(quote_time_type),quote_channel=VALUES(quote_channel),
              gold_grams=VALUES(gold_grams),gold_cost=VALUES(gold_cost),cash_rule=VALUES(cash_rule),
              confirmed_by=VALUES(confirmed_by),confirmed_at=VALUES(confirmed_at)
            """)
    int save(@Param("familyId") long familyId, @Param("month") LocalDate month,
             @Param("version") int version, @Param("b") Balance balance);

    @Select("""
            SELECT m.month_start,
              COALESCE(SUM(CASE WHEN b.kind IN ('LOAN','MORTGAGE','CAR_LOAN','CREDIT_CARD') THEN 0 ELSE b.amount END),0),
              COALESCE(SUM(CASE WHEN b.kind IN ('LOAN','MORTGAGE','CAR_LOAN','CREDIT_CARD') THEN b.amount ELSE 0 END),0)
            FROM lite_month m LEFT JOIN lite_balance b ON b.family_id=m.family_id AND b.month_start=m.month_start
              AND b.version=m.asset_published
            WHERE m.family_id=#{familyId} AND m.month_start BETWEEN #{start} AND #{end}
              AND m.asset_published IS NOT NULL GROUP BY m.month_start ORDER BY m.month_start
            """)
    List<AssetTotal> trend(@Param("familyId") long familyId, @Param("start") LocalDate start,
                           @Param("end") LocalDate end);
}
