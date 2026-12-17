package com.family.finance.repository;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDate;

@Mapper
public interface LiteGoldQuoteMapper {
    record Quote(LocalDate tradeDate, BigDecimal price, boolean failed) {}

    @Select("""
            SELECT EXISTS(SELECT 1 FROM lite_account a
              WHERE a.kind IN ('GOLD','WEALTH_GOLD') AND a.first_month<=#{month}
                AND (a.inactive_month IS NULL OR a.inactive_month>#{month}))
            """)
    boolean requested(@Param("month") LocalDate month);

    @Select("SELECT trade_date,price,failed FROM lite_gold_quote WHERE symbol='SGE_AU9999_CLOSE'")
    Quote current();

    @Insert("""
            INSERT INTO lite_gold_quote(symbol,trade_date,price,failed) VALUES('SGE_AU9999_CLOSE',#{date},#{price},FALSE)
            ON DUPLICATE KEY UPDATE
              price=IF(trade_date IS NULL OR VALUES(trade_date)>=trade_date,VALUES(price),price),
              failed=(trade_date IS NOT NULL AND VALUES(trade_date)<trade_date),
              trade_date=IF(trade_date IS NULL OR VALUES(trade_date)>=trade_date,VALUES(trade_date),trade_date)
            """)
    int accept(@Param("date") LocalDate date, @Param("price") BigDecimal price);

    @Insert("""
            INSERT INTO lite_gold_quote(symbol,failed) VALUES('SGE_AU9999_CLOSE',TRUE)
            ON DUPLICATE KEY UPDATE failed=TRUE
            """)
    int failure();
}
