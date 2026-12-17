package com.family.finance.repository;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDate;
import java.util.List;

@Mapper
public interface LiteMonthMapper {
    String COLUMNS = "month_start,asset_draft,asset_published,expense_draft,expense_published,revision";
    String KEY = "family_id=#{familyId} AND month_start=#{month}";

    record Month(LocalDate monthStart, int assetDraft, Integer assetPublished, int expenseDraft,
                 Integer expensePublished, long revision) {
        public boolean assetsReopened() { return assetPublished != null && assetsOpen(); }
        public boolean expensesReopened() { return expensePublished != null && expensesOpen(); }

        public boolean assetsOpen() {
            return assetPublished == null || assetDraft != assetPublished;
        }

        public boolean expensesOpen() {
            return expensePublished == null || expenseDraft != expensePublished;
        }
    }

    @Insert("INSERT INTO lite_month(family_id,month_start) VALUES(#{familyId},#{month}) "
            + "ON DUPLICATE KEY UPDATE month_start=lite_month.month_start")
    int ensure(@Param("familyId") long familyId, @Param("month") LocalDate month);

    @Select("SELECT " + COLUMNS + " FROM lite_month WHERE " + KEY)
    Month get(@Param("familyId") long familyId, @Param("month") LocalDate month);

    @Select("SELECT " + COLUMNS + " FROM lite_month WHERE " + KEY + " FOR UPDATE")
    Month lock(@Param("familyId") long familyId, @Param("month") LocalDate month);

    @Select("SELECT " + COLUMNS + " FROM lite_month WHERE family_id=#{familyId} "
            + "AND month_start BETWEEN #{start} AND #{end} ORDER BY month_start")
    List<Month> range(@Param("familyId") long familyId, @Param("start") LocalDate start,
                      @Param("end") LocalDate end);

    @Update("UPDATE lite_month SET revision=revision+1 WHERE " + KEY)
    int touch(@Param("familyId") long familyId, @Param("month") LocalDate month);

    @Select("SELECT COUNT(*) FROM lite_month WHERE family_id=#{family} AND month_start>#{month} AND asset_published IS NOT NULL")
    int laterPublishedAssets(long family, LocalDate month);

    @Update("UPDATE lite_month SET revision=revision+1 WHERE family_id=#{family} AND month_start>=#{month}")
    int touchFrom(long family, LocalDate month);

    @Update("UPDATE lite_month SET asset_published=asset_draft,revision=revision+1 WHERE " + KEY)
    int publishAssets(@Param("familyId") long familyId, @Param("month") LocalDate month);

    @Update("UPDATE lite_month SET asset_draft=asset_draft+1,revision=revision+1 WHERE " + KEY)
    int reopenAssets(@Param("familyId") long familyId, @Param("month") LocalDate month);

    @Update("UPDATE lite_month SET expense_published=expense_draft,revision=revision+1 WHERE " + KEY)
    int publishExpenses(@Param("familyId") long familyId, @Param("month") LocalDate month);

    @Update("UPDATE lite_month SET expense_draft=expense_draft+1,revision=revision+1 WHERE " + KEY)
    int reopenExpenses(@Param("familyId") long familyId, @Param("month") LocalDate month);
}
