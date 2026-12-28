package com.example.spike.report.domain;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Design-time sample JSON: restricted {@code rowsPath} resolution,
 * schema inference over every sample row and the dataset contract the
 * report binds to. Three concepts stay separate by construction:
 * sample data (this class, design-time only), the field contract
 * ({@link ContractField}) and the real server-side source, which the
 * render service resolves under tenant/RBAC. Nothing here fetches a
 * URL, runs a query or grants access to real data.
 *
 * <p>Input is already-parsed JSON (maps/lists/scalars) so the module
 * needs no JSON dependency; callers parse at the boundary with size
 * caps. Fail-closed: dangerous keys, excess depth/rows/fields/nodes
 * and type conflicts are reported, never silently coerced or cut.
 *
 * <p>Field identity is the segment list, not a joined string: a flat
 * key {@code "a__b"}, a nested {@code a.b} and keys with dots, spaces
 * or Unicode are three different fields and flatten to three
 * different contract ids. The joined {@code samplePath} is display
 * only. Column order is first-appearance order across all rows, so a
 * field that first appears in a late row is appended, never inserted
 * (stable order for dynamic columns built from the contract).
 */
public final class SampleJsonInference {

    public static final int MAX_DEPTH = 8;
    public static final int MAX_ROWS = 1_000;
    public static final int MAX_FIELDS = 200;
    public static final int MAX_KEY_LENGTH = 128;
    public static final int MAX_STRING_LENGTH = 10_000;
    public static final int MAX_NODES = 100_000;

    private static final Set<String> DANGEROUS_KEYS =
            Set.of("__proto__", "constructor", "prototype");
    private static final Pattern ROWS_PATH = Pattern.compile(
            "^\\$(\\.[A-Za-z_][A-Za-z0-9_]{0,63})*(\\[\\*\\])?$");
    private static final Pattern FIELD_ID = Pattern.compile(
            "^[A-Za-z][A-Za-z0-9_]{0,63}$");
    /** Whole-token hints after diacritic/camel normalisation, so
     *  {@code lương} and {@code luongNhanVien} match but
     *  {@code amstel} does not match {@code mst}. Hint only: real
     *  sensitivity comes from the server catalog, never the sample. */
    private static final Set<String> SENSITIVE_TOKENS = Set.of(
            "salary", "luong", "cccd", "cmnd", "password", "passwd",
            "token", "secret", "bank", "mst", "phone", "email",
            "account", "card");
    private static final List<List<String>> SENSITIVE_PHRASES = List.of(
            List.of("mat", "khau"), List.of("ngan", "hang"),
            List.of("tai", "khoan"), List.of("dien", "thoai"),
            List.of("so", "the"), List.of("tax", "id"));

    /** One contract field: stable id, label, type and provenance.
     *  {@code segments} is the exact key path; {@code samplePath} is
     *  its display form. */
    public record ContractField(String fieldId, String label, String type,
                                boolean nullable, boolean conflict,
                                boolean sensitiveHint, String samplePath,
                                String sourcePath, List<String> segments) {
    }

    /** Inference outcome: contract fields plus row count and problems. */
    public record Inference(String rowsPath, int rowCount,
                            List<ContractField> fields,
                            List<String> problems) {
    }

    /** Mapping state of one contract field against the real source. */
    public enum MappingState {
        MATCHED, UNMAPPED, MISSING_IN_SOURCE, TYPE_MISMATCH,
        SENSITIVE_MASKED
    }

    public record Mapping(String fieldId, String sourceKey,
                          MappingState state) {
    }

    /** Raised for a sample that must be refused outright. */
    public static final class SampleRefused extends RuntimeException {
        public SampleRefused(String message) {
            super(message);
        }
    }

    /**
     * Resolves a restricted rows path ({@code $}, {@code $.data},
     * {@code $.data[*]}, {@code $.invoice.lines[*]}). Filters, scripts,
     * recursive descent and indexes are refused: the path is chosen
     * from a tree picker, never typed as a query language.
     */
    public List<Map<String, Object>> resolveRows(Object sample,
                                                 String rowsPath) {
        if (rowsPath == null || !ROWS_PATH.matcher(rowsPath).matches()) {
            throw new SampleRefused(
                    "Đường dẫn dòng mẫu không hợp lệ: " + rowsPath);
        }
        checkShape(sample, 0, new int[1]);
        Object node = sample;
        String body = rowsPath.substring(1);
        if (body.endsWith("[*]")) {
            body = body.substring(0, body.length() - 3);
        }
        if (!body.isEmpty()) {
            for (String segment : body.substring(1).split("\\.")) {
                if (!(node instanceof Map<?, ?> map)
                        || !map.containsKey(segment)) {
                    throw new SampleRefused(
                            "Đường dẫn dòng mẫu không tồn tại: " + rowsPath);
                }
                node = map.get(segment);
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        if (node instanceof List<?> list) {
            if (list.size() > MAX_ROWS) {
                throw new SampleRefused("Dữ liệu mẫu vượt quá "
                        + MAX_ROWS + " dòng");
            }
            for (Object item : list) {
                if (!(item instanceof Map<?, ?>)) {
                    throw new SampleRefused(
                            "Dòng mẫu phải là đối tượng JSON");
                }
                rows.add(castMap(item));
            }
        } else if (node instanceof Map<?, ?> map) {
            rows.add(castMap(map));
        } else {
            throw new SampleRefused(
                    "Đường dẫn dòng mẫu phải trỏ tới mảng hoặc đối tượng");
        }
        return rows;
    }

    /** Infers the contract from every row at {@code rowsPath}. */
    public Inference infer(Object sample, String rowsPath) {
        List<Map<String, Object>> rows = resolveRows(sample, rowsPath);
        Map<List<String>, Accumulator> byPath = new LinkedHashMap<>();
        Set<List<String>> objectPaths = new HashSet<>();
        List<String> problems = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            collect(row, List.of(), 1, byPath, objectPaths, problems);
        }
        if (byPath.size() > MAX_FIELDS) {
            throw new SampleRefused("Dữ liệu mẫu vượt quá "
                    + MAX_FIELDS + " trường");
        }
        List<ContractField> fields = new ArrayList<>();
        Set<String> usedIds = new LinkedHashSet<>();
        for (Map.Entry<List<String>, Accumulator> entry
                : byPath.entrySet()) {
            List<String> segments = entry.getKey();
            Accumulator acc = entry.getValue();
            String fieldId = uniqueFieldId(segments, usedIds);
            boolean nullable = acc.nullable || acc.seen < rows.size();
            if (acc.conflict) {
                problems.add("Trường " + display(segments)
                        + " xung đột kiểu trong dữ liệu mẫu");
            }
            fields.add(new ContractField(fieldId, labelOf(segments),
                    acc.type == null ? "STRING" : acc.type, nullable,
                    acc.conflict, sensitiveHint(segments),
                    rowsPath + "." + display(segments), null,
                    List.copyOf(segments)));
        }
        if (rows.isEmpty()) {
            problems.add("Dữ liệu mẫu rỗng: chưa suy ra được trường nào");
        }
        return new Inference(rowsPath, rows.size(),
                List.copyOf(fields), List.copyOf(problems));
    }

    /**
     * Maps contract fields onto real source fields. Only exact
     * {@code fieldId == sourceKey} auto-matches; anything else needs an
     * explicit designer mapping, and a publish gate can refuse while
     * used fields stay unmapped/mismatched. Sample types never widen
     * access: a sensitive real field stays masked whatever the sample
     * suggested.
     */
    public List<Mapping> mapToSource(List<ContractField> contract,
                                     List<Map<String, Object>> sourceFields,
                                     Map<String, String> explicit) {
        Map<String, Map<String, Object>> byKey = new LinkedHashMap<>();
        for (Map<String, Object> field : sourceFields == null
                ? List.<Map<String, Object>>of() : sourceFields) {
            byKey.put(String.valueOf(field.get("key")), field);
        }
        List<Mapping> out = new ArrayList<>();
        for (ContractField field : contract) {
            String sourceKey = explicit == null ? null
                    : explicit.get(field.fieldId());
            if (sourceKey == null && byKey.containsKey(field.fieldId())) {
                sourceKey = field.fieldId();
            }
            if (sourceKey == null) {
                out.add(new Mapping(field.fieldId(), null,
                        MappingState.UNMAPPED));
                continue;
            }
            Map<String, Object> source = byKey.get(sourceKey);
            if (source == null) {
                out.add(new Mapping(field.fieldId(), sourceKey,
                        MappingState.MISSING_IN_SOURCE));
            } else if (Boolean.TRUE.equals(source.get("sensitive"))) {
                out.add(new Mapping(field.fieldId(), sourceKey,
                        MappingState.SENSITIVE_MASKED));
            } else if (!typesCompatible(field.type(),
                    String.valueOf(source.get("type")))) {
                out.add(new Mapping(field.fieldId(), sourceKey,
                        MappingState.TYPE_MISMATCH));
            } else {
                out.add(new Mapping(field.fieldId(), sourceKey,
                        MappingState.MATCHED));
            }
        }
        return out;
    }

    /** Dataset block for a sample-only definition (sourceType SAMPLE). */
    public Map<String, Object> sampleDataset(Inference inference) {
        List<Map<String, Object>> fields = new ArrayList<>();
        for (ContractField field : inference.fields()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("key", field.fieldId());
            entry.put("label", field.label());
            entry.put("type", field.type());
            entry.put("sensitive", field.sensitiveHint());
            fields.add(entry);
        }
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", "SAMPLE");
        dataset.put("sourceKey", "sample");
        dataset.put("maxRows", MAX_ROWS);
        dataset.put("fields", fields);
        return dataset;
    }

    /**
     * Flattens sample rows to contract field ids by exact segment
     * path, so Unicode/dot/space keys and normalize-collisions keep
     * their own values. Child arrays are dropped from the flat row —
     * they belong to a child dataset, flattening them would multiply
     * rows and corrupt totals. A path that is an object in one row
     * and a scalar in another keeps the scalar under its field id
     * (the contract flags the conflict); object children keep theirs.
     */
    public List<Map<String, Object>> flattenRows(
            List<Map<String, Object>> rows, Inference inference) {
        Map<List<String>, String> idBySegments = new LinkedHashMap<>();
        inference.fields().forEach(
                f -> idBySegments.put(f.segments(), f.fieldId()));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> flat = new LinkedHashMap<>();
            flattenInto(row, List.of(), idBySegments, flat);
            out.add(flat);
        }
        return out;
    }

    private void collect(Map<String, Object> row, List<String> prefix,
                         int depth,
                         Map<List<String>, Accumulator> byPath,
                         Set<List<String>> objectPaths,
                         List<String> problems) {
        if (depth > MAX_DEPTH) {
            throw new SampleRefused(
                    "Dữ liệu mẫu lồng quá sâu (>" + MAX_DEPTH + ")");
        }
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            List<String> path = appended(prefix, entry.getKey());
            Object value = entry.getValue();
            if (value instanceof Map<?, ?> nested) {
                Accumulator scalar = byPath.get(path);
                if (scalar != null) {
                    scalar.conflict = true;
                }
                objectPaths.add(path);
                if (nested.isEmpty()) {
                    Accumulator acc = byPath.computeIfAbsent(path,
                            k -> new Accumulator());
                    acc.seen++;
                    acc.nullable = true;
                    if (!acc.emptyWarned) {
                        acc.emptyWarned = true;
                        problems.add("Trường " + display(path)
                                + " là đối tượng rỗng trong dữ liệu mẫu");
                    }
                } else {
                    collect(castMap(nested), path, depth + 1, byPath,
                            objectPaths, problems);
                }
            } else if (value instanceof List<?> list) {
                Accumulator acc = byPath.computeIfAbsent(path,
                        k -> new Accumulator());
                acc.seen++;
                if (objectPaths.contains(path)) {
                    acc.conflict = true;
                }
                acc.type = merge(acc, "STRING");
                if (!acc.childArrayWarned) {
                    acc.childArrayWarned = true;
                    problems.add("Trường " + display(path)
                            + " là mảng con (" + arrayKind(list)
                            + "): cần dataset con riêng,"
                            + " không trải phẳng vào bảng chính");
                }
            } else {
                Accumulator acc = byPath.computeIfAbsent(path,
                        k -> new Accumulator());
                acc.seen++;
                if (objectPaths.contains(path)) {
                    acc.conflict = true;
                }
                if (value == null) {
                    acc.nullable = true;
                } else {
                    acc.type = merge(acc, typeOf(value));
                }
            }
        }
    }

    private static String arrayKind(List<?> list) {
        boolean scalar = false;
        boolean object = false;
        for (Object item : list) {
            if (item instanceof Map<?, ?> || item instanceof List<?>) {
                object = true;
            } else if (item != null) {
                scalar = true;
            }
        }
        if (scalar && object) {
            return "lẫn phần tử";
        }
        return object ? "đối tượng" : scalar ? "giá trị đơn" : "rỗng";
    }

    private String merge(Accumulator acc, String next) {
        if (acc.type == null) {
            return next;
        }
        if (acc.type.equals(next)) {
            return acc.type;
        }
        // Integer/decimal both arrive as NUMBER; money is a designer
        // confirmation, never inferred from magnitude. A date beside
        // a datetime widens to DATETIME instead of conflicting.
        if (Set.of(acc.type, next).equals(Set.of("NUMBER", "MONEY"))) {
            return "MONEY";
        }
        if (Set.of(acc.type, next).equals(Set.of("DATE", "DATETIME"))) {
            return "DATETIME";
        }
        acc.conflict = true;
        return acc.type;
    }

    private String typeOf(Object value) {
        if (value instanceof Boolean) {
            return "BOOLEAN";
        }
        if (value instanceof Number) {
            return "NUMBER";
        }
        if (value instanceof LocalDate) {
            return "DATE";
        }
        if (value instanceof LocalDateTime
                || value instanceof OffsetDateTime) {
            return "DATETIME";
        }
        String text = String.valueOf(value);
        // Numeric-looking strings (codes, phone, tax id) stay STRING.
        // Date/datetime hints must actually parse: 2026-13-45 and
        // 2026-01-01T99:99 stay STRING, never a phantom DATE column.
        if (text.matches("\\d{4}-\\d{2}-\\d{2}")) {
            try {
                LocalDate.parse(text);
                return "DATE";
            } catch (RuntimeException ignored) {
                return "STRING";
            }
        }
        if (text.matches("\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}.*")) {
            String iso = text.replace(' ', 'T');
            try {
                OffsetDateTime.parse(iso);
                return "DATETIME";
            } catch (RuntimeException ignored) {
                try {
                    LocalDateTime.parse(iso);
                    return "DATETIME";
                } catch (RuntimeException ignoredToo) {
                    return "STRING";
                }
            }
        }
        return "STRING";
    }

    /** Depth counts container nesting only; the node budget bounds
     *  total work even when rows x fields x string length multiply. */
    private void checkShape(Object node, int depth, int[] nodes) {
        if (++nodes[0] > MAX_NODES) {
            throw new SampleRefused(
                    "Dữ liệu mẫu quá lớn (>" + MAX_NODES + " nút)");
        }
        if (node instanceof Map<?, ?> map) {
            if (depth > MAX_DEPTH) {
                throw new SampleRefused(
                        "Dữ liệu mẫu lồng quá sâu (>" + MAX_DEPTH + ")");
            }
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                if (DANGEROUS_KEYS.contains(key)) {
                    throw new SampleRefused(
                            "Khoá dữ liệu mẫu không an toàn: " + key);
                }
                if (key.isBlank() || key.length() > MAX_KEY_LENGTH
                        || key.chars().anyMatch(
                                c -> c < 0x20 || c == 0x7f)) {
                    throw new SampleRefused(
                            "Tên trường mẫu không hợp lệ hoặc vượt quá "
                                    + MAX_KEY_LENGTH + " ký tự");
                }
                checkShape(entry.getValue(), depth + 1, nodes);
            }
        } else if (node instanceof List<?> list) {
            if (depth > MAX_DEPTH) {
                throw new SampleRefused(
                        "Dữ liệu mẫu lồng quá sâu (>" + MAX_DEPTH + ")");
            }
            if (list.size() > MAX_ROWS * 10) {
                throw new SampleRefused("Dữ liệu mẫu quá lớn");
            }
            for (Object item : list) {
                checkShape(item, depth + 1, nodes);
            }
        } else if (node instanceof String text
                && text.length() > MAX_STRING_LENGTH) {
            throw new SampleRefused("Chuỗi trong dữ liệu mẫu quá dài");
        } else if (node instanceof Number number) {
            try {
                new BigDecimal(number.toString());
            } catch (NumberFormatException e) {
                throw new SampleRefused(
                        "Số trong dữ liệu mẫu không hợp lệ");
            }
        }
    }

    private void flattenInto(Map<String, Object> row, List<String> prefix,
                             Map<List<String>, String> idBySegments,
                             Map<String, Object> out) {
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            List<String> path = appended(prefix, entry.getKey());
            if (entry.getValue() instanceof Map<?, ?> nested) {
                flattenInto(castMap(nested), path, idBySegments, out);
            } else if (!(entry.getValue() instanceof List<?>)) {
                String fieldId = idBySegments.get(path);
                if (fieldId != null) {
                    out.put(fieldId, entry.getValue());
                }
            }
        }
    }

    private String uniqueFieldId(List<String> segments, Set<String> used) {
        String candidate = String.join("__", segments)
                .replaceAll("[^A-Za-z0-9_]", "_");
        if (!FIELD_ID.matcher(candidate).matches()) {
            candidate = "f_" + candidate;
        }
        if (candidate.length() > 64) {
            // Hash the exact segment path so two long keys sharing a
            // 55-char prefix still get distinct, stable ids.
            String hash = Integer.toHexString(
                    String.join("\u001f", segments).hashCode());
            candidate = candidate.substring(0, 55) + "_" + hash;
        }
        String base = candidate;
        int suffix = 2;
        while (!used.add(candidate)) {
            String tail = "_" + suffix++;
            candidate = base.substring(0,
                    Math.min(base.length(), 64 - tail.length())) + tail;
        }
        return candidate;
    }

    private String labelOf(List<String> segments) {
        String last = segments.get(segments.size() - 1);
        String spaced = last.replaceAll("([a-z0-9])([A-Z])", "$1 $2")
                .replace('_', ' ').trim();
        if (spaced.isEmpty()) {
            return last;
        }
        return Character.toUpperCase(spaced.charAt(0))
                + spaced.substring(1);
    }

    private boolean sensitiveHint(List<String> segments) {
        List<String> tokens = new ArrayList<>();
        for (String segment : segments) {
            String plain = Normalizer.normalize(segment,
                    Normalizer.Form.NFD)
                    .replaceAll("\\p{M}+", "")
                    .replace('đ', 'd').replace('Đ', 'D')
                    .replaceAll("([a-z0-9])([A-Z])", "$1 $2")
                    .toLowerCase();
            for (String token : plain.split("[^a-z0-9]+")) {
                if (!token.isEmpty()) {
                    tokens.add(token);
                }
            }
        }
        // R8 mirror of the frontend: "so luong" is quantity,
        // not salary; luong elsewhere stays sensitive.
        for (int i = 0; i < tokens.size(); i++) {
            String token = tokens.get(i);
            if ("luong".equals(token) && i > 0
                    && "so".equals(tokens.get(i - 1))) {
                continue;
            }
            if (SENSITIVE_TOKENS.contains(token)) {
                return true;
            }
        }
        for (List<String> phrase : SENSITIVE_PHRASES) {
            for (int i = 0; i + phrase.size() <= tokens.size(); i++) {
                if (tokens.subList(i, i + phrase.size()).equals(phrase)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean typesCompatible(String sampleType, String sourceType) {
        if (sampleType.equals(sourceType)) {
            return true;
        }
        return Set.of(sampleType, sourceType)
                .equals(Set.of("NUMBER", "MONEY"))
                || Set.of(sampleType, sourceType)
                        .equals(Set.of("DATE", "DATETIME"));
    }

    private static List<String> appended(List<String> prefix, String key) {
        List<String> path = new ArrayList<>(prefix);
        path.add(key);
        return List.copyOf(path);
    }

    private static String display(List<String> segments) {
        return String.join(".", segments);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object value) {
        return (Map<String, Object>) value;
    }

    private static final class Accumulator {
        String type;
        int seen;
        boolean nullable;
        boolean conflict;
        boolean childArrayWarned;
        boolean emptyWarned;
    }
}
