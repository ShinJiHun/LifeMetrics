package com.lifemetrics.backend.lotto.util;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 로또 6/45 용지 QR 해석.
 *
 * <p>QR 내용은 {@code http://m.dhlottery.co.kr/?v=1201q031014223541m071219283340...1234567890} 형태.
 * {@code v} = 회차 4자리 + 게임마다 [구분문자 1개 + 2자리×6] (구분: q=자동, m=수동, s=반자동 등)
 * + 끝에 용지 고유번호. 네트워크/AI 없이 바로 해석된다.
 */
public final class LottoQrParser {

    private LottoQrParser() {}

    private static final Pattern GAME = Pattern.compile("([a-zA-Z])(\\d{12})");

    public record Parsed(int round, List<int[]> games) {}

    /** 해석 실패 시 null. */
    public static Parsed parse(String qrText) {
        String v = extractV(qrText);
        if (v == null || v.length() < 4 + 13) return null;

        int round;
        try {
            round = Integer.parseInt(v.substring(0, 4));
        } catch (NumberFormatException e) {
            return null;
        }
        if (round <= 0) return null;

        List<int[]> games = new ArrayList<>();
        Matcher m = GAME.matcher(v);
        int pos = 4;
        while (games.size() < 5 && m.find(pos) && m.start() == pos) {
            int[] nums = toNumbers(m.group(2));
            if (nums == null) return null;
            games.add(nums);
            pos = m.end();
        }
        return games.isEmpty() ? null : new Parsed(round, games);
    }

    private static String extractV(String qrText) {
        if (qrText == null) return null;
        String query;
        try {
            query = URI.create(qrText.trim()).getRawQuery();
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (query == null) return null;
        for (String kv : query.split("&")) {
            if (kv.startsWith("v=")) return kv.substring(2);
        }
        return null;
    }

    private static int[] toNumbers(String digits12) {
        int[] nums = new int[6];
        for (int i = 0; i < 6; i++) {
            int n = Integer.parseInt(digits12.substring(i * 2, i * 2 + 2));
            if (n < 1 || n > 45) return null;
            nums[i] = n;
        }
        if (Arrays.stream(nums).distinct().count() != 6) return null;
        return nums;
    }
}
