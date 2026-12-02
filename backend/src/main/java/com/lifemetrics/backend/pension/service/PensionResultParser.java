package com.lifemetrics.backend.pension.service;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 동행복권 연금복권720+ 결과 HTML 파서 (네트워크 없이 테스트할 수 있게 분리).
 *
 * <ul>
 *   <li>{@link #parseResultSlides}: 새 결과 페이지 {@code /pt720/result} 의 {@code div.swiper-slide}
 *       — {@code span.psltEpsd}(“330회차”), {@code div.result-wfBall} 두 개(1등: {@code span.pension-jo}“4조”+숫자 6개, 보너스: 숫자 6개).
 *       data_pipeline(Playwright) 이 읽는 구조와 같다.</li>
 *   <li>{@link #parseGameResultPage}: 회차 지정 페이지 {@code /gameResult.do?method=win720&Round=N}
 *       — {@code .win_result .win_num_wrap} 두 개(1등: 조+숫자 6개, 보너스: 끝 6개).</li>
 * </ul>
 */
public final class PensionResultParser {

    private static final Pattern FIRST_INT = Pattern.compile("(\\d+)");

    private PensionResultParser() {
    }

    /** 한 회차 결과. winningNumbers 는 DB 저장 형식(조 1자리 + 번호 6자리, 예 "4395821"). */
    public record ParsedRound(int round, int jo, String numbers, String bonus) {
        public String winningNumbers() {
            return jo + numbers;
        }
    }

    /** /pt720/result 의 슬라이드들을 읽는다. 읽을 수 없는 슬라이드는 건너뛴다. */
    public static List<ParsedRound> parseResultSlides(Document doc) {
        List<ParsedRound> out = new ArrayList<>();
        for (Element slide : doc.select("div.swiper-slide")) {
            ParsedRound r = parseSlide(slide);
            if (r != null && out.stream().noneMatch(o -> o.round() == r.round())) {
                out.add(r);
            }
        }
        return out;
    }

    static ParsedRound parseSlide(Element slide) {
        Element epsd = slide.selectFirst("span.psltEpsd");
        Integer round = epsd == null ? null : firstInt(epsd.text());
        Elements balls = slide.select("div.result-wfBall");
        if (round == null || balls.size() < 2) return null;

        Element first = balls.get(0);
        Element joElem = first.selectFirst(".pension-jo");
        Integer jo = joElem == null ? null : firstInt(joElem.text());
        List<String> digits = leafDigits(first, joElem);
        if (jo == null && digits.size() == 7) {
            jo = Integer.parseInt(digits.remove(0));
        }
        List<String> bonus = leafDigits(balls.get(1), null);
        return build(round, jo, digits, bonus);
    }

    /**
     * /gameResult.do?method=win720&Round=N 페이지를 읽는다.
     * 페이지에 회차가 적혀 있으면 expectedRound 와 맞는지 확인한다(없는 회차를 요청하면 최신 회차를 보여 주는 경우 대비).
     */
    public static ParsedRound parseGameResultPage(Document doc, int expectedRound) {
        Element shown = doc.selectFirst(".win_result h4 strong, .win_result h4");
        if (shown != null) {
            Integer r = firstInt(shown.text());
            if (r != null && r != expectedRound) return null;
        }
        Elements wraps = doc.select(".win_result .win_num_wrap");
        if (wraps.size() < 2) return null;
        List<String> first = digitTexts(wraps.get(0).select(".num span"));
        if (first.size() != 7) return null;
        int jo = Integer.parseInt(first.remove(0));
        List<String> bonus = digitTexts(wraps.get(1).select(".num span"));
        return build(expectedRound, jo, first, bonus);
    }

    private static ParsedRound build(Integer round, Integer jo, List<String> numbers, List<String> bonus) {
        if (round == null || round < 1 || jo == null || jo < 1 || jo > 5) return null;
        if (numbers.size() != 6 || bonus.size() < 6) return null;
        String b = String.join("", bonus.subList(bonus.size() - 6, bonus.size()));
        return new ParsedRound(round, jo, String.join("", numbers), b);
    }

    /** 자식 요소가 없는 요소 중 텍스트가 숫자 한 자리인 것들 (exclude 와 그 하위는 제외). */
    private static List<String> leafDigits(Element root, Element exclude) {
        List<String> out = new ArrayList<>();
        for (Element e : root.getAllElements()) {
            if (e == root || !e.children().isEmpty()) continue;
            if (exclude != null && (e == exclude || e.parents().contains(exclude))) continue;
            String t = e.text().trim();
            if (t.matches("\\d")) out.add(t);
        }
        return out;
    }

    private static List<String> digitTexts(Elements spans) {
        List<String> out = new ArrayList<>();
        for (Element s : spans) {
            String t = s.text().trim();
            if (t.matches("\\d")) out.add(t);
        }
        return out;
    }

    private static Integer firstInt(String text) {
        if (text == null) return null;
        Matcher m = FIRST_INT.matcher(text);
        return m.find() ? Integer.valueOf(m.group(1)) : null;
    }
}
