CREATE TABLE IF NOT EXISTS family (
    id BIGINT NOT NULL,
    name VARCHAR(80) NOT NULL,
    PRIMARY KEY (id),
    CHECK (id=1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS member (
    id BIGINT NOT NULL AUTO_INCREMENT,
    family_id BIGINT NOT NULL,
    username VARCHAR(64) NOT NULL,
    display_name VARCHAR(80) NOT NULL,
    role_label VARCHAR(12) NOT NULL,
    password_hash VARCHAR(80) NULL,
    must_change_pw BOOLEAN NOT NULL DEFAULT FALSE,
    password_expires_at DATETIME(3) NULL,
    archived_at DATETIME(3) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY(id),
    UNIQUE KEY(username),
    FOREIGN KEY(family_id) REFERENCES family(id),
    CHECK(role_label IN ('ADMIN','MEMBER'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS lite_month (
    family_id BIGINT NOT NULL,
    month_start DATE NOT NULL,
    asset_draft INT NOT NULL DEFAULT 1,
    asset_published INT NULL,
    expense_draft INT NOT NULL DEFAULT 1,
    expense_published INT NULL,
    revision BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (family_id, month_start),
    FOREIGN KEY (family_id) REFERENCES family(id),
    CHECK (DAYOFMONTH(month_start) = 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS lite_account (
    id BIGINT NOT NULL AUTO_INCREMENT,
    family_id BIGINT NOT NULL,
    owner_id BIGINT NULL,
    name VARCHAR(80) NOT NULL,
    kind VARCHAR(20) NOT NULL,
    first_month DATE NOT NULL,
    inactive_month DATE NULL,
    channel VARCHAR(45) NULL,
    fee_percent DECIMAL(7,4) NULL,
    counterparty VARCHAR(80) NULL,
    annual_interest_percent DECIMAL(7,4) NULL,
    next_payment_date DATE NULL,
    benefit_date DATE NULL,
    benefit_amount DECIMAL(18,2) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY (family_id, id),
    FOREIGN KEY (family_id) REFERENCES family(id),
    FOREIGN KEY (owner_id) REFERENCES member(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS lite_balance (
    family_id BIGINT NOT NULL,
    month_start DATE NOT NULL,
    version INT NOT NULL,
    account_id BIGINT NOT NULL,
    owner_id BIGINT NULL,
    name VARCHAR(80) NOT NULL,
    kind VARCHAR(20) NOT NULL,
    amount DECIMAL(18,2) NOT NULL,
    confirmed BOOLEAN NOT NULL DEFAULT FALSE,
    note VARCHAR(255) NULL,
    quote_price DECIMAL(18,4) NULL,
    quote_time DATETIME NULL,
    quote_time_type VARCHAR(12) NULL,
    quote_channel VARCHAR(45) NULL,
    gold_grams DECIMAL(18,6) NULL,
    gold_cost DECIMAL(18,2) NULL,
    PRIMARY KEY (family_id, month_start, version, account_id),
    FOREIGN KEY (family_id, month_start) REFERENCES lite_month(family_id, month_start),
    FOREIGN KEY (family_id, account_id) REFERENCES lite_account(family_id, id),
    CHECK (amount >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS lite_income (
    family_id BIGINT NOT NULL,
    month_start DATE NOT NULL,
    member_id BIGINT NOT NULL,
    gross DECIMAL(18,2) NOT NULL,
    net DECIMAL(18,2) NOT NULL,
    salary_gross DECIMAL(18,2),
    salary_net DECIMAL(18,2),
    other_income DECIMAL(18,2),
    employer_fund DECIMAL(18,2),
    recorded_by BIGINT,
    version BIGINT NOT NULL,
    PRIMARY KEY (family_id, month_start, member_id),
    FOREIGN KEY (family_id, month_start) REFERENCES lite_month(family_id, month_start),
    FOREIGN KEY (member_id) REFERENCES member(id),
    FOREIGN KEY (recorded_by) REFERENCES member(id),
    CHECK (gross >= 0 AND net >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS lite_income_bonus (
    family_id BIGINT NOT NULL,
    bonus_year INT NOT NULL,
    member_id BIGINT NOT NULL,
    gross DECIMAL(18,2) NOT NULL,
    net DECIMAL(18,2) NOT NULL,
    recorded_by BIGINT NOT NULL,
    version BIGINT NOT NULL,
    PRIMARY KEY (family_id, bonus_year, member_id),
    FOREIGN KEY (family_id) REFERENCES family(id),
    FOREIGN KEY (member_id) REFERENCES member(id),
    FOREIGN KEY (recorded_by) REFERENCES member(id),
    CHECK (gross >= 0 AND net >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS lite_expense_category (
    id BIGINT NOT NULL AUTO_INCREMENT,
    family_id BIGINT NOT NULL,
    name VARCHAR(80) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY (family_id, id),
    UNIQUE KEY (family_id, name),
    FOREIGN KEY (family_id) REFERENCES family(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS lite_expense_template (
    id BIGINT NOT NULL AUTO_INCREMENT,
    family_id BIGINT NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY (family_id, id),
    FOREIGN KEY (family_id) REFERENCES family(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS lite_expense_template_version (
    family_id BIGINT NOT NULL,
    template_id BIGINT NOT NULL,
    effective_month DATE NOT NULL,
    cycle_start DATE NOT NULL,
    category_id BIGINT NULL,
    name VARCHAR(80) NOT NULL,
    reference_amount DECIMAL(18,2) NULL,
    entry_mode VARCHAR(12) NOT NULL DEFAULT 'FIXED',
    cycle VARCHAR(12) NOT NULL,
    custom_months VARCHAR(35) NOT NULL DEFAULT '',
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    PRIMARY KEY (family_id, template_id, effective_month),
    FOREIGN KEY (family_id, template_id) REFERENCES lite_expense_template(family_id, id),
    FOREIGN KEY (family_id, category_id) REFERENCES lite_expense_category(family_id, id),
    CHECK (reference_amount >= 0),
    CHECK ((entry_mode = 'FIXED' AND reference_amount IS NOT NULL)
        OR (entry_mode = 'VARIABLE' AND reference_amount IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- MySQL executes each ALTER atomically. Check each table independently on restart.
SET @income_upgrade = (SELECT COUNT(*) = 0 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'lite_income' AND column_name = 'salary_gross');
SET @old_check = (SELECT c.constraint_name FROM information_schema.check_constraints c
    JOIN information_schema.table_constraints t USING (constraint_schema, constraint_name)
    WHERE c.constraint_schema = DATABASE() AND t.table_name = 'lite_income'
    AND c.check_clause LIKE '%`gross` >= `net`%');
SET @upgrade_sql = IF(@income_upgrade, CONCAT('ALTER TABLE lite_income DROP CHECK `', @old_check,
    '`, ADD CHECK (gross >= 0 AND net >= 0), ADD salary_gross DECIMAL(18,2), ADD salary_net DECIMAL(18,2),
     ADD other_income DECIMAL(18,2), ADD employer_fund DECIMAL(18,2), ADD recorded_by BIGINT,
     ADD FOREIGN KEY (recorded_by) REFERENCES member(id)'), 'SELECT 1');
PREPARE migrate FROM @upgrade_sql;
EXECUTE migrate;
DEALLOCATE PREPARE migrate;

SET @expense_upgrade = (SELECT COUNT(*) = 0 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'lite_expense_template_version' AND column_name = 'entry_mode');
SET @upgrade_sql = IF(@expense_upgrade,
    'ALTER TABLE lite_expense_template_version MODIFY reference_amount DECIMAL(18,2) NULL,
     ADD entry_mode VARCHAR(12) NOT NULL DEFAULT ''FIXED'',
     ADD CHECK ((entry_mode = ''FIXED'' AND reference_amount IS NOT NULL)
     OR (entry_mode = ''VARIABLE'' AND reference_amount IS NULL))', 'SELECT 1');
PREPARE migrate FROM @upgrade_sql;
EXECUTE migrate;
DEALLOCATE PREPARE migrate;

CREATE TABLE IF NOT EXISTS lite_loan (
    family_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    opened_on DATE NOT NULL,
    opening DECIMAL(18,2) NOT NULL,
    PRIMARY KEY (family_id, account_id),
    FOREIGN KEY (family_id, account_id) REFERENCES lite_account(family_id, id),
    CHECK (opening > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS lite_loan_payment (
    id BIGINT NOT NULL AUTO_INCREMENT,
    family_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    paid_on DATE NOT NULL,
    principal DECIMAL(18,2) NOT NULL,
    interest DECIMAL(18,2) NOT NULL,
    note VARCHAR(120) NULL,
    revoked_at DATETIME(3) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY (family_id, id),
    KEY (family_id, account_id, paid_on),
    FOREIGN KEY (family_id, account_id) REFERENCES lite_loan(family_id, account_id),
    CHECK (principal >= 0 AND interest >= 0 AND principal + interest > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS lite_expense_item (
    id BIGINT NOT NULL AUTO_INCREMENT,
    family_id BIGINT NOT NULL,
    month_start DATE NOT NULL,
    version INT NOT NULL,
    template_id BIGINT NULL,
    category_id BIGINT NULL,
    category_name VARCHAR(80) NULL,
    name VARCHAR(80) NOT NULL,
    amount DECIMAL(18,2) NOT NULL,
    status VARCHAR(12) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY (family_id, month_start, version, template_id),
    FOREIGN KEY (family_id, month_start) REFERENCES lite_month(family_id, month_start),
    FOREIGN KEY (family_id, template_id) REFERENCES lite_expense_template(family_id, id),
    FOREIGN KEY (family_id, category_id) REFERENCES lite_expense_category(family_id, id),
    CHECK (amount >= 0 AND status IN ('CONFIRMED', 'SKIPPED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @upgrade_sql = IF(
    NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
                AND table_name='lite_expense_item' AND column_name='loan_payment_id'),
    'ALTER TABLE lite_expense_item ADD loan_payment_id BIGINT NULL,
      ADD UNIQUE KEY (family_id, month_start, version, loan_payment_id),
      ADD FOREIGN KEY (family_id, loan_payment_id) REFERENCES lite_loan_payment(family_id, id)',
    'SELECT 1');
PREPARE migrate FROM @upgrade_sql;
EXECUTE migrate;
DEALLOCATE PREPARE migrate;

CREATE TABLE IF NOT EXISTS lite_gold_event (
    id BIGINT NOT NULL AUTO_INCREMENT,
    family_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    event_date DATE NOT NULL,
    grams_delta DECIMAL(18,6) NOT NULL,
    unit_cost DECIMAL(18,4) NULL,
    PRIMARY KEY (id),
    KEY (family_id, account_id, event_date, id),
    FOREIGN KEY (family_id, account_id) REFERENCES lite_account(family_id, id),
    CHECK ((grams_delta > 0 AND unit_cost IS NOT NULL AND unit_cost > 0)
        OR (grams_delta < 0 AND unit_cost IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS lite_gold_quote (
    symbol VARCHAR(24) NOT NULL,
    trade_date DATE NULL,
    price DECIMAL(18,4) NULL,
    failed BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (symbol),
    CHECK ((trade_date IS NULL AND price IS NULL) OR (trade_date IS NOT NULL AND price > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS backup_policy (
    id INT NOT NULL PRIMARY KEY,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    cycle VARCHAR(10) NOT NULL DEFAULT 'DAILY',
    days VARCHAR(100) NOT NULL DEFAULT '',
    clock_times VARCHAR(150) NOT NULL DEFAULT '02:30',
    zone_id VARCHAR(80) NOT NULL DEFAULT 'Asia/Shanghai',
    retention INT NOT NULL DEFAULT 14,
    changed_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CHECK (id=1 AND retention BETWEEN 1 AND 1000)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT IGNORE INTO backup_policy(id) VALUES (1);

CREATE TABLE IF NOT EXISTS backup_run (
    id CHAR(36) NOT NULL PRIMARY KEY,
    action_kind VARCHAR(16) NOT NULL,
    slot_at TIMESTAMP(3) NULL,
    completed_at TIMESTAMP(3) NULL,
    state VARCHAR(16) NOT NULL,
    digest CHAR(64) NULL,
    note VARCHAR(160) NULL,
    UNIQUE KEY (action_kind,slot_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @cash_upgrade = NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='lite_account' AND COLUMN_NAME='cash_rule');
SET @upgrade_sql = IF(@cash_upgrade,
    'ALTER TABLE lite_account ADD cash_rule VARCHAR(8) NULL CHECK (cash_rule IN (''IN'',''OUT'',''REVIEW''))',
    'SELECT 1');
PREPARE upgrade_stmt FROM @upgrade_sql;
EXECUTE upgrade_stmt;
DEALLOCATE PREPARE upgrade_stmt;

CREATE TABLE IF NOT EXISTS local_login_key (
    id TINYINT NOT NULL PRIMARY KEY CHECK (id=1),
    signing_key CHAR(64) NOT NULL
) ENGINE=InnoDB;
INSERT IGNORE INTO local_login_key(id, signing_key) VALUES(1, HEX(RANDOM_BYTES(32)));

SET @cash_upgrade = NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='lite_balance' AND COLUMN_NAME='cash_rule');
SET @upgrade_sql = IF(@cash_upgrade,
    'ALTER TABLE lite_balance ADD cash_rule VARCHAR(8) NULL CHECK (cash_rule IN (''IN'',''OUT'',''REVIEW''))',
    'SELECT 1');
PREPARE upgrade_stmt FROM @upgrade_sql;
EXECUTE upgrade_stmt;
DEALLOCATE PREPARE upgrade_stmt;

SET @upgrade_sql = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='lite_balance' AND COLUMN_NAME='confirmed_by'),
    'SELECT 1', 'ALTER TABLE lite_balance ADD confirmed_by BIGINT NULL');
PREPARE upgrade_stmt FROM @upgrade_sql;
EXECUTE upgrade_stmt;
DEALLOCATE PREPARE upgrade_stmt;

SET @upgrade_sql = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='lite_balance' AND COLUMN_NAME='confirmed_at'),
    'SELECT 1', 'ALTER TABLE lite_balance ADD confirmed_at DATETIME NULL');
PREPARE upgrade_stmt FROM @upgrade_sql;
EXECUTE upgrade_stmt;
DEALLOCATE PREPARE upgrade_stmt;

SET @upgrade_sql = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='lite_expense_item' AND COLUMN_NAME='confirmed_by'),
    'SELECT 1', 'ALTER TABLE lite_expense_item ADD confirmed_by BIGINT NULL');
PREPARE upgrade_stmt FROM @upgrade_sql;
EXECUTE upgrade_stmt;
DEALLOCATE PREPARE upgrade_stmt;

SET @upgrade_sql = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='lite_expense_item' AND COLUMN_NAME='confirmed_at'),
    'SELECT 1', 'ALTER TABLE lite_expense_item ADD confirmed_at DATETIME NULL');
PREPARE upgrade_stmt FROM @upgrade_sql;
EXECUTE upgrade_stmt;
DEALLOCATE PREPARE upgrade_stmt;

-- Household-only display preference, independent of closed monthly records.
CREATE TABLE IF NOT EXISTS lite_cash_coverage (
    family_id BIGINT NOT NULL PRIMARY KEY,
    mode VARCHAR(8) NOT NULL,
    include_once BOOLEAN NOT NULL,
    include_repayment BOOLEAN NOT NULL,
    revision BIGINT NOT NULL,
    CHECK (revision > 0 AND (mode='CUSTOM' OR (mode='ALL' AND include_once AND include_repayment))),
    FOREIGN KEY (family_id) REFERENCES family(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS lite_cash_coverage_template (
    family_id BIGINT NOT NULL,
    template_id BIGINT NOT NULL,
    PRIMARY KEY (family_id,template_id),
    FOREIGN KEY (family_id) REFERENCES lite_cash_coverage(family_id) ON DELETE CASCADE,
    FOREIGN KEY (family_id,template_id) REFERENCES lite_expense_template(family_id,id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS lite_expense_alert_rule (
    family_id BIGINT NOT NULL PRIMARY KEY,
    enabled BOOLEAN NOT NULL,
    min_extra DECIMAL(18,2) NOT NULL,
    min_rate DECIMAL(18,2) NOT NULL,
    revision BIGINT NOT NULL,
    CHECK (enabled IN (0,1) AND min_extra > 0 AND min_rate > 0 AND revision > 0),
    FOREIGN KEY (family_id) REFERENCES family(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS lite_growth_goal (
    family_id BIGINT NOT NULL, goal_year INT NOT NULL, amount DECIMAL(18,2), revision BIGINT NOT NULL,
    PRIMARY KEY(family_id,goal_year),
    CHECK (amount > 0 AND revision > 0),
    FOREIGN KEY (family_id) REFERENCES family(id) ON DELETE CASCADE
);
CREATE TABLE IF NOT EXISTS lite_cash_reserve (
    family_id BIGINT PRIMARY KEY, months INT NOT NULL CHECK (months BETWEEN 1 AND 120),
    FOREIGN KEY (family_id) REFERENCES family(id) ON DELETE CASCADE
);
CREATE TABLE IF NOT EXISTS lite_health_rule (
    family_id BIGINT PRIMARY KEY, saving INT NOT NULL, debt INT NOT NULL, liquidity INT NOT NULL,
    completeness INT NOT NULL, revision BIGINT NOT NULL,
    CHECK (saving BETWEEN 1 AND 100 AND debt BETWEEN 1 AND 100 AND liquidity BETWEEN 1 AND 100
        AND completeness BETWEEN 1 AND 100 AND revision > 0),
    FOREIGN KEY (family_id) REFERENCES family(id) ON DELETE CASCADE
);

SET @upgrade_sql = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='lite_income_bonus' AND COLUMN_NAME='paid_month'),
    'SELECT 1', 'ALTER TABLE lite_income_bonus ADD paid_month DATE NULL');
PREPARE upgrade_stmt FROM @upgrade_sql;
EXECUTE upgrade_stmt;
DEALLOCATE PREPARE upgrade_stmt;

CREATE TABLE IF NOT EXISTS lite_account_pause (
    family_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    paused_from DATE NOT NULL,
    resumed_from DATE NOT NULL,
    PRIMARY KEY(family_id,account_id,paused_from),
    FOREIGN KEY(family_id,account_id) REFERENCES lite_account(family_id,id),
    CHECK (DAYOFMONTH(paused_from)=1 AND DAYOFMONTH(resumed_from)=1 AND paused_from<resumed_from)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
