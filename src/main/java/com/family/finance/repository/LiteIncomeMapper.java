package com.family.finance.repository;

import org.apache.ibatis.annotations.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Mapper
public interface LiteIncomeMapper {
    record Income(LocalDate monthStart, long memberId, BigDecimal gross, BigDecimal net, long version,
                  BigDecimal salaryGross, BigDecimal salaryNet, BigDecimal otherIncome,
                  BigDecimal employerFund, Long recordedBy) {}
    record Start(long memberId, LocalDate firstMonth) {}

    @Select("SELECT member_id, MIN(month_start) AS first_month FROM lite_income WHERE family_id=#{familyId} GROUP BY member_id")
    List<Start> starts(@Param("familyId") long familyId);

    @Select("""
            SELECT member_id,gross,net,version,recorded_by,bonus_year,paid_month FROM lite_income_bonus
            WHERE family_id=#{familyId} AND paid_month BETWEEN #{start} AND #{end}
            """)
    List<Bonus> paid(@Param("familyId") long familyId, @Param("start") LocalDate start, @Param("end") LocalDate end);

    record Bonus(long memberId, BigDecimal gross, BigDecimal net, long version, long recordedBy, int bonusYear, LocalDate paidMonth) {}

    @Select("""
            SELECT month_start,member_id,gross,net,version,salary_gross,salary_net,other_income,employer_fund,recorded_by
            FROM lite_income WHERE family_id=#{familyId} AND month_start BETWEEN #{start} AND #{end}
            ORDER BY month_start,member_id
            """)
    List<Income> range(@Param("familyId") long familyId, @Param("start") LocalDate start,
                       @Param("end") LocalDate end);

    @Select("""
            SELECT member_id,gross,net,version,recorded_by,bonus_year,paid_month FROM lite_income_bonus
            WHERE family_id=#{familyId} AND bonus_year=#{year} ORDER BY member_id
            """)
    List<Bonus> bonuses(@Param("familyId") long familyId, @Param("year") int year);

    @Select("""
            SELECT display_name FROM member WHERE family_id=#{family} AND id=#{member}
            AND archived_at IS NULL FOR UPDATE
            """)
    String lockMember(@Param("family") long family, @Param("member") long member);

    @Insert("""
            INSERT INTO lite_income(family_id,month_start,member_id,gross,net,version,
                salary_gross,salary_net,other_income,employer_fund,recorded_by)
            VALUES(#{family},#{r.monthStart},#{r.memberId},#{r.gross},#{r.net},1,
                #{r.salaryGross},#{r.salaryNet},#{r.otherIncome},#{r.employerFund},#{r.recordedBy})
            """)
    int insert(@Param("family") long family, @Param("r") Income row);

    @Update("""
            UPDATE lite_income SET gross=#{r.gross},net=#{r.net},version=version+1,
                salary_gross=#{r.salaryGross},salary_net=#{r.salaryNet},other_income=#{r.otherIncome},
                employer_fund=#{r.employerFund},recorded_by=#{r.recordedBy}
            WHERE family_id=#{family} AND month_start=#{r.monthStart} AND member_id=#{r.memberId} AND version=#{r.version}
            """)
    int update(@Param("family") long family, @Param("r") Income row);

    @Insert("""
            INSERT INTO lite_income_bonus(family_id,bonus_year,member_id,gross,net,recorded_by,version,paid_month)
            VALUES(#{family},#{year},#{r.memberId},#{r.gross},#{r.net},#{r.recordedBy},1,#{r.paidMonth})
            """)
    int insertBonus(@Param("family") long family, @Param("year") int year, @Param("r") Bonus row);

    @Update("""
            UPDATE lite_income_bonus SET paid_month=COALESCE(#{r.paidMonth},paid_month),gross=#{r.gross},net=#{r.net},version=version+1,recorded_by=#{r.recordedBy}
            WHERE family_id=#{family} AND bonus_year=#{year} AND member_id=#{r.memberId} AND version=#{r.version}
            """)
    int updateBonus(@Param("family") long family, @Param("year") int year, @Param("r") Bonus row);
}
