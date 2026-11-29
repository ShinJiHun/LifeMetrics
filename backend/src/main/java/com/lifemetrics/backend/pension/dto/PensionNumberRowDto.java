package com.lifemetrics.backend.pension.dto;

import com.lifemetrics.backend.pension.entity.PensionNumber;
import lombok.Getter;

import java.time.LocalDate;

/**
 * 연금복권720+ 당첨번호 한 행. 클라이언트(Flutter sqflite) 벌크 동기화용.
 * {@code GET /api/pension/numbers} 응답 원소.
 *
 * <p>DB 원본 정규화:
 * <ul>
 *   <li>{@code winning_numbers} 는 "조+6자리"(예: "3439582") 로 저장돼 있어 끝 6자리만 {@code numbers} 로.</li>
 *   <li>{@code draw_date} 는 스크래핑 값이 실제와 어긋나 있어(1회차=2018-05-08 등) 신뢰하지 않고,
 *       회차로 계산한다: 1회 2020-05-07(목) + 7일 × (회차-1).</li>
 * </ul>
 */
@Getter
public class PensionNumberRowDto {

    public static final LocalDate FIRST_DRAW_DATE = LocalDate.of(2020, 5, 7);

    private final int round;
    private final int jo;
    /** 당첨 6자리 (선행 0 유지, 예: "039582") */
    private final String numbers;
    /** 보너스 6자리 (각 조 공통) */
    private final String bonus;
    private final LocalDate drawDate;

    public PensionNumberRowDto(PensionNumber e) {
        this.round = e.getRoundNumber();
        this.jo = e.getWinningJo();
        this.numbers = lastSixDigits(e.getWinningNumbers());
        this.bonus = lastSixDigits(e.getBonusNumber());
        this.drawDate = FIRST_DRAW_DATE.plusWeeks(round - 1L);
    }

    static String lastSixDigits(String raw) {
        String digits = raw == null ? "" : raw.replaceAll("\\D", "");
        if (digits.length() >= 6) return digits.substring(digits.length() - 6);
        return "0".repeat(6 - digits.length()) + digits;
    }
}
