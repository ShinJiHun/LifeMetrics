package com.lifemetrics.backend.ddareungi;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class DdareungiStravaLogicTest {

    @Test
    void matchesDdareungiGearNames() {
        assertThat(DdareungiStravaService.isDdareungiGear("따릉이")).isTrue();
        assertThat(DdareungiStravaService.isDdareungiGear("서울 따릉이")).isTrue();
        assertThat(DdareungiStravaService.isDdareungiGear("Seoul Bike")).isTrue();
        assertThat(DdareungiStravaService.isDdareungiGear("Ddareungi")).isTrue();
        assertThat(DdareungiStravaService.isDdareungiGear("Canyon Ultimate")).isFalse();
        assertThat(DdareungiStravaService.isDdareungiGear(null)).isFalse();
    }

    @Test
    void parsesStartDateLocalAsLocalTime() {
        // start_date_local 은 Z 가 붙어 있어도 현지 시각
        assertThat(DdareungiStravaService.localTime("2026-11-30T08:12:03Z"))
                .isEqualTo(LocalDateTime.of(2026, 11, 30, 8, 12, 3));
        assertThat(DdareungiStravaService.localTime(null)).isNull();
    }
}
