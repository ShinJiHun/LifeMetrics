package com.lifemetrics.backend.ddareungi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Instant;
import java.util.Map;

/**
 * Strava API 읽기 전용 클라이언트.
 * 키는 data_pipeline/.env 의 STRAVA_CLIENT_ID / STRAVA_CLIENT_SECRET / STRAVA_REFRESH_TOKEN (컨테이너 env 로 들어와 있음).
 * access token 은 refresh token 으로 그때그때 받아 메모리에만 둔다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StravaClient {

    private static final String TOKEN_URL = "https://www.strava.com/oauth/token";
    private static final String API = "https://www.strava.com/api/v3";

    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate = new RestTemplate();

    @Value("${STRAVA_CLIENT_ID:}")
    private String clientId;
    @Value("${STRAVA_CLIENT_SECRET:}")
    private String clientSecret;
    @Value("${STRAVA_REFRESH_TOKEN:}")
    private String refreshTokenEnv;

    private String refreshToken;
    private String accessToken;
    private long expiresAt;

    public static class StravaException extends RuntimeException {
        public StravaException(String message) { super(message); }
    }

    public boolean configured() {
        return !clientId.isBlank() && !clientSecret.isBlank() && !refreshTokenEnv.isBlank();
    }

    private synchronized String token() {
        if (!configured()) throw new StravaException("Strava 키가 설정되지 않았습니다 (STRAVA_CLIENT_ID/SECRET/REFRESH_TOKEN)");
        if (accessToken != null && Instant.now().getEpochSecond() < expiresAt - 60) return accessToken;
        if (refreshToken == null) refreshToken = refreshTokenEnv;

        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("grant_type", "refresh_token");
        form.add("refresh_token", refreshToken);
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        try {
            JsonNode res = objectMapper.readTree(
                    restTemplate.postForObject(TOKEN_URL, new HttpEntity<>(form, h), String.class));
            accessToken = res.path("access_token").asText(null);
            expiresAt = res.path("expires_at").asLong(0);
            // Strava 가 refresh token 을 바꿔 주면 이 프로세스 동안은 새 것을 쓴다(.env 는 그대로)
            String newRefresh = res.path("refresh_token").asText(null);
            if (newRefresh != null && !newRefresh.isBlank()) refreshToken = newRefresh;
            if (accessToken == null) throw new StravaException("Strava 토큰 응답에 access_token 이 없습니다");
            return accessToken;
        } catch (HttpStatusCodeException e) {
            log.warn("Strava 토큰 갱신 실패 {}: {}", e.getStatusCode(), e.getResponseBodyAsString());
            throw new StravaException("Strava 토큰 갱신 실패 (HTTP " + e.getStatusCode().value() + ") — refresh token 확인 필요");
        } catch (StravaException e) {
            throw e;
        } catch (Exception e) {
            throw new StravaException("Strava 토큰 갱신 실패: " + e.getMessage());
        }
    }

    /** GET /api/v3{path}?params */
    public JsonNode get(String path, Map<String, ?> params) {
        UriComponentsBuilder b = UriComponentsBuilder.fromUriString(API + path);
        params.forEach(b::queryParam);
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(token());
        try {
            ResponseEntity<String> res = restTemplate.exchange(b.build().toUri(), HttpMethod.GET, new HttpEntity<>(h), String.class);
            return objectMapper.readTree(res.getBody());
        } catch (HttpStatusCodeException e) {
            int code = e.getStatusCode().value();
            log.warn("Strava GET {} 실패 {}: {}", path, code, e.getResponseBodyAsString());
            if (code == 401) throw new StravaException("Strava 권한 부족 (" + path + ") — 토큰 scope 에 activity:read_all 이 필요할 수 있습니다");
            if (code == 429) throw new StravaException("Strava 요청 한도 초과 — 15분 뒤 다시 시도해 주세요");
            throw new StravaException("Strava 호출 실패 " + path + " (HTTP " + code + ")");
        } catch (StravaException e) {
            throw e;
        } catch (Exception e) {
            throw new StravaException("Strava 응답 처리 실패: " + e.getMessage());
        }
    }
}
