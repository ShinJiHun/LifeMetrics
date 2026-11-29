package com.lifemetrics.backend.pension.dto;

import com.lifemetrics.backend.pension.entity.PensionTicketEntity;
import lombok.Getter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 구매한 연금복권 원본 한 행. {@code GET /api/pension/ticket/all} 응답 원소.
 * 채점은 클라이언트가 로컬 당첨번호로 한다.
 */
@Getter
public class PensionTicketRowDto {

    private final long id;
    private final int round;
    private final int jo;
    /** 6자리 (선행 0 유지, 예: "093734") */
    private final String numbers;
    private final String source;
    private final LocalDate purchasedAt;
    private final LocalDateTime createdAt;

    public PensionTicketRowDto(PensionTicketEntity e) {
        this.id = e.getId();
        this.round = e.getRound();
        this.jo = e.getJo();
        this.numbers = e.numbersAsString();
        this.source = e.getSource();
        this.purchasedAt = e.getPurchasedAt();
        this.createdAt = e.getCreatedAt();
    }
}
