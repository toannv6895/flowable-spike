package com.example.spike.dataobject.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Chuẩn hoá checksum + chuyển đổi number ↔ chuỗi thập phân (E5). */
class RecordDataConverterTest {

    private final RecordDataConverter converter = new RecordDataConverter();
    private final ObjectMapper mapper = new ObjectMapper();
    private final Set<String> numeric = Set.of("amount", "qty");

    @Test
    void numericFieldsBecomeDecimalStringsAndBack() throws Exception {
        JsonNode legacy = mapper.readTree(
                "{\"name\":\"A\",\"amount\":1.50,\"qty\":2,\"nested\":{\"x\":3.25}}");
        Map<String, Object> record = converter.toRecordData(legacy, numeric);
        assertThat(record.get("amount")).isEqualTo("1.5");
        assertThat(record.get("qty")).isEqualTo("2");
        assertThat(record.get("name")).isEqualTo("A");

        JsonNode back = converter.toLegacyData(record, numeric);
        assertThat(back.get("amount").isNumber()).isTrue();
        assertThat(back.get("amount").decimalValue())
                .isEqualByComparingTo("1.5");
        assertThat(back.get("nested").get("x").decimalValue())
                .isEqualByComparingTo("3.25");
    }

    @Test
    void checksumIgnoresKeyOrderAndNumberScaleButNotNullVsMissing()
            throws Exception {
        String a = converter.checksum(mapper.readTree(
                "{\"amount\":1.00,\"name\":\"A\"}"), numeric);
        String b = converter.checksum(mapper.readTree(
                "{\"name\":\"A\",\"amount\":1}"), numeric);
        String recordSide = converter.checksumOfRecord(
                Map.of("name", "A", "amount", "1.0"), numeric);
        assertThat(a).isEqualTo(b).isEqualTo(recordSide);

        String withNull = converter.checksum(mapper.readTree(
                "{\"name\":\"A\",\"amount\":null}"), numeric);
        String missing = converter.checksum(mapper.readTree(
                "{\"name\":\"A\"}"), numeric);
        assertThat(withNull).isNotEqualTo(missing);
    }

    @Test
    void transformationsAreCountedPerField() throws Exception {
        Map<String, Long> transformations = new java.util.LinkedHashMap<>();
        converter.countTransformations(mapper.readTree(
                "{\"amount\":10,\"qty\":\"3\"}"), numeric, transformations);
        assertThat(transformations)
                .containsEntry("numberToDecimalString:amount", 1L)
                .containsEntry("numericStringKept:qty", 1L);
    }
}
