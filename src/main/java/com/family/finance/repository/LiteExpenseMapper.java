package com.family.finance.repository;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface LiteExpenseMapper {
    record Category(long id, String name) {}
    record Template(long id, LocalDate cycleStart, Long categoryId, String name, BigDecimal amount,
                    String cycle, String customMonths, boolean enabled, String entryMode) {}
    record Item(long id, Long templateId, Long categoryId, String categoryName, String name, BigDecimal amount,
                       String status, Long loanPaymentId, Long confirmedBy, LocalDateTime confirmedAt) {
        @org.apache.ibatis.annotations.AutomapConstructor public Item {}
        public Item(long id, Long templateId, Long categoryId, String categoryName, String name, BigDecimal amount, String status) {
            this(id, templateId, categoryId, categoryName, name, amount, status, null, null, null);
        }
    }
    record Total(LocalDate monthStart, BigDecimal amount) {}
    record ProjectTotal(LocalDate monthStart, String name, BigDecimal amount) {}

    class TemplateKey {
        public Long id;
    }

    @Select("SELECT id,name FROM lite_expense_category WHERE family_id=#{familyId} ORDER BY name")
    List<Category> categories(@Param("familyId") long family);

    @Insert("INSERT INTO lite_expense_category(family_id,name) VALUES(#{familyId},#{name}) ON DUPLICATE KEY UPDATE name=name")
    int category(@Param("familyId") long family, @Param("name") String name);

    @Insert("INSERT INTO lite_expense_template(family_id) VALUES(#{familyId})")
    @Options(useGeneratedKeys = true, keyProperty = "key.id")
    int template(@Param("familyId") long family, @Param("key") TemplateKey key);

    @Select("""
            SELECT template_id,cycle_start,category_id,name,reference_amount,cycle,custom_months,enabled,entry_mode
            FROM lite_expense_template_version v WHERE family_id=#{familyId} AND effective_month=(
              SELECT MAX(effective_month) FROM lite_expense_template_version preceding
              WHERE preceding.family_id=v.family_id AND preceding.template_id=v.template_id AND effective_month<=#{month})
            ORDER BY template_id
            """)
    List<Template> templates(@Param("familyId") long family, @Param("month") LocalDate month);

    @Insert("""
            INSERT INTO lite_expense_template_version(family_id,template_id,effective_month,cycle_start,
                category_id,name,reference_amount,cycle,custom_months,enabled,entry_mode)
            VALUES(#{familyId},#{t.id},#{month},#{t.cycleStart},#{t.categoryId},#{t.name},#{t.amount},
                #{t.cycle},#{t.customMonths},#{t.enabled},#{t.entryMode})
            ON DUPLICATE KEY UPDATE category_id=VALUES(category_id),name=VALUES(name),
              reference_amount=VALUES(reference_amount),cycle_start=VALUES(cycle_start),cycle=VALUES(cycle),
              custom_months=VALUES(custom_months),enabled=VALUES(enabled),entry_mode=VALUES(entry_mode)
            """)
    int templateVersion(@Param("familyId") long family, @Param("month") LocalDate month, @Param("t") Template template);

    @Select("""
            SELECT id,template_id,category_id,category_name,name,amount,status,loan_payment_id,confirmed_by,confirmed_at
            FROM lite_expense_item
            WHERE family_id=#{familyId} AND month_start=#{month} AND version=#{version} ORDER BY id
            """)
    List<Item> items(@Param("familyId") long family, @Param("month") LocalDate month, @Param("version") int version);

    @Insert("""
            INSERT INTO lite_expense_item(family_id,month_start,version,template_id,category_id,category_name,name,amount,status,
              loan_payment_id,confirmed_by,confirmed_at)
            VALUES(#{familyId},#{month},#{version},#{i.templateId},#{i.categoryId},#{i.categoryName},#{i.name},#{i.amount},#{i.status},
              #{i.loanPaymentId},#{i.confirmedBy},#{i.confirmedAt})
            ON DUPLICATE KEY UPDATE category_id=VALUES(category_id),category_name=VALUES(category_name),
              name=VALUES(name),amount=VALUES(amount),status=VALUES(status),
              confirmed_by=VALUES(confirmed_by),confirmed_at=VALUES(confirmed_at)
            """)
    int insert(@Param("familyId") long family, @Param("month") LocalDate month,
               @Param("version") int version, @Param("i") Item row);

    @org.apache.ibatis.annotations.Delete("""
            DELETE FROM lite_expense_item WHERE family_id=#{familyId} AND month_start=#{month}
              AND version=#{version} AND template_id=#{templateId}
            """)
    int undo(@Param("familyId") long family, @Param("month") LocalDate month,
             @Param("version") int version, @Param("templateId") long templateId);

    @Update("""
            UPDATE lite_expense_item SET category_id=#{i.categoryId},category_name=#{i.categoryName},name=#{i.name},
              amount=#{i.amount},status=#{i.status},confirmed_by=#{i.confirmedBy},confirmed_at=#{i.confirmedAt}
            WHERE family_id=#{familyId} AND month_start=#{month} AND version=#{version} AND id=#{i.id}
              AND template_id IS NULL AND loan_payment_id IS NULL
            """)
    int edit(@Param("familyId") long family, @Param("month") LocalDate month,
             @Param("version") int version, @Param("i") Item row);

    @org.apache.ibatis.annotations.Delete("""
            DELETE FROM lite_expense_item WHERE family_id=#{family} AND month_start=#{month}
              AND version=#{version} AND loan_payment_id=#{id}
            """)
    int undoLoan(long family, LocalDate month, int version, long id);

    @Select("""
            SELECT m.month_start,COALESCE(SUM(i.amount),0) FROM lite_month m LEFT JOIN lite_expense_item i
              ON i.family_id=m.family_id AND i.month_start=m.month_start AND i.version=m.expense_published
              AND i.status='CONFIRMED'
            WHERE m.family_id=#{familyId} AND m.month_start BETWEEN #{start} AND #{end}
              AND m.expense_published IS NOT NULL GROUP BY m.month_start ORDER BY m.month_start
            """)
    List<Total> trend(@Param("familyId") long family, @Param("start") LocalDate start, @Param("end") LocalDate end);

    @Select("""
            SELECT m.month_start,COALESCE(SUM(i.amount),0) FROM lite_month m LEFT JOIN lite_expense_item i
              ON i.family_id=m.family_id AND i.month_start=m.month_start
              AND i.version=COALESCE(m.expense_published,m.expense_draft) AND i.status='CONFIRMED'
            WHERE m.family_id=#{familyId} AND m.month_start BETWEEN #{start} AND #{end}
            GROUP BY m.month_start,m.expense_published
            HAVING m.expense_published IS NOT NULL OR COUNT(i.id)>0
            ORDER BY m.month_start
            """)
    List<Total> recordedTotals(@Param("familyId") long family, @Param("start") LocalDate start,
                               @Param("end") LocalDate end);

    @Select("""
            SELECT m.month_start,i.name,SUM(i.amount) FROM lite_month m JOIN lite_expense_item i
              ON i.family_id=m.family_id AND i.month_start=m.month_start AND i.version=m.expense_published
            WHERE m.family_id=#{familyId} AND m.month_start BETWEEN #{start} AND #{end}
              AND i.status='CONFIRMED' GROUP BY m.month_start,i.name ORDER BY m.month_start,i.name
            """)
    List<ProjectTotal> projectTrend(@Param("familyId") long family, @Param("start") LocalDate start,
                                    @Param("end") LocalDate end);
}
