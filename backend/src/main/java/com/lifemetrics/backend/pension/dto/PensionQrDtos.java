package com.lifemetrics.backend.pension.dto;

import java.util.List;

/** 연금복권 QR 등록(미리보기 → 확인 후 저장)에 쓰는 요청·응답. */
public final class PensionQrDtos {

    private PensionQrDtos() {
    }

    /** POST /api/pension/ticket/qr/preview 본문. */
    public record PreviewRequest(String qrText) {
    }

    /**
     * 용지 한 장(QR 하나)에 든 연금복권 한 줄. number 는 6자리 문자열(앞자리 0 유지, 예: "093734").
     * duplicate: 같은 회차·조·번호가 이미 저장돼 있으면 true (미리보기 응답에서만 의미 있음).
     */
    public record Item(int jo, String number, boolean duplicate) {
    }

    /** 미리보기 응답. 저장하지 않는다. */
    public record Preview(boolean success, String message, Integer round, List<Item> tickets) {
        public static Preview fail(String message) {
            return new Preview(false, message, null, List.of());
        }
    }

    /** POST /api/pension/ticket/qr 본문: 미리보기에서 확인한 내용을 그대로 보낸다. */
    public record RegisterRequest(String qrText, Integer round, List<Item> tickets) {
    }
}
