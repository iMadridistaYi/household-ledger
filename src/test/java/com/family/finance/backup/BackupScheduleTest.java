package com.family.finance.backup;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class BackupScheduleTest {
    @Test
    void shortMonthCollapsesDatesAndKeepsBothTimes() {
        var schedule = BackupSchedule.parse("MONTHLY", "30,31", "02:30,19:00", "Asia/Shanghai");
        assertThat(schedule.between(Instant.parse("2026-02-27T17:00:00Z"), Instant.parse("2026-02-28T13:00:00Z")))
                .containsExactly(Instant.parse("2026-02-27T18:30:00Z"), Instant.parse("2026-02-28T11:00:00Z"));
    }

    @Test
    void daylightSavingGapMovesToNextValidMinuteAndOverlapUsesFirst() {
        var schedule = BackupSchedule.parse("DAILY", "", "02:30", "America/New_York");
        assertThat(schedule.between(Instant.parse("2026-03-08T00:00:00Z"), Instant.parse("2026-03-09T00:00:00Z")))
                .containsExactly(Instant.parse("2026-03-08T07:00:00Z"));
        var overlap = BackupSchedule.parse("DAILY", "", "01:30", "America/New_York");
        assertThat(overlap.between(Instant.parse("2026-11-01T00:00:00Z"), Instant.parse("2026-11-02T00:00:00Z")))
                .containsExactly(Instant.parse("2026-11-01T05:30:00Z"));
    }

    @Test
    void weeklyOnlyRunsOnSelectedWeekdays() {
        var schedule = BackupSchedule.parse("WEEKLY", "5", "09:00", "UTC");
        assertThat(schedule.days()).isEqualTo(Set.of(5));
        assertThat(schedule.next(Instant.parse("2026-11-19T10:00:00Z"))).isEqualTo(Instant.parse("2026-11-20T09:00:00Z"));
    }
}
