package com.family.finance.backup;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AccountPauseTest {
    private static Map<String,String> pause(String start, String end) {
        return Map.of("family_id","1","account_id","7","paused_from",start,"resumed_from",end);
    }

    private void validate(List<Map<String,String>> periods) {
        var account = Map.of("family_id","1","id","7","kind","CAR_LOAN",
                "first_month","2024-01-01","inactive_month","2025-01-01");
        BackupArchive.validatePauses(Map.of("lite_account",List.of(account),"lite_account_pause",periods));
    }

    @Test void acceptsSortedPeriodsAndRejectsOverlaps() {
        var first = pause("2024-02-01","2024-06-01");
        validate(List.of(first, pause("2024-10-01","2024-12-01")));
        assertThrows(IllegalArgumentException.class, () -> validate(List.of(first, pause("2024-05-01","2024-09-01"))));
    }

    @Test void rejectsInvalidMonthsAndOutOfRangePauses() {
        for (var item : List.of(pause("2023-12-01","2024-06-01"), pause("2024-01-02","2024-06-01"),
                pause("2024-03-01","2024-03-01"), pause("2024-11-01","2025-02-01")))
            assertThrows(IllegalArgumentException.class, () -> validate(List.of(item)));
    }
}
