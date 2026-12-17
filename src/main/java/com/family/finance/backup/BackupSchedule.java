package com.family.finance.backup;

import java.time.*;
import java.util.*;

public record BackupSchedule(Cycle cycle, Set<Integer> days, Set<LocalTime> times, ZoneId zone) {
    public enum Cycle { DAILY, WEEKLY, MONTHLY }

    public static BackupSchedule parse(String cycle, String days, String times, String zone) {
        try {
            var kind = Cycle.valueOf(cycle);
            if (!ZoneId.getAvailableZoneIds().contains(zone)) throw new IllegalArgumentException();
            var clockTimes = new TreeSet<LocalTime>();
            for (String value : times.split("[,，]", -1)) {
                var normalized = value.strip();
                if (!normalized.matches("([01][0-9]|2[0-3]):[0-5][0-9]")) throw new IllegalArgumentException();
                clockTimes.add(LocalTime.parse(normalized));
            }
            if (clockTimes.isEmpty() || clockTimes.size() > 24) throw new IllegalArgumentException();
            var selected = new TreeSet<Integer>();
            if (kind != Cycle.DAILY) {
                for (String value : days.split("[,，]", -1)) {
                    int day = Integer.parseInt(value.strip());
                    if (day < 1 || day > (kind == Cycle.WEEKLY ? 7 : 31)) throw new IllegalArgumentException();
                    selected.add(day);
                }
            }
            return new BackupSchedule(kind, Set.copyOf(selected), Set.copyOf(clockTimes), ZoneId.of(zone));
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("请选择有效的周期、日期、时区与备份时间");
        }
    }

    public List<Instant> between(Instant fromExclusive, Instant untilInclusive) {
        var slots = new TreeSet<Instant>();
        LocalDate end = untilInclusive.atZone(zone).toLocalDate();
        for (var day = fromExclusive.atZone(zone).toLocalDate(); !day.isAfter(end); day = day.plusDays(1)) {
            if (!matches(day)) continue;
            for (var time : times) {
                var local = day.atTime(time);
                var offsets = zone.getRules().getValidOffsets(local);
                Instant timeUtc;
                if (offsets.isEmpty()) {
                    var after = zone.getRules().getTransition(local).getDateTimeAfter();
                    if (!after.toLocalDate().equals(day)) continue;
                    timeUtc = after.atZone(zone).toInstant();
                } else {
                    timeUtc = local.toInstant(offsets.getFirst());
                }
                if (timeUtc.isAfter(fromExclusive) && !timeUtc.isAfter(untilInclusive)) slots.add(timeUtc);
            }
        }
        return List.copyOf(slots);
    }

    private boolean matches(LocalDate date) {
        return switch (cycle) {
            case DAILY -> true;
            case WEEKLY -> days.contains(date.getDayOfWeek().getValue());
            case MONTHLY -> days.stream().anyMatch(day -> Math.min(day, date.lengthOfMonth()) == date.getDayOfMonth());
        };
    }

    public Instant next(Instant now) {
        return between(now, now.plus(Duration.ofDays(40))).stream().findFirst().orElseThrow();
    }
}
