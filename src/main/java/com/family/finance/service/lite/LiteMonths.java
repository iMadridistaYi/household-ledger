package com.family.finance.service.lite;

import com.family.finance.repository.LiteMonthMapper;
import com.family.finance.repository.LiteMonthMapper.Month;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.ZoneId;

@Service
@RequiredArgsConstructor
public class LiteMonths {
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private final LiteMonthMapper mapper;

    public static YearMonth current() {
        return YearMonth.now(ZONE);
    }

    public static YearMonth valid(YearMonth month) {
        if (month.isAfter(current()) || month.getYear() < 1900) {
            throw new IllegalArgumentException("请选择本月或过去的月份");
        }
        return month;
    }

    public Month view(long family, YearMonth month) {
        var date = valid(month).atDay(1);
        var stored = mapper.get(family, date);
        return stored == null ? new Month(date, 1, null, 1, null, 0) : stored;
    }

    Month lockCurrent(long family, YearMonth month) {
        var date = valid(month).atDay(1);
        mapper.ensure(family, date);
        return mapper.lock(family, date);
    }

    // Called by transactional operations only.
    public Month lock(long family, YearMonth month, long expectedRevision) {
        Month stored = lockCurrent(family, month);
        if (stored.revision() != expectedRevision) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "账期已更新，请刷新后重试");
        }
        return stored;
    }

    public static BigDecimal money(BigDecimal amount) {
        return decimal(amount, 2, 16, false, "金额");
    }

    public static BigDecimal decimal(BigDecimal value, int scale, int wholeDigits, boolean positive, String label) {
        if (value == null || value.signum() < 0 || (positive && value.signum() == 0)
                || value.stripTrailingZeros().scale() > scale
                || value.compareTo(BigDecimal.TEN.pow(wholeDigits)) >= 0) {
            throw new IllegalArgumentException(label + "有误，最多支持 " + scale + " 位小数");
        }
        return value;
    }

    public static String text(String value, int length, boolean required) {
        var clean = value == null ? "" : value.strip();
        if (clean.length() > length || (required && clean.isEmpty())) {
            throw new IllegalArgumentException("请填写有效文字，最多 " + length + " 个字符");
        }
        return clean.isEmpty() ? null : clean;
    }
}
