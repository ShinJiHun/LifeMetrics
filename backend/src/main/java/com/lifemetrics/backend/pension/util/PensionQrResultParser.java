package com.lifemetrics.backend.pension.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lifemetrics.backend.pension.dto.PensionQrDtos.Item;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** 연금복권 QR 인식 결과(Claude JSON)·앱 입력을 검증해 (회차, 조·6자리 번호 목록)으로 바꾼다. 외부 호출 없음. */
public final class PensionQrResultParser {

    private static final Pattern SIX_DIGITS = Pattern.compile("\\d{6}");

    private PensionQrResultParser() {
    }

    public record Parsed(int round, List<Item> tickets) {
    }

    /** Claude 응답(코드블록·앞뒤 문장이 섞여도 됨)에서 회차·줄을 꺼낸다. 쓸 만한 게 없으면 null. */
    public static Parsed parse(ObjectMapper om, String raw) throws Exception {
        if (raw == null) return null;
        int s = raw.indexOf('{');
        int e = raw.lastIndexOf('}');
        if (s < 0 || e <= s) return null;
        JsonNode root = om.readTree(raw.substring(s, e + 1));
        if (!root.hasNonNull("round") || !root.get("round").canConvertToInt()) return null;
        int round = root.get("round").asInt();
        if (round <= 0) return null;
        List<Item> items = new ArrayList<>();
        JsonNode arr = root.get("tickets");
        if (arr != null && arr.isArray()) {
            for (JsonNode t : arr) {
                // 숫자로 오면 앞자리 0 이 빠질 수 있어 6자리로 채운다.
                JsonNode n = t.path("number");
                String num = n.isNumber() ? String.format("%06d", n.asInt()) : n.asText("").replaceAll("\\s", "");
                items.add(new Item(t.path("jo").asInt(0), num, false));
            }
        }
        List<Item> valid = validItems(items);
        return valid.isEmpty() ? null : new Parsed(round, valid);
    }

    /** 형식이 맞는 줄만(조 1~5, 6자리 숫자), 같은 (조, 번호)는 한 번만. duplicate 표시는 지운다. */
    public static List<Item> validItems(List<Item> items) {
        if (items == null) return List.of();
        Set<String> seen = new LinkedHashSet<>();
        List<Item> out = new ArrayList<>();
        for (Item it : items) {
            if (it == null || it.jo() < 1 || it.jo() > 5 || it.number() == null
                    || !SIX_DIGITS.matcher(it.number()).matches()) continue;
            if (seen.add(it.jo() + ":" + it.number())) out.add(new Item(it.jo(), it.number(), false));
        }
        return out;
    }

    /** "093734" → [0,9,3,7,3,4] */
    public static int[] digits(String number) {
        int[] d = new int[6];
        for (int i = 0; i < 6; i++) d[i] = number.charAt(i) - '0';
        return d;
    }
}
