package com.family.finance.backup;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.info.BuildProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.io.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.zip.*;

@Service
@RequiredArgsConstructor
public class BackupArchive {
    public static final int MAX_BYTES = 32 * 1024 * 1024;
    private static final int FORMAT = 11;
    private static final Map<String,String> PRE_PAUSE;
    private static final Map<String,String> PRE_PAID;
    private static final Map<String, String> PRE_PLANNING;
    private static final Map<String, String> PRE_ALERT_RULE;
    private static final Map<String, String> PRE_COVERAGE;
    private static final Map<String, String> PRE_EXPENSE_CONFIRMATION;
    private static final Map<String, String> PRE_CONFIRMATION;
    private static final Map<String, String> PRE_CASH;
    private static final Map<String, String> LEGACY;
    private static final Map<String, String> PRE_LOAN;
    private static final Map<String, String> TABLES;
    static {
        var tables = new LinkedHashMap<String, String>();
        tables.put("family", "id,name");
        tables.put("member", "id,family_id,username,display_name,role_label,archived_at,created_at");
        tables.put("lite_month", "family_id,month_start,asset_draft,asset_published,expense_draft,expense_published,revision");
        tables.put("lite_account", "id,family_id,owner_id,name,kind,first_month,inactive_month,channel,fee_percent,counterparty,annual_interest_percent,next_payment_date,benefit_date,benefit_amount");
        tables.put("lite_balance", "family_id,month_start,version,account_id,owner_id,name,kind,amount,confirmed,note,quote_price,quote_time,quote_time_type,quote_channel,gold_grams,gold_cost");
        tables.put("lite_income", "family_id,month_start,member_id,gross,net,version");
        tables.put("lite_expense_category", "id,family_id,name");
        tables.put("lite_expense_template", "id,family_id");
        tables.put("lite_expense_template_version", "family_id,template_id,effective_month,cycle_start,category_id,name,reference_amount,cycle,custom_months,enabled");
        tables.put("lite_expense_item", "id,family_id,month_start,version,template_id,category_id,category_name,name,amount,status");
        tables.put("lite_gold_event", "id,family_id,account_id,event_date,grams_delta,unit_cost");
        tables.put("backup_policy", "id,enabled,cycle,days,clock_times,zone_id,retention");
        LEGACY = Map.copyOf(tables);
        tables.put("lite_income", tables.get("lite_income") +
                ",salary_gross,salary_net,other_income,employer_fund,recorded_by");
        tables.put("lite_income_bonus", "family_id,bonus_year,member_id,gross,net,recorded_by,version");
        tables.put("lite_expense_template_version", tables.get("lite_expense_template_version") + ",entry_mode");
        PRE_LOAN = Map.copyOf(tables);
        var itemColumns = tables.remove("lite_expense_item");
        tables.put("lite_loan", "family_id,account_id,opened_on,opening");
        tables.put("lite_loan_payment", "id,family_id,account_id,paid_on,principal,interest,note,revoked_at");
        tables.put("lite_expense_item", itemColumns + ",loan_payment_id");
        PRE_CASH = Map.copyOf(tables);
        tables.put("lite_account", tables.get("lite_account") + ",cash_rule");
        tables.put("lite_balance", tables.get("lite_balance") + ",cash_rule");
        PRE_CONFIRMATION = Map.copyOf(tables);
        tables.put("lite_balance", tables.get("lite_balance") + ",confirmed_by,confirmed_at");
        PRE_EXPENSE_CONFIRMATION = Map.copyOf(tables);
        tables.put("lite_expense_item", tables.get("lite_expense_item") + ",confirmed_by,confirmed_at");
        PRE_COVERAGE = Map.copyOf(tables);
        tables.put("lite_cash_coverage", "family_id,mode,include_once,include_repayment,revision");
        tables.put("lite_cash_coverage_template", "family_id,template_id");
        PRE_ALERT_RULE = Map.copyOf(tables);
        tables.put("lite_expense_alert_rule", "family_id,enabled,min_extra,min_rate,revision");
        PRE_PLANNING = Map.copyOf(tables);
        tables.put("lite_growth_goal","family_id,goal_year,amount,revision");
        tables.put("lite_cash_reserve","family_id,months");
        tables.put("lite_health_rule","family_id,saving,debt,liquidity,completeness,revision");
        PRE_PAID = Map.copyOf(tables);
        tables.put("lite_income_bonus", tables.get("lite_income_bonus") + ",paid_month");
        PRE_PAUSE = Map.copyOf(tables);
        tables.put("lite_account_pause", "family_id,account_id,paused_from,resumed_from");
        TABLES = Collections.unmodifiableMap(tables);
    }

    public record Manifest(int format, String appVersion, String createdAt, String family, String adminLogin,
                           String firstMonth, String lastMonth, Map<String, Integer> counts, String dataDigest) {}
    public record Snapshot(Manifest manifest, Map<String, List<Map<String, String>>> tables) {}
    private final ObjectMapper json;
    private final JdbcTemplate jdbc;
    private final BuildProperties build;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public byte[] create() {
        var rows = readTables();
        if (rows.get("family").size() != 1) throw new IllegalArgumentException("请先创建家庭");
        try {
            byte[] data = json.writeValueAsBytes(rows);
            if (data.length > MAX_BYTES - 65536) throw new IllegalArgumentException("账本超过备份大小上限");
            var manifest = summarize(rows, Instant.now().toString(), build.getVersion(), hash(data), FORMAT);
            var output = new ByteArrayOutputStream();
            try (var zip = new ZipOutputStream(output)) {
                put(zip, "manifest.json", json.writeValueAsBytes(manifest));
                put(zip, "ledger.json", data);
            }
            return output.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public Snapshot inspect(byte[] file) {
        if (file.length == 0 || file.length > MAX_BYTES) throw new IllegalArgumentException("备份文件为空或过大");
        try {
            var entries = new HashMap<String, byte[]>();
            try (var zip = new ZipInputStream(new ByteArrayInputStream(file))) {
                ZipEntry entry;
                int remaining = MAX_BYTES;
                while ((entry = zip.getNextEntry()) != null) {
                    String name = entry.getName();
                    if (entry.isDirectory() || !Set.of("manifest.json","ledger.json").contains(name) || entries.containsKey(name))
                        throw new IOException("entry");
                    var bytes = zip.readNBytes((name.equals("manifest.json") ? Math.min(65536, remaining) : remaining) + 1);
                    if (bytes.length > remaining || name.equals("manifest.json") && bytes.length > 65536)
                        throw new IOException("size");
                    remaining -= bytes.length;
                    entries.put(name, bytes);
                    zip.closeEntry();
                }
            }
            if (entries.size() != 2) throw new IOException("missing");
            var manifest = json.readValue(entries.get("manifest.json"), Manifest.class);
            byte[] data = entries.get("ledger.json");
            boolean legacy = manifest.format() == 1 && "3.0.0".equals(manifest.appVersion());
            boolean preLoan = manifest.format() == 2 && manifest.appVersion() != null
                    && manifest.appVersion().matches("3\\.1\\.[0-5]");
            boolean preCash = manifest.format() == 3 && manifest.appVersion() != null
                    && Set.of("3.2.0","3.2.1","3.2.2").contains(manifest.appVersion());
            boolean preConfirmation = manifest.format() == 4 && manifest.appVersion() != null
                    && Set.of("3.2.3", "3.2.4", "3.2.5", "3.2.6", "3.2.7", "3.2.8", "3.2.9",
                              "3.2.10", "3.2.11", "3.3.0", "3.3.1").contains(manifest.appVersion());
            boolean preExpenseConfirmation = manifest.format() == 5 && "3.3.2".equals(manifest.appVersion());
            boolean preCoverage = manifest.format() == 6 && manifest.appVersion() != null
                    && Set.of("3.3.3", "3.4.0", "3.4.1", "3.4.2").contains(manifest.appVersion());
            boolean preAlertRule = manifest.format() == 7 && "3.5.0".equals(manifest.appVersion());
            boolean prePlanning = manifest.format()==8 && "3.5.1".equals(manifest.appVersion());
            boolean prePaid = manifest.format()==9 && "3.6.0".equals(manifest.appVersion());
            boolean prePause = manifest.format()==10 && "3.6.1".equals(manifest.appVersion());
            boolean current = manifest.format() == FORMAT && build.getVersion().equals(manifest.appVersion());
            if (!(legacy || preLoan || preCash || preConfirmation || preExpenseConfirmation || preCoverage || preAlertRule || prePlanning || prePaid || prePause || current)
                    || !hash(data).equals(manifest.dataDigest())) throw new IOException("version or digest");
            Instant.parse(manifest.createdAt());
            Map<String,List<Map<String,String>>> rows = json.readValue(data, new TypeReference<>() {});
            if (legacy) upgradeLegacy(rows);
            if (legacy || preLoan) {
                validateColumns(rows, PRE_LOAN);
                rows.put("lite_loan", List.of());
                rows.put("lite_loan_payment", List.of());
                rows.get("lite_expense_item").forEach(row -> row.put("loan_payment_id", null));
            }
            if (legacy || preLoan || preCash) {
                validateColumns(rows, PRE_CASH);
                for (String table : List.of("lite_account","lite_balance")) {
                    rows.get(table).forEach(row -> row.put("cash_rule", null));
                }
            }
            if (manifest.format() < 5) {
                validateColumns(rows, PRE_CONFIRMATION);
                for (var row : rows.get("lite_balance")) {
                    row.put("confirmed_by", null);
                    row.put("confirmed_at", null);
                }
            }
            if (manifest.format() < 6) {
                validateColumns(rows, PRE_EXPENSE_CONFIRMATION);
                for (var row : rows.get("lite_expense_item")) {
                    row.put("confirmed_by", null);
                    row.put("confirmed_at", null);
                }
            }
            if (manifest.format() < 7) {
                validateColumns(rows, PRE_COVERAGE);
                rows.put("lite_cash_coverage", List.of());
                rows.put("lite_cash_coverage_template", List.of());
            }
            if (manifest.format()<8) {
                validateColumns(rows, PRE_ALERT_RULE);
                rows.put("lite_expense_alert_rule", List.of());
            }
            if (manifest.format()<9) {
                validateColumns(rows, PRE_PLANNING);
                rows.put("lite_growth_goal", List.of());
                rows.put("lite_cash_reserve", List.of());
                rows.put("lite_health_rule", List.of());
            }
            if (manifest.format()<10) {
                validateColumns(rows, PRE_PAID);
                rows.get("lite_income_bonus").forEach(row -> row.put("paid_month",null));
            }
            if (manifest.format()<11) {
                validateColumns(rows, PRE_PAUSE);
                rows.put("lite_account_pause", List.of());
            }
            validate(rows);
            if (!manifest.equals(summarize(rows, manifest.createdAt(), manifest.appVersion(), hash(data), manifest.format())))
                throw new IOException("manifest mismatch");
            return new Snapshot(manifest, rows);
        } catch (IOException | RuntimeException ex) {
            throw new IllegalArgumentException("备份格式、版本或完整性校验失败");
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public String fingerprint() {
        try { return hash(json.writeValueAsBytes(readTables())); }
        catch (IOException ex) { throw new UncheckedIOException(ex); }
    }

    @Transactional
    public void replace(Snapshot snapshot, String newHash) {
        var reversed = new ArrayList<>(TABLES.keySet());
        reversed.reversed().forEach(table -> jdbc.update("DELETE FROM " + table));
        jdbc.update("DELETE FROM lite_gold_quote");
        for (var entry : TABLES.entrySet()) {
            var columns = entry.getValue().split(",");
            String placeholders = String.join(",", Collections.nCopies(columns.length, "?"));
            var rows = snapshot.tables().get(entry.getKey());
            jdbc.batchUpdate("INSERT INTO " + entry.getKey() + "(" + entry.getValue() + ") VALUES(" + placeholders + ")",
                    rows, 200, (ps, row) -> {
                        for (int i = 0; i < columns.length; i++) {
                            var column = columns[i];
                            // MySQL BOOLEAN columns are TINYINT, including values read as '0'/'1'.
                            String value = row.get(column);
                            if (Set.of("confirmed","enabled","include_once","include_repayment").contains(column) && value != null) {
                                ps.setBoolean(i + 1, "1".equals(value) || "true".equalsIgnoreCase(value));
                            } else ps.setString(i + 1, value);
                        }
                    });
        }
        var restored = readTables();
        for (var table : TABLES.keySet()) {
            var original = snapshot.tables().get(table);
            if (!restored.get(table).equals(original)) throw new IllegalArgumentException("恢复数据核对失败");
        }
        jdbc.update("UPDATE backup_policy SET enabled=FALSE,changed_at=CURRENT_TIMESTAMP(3) WHERE id=1");
        if (jdbc.update("UPDATE member SET password_hash=? WHERE username=? AND archived_at IS NULL AND role_label='ADMIN'",
                newHash, snapshot.manifest().adminLogin()) != 1) {
            throw new IllegalArgumentException("备份没有可恢复的管理者");
        }
    }

    private Map<String, List<Map<String, String>>> readTables() {
        var result = new LinkedHashMap<String, List<Map<String, String>>>();
        TABLES.forEach((table, names) -> {
            var columns = names.split(",");
            result.put(table, jdbc.query("SELECT " + names + " FROM " + table + " ORDER BY " + names
                    + " LIMIT 100001", (rs, index) -> {
                var row = new LinkedHashMap<String, String>();
                for (var column : columns) row.put(column, rs.getString(column));
                return row;
            }));
        });
        return result;
    }

    private static Manifest summarize(Map<String, List<Map<String, String>>> rows, String at, String version, String digest, int format) {
        var counts = new LinkedHashMap<String, Integer>();
        (format == 1 ? LEGACY : format == 2 ? PRE_LOAN : format < 7 ? PRE_COVERAGE : format == 7 ? PRE_ALERT_RULE : format == 8 ? PRE_PLANNING : format < 11 ? PRE_PAUSE : TABLES).keySet().forEach(name -> counts.put(name, rows.get(name).size()));
        var months = rows.get("lite_month").stream().map(item -> LocalDate.parse(item.get("month_start"))).sorted().toList();
        var admin = rows.get("member").stream()
                .filter(item -> "ADMIN".equals(item.get("role_label")) && item.get("archived_at") == null)
                .findFirst().orElseThrow(() -> new IllegalArgumentException("没有可备份的管理者"));
        return new Manifest(format, version, at, rows.get("family").getFirst().get("name"), admin.get("username"),
                months.isEmpty() ? null : months.getFirst().toString(),
                months.isEmpty() ? null : months.getLast().toString(), counts, digest);
    }

    private static void upgradeLegacy(Map<String,List<Map<String,String>>> rows) {
        if (!rows.keySet().equals(LEGACY.keySet())) throw new IllegalArgumentException("legacy tables");
        LEGACY.forEach((table, columns) -> {
            var expected = Set.of(columns.split(","));
            for (var row : rows.get(table)) {
                if (!row.keySet().equals(expected)) throw new IllegalArgumentException("legacy columns");
            }
        });
        for (var row : rows.get("lite_income")) {
            for (String key : List.of("salary_gross","salary_net","other_income","employer_fund","recorded_by"))
                row.put(key, null);
        }
        rows.put("lite_income_bonus", List.of());
        rows.get("lite_expense_template_version").forEach(row -> row.put("entry_mode", "FIXED"));
    }

    private static void validateColumns(Map<String,List<Map<String,String>>> rows, Map<String,String> tables) {
        if (!rows.keySet().equals(tables.keySet())) throw new IllegalArgumentException("tables");
        tables.forEach((table, names) -> {
            var columns = Set.of(names.split(","));
            if (rows.get(table).size() > 100000) throw new IllegalArgumentException("rows");
            for (var row : rows.get(table)) {
                if (!row.keySet().equals(columns)) throw new IllegalArgumentException("columns");
                if (row.values().stream().anyMatch(value -> value != null && value.length() > 1000))
                    throw new IllegalArgumentException("value size");
                if (row.containsKey("family_id") && !"1".equals(row.get("family_id")))
                    throw new IllegalArgumentException("family scope");
            }
        });
    }

    private static void validate(Map<String,List<Map<String,String>>> rows) {
        validateColumns(rows, TABLES);
        if (rows.get("family").size() != 1 || !"1".equals(rows.get("family").getFirst().get("id"))
                || rows.get("backup_policy").size() != 1 || !"1".equals(rows.get("backup_policy").getFirst().get("id")))
            throw new IllegalArgumentException("singleton");
        var policy = rows.get("backup_policy").getFirst();
        BackupSchedule.parse(policy.get("cycle"), policy.get("days"), policy.get("clock_times"), policy.get("zone_id"));
        int retain = Integer.parseInt(policy.get("retention"));
        if (retain < 1 || retain > 1000) throw new IllegalArgumentException("retention");
        var members = keys(rows, "member", "id");
        var accounts = keys(rows, "lite_account", "id");
        validatePauses(rows);
        var months = keys(rows, "lite_month", "month_start");
        var categories = keys(rows, "lite_expense_category", "id");
        var templates = keys(rows, "lite_expense_template", "id");
        validateCoverage(rows, templates);
        var years = new java.util.HashSet<Integer>();
        for (var goal : rows.get("lite_growth_goal")) {
            int year = Integer.parseInt(goal.get("goal_year"));
            if (year<1 || year>9999 || !years.add(year) || Long.parseLong(goal.get("revision"))<=0)
                throw new IllegalArgumentException("goal");
            if (goal.get("amount")!=null)
                com.family.finance.repository.CashCoverageMapper.AlertRule.threshold(goal.get("amount"));
        }
        if (rows.get("lite_cash_reserve").size()>1 || rows.get("lite_health_rule").size()>1)
            throw new IllegalArgumentException("duplicate settings");
        for (var reserve : rows.get("lite_cash_reserve")) {
            int period = Integer.parseInt(reserve.get("months"));
            if (period<1 || period>120) throw new IllegalArgumentException("months");
        }
        for (var rule : rows.get("lite_health_rule")) {
            if (Long.parseLong(rule.get("revision"))<=0) throw new IllegalArgumentException("revision");
            for (String key : List.of("saving","debt","liquidity","completeness")) {
                int value = Integer.parseInt(rule.get(key));
                if (value<1 || value>100) throw new IllegalArgumentException("standard");
            }
        }
        var rules = rows.get("lite_expense_alert_rule");
        if (rules.size() > 1) throw new IllegalArgumentException("duplicate alert rule");
        for (var rule : rules) {
            if (!Set.of("0","1").contains(rule.get("enabled")) || Long.parseLong(rule.get("revision")) <= 0)
                throw new IllegalArgumentException("alert rule");
            com.family.finance.repository.CashCoverageMapper.AlertRule.threshold(rule.get("min_extra"));
            com.family.finance.repository.CashCoverageMapper.AlertRule.threshold(rule.get("min_rate"));
        }
        check(rows, "lite_account", "owner_id", members, true);
        check(rows, "lite_balance", "owner_id", members, true);
        for (String table : List.of("lite_balance", "lite_expense_item")) {
            check(rows, table, "confirmed_by", members, true);
            for (var item : rows.get(table)) {
                String time = item.get("confirmed_at");
                if ((time == null) != (item.get("confirmed_by") == null))
                    throw new IllegalArgumentException("incomplete confirmation");
                if (time != null) java.time.LocalDateTime.parse(time.replace(' ', 'T'));
            }
        }
        check(rows, "lite_balance", "month_start", months, false);
        check(rows, "lite_balance", "account_id", accounts, false);
        check(rows, "lite_income", "member_id", members, false);
        check(rows, "lite_income", "recorded_by", members, true);
        for (var row : rows.get("lite_income_bonus")) {
            var paid = row.get("paid_month");
            if (paid != null && java.time.LocalDate.parse(paid).getDayOfMonth()!=1)
                throw new IllegalArgumentException("奖金到账月无效");
        }
        check(rows, "lite_income_bonus", "member_id", members, false);
        check(rows, "lite_income_bonus", "recorded_by", members, false);
        check(rows, "lite_income", "month_start", months, false);
        check(rows, "lite_expense_template_version", "template_id", templates, false);
        check(rows, "lite_expense_template_version", "category_id", categories, true);
        check(rows, "lite_expense_item", "category_id", categories, true);
        check(rows, "lite_expense_item", "template_id", templates, true);
        check(rows, "lite_expense_item", "month_start", months, false);
        check(rows, "lite_gold_event", "account_id", accounts, false);
        var loanAccounts = keys(rows, "lite_loan", "account_id");
        check(rows, "lite_loan", "account_id", accounts, false);
        check(rows, "lite_loan_payment", "account_id", loanAccounts, false);
        check(rows, "lite_expense_item", "loan_payment_id", keys(rows, "lite_loan_payment", "id"), true);
    }

    private static void validateCoverage(Map<String,List<Map<String,String>>> rows, Set<String> templates) {
        var prefs = rows.get("lite_cash_coverage");
        var ids = keys(rows, "lite_cash_coverage_template", "template_id");
        if (prefs.size()>1 || !templates.containsAll(ids) || (prefs.isEmpty() && !ids.isEmpty()))
            throw new IllegalArgumentException("coverage reference");
        if (prefs.isEmpty()) return;
        var p = prefs.getFirst();
        var flags = Set.of("0", "1");
        if (!flags.contains(p.get("include_once")) || !flags.contains(p.get("include_repayment"))
                || Long.parseLong(p.get("revision")) <= 0)
            throw new IllegalArgumentException("coverage preference");
        boolean once = "1".equals(p.get("include_once")), repayment = "1".equals(p.get("include_repayment"));
        boolean valid = switch (p.get("mode")) {
            case "ALL" -> once && repayment && ids.isEmpty();
            case "CUSTOM" -> once || repayment || !ids.isEmpty();
            default -> false;
        };
        if (!valid) throw new IllegalArgumentException("coverage selection");
    }

    static void validatePauses(Map<String,List<Map<String,String>>> rows) {
        var accounts = new java.util.HashMap<String, Map<String,String>>();
        for (var a : rows.get("lite_account")) accounts.put(a.get("id"), a);
        var ends = new java.util.HashMap<String,LocalDate>();
        for (var p : rows.get("lite_account_pause")) {
            String id = p.get("account_id");
            var a = accounts.get(id);
            var from = LocalDate.parse(p.get("paused_from"));
            var until = LocalDate.parse(p.get("resumed_from"));
            var previous = ends.put(id, until);
            if (a == null || !a.get("family_id").equals(p.get("family_id"))
                    || !Set.of("LOAN","CAR_LOAN","MORTGAGE","CREDIT_CARD").contains(a.get("kind"))
                    || from.getDayOfMonth()!=1 || until.getDayOfMonth()!=1 || !from.isBefore(until)
                    || from.isBefore(LocalDate.parse(a.get("first_month")))
                    || previous != null && from.isBefore(previous)
                    || a.get("inactive_month") != null && until.isAfter(LocalDate.parse(a.get("inactive_month"))))
                throw new IllegalArgumentException("invalid pause");
        }
    }

    private static Set<String> keys(Map<String,List<Map<String,String>>> rows, String table, String key) {
        var seen = new HashSet<String>();
        for (var row : rows.get(table)) {
            String value = row.get(key);
            if (value == null || !seen.add(value)) throw new IllegalArgumentException("invalid key");
        }
        return seen;
    }

    private static void check(Map<String,List<Map<String,String>>> rows, String table, String column,
                              Set<String> allowed, boolean nullable) {
        for (var row : rows.get(table)) {
            String value = row.get(column);
            if (!(nullable && value == null) && !allowed.contains(value)) throw new IllegalArgumentException("relation");
        }
    }

    private static void put(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }

    public static String hash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
