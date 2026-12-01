package com.lifemetrics.backend.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

class RiderZoneSettingWeightAtTest {

    @Test
    void 그날_이전_마지막_측정을_쓰고_앞선_기록이_없으면_첫_측정() {
        TreeMap<LocalDate, Double> h = new TreeMap<>();
        h.put(LocalDate.of(2026, 4, 1), 84.0);
        h.put(LocalDate.of(2026, 8, 1), 80.5);
        h.put(LocalDate.of(2026, 11, 20), 78.2);

        assertThat(RiderZoneSettingService.weightAt(h, LocalDate.of(2026, 3, 21), 75)).isEqualTo(84.0);
        assertThat(RiderZoneSettingService.weightAt(h, LocalDate.of(2026, 4, 1), 75)).isEqualTo(84.0);
        assertThat(RiderZoneSettingService.weightAt(h, LocalDate.of(2026, 10, 3), 75)).isEqualTo(80.5);
        assertThat(RiderZoneSettingService.weightAt(h, LocalDate.of(2026, 12, 1), 75)).isEqualTo(78.2);
    }

    @Test
    void 기록이_없으면_fallback() {
        assertThat(RiderZoneSettingService.weightAt(new TreeMap<>(), LocalDate.of(2026, 5, 1), 75)).isEqualTo(75.0);
    }
}
