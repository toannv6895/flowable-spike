package com.example.spike.dataobject.application;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Chuyển đổi dữ liệu instance giữa API cũ (JSON number) và record
 * core (decimal dạng chuỗi, gd1-design.md §5.1) + chuẩn hoá checksum
 * (cổng E5, G5.3). Một chỗ duy nhất chuyển đổi, adapter và công cụ
 * chuyển đổi dùng chung để checksum hai phía so được.
 *
 * <p>Quy tắc: chỉ trường cấp cao nhất có kiểu số trong dictionary
 * (integer/long/decimal/double/float) mới đổi number ↔ chuỗi thập
 * phân chính xác. Trường lạ và số lồng trong object/array đi nguyên
 * cấu trúc (số giữ BigDecimal/Long, không qua double). Chuỗi ở
 * trường số phía cũ không bị ép kiểu im lặng — dictionary validation
 * phân loại bẩn ở chạy khô; nếu lọt tới đây thì giữ nguyên chuỗi và
 * đọc ngược thành number là biến đổi đã ghi trong báo cáo chạy khô.
 *
 * <p>Chuẩn hoá checksum: khoá object sắp xếp, mảng giữ thứ tự, số
 * chuẩn hoá scale (1.00 ≡ 1 ≡ "1.0" ở trường số), null khác thiếu
 * trường, chuỗi escape JSON. Aggregate là SHA-256 trên các dòng
 * {@code legacyId:checksum} theo id tăng dần.
 */
@Component
public class RecordDataConverter {

    public static final Set<String> NUMERIC_TYPE_REFS = Set.of(
            "integer", "long", "decimal", "double", "float");

    private final ObjectMapper objectMapper = new ObjectMapper();

    /** API cũ → record: Map cho RecordCommands, số trường số thành chuỗi. */
    public Map<String, Object> toRecordData(JsonNode data, Set<String> numericFields) {
        Map<String, Object> result = new LinkedHashMap<>();
        data.properties().forEach(entry -> {
            JsonNode value = entry.getValue();
            if (numericFields.contains(entry.getKey()) && value.isNumber()) {
                result.put(entry.getKey(),
                        value.decimalValue().stripTrailingZeros().toPlainString());
            } else {
                result.put(entry.getKey(), jsonToObject(value));
            }
        });
        return result;
    }

    /** Record → API cũ: chuỗi ở trường số thành JSON number trở lại. */
    public JsonNode toLegacyData(Map<String, Object> data, Set<String> numericFields) {
        ObjectNode result = objectMapper.createObjectNode();
        if (data == null) {
            return result;
        }
        data.forEach((key, value) -> {
            if (numericFields.contains(key) && value instanceof String text
                    && isDecimal(text)) {
                result.set(key, objectMapper.getNodeFactory()
                        .numberNode(new BigDecimal(text)));
            } else {
                result.set(key, objectToJson(value));
            }
        });
        return result;
    }

    /** Đếm biến đổi number → chuỗi theo trường, cho báo cáo chạy khô. */
    public void countTransformations(JsonNode data, Set<String> numericFields,
                                     Map<String, Long> transformations) {
        data.properties().forEach(entry -> {
            if (!numericFields.contains(entry.getKey())) {
                return;
            }
            if (entry.getValue().isNumber()) {
                transformations.merge("numberToDecimalString:" + entry.getKey(),
                        1L, Long::sum);
            } else if (entry.getValue().isTextual()) {
                transformations.merge("numericStringKept:" + entry.getKey(),
                        1L, Long::sum);
            }
        });
    }

    public String checksum(JsonNode data, Set<String> numericFields) {
        return sha256(canonical(data, numericFields));
    }

    /** Checksum phía record: đưa về mặt API cũ rồi chuẩn hoá như cũ. */
    public String checksumOfRecord(Map<String, Object> data,
                                   Set<String> numericFields) {
        return checksum(toLegacyData(data, numericFields), numericFields);
    }

    public String canonical(JsonNode node, Set<String> numericFields) {
        StringBuilder out = new StringBuilder();
        writeCanonical(node, numericFields, out, true);
        return out.toString();
    }

    private void writeCanonical(JsonNode node, Set<String> numericFields,
                                StringBuilder out, boolean topLevel) {
        if (node == null || node.isNull()) {
            out.append("null");
        } else if (node.isObject()) {
            Map<String, JsonNode> sorted = new TreeMap<>();
            node.properties().forEach(e -> sorted.put(e.getKey(), e.getValue()));
            out.append('{');
            boolean first = true;
            for (Map.Entry<String, JsonNode> entry : sorted.entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                out.append(quote(entry.getKey())).append(':');
                JsonNode value = entry.getValue();
                if (topLevel && numericFields.contains(entry.getKey())
                        && value.isTextual() && isDecimal(value.asText())) {
                    out.append(normalizeNumber(new BigDecimal(value.asText())));
                } else {
                    writeCanonical(value, numericFields, out, false);
                }
            }
            out.append('}');
        } else if (node.isArray()) {
            out.append('[');
            boolean first = true;
            for (JsonNode item : node) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                writeCanonical(item, numericFields, out, false);
            }
            out.append(']');
        } else if (node.isNumber()) {
            out.append(normalizeNumber(node.decimalValue()));
        } else if (node.isBoolean()) {
            out.append(node.booleanValue());
        } else {
            out.append(quote(node.asText()));
        }
    }

    static String normalizeNumber(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.signum() == 0 ? "0" : stripped.toPlainString();
    }

    static boolean isDecimal(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        try {
            new BigDecimal(text.trim());
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private String quote(String text) {
        try {
            return objectMapper.writeValueAsString(text);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot quote canonical string", e);
        }
    }

    public static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** Cộng dồn checksum aggregate theo thứ tự id tăng dần. */
    public static final class ChecksumAccumulator {
        private final StringBuilder lines = new StringBuilder();
        private long count;

        public void add(long legacyId, String instanceChecksum) {
            lines.append(legacyId).append(':').append(instanceChecksum).append('\n');
            count++;
        }

        public long count() {
            return count;
        }

        public String aggregate() {
            return sha256(lines.toString());
        }
    }

    public Object jsonToObject(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isObject()) {
            Map<String, Object> map = new LinkedHashMap<>();
            node.properties().forEach(e -> map.put(e.getKey(), jsonToObject(e.getValue())));
            return map;
        }
        if (node.isArray()) {
            List<Object> list = new ArrayList<>();
            node.forEach(item -> list.add(jsonToObject(item)));
            return list;
        }
        if (node.isIntegralNumber()) {
            BigInteger big = node.bigIntegerValue();
            return big.bitLength() < 63 ? big.longValue() : big;
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        return node.asText();
    }

    public JsonNode objectToJson(Object value) {
        if (value == null) {
            return objectMapper.getNodeFactory().nullNode();
        }
        if (value instanceof JsonNode node) {
            return node;
        }
        if (value instanceof Map<?, ?> map) {
            ObjectNode node = objectMapper.createObjectNode();
            map.forEach((k, v) -> node.set(String.valueOf(k), objectToJson(v)));
            return node;
        }
        if (value instanceof List<?> list) {
            ArrayNode node = objectMapper.createArrayNode();
            list.forEach(item -> node.add(objectToJson(item)));
            return node;
        }
        if (value instanceof BigDecimal decimal) {
            return objectMapper.getNodeFactory().numberNode(decimal);
        }
        if (value instanceof BigInteger big) {
            return objectMapper.getNodeFactory().numberNode(big);
        }
        if (value instanceof Number number) {
            // Double/Float từ phía record chỉ đến từ trường lạ không
            // khai kiểu; giữ nguyên giá trị số, không bịa độ chính xác.
            return objectMapper.getNodeFactory()
                    .numberNode(new BigDecimal(number.toString()));
        }
        if (value instanceof Boolean bool) {
            return objectMapper.getNodeFactory().booleanNode(bool);
        }
        return objectMapper.getNodeFactory().textNode(String.valueOf(value));
    }
}
