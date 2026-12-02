package com.lifemetrics.backend.pension.service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;

/**
 * 연금복권720+ 회차 ↔ 추첨일 계산.
 * 1회 = 2020-05-07(목), 이후 매주 목요일 추첨(19:05 KST 방송). 결과 반영 여유를 두고 20:00 을 기준으로 본다.
 */
public final class PensionDrawCalendar {

    public static final LocalDate FIRST_DRAW_DATE = LocalDate.of(2020, 5, 7);
    /** 이 시각이 지나야 그 주 회차 결과가 나왔다고 본다 (KST). */
    public static final LocalTime RESULT_READY_TIME = LocalTime.of(20, 0);

    private PensionDrawCalendar() {
    }

    /** 회차의 추첨일. */
    public static LocalDate drawDate(int round) {
        return FIRST_DRAW_DATE.plusWeeks(round - 1L);
    }

    /** DB draw_date 컬럼에 넣는 형식 (yyyy-MM-dd). */
    public static String drawDateText(int round) {
        return drawDate(round).toString();
    }

    /** nowKst 시점에 결과가 나와 있어야 하는 가장 최근 회차. 1회 전이면 0. */
    public static int latestReleasedRound(LocalDateTime nowKst) {
        LocalDate today = nowKst.toLocalDate();
        long weeks = ChronoUnit.DAYS.between(FIRST_DRAW_DATE, today) / 7;
        if (today.isBefore(FIRST_DRAW_DATE)) return 0;
        int round = (int) weeks + 1;
        // 오늘이 추첨일인데 아직 결과 시각 전이면 직전 회차까지
        if (today.getDayOfWeek() == DayOfWeek.THURSDAY && today.equals(drawDate(round))
                && nowKst.toLocalTime().isBefore(RESULT_READY_TIME)) {
            round--;
        }
        return round;
    }
}
