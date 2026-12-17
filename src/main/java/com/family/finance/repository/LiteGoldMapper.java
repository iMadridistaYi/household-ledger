package com.family.finance.repository;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Mapper
public interface LiteGoldMapper {
    record Event(long id, LocalDate eventDate, BigDecimal gramsDelta, BigDecimal unitCost) {}

    @Select("""
            SELECT id,event_date,grams_delta,unit_cost FROM lite_gold_event
            WHERE family_id=#{familyId} AND account_id=#{id} ORDER BY event_date,id
            """)
    List<Event> events(@Param("familyId") long familyId, @Param("id") long id);

    @Insert("""
            INSERT INTO lite_gold_event(family_id,account_id,event_date,grams_delta,unit_cost)
            VALUES(#{familyId},#{id},#{date},#{grams},#{cost})
            """)
    int append(@Param("familyId") long familyId, @Param("id") long id, @Param("date") LocalDate date,
               @Param("grams") BigDecimal grams, @Param("cost") BigDecimal cost);
}
