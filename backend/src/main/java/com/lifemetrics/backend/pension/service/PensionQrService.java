package com.lifemetrics.backend.pension.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lifemetrics.backend.pension.dto.PensionQrDtos.Item;
import com.lifemetrics.backend.pension.dto.PensionQrDtos.Preview;
import com.lifemetrics.backend.pension.dto.PensionQrDtos.RegisterRequest;
import com.lifemetrics.backend.pension.dto.PensionTicketDto;
import com.lifemetrics.backend.pension.dto.PensionTicketResponse;
import com.lifemetrics.backend.pension.entity.PensionTicketEntity;
import com.lifemetrics.backend.pension.repository.PensionTicketRepository;
import com.lifemetrics.backend.pension.util.PensionQrResultParser;
import com.lifemetrics.backend.pension.util.PensionQrResultParser.Parsed;
import com.lifemetrics.backend.service.ClaudeClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 연금복권720+ 용지 QR 등록. 앱이 QR 을 읽으면 ① 미리보기(저장 안 함) → 사용자가 확인 → ② 저장.
 *
 * <p>로또와 달리 연금복권 QR 의 인코딩 형식은 아직 확인하지 못했다. 그래서 로또 QR 폴백과 같은 방식으로,
 * QR 주소(동행복권 확인 페이지)를 받아 Claude 에게 회차·조·번호를 읽게 한다. 실제 QR 문자열을 로그에 남겨 두고,
 * 형식이 확인되면 로또의 {@code LottoQrParser} 처럼 직접 해석을 앞단에 붙인다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PensionQrService {

    private static final String SYSTEM = "너는 한국 동행복권 연금복권720+ 확인 페이지에서 구매 번호를 정확히 뽑아 JSON 으로만 답한다.";
    private static final String PROMPT = """
            다음은 한국 동행복권 연금복권720+ 용지의 QR코드를 스캔해서 얻은 확인 페이지의 HTML 원본입니다.
            이 페이지에서 추첨 회차와, 용지에 인쇄된 구매 번호(조 + 6자리)를 모두 찾아 JSON 으로 반환해주세요.
            - round: 추첨 회차 (정수, 못 찾으면 null)
            - tickets: 구매한 각 줄의 배열. 각 원소는 { "jo": 1~5 정수, "number": "6자리 문자열(앞자리 0 유지)" }
              세트 구매(1~5조 같은 번호)면 5줄 모두 넣습니다.
            당첨 번호·당첨 여부·보너스 번호는 무시하고, 구매한 번호만 추출하세요.
            이 페이지가 연금복권이 아니면(로또 등) {"round": null, "tickets": []} 를 반환하세요.
            JSON 만 반환하고 다른 텍스트는 포함하지 마세요. 예:
            {"round": 290, "tickets": [{"jo": 3, "number": "093734"}]}
            HTML:
            """;

    private final PensionTicketRepository repo;
    private final ClaudeClient claude;
    private final ObjectMapper objectMapper;

    /** QR → 회차·번호 미리보기. DB 에 쓰지 않는다. */
    public Preview preview(String qrText) {
        if (qrText == null || qrText.isBlank()) {
            return Preview.fail("QR 코드를 인식하지 못했습니다.");
        }
        if (!qrText.toLowerCase().contains("dhlottery.co.kr")) {
            return Preview.fail("동행복권 용지의 QR 코드가 아닙니다.");
        }
        if (!claude.hasApiKey()) {
            return Preview.fail("서버에 AI 키가 설정되지 않아 연금복권 QR 을 읽을 수 없습니다.");
        }
        // 형식 확인용: 직접 해석기를 만들 때 참고할 실제 QR 문자열.
        log.info("연금복권 QR 원문: {}", qrText);
        try {
            String raw = claude.complete(SYSTEM, PROMPT + fetchQrPage(qrText.trim()), 1024);
            if (raw == null) {
                return Preview.fail("AI 응답이 없습니다. 잠시 후 다시 시도해 주세요.");
            }
            log.info("Claude 연금복권 QR 응답: {}", raw);
            Parsed parsed = PensionQrResultParser.parse(objectMapper, raw);
            if (parsed == null) {
                return Preview.fail("연금복권 용지의 회차·번호를 찾지 못했습니다.");
            }
            List<Item> items = parsed.tickets().stream()
                    .map(t -> new Item(t.jo(), t.number(), isDuplicate(parsed.round(), t.jo(), t.number())))
                    .toList();
            long dup = items.stream().filter(Item::duplicate).count();
            String msg = dup == items.size() ? "이미 등록된 용지입니다."
                    : dup > 0 ? items.size() + "줄 중 " + dup + "줄은 이미 등록돼 있습니다."
                    : items.size() + "줄을 찾았습니다.";
            return new Preview(true, msg, parsed.round(), items);
        } catch (Exception e) {
            log.error("연금복권 QR 미리보기 실패", e);
            return Preview.fail("처리 실패: " + e.getMessage());
        }
    }

    /** 미리보기에서 확인한 줄을 저장한다. 같은 회차·조·번호는 건너뛴다. */
    @Transactional(transactionManager = "lottoTransactionManager")
    public PensionTicketResponse register(RegisterRequest req) {
        List<Item> valid = req == null ? List.of() : PensionQrResultParser.validItems(req.tickets());
        if (req == null || req.round() == null || req.round() <= 0 || valid.isEmpty()) {
            return PensionTicketResponse.builder().success(false)
                    .message("회차와 조·6자리 번호가 필요합니다.").build();
        }
        List<PensionTicketDto> saved = new ArrayList<>();
        int duplicates = 0;
        for (Item it : valid) {
            if (isDuplicate(req.round(), it.jo(), it.number())) {
                duplicates++;
                continue;
            }
            int[] d = PensionQrResultParser.digits(it.number());
            PensionTicketEntity e = PensionTicketEntity.builder()
                    .round(req.round()).jo(it.jo())
                    .n1(d[0]).n2(d[1]).n3(d[2]).n4(d[3]).n5(d[4]).n6(d[5])
                    .source("QR")
                    .purchasedAt(LocalDate.now())
                    .build();
            saved.add(PensionTicketDto.from(repo.save(e)));
        }
        String msg = saved.isEmpty() ? "이미 등록된 용지입니다."
                : saved.size() + "줄 저장 완료" + (duplicates > 0 ? " (중복 " + duplicates + "줄 제외)" : "");
        return PensionTicketResponse.builder().success(true).message(msg)
                .tickets(saved).savedCount(saved.size()).duplicateCount(duplicates).build();
    }

    private boolean isDuplicate(int round, int jo, String number) {
        int[] d = PensionQrResultParser.digits(number);
        return repo.findDuplicate(round, d[0], d[1], d[2], d[3], d[4], d[5], jo).isPresent();
    }

    /** QR 의 동행복권 확인 URL 을 모바일 UA 로 받아온다(로또 QR 폴백과 같은 방식). */
    private String fetchQrPage(String url) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("User-Agent", "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
        String body = new RestTemplate()
                .exchange(url, HttpMethod.GET, new HttpEntity<>(headers), String.class).getBody();
        if (body == null) body = "";
        return body.length() > 20_000 ? body.substring(0, 20_000) : body;
    }
}
