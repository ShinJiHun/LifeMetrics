package com.lifemetrics.backend.pension.util;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lifemetrics.backend.pension.dto.PensionQrDtos.Item;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PensionQrResultParserTest {

    private final ObjectMapper om = new ObjectMapper();

    @Test
    void parsesCodeBlockResponse() throws Exception {
        var p = PensionQrResultParser.parse(om, """
                ```json
                {"round": 290, "tickets": [{"jo": 3, "number": "093734"}, {"jo": 4, "number": "093734"}]}
                ```""");
        assertThat(p).isNotNull();
        assertThat(p.round()).isEqualTo(290);
        assertThat(p.tickets()).containsExactly(new Item(3, "093734", false), new Item(4, "093734", false));
    }

    @Test
    void padsNumericNumberAndDropsInvalid() throws Exception {
        var p = PensionQrResultParser.parse(om,
                "{\"round\": 12, \"tickets\": [{\"jo\": 1, \"number\": 93734}, {\"jo\": 7, \"number\": \"111111\"},"
                        + " {\"jo\": 2, \"number\": \"12345\"}, {\"jo\": 1, \"number\": \"093734\"}]}");
        assertThat(p).isNotNull();
        // 숫자 93734 → "093734", 조 7·5자리는 버리고, 같은 (조, 번호)는 한 번만
        assertThat(p.tickets()).containsExactly(new Item(1, "093734", false));
    }

    @Test
    void returnsNullWhenNotPension() throws Exception {
        assertThat(PensionQrResultParser.parse(om, "{\"round\": null, \"tickets\": []}")).isNull();
        assertThat(PensionQrResultParser.parse(om, "{\"round\": 10, \"tickets\": []}")).isNull();
        assertThat(PensionQrResultParser.parse(om, "모르겠습니다")).isNull();
    }

    @Test
    void validItemsFiltersAppInput() {
        var out = PensionQrResultParser.validItems(List.of(
                new Item(5, "000001", true), new Item(0, "123456", false), new Item(2, "12a456", false)));
        assertThat(out).containsExactly(new Item(5, "000001", false));
        assertThat(PensionQrResultParser.validItems(null)).isEmpty();
    }

    @Test
    void digitsKeepsLeadingZero() {
        assertThat(Arrays.stream(PensionQrResultParser.digits("093734")).boxed().toList())
                .containsExactly(0, 9, 3, 7, 3, 4);
    }
}
