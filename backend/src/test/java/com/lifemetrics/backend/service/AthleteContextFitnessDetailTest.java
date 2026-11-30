package com.lifemetrics.backend.service;

import com.lifemetrics.backend.dto.ExerciseHistoryResponse.ExerciseLogDto;
import com.lifemetrics.backend.dto.ExerciseHistoryResponse.ExerciseSetDto;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AthleteContextFitnessDetailTest {

    private static ExerciseSetDto set(int no, Double w, int reps) {
        return ExerciseSetDto.builder().setNumber(no).weight(w).reps(reps).build();
    }

    @Test
    void 같은_무게_횟수_연속_세트는_묶는다() {
        ExerciseLogDto log = ExerciseLogDto.builder().exerciseNameKo("벤치프레스").sets(List.of(
                set(5, 65.0, 6), set(1, 60.0, 10), set(2, 60.0, 10), set(3, 60.0, 10), set(4, 60.0, 10))).build();
        assertThat(AthleteContextService.exerciseDetail(log))
                .isEqualTo("벤치프레스 60kg×10회×4세트, 65kg×6회×1세트");
    }

    @Test
    void 맨몸과_소수점_무게() {
        ExerciseLogDto log = ExerciseLogDto.builder().exerciseNameKo("풀업").sets(List.of(
                set(1, null, 8), set(2, 2.5, 6))).build();
        assertThat(AthleteContextService.exerciseDetail(log)).isEqualTo("풀업 맨몸×8회×1세트, 2.5kg×6회×1세트");
    }

    @Test
    void 유산소는_시간_거리_심박() {
        ExerciseLogDto log = ExerciseLogDto.builder().exerciseNameKo("러닝머신").cardio(true)
                .durationSec(1200).distanceKm(3.1).avgHr(145).build();
        assertThat(AthleteContextService.exerciseDetail(log)).isEqualTo("러닝머신 20분 3.1km 145bpm");
    }

    @Test
    void 세트_없으면_이름만() {
        assertThat(AthleteContextService.exerciseDetail(ExerciseLogDto.builder().exerciseNameKo("플랭크").build()))
                .isEqualTo("플랭크");
    }
}
