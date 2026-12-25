package com.example.spike.report.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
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
 * caps. Fail-closed: dangerous keys, excess depth/rows/fields and
 * type conflicts are reported, never silently coerced or cut.
 */
public final class SampleJsonInference {

    public static final int MAX_DEPTH = 8;
    public static final int MAX_ROWS = 1_000;
    public static final int MAX_FIELDS = 200;
    public static final int MAX_KEY_LENGTH = 128;
    public static final int MAX_STRING_LENGTH = 10_000;

    private static final Set<String> DANGEROUS_KEYS =
            Set.of("__proto__", "constructor", "prototype");
    private static final Pattern ROWS_PATH = Pattern.compile(
            "^\\$(\\.[A-Za-z_][A-Za-z0-9_]{0,63})*(\\[\\*\\])?$");
    private static final Pattern FIELD_ID = Pattern.compile(
            "^[A-Za-z][A-Za-z0-9_]{0,63}$");
    private static final List<String> SENSITIVE_HINTS = List.of(
            "salary", "luong", "cccd", "cmnd", "password", "passwd",
            "token", "secret", "bank", "account_no", "mst", "tax_id",
            "phone", "email");

    /** One contract field: stable id, label, type and provenance paths. */
    public record ContractField(String fieldId, String label, String type,
                                boolean nullable, boolean conflict,
                                boolean sensitiveHint, String samplePath,
                                String sourcePath) {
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
        checkShape(sample, 0);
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
        Map<String, Accumulator> byPath = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            collect(row, "", 0, byPath, problems);
        }
        if (byPath.size() > MAX_FIELDS) {
            throw new SampleRefused("Dữ liệu mẫu vượt quá "
                    + MAX_FIELDS + " trường");
        }
        List<ContractField> fields = new ArrayList<>();
        Set<String> usedIds = new LinkedHashSet<>();
        for (Map.Entry<String, Accumulator> entry : byPath.entrySet()) {
            String path = entry.getKey();
            Accumulator acc = entry.getValue();
            String fieldId = uniqueFieldId(path, usedIds);
            boolean nullable = acc.nullable || acc.seen < rows.size();
            if (acc.conflict) {
                problems.add("Trường " + path
                        + " xung đột kiểu trong dữ liệu mẫu");
            }
            fields.add(new ContractField(fieldId, labelOf(path),
                    acc.type == null ? "STRING" : acc.type, nullable,
                    acc.conflict, sensitiveHint(path),
                    rowsPath + "." + path, null));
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
     * Flattens sample rows to contract field ids (nested objects join
     * with {@code __}); child arrays are dropped from the flat row —
     * they belong to a child dataset, flattening them would multiply
     * rows and corrupt totals.
     */
    public List<Map<String, Object>> flattenRows(
            List<Map<String, Object>> rows, Inference inference) {
        Set<String> ids = new LinkedHashSet<>();
        inference.fields().forEach(f -> ids.add(f.fieldId()));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> flat = new LinkedHashMap<>();
            flattenInto(row, "", flat);
            flat.keySet().retainAll(ids);
            out.add(flat);
        }
        return out;
    }

    private void collect(Map<String, Object> row, String prefix, int depth,
                         Map<String, Accumulator> byPath,
                         List<String> problems) {
        if (depth > MAX_DEPTH) {
            throw new SampleRefused(
                    "Dữ liệu mẫu lồng quá sâu (>" + MAX_DEPTH + ")");
        }
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            String key = entry.getKey();
            String path = prefix.isEmpty() ? key : prefix + "__" + key;
            Object value = entry.getValue();
            if (value instanceof Map<?, ?> nested) {
                collect(castMap(nested), path, depth + 1, byPath, problems);
            } else if (value instanceof List<?>) {
                Accumulator acc = byPath.computeIfAbsent(path,
                        k -> new Accumulator());
                acc.seen++;
                acc.type = merge(acc, "STRING", path, problems);
                if (!acc.childArrayWarned) {
                    acc.childArrayWarned = true;
                    problems.add("Trường " + path
                            + " là mảng con: cần dataset con riêng,"
                            + " không trải phẳng vào bảng chính");
                }
            } else {
                Accumulator acc = byPath.computeIfAbsent(path,
                        k -> new Accumulator());
                acc.seen++;
                if (value == null) {
                    acc.nullable = true;
                } else {
                    acc.type = merge(acc, typeOf(value), path, problems);
                }
            }
        }
    }

    private String merge(Accumulator acc, String next, String path,
                         List<String> problems) {
        if (acc.type == null) {
            return next;
        }
        if (acc.type.equals(next)) {
            return acc.type;
        }
        // Integer/decimal both arrive as NUMBER; money is a designer
        // confirmation, never inferred from magnitude.
        if (Set.of(acc.type, next).equals(Set.of("NUMBER", "MONEY"))) {
            return "MONEY";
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
        if (value instanceof LocalDateTime) {
            return "DATETIME";
        }
        String text = String.valueOf(value);
        // Numeric-looking strings (codes, phone, tax id) stay STRING.
        if (text.matches("\\d{4}-\\d{2}-\\d{2}")) {
            try {
                LocalDate.parse(text);
                return "DATE";
            } catch (RuntimeException ignored) {
                return "STRING";
            }
        }
        if (text.matches("\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}.*")) {
            return "DATETIME";
        }
        return "STRING";
    }

    private void checkShape(Object node, int depth) {
        if (depth > MAX_DEPTH) {
            throw new SampleRefused(
                    "Dữ liệu mẫu lồng quá sâu (>" + MAX_DEPTH + ")");
        }
        if (node instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                if (DANGEROUS_KEYS.contains(key)) {
                    throw new SampleRefused(
                            "Khoá dữ liệu mẫu không an toàn: " + key);
                }
                if (key.length() > MAX_KEY_LENGTH) {
                    throw new SampleRefused(
                            "Tên trường mẫu vượt quá " + MAX_KEY_LENGTH
                                    + " ký tự");
                }
                checkShape(entry.getValue(), depth + 1);
            }
        } else if (node instanceof List<?> list) {
            if (list.size() > MAX_ROWS * 10) {
                throw new SampleRefused("Dữ liệu mẫu quá lớn");
            }
            for (Object item : list) {
                checkShape(item, depth + 1);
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

    private void flattenInto(Map<String, Object> row, String prefix,
                             Map<String, Object> out) {
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            String path = prefix.isEmpty() ? entry.getKey()
                    : prefix + "__" + entry.getKey();
            if (entry.getValue() instanceof Map<?, ?> nested) {
                flattenInto(castMap(nested), path, out);
            } else if (!(entry.getValue() instanceof List<?>)) {
                out.put(path, entry.getValue());
            }
        }
    }

    private String uniqueFieldId(String path, Set<String> used) {
        String candidate = path.replaceAll("[^A-Za-z0-9_]", "_");
        if (!FIELD_ID.matcher(candidate).matches()) {
            candidate = "f_" + candidate;
            if (candidate.length() > 64) {
                candidate = candidate.substring(0, 64);
            }
        }
        String base = candidate;
        int suffix = 2;
        while (!used.add(candidate)) {
            candidate = base + "_" + suffix++;
        }
        return candidate;
    }

    private String labelOf(String path) {
        String last = path.contains("__")
                ? path.substring(path.lastIndexOf("__") + 2) : path;
        String spaced = last.replaceAll("([a-z0-9])([A-Z])", "$1 $2")
                .replace('_', ' ').trim();
        if (spaced.isEmpty()) {
            return path;
        }
        return Character.toUpperCase(spaced.charAt(0))
                + spaced.substring(1);
    }

    private boolean sensitiveHint(String path) {
        String lower = path.toLowerCase();
        return SENSITIVE_HINTS.stream().anyMatch(lower::contains);
    }

    private boolean typesCompatible(String sampleType, String sourceType) {
        if (sampleType.equals(sourceType)) {
            return true;
        }
        return Set.of(sampleType, sourceType)
                .equals(Set.of("NUMBER", "MONEY"));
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
    }
}
