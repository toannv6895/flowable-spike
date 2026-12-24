import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.expression.api.EvalContext;
import com.example.spike.expression.api.ExpressionException;
import com.example.spike.expression.domain.DefaultEvaluator;
import com.example.spike.expression.domain.DefaultExpressionParser;
import com.example.spike.expression.support.Json;

/**
 * QA cổng GĐ1 E2: chạy fuzz/corpus JSONL qua evaluator Java thật
 * (lát A), xuất JSONL {id,t,v,code?} cho fuzz_compare.py đối chiếu
 * oracle + phía TS. Scope decode cùng CorpusTest ($dec/$date/$ts,
 * list = tập con). Không phải code sản phẩm.
 *
 * Biên dịch/chạy trên EC2 sau khi module expression đã test-compile:
 *   javac -cp modules/platform/expression/target/classes:\
 *modules/platform/expression/target/test-classes \
 *     -d /tmp/qa-gd1 qa/gd1/JavaFuzzRunner.java
 *   java -cp /tmp/qa-gd1:modules/platform/expression/target/classes:\
 *modules/platform/expression/target/test-classes \
 *     JavaFuzzRunner qa/gd1/results/fuzz-10000.jsonl \
 *     > qa/gd1/results/fuzz-java.jsonl
 */
public final class JavaFuzzRunner {

    public static void main(String[] args) throws Exception {
        DefaultExpressionParser parser = new DefaultExpressionParser();
        DefaultEvaluator evaluator = new DefaultEvaluator();
        for (String line : Files.readAllLines(Path.of(args[0]))) {
            if (line.isBlank()) {
                continue;
            }
            Map<String, Object> testCase = Json.object(Json.parse(line));
            String id = (String) testCase.get("id");
            try {
                Object result = evaluator.evaluate(
                        parser.parse((String) testCase.get("custom")),
                        evalContext(Json.object(testCase.get("scope"))));
                System.out.println(encode(id, result));
            } catch (ExpressionException e) {
                System.out.println("{\"id\":\"" + id
                        + "\",\"t\":\"error\",\"code\":\"" + e.errorCode()
                        + "\",\"position\":" + e.position() + "}");
            } catch (RuntimeException e) {
                System.out.println("{\"id\":\"" + id
                        + "\",\"t\":\"error\",\"code\":null,\"message\":\""
                        + escape(String.valueOf(e.getMessage())) + "\"}");
            }
        }
    }

    private static String encode(String id, Object result) {
        if (result == null) {
            return "{\"id\":\"" + id + "\",\"t\":\"null\"}";
        }
        if (result instanceof BigDecimal dec) {
            return "{\"id\":\"" + id + "\",\"t\":\"dec\",\"v\":\""
                    + dec.toPlainString() + "\"}";
        }
        if (result instanceof Boolean bool) {
            return "{\"id\":\"" + id + "\",\"t\":\"bool\",\"v\":" + bool + "}";
        }
        if (result instanceof LocalDate date) {
            return "{\"id\":\"" + id + "\",\"t\":\"date\",\"v\":\""
                    + date + "\"}";
        }
        if (result instanceof Instant instant) {
            return "{\"id\":\"" + id + "\",\"t\":\"datetime\",\"v\":\""
                    + instant + "\"}";
        }
        return "{\"id\":\"" + id + "\",\"t\":\"str\",\"v\":\""
                + escape(String.valueOf(result)) + "\"}";
    }

    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r");
    }

    private static EvalContext evalContext(Map<String, Object> scope) {
        Map<String, Object> record = new LinkedHashMap<>();
        Map<String, Object> input = new LinkedHashMap<>();
        Map<String, List<Map<String, Object>>> children =
                new LinkedHashMap<>();
        String currentUser = null;
        Instant now = null;
        for (Map.Entry<String, Object> entry : scope.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            switch (key) {
                case "$record" -> record.putAll(decodeMap(Json.object(value)));
                case "$input" -> input.putAll(decodeMap(Json.object(value)));
                case "$currentUser" -> currentUser = (String) value;
                case "$now" -> now = (Instant) decode(value);
                default -> {
                    if (value instanceof List) {
                        children.put(key, decodeRows(Json.array(value)));
                        record.put(key, decode(value));
                    } else {
                        record.put(key, decode(value));
                    }
                }
            }
        }
        return new EvalContext(record, input, currentUser, now,
                ZoneId.of("Asia/Ho_Chi_Minh"), children);
    }

    private static Map<String, Object> decodeMap(Map<String, Object> map) {
        Map<String, Object> decoded = new LinkedHashMap<>();
        map.forEach((key, value) -> decoded.put(key, decode(value)));
        return decoded;
    }

    private static List<Map<String, Object>> decodeRows(List<Object> rows) {
        List<Map<String, Object>> decoded = new ArrayList<>();
        for (Object row : rows) {
            decoded.add(decodeMap(Json.object(row)));
        }
        return decoded;
    }

    private static Object decode(Object value) {
        if (value instanceof Map) {
            Map<String, Object> map = Json.object(value);
            if (map.containsKey("$dec")) {
                return new BigDecimal((String) map.get("$dec"));
            }
            if (map.containsKey("$date")) {
                return LocalDate.parse((String) map.get("$date"));
            }
            if (map.containsKey("$ts")) {
                return Instant.parse((String) map.get("$ts"));
            }
            return decodeMap(map);
        }
        if (value instanceof List) {
            List<Object> decoded = new ArrayList<>();
            for (Object item : Json.array(value)) {
                decoded.add(decode(item));
            }
            return decoded;
        }
        return value;
    }
}
