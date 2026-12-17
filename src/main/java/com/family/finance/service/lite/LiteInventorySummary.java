package com.family.finance.service.lite;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record LiteInventorySummary(BigDecimal assets, BigDecimal debts, BigDecimal net, int missing,
                                   boolean showAssets, boolean showDebts, boolean showNet,
                                   Map<String, BigDecimal> byType, Map<Long, BigDecimal> byOwner) {
    public record Line(long accountId, String name, String type, Long owner, boolean debt, BigDecimal amount) {}

    public static LiteInventorySummary of(List<Line> lines) {
        BigDecimal assets = BigDecimal.ZERO;
        BigDecimal debts = BigDecimal.ZERO;
        int missing = 0;
        int debtCount = 0, missingDebts = 0;
        Map<String, BigDecimal> byType = new LinkedHashMap<>();
        Map<Long, BigDecimal> byOwner = new LinkedHashMap<>();
        for (Line line : lines) {
            if (line.debt()) debtCount++;
            if (line.amount() == null) {
                if (line.debt()) missingDebts++;
                missing++;
            } else if (line.debt()) {
                debts = debts.add(line.amount());
            } else {
                assets = assets.add(line.amount());
                byType.merge(line.type(), line.amount(), BigDecimal::add);
                byOwner.merge(line.owner(), line.amount(), BigDecimal::add);
            }
        }
        boolean known = lines.size() > missing;
        int assetCount = lines.size() - debtCount;
        return new LiteInventorySummary(assets, debts, assets.subtract(debts), missing,
                known && (assetCount == 0 || assetCount > missing - missingDebts),
                known && (debtCount == 0 || debtCount > missingDebts), known,
                Collections.unmodifiableMap(byType), Collections.unmodifiableMap(byOwner));
    }
}
