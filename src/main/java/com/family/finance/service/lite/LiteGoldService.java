package com.family.finance.service.lite;

import com.family.finance.repository.LiteGoldMapper;
import com.family.finance.repository.LiteInventoryMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

@Service
@RequiredArgsConstructor
public class LiteGoldService {
    private final LiteGoldMapper gold;
    private final LiteInventoryMapper inventory;

    public LiteRules.Position position(long family, long account, YearMonth month) {
        return LiteRules.position(gold.events(family, account).stream()
                .filter(event -> !event.eventDate().isAfter(month.atEndOfMonth()))
                .map(event -> new LiteRules.GoldChange(event.gramsDelta(), event.unitCost())).toList());
    }

    public List<LiteGoldMapper.Event> events(long family, long account, YearMonth month) {
        return gold.events(family, account).stream()
                .filter(event -> !event.eventDate().isAfter(month.atEndOfMonth())).toList();
    }

    @Transactional
    public void change(long family, long member, long id, LocalDate date, BigDecimal grams, BigDecimal cost,
                       boolean reduction) {
        var account = inventory.lockAccount(family, id);
        if (account == null || !LiteInventoryService.Kind.valueOf(account.kind()).gold()
                || (account.ownerId() != null && account.ownerId() != member)) {
            throw LiteInventoryService.notFound();
        }
        if (date == null || date.isAfter(LocalDate.now(LiteMonths.ZONE))
                || (account.inactiveMonth() != null && !date.isBefore(account.inactiveMonth()))) {
            throw new IllegalArgumentException("请选择账户停用前且未到未来的日期");
        }
        LiteMonths.decimal(grams, 6, 12, true, "克数");
        if (!reduction) LiteMonths.decimal(cost, 4, 14, true, "买入单价");
        gold.append(family, id, date, reduction ? grams.negate() : grams, reduction ? null : cost);
        LiteRules.position(gold.events(family, id).stream()
                .map(event -> new LiteRules.GoldChange(event.gramsDelta(), event.unitCost())).toList());
    }
}
