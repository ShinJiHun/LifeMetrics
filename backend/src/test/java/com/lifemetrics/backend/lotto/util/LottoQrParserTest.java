package com.lifemetrics.backend.lotto.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LottoQrParserTest {

    @Test
    void parsesRoundAndGames() {
        var p = LottoQrParser.parse(
                "http://m.dhlottery.co.kr/?v=1201q031014223541m071219283340s0102030405061234567890");
        assertThat(p).isNotNull();
        assertThat(p.round()).isEqualTo(1201);
        assertThat(p.games()).hasSize(3);
        assertThat(p.games().get(0)).containsExactly(3, 10, 14, 22, 35, 41);
        assertThat(p.games().get(1)).containsExactly(7, 12, 19, 28, 33, 40);
        assertThat(p.games().get(2)).containsExactly(1, 2, 3, 4, 5, 6);
    }

    @Test
    void rejectsInvalid() {
        assertThat(LottoQrParser.parse("https://example.com")).isNull();
        assertThat(LottoQrParser.parse("http://m.dhlottery.co.kr/?v=1201")).isNull();
        // 46 은 범위 밖
        assertThat(LottoQrParser.parse("http://m.dhlottery.co.kr/?v=1201q031014223546")).isNull();
        // 중복 번호
        assertThat(LottoQrParser.parse("http://m.dhlottery.co.kr/?v=1201q030314223541")).isNull();
        assertThat(LottoQrParser.parse(null)).isNull();
    }
}
