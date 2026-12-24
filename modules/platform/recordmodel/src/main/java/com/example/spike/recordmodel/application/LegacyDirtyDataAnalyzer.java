package com.example.spike.recordmodel.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.recordmodel.api.DirtyDataAnalyzer;
import com.example.spike.recordmodel.api.DirtyDataReport;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.LegacyInstanceSample;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.domain.FieldTypes;
import org.springframework.stereotype.Component;

/**
 * Đếm bẩn dữ liệu cũ theo lớp lỗi của cổng E5 (§5.2b phản biện): sai
 * kiểu, thiếu bắt buộc, trùng khoá, reference hỏng, số dạng chuỗi,
 * ngày sai, enum lạ, trường lạ, pattern/giới hạn vi phạm, dòng con
 * còn lồng trong dữ liệu cha. Không ép kiểu im lặng, không dừng ở lỗi
 * đầu tiên, ví dụ có trần và không chứa giá trị gốc.
 */
@Component
public class LegacyDirtyDataAnalyzer implements DirtyDataAnalyzer {

    static final int MAX_EXAMPLES_PER_CLASS = 5;
    static final int MAX_EXAMPLES = 50;

    private static final Set<String> SYSTEM_FIELDS = Set.of(
            "id", "status", "tenantId", "typeKey", "typeVersion", "parentId",
            "lineNo", "businessKey", "externalId", "rowVersion", "createdAt",
            "createdBy", "updatedAt", "updatedBy", "deletedAt", "deletedBy",
            "source");

    @Override
    public DirtyDataReport analyze(RecordTypeDefinition definition,
                                   DataDictionaryDefinition dictionary,
                                   List<LegacyInstanceSample> samples,
                                   Map<String, Set<String>> knownReferenceIds) {
        List<LegacyInstanceSample> safeSamples = samples == null ? List.of() : samples;
        Map<String, Set<String>> knownIds =
                knownReferenceIds == null ? Map.of() : knownReferenceIds;
        Collector collector = new Collector();
        Set<String> dirtyRefs = new HashSet<>();
        for (LegacyInstanceSample sample : safeSamples) {
            long before = collector.totalIssues();
            analyzeSample(definition, dictionary, sample, knownIds, collector);
            if (collector.totalIssues() > before) {
                dirtyRefs.add(sample.ref());
            }
        }
        analyzeDuplicates(definition, safeSamples, collector, dirtyRefs);
        return new DirtyDataReport(definition.typeKey(), safeSamples.size(),
                dirtyRefs.size(), collector.counts(), collector.examples());
    }

    private void analyzeSample(RecordTypeDefinition definition,
                               DataDictionaryDefinition dictionary,
                               LegacyInstanceSample sample,
                               Map<String, Set<String>> knownIds,
                               Collector collector) {
        Map<String, Object> data = sample.data();
        for (FieldDef field : definition.safeFields()) {
            if (field == null || field.name() == null) {
                continue;
            }
            Object value = data.get(field.name());
            boolean present = data.containsKey(field.name()) && value != null;
            switch (field.effectiveKind()) {
                case CHILD_COLLECTION -> {
                    if (present) {
                        collector.add(sample.ref(), field.name(),
                                DirtyDataReport.IssueClass.CHILD_DATA_EMBEDDED,
                                "dòng con còn lồng trong dữ liệu cha, cần tách thành bản ghi con khi chuyển đổi");
                    }
                }
                case RELATION -> {
                    if (present) {
                        collector.add(sample.ref(), field.name(),
                                DirtyDataReport.IssueClass.CHILD_DATA_EMBEDDED,
                                "quan hệ còn nằm trong dữ liệu bản ghi, cần chuyển sang bảng quan hệ khi chuyển đổi");
                    }
                }
                case REFERENCE -> analyzeReference(field, sample, value, present,
                        knownIds, collector);
                case SCALAR -> analyzeScalar(definition, dictionary, field, sample,
                        value, present, collector);
            }
        }
        for (String key : data.keySet()) {
            if (!SYSTEM_FIELDS.contains(key) && definition.field(key) == null) {
                collector.add(sample.ref(), key,
                        DirtyDataReport.IssueClass.UNKNOWN_FIELD,
                        "trường không có trong định nghĩa, giữ nguyên khi chuyển đổi nhưng ẩn khỏi view");
            }
        }
    }

    private void analyzeReference(FieldDef field, LegacyInstanceSample sample,
                                  Object value, boolean present,
                                  Map<String, Set<String>> knownIds,
                                  Collector collector) {
        if (!present) {
            if (field.required()) {
                missingRequired(field, sample, collector);
            }
            return;
        }
        if (!(value instanceof String text) || !isUuid(text)) {
            collector.add(sample.ref(), field.name(),
                    DirtyDataReport.IssueClass.BROKEN_REFERENCE,
                    "reference phải là UUID dạng chuỗi, nhận " + typeName(value));
            return;
        }
        Set<String> known = knownIds.get(field.name());
        if (known != null && !known.contains(text)) {
            collector.add(sample.ref(), field.name(),
                    DirtyDataReport.IssueClass.BROKEN_REFERENCE,
                    "reference trỏ tới bản ghi không tồn tại trong tập đích đã biết");
        }
    }

    private void analyzeScalar(RecordTypeDefinition definition,
                               DataDictionaryDefinition dictionary,
                               FieldDef field, LegacyInstanceSample sample,
                               Object value, boolean present, Collector collector) {
        if (!present) {
            if (field.required() && !field.hasDefault() && !field.computed()) {
                missingRequired(field, sample, collector);
            }
            return;
        }
        if (field.computed()) {
            // Giá trị computed cũ sẽ bị server tính lại; không tính là bẩn.
            return;
        }
        checkValue(dictionary, field.typeRef(), field, sample.ref(), field.name(),
                value, collector);
        if (value instanceof String text && field.pattern() != null
                && !field.pattern().isBlank()
                && !Pattern.matches(field.pattern(), text)) {
            collector.add(sample.ref(), field.name(),
                    DirtyDataReport.IssueClass.INVALID_PATTERN,
                    "giá trị không khớp pattern của trường");
        }
        checkRange(field, sample, value, collector);
    }

    private void checkRange(FieldDef field, LegacyInstanceSample sample,
                            Object value, Collector collector) {
        BigDecimal number = asDecimal(value);
        if (number == null) {
            return;
        }
        BigDecimal min = parseDecimal(field.minValue());
        BigDecimal max = parseDecimal(field.maxValue());
        if (min != null && number.compareTo(min) < 0) {
            collector.add(sample.ref(), field.name(),
                    DirtyDataReport.IssueClass.OUT_OF_RANGE,
                    "giá trị nhỏ hơn minValue " + field.minValue());
        }
        if (max != null && number.compareTo(max) > 0) {
            collector.add(sample.ref(), field.name(),
                    DirtyDataReport.IssueClass.OUT_OF_RANGE,
                    "giá trị lớn hơn maxValue " + field.maxValue());
        }
    }

    /** Kiểm một giá trị theo typeRef dictionary, đệ quy object/array. */
    private void checkValue(DataDictionaryDefinition dictionary, String typeRef,
                            FieldDef field, String ref, String path,
                            Object value, Collector collector) {
        FieldTypes.Category category = FieldTypes.scalarCategory(typeRef, dictionary);
        switch (category) {
            case TEXT -> {
                if (!(value instanceof String)) {
                    wrongType(ref, path, "chuỗi", value, collector);
                }
            }
            case NUMERIC -> checkNumeric(typeRef, ref, path, value, collector);
            case BOOLEAN -> {
                if (!(value instanceof Boolean)) {
                    wrongType(ref, path, "boolean", value, collector);
                }
            }
            case DATE -> {
                if (!(value instanceof String text) || !isIsoDate(text)) {
                    collector.add(ref, path, DirtyDataReport.IssueClass.INVALID_DATE,
                            "cần ngày ISO, nhận " + typeName(value));
                }
            }
            case ENUM -> {
                DataDictionaryDefinition.TypeDef type =
                        dictionary == null ? null : dictionary.type(typeRef);
                if (!(value instanceof String text)) {
                    wrongType(ref, path, "enum dạng chuỗi", value, collector);
                } else if (type != null && type.enumValues() != null
                        && !type.enumValues().contains(text)) {
                    collector.add(ref, path, DirtyDataReport.IssueClass.UNKNOWN_ENUM,
                            "giá trị nằm ngoài danh sách enum của kiểu " + typeRef);
                }
            }
            case CONTENT -> {
                if (!(value instanceof Map<?, ?> map)
                        || (map.get("id") == null && map.get("name") == null)) {
                    wrongType(ref, path, "contentItem có id hoặc name", value, collector);
                }
            }
            case OBJECT -> checkObject(dictionary, typeRef, ref, path, value, collector);
            case ARRAY -> {
                DataDictionaryDefinition.TypeDef type =
                        dictionary == null ? null : dictionary.type(typeRef);
                if (!(value instanceof List<?> list)) {
                    wrongType(ref, path, "mảng", value, collector);
                } else if (type != null) {
                    for (int i = 0; i < list.size(); i++) {
                        Object item = list.get(i);
                        if (item != null) {
                            checkValue(dictionary, type.itemType(), field, ref,
                                    path + "[" + i + "]", item, collector);
                        }
                    }
                }
            }
            default -> collector.add(ref, path,
                    DirtyDataReport.IssueClass.WRONG_TYPE,
                    "kiểu " + typeRef + " không phân giải được trong dictionary");
        }
    }

    private void checkObject(DataDictionaryDefinition dictionary, String typeRef,
                             String ref, String path, Object value,
                             Collector collector) {
        if (!(value instanceof Map<?, ?> map)) {
            wrongType(ref, path, "object", value, collector);
            return;
        }
        DataDictionaryDefinition.TypeDef type =
                dictionary == null ? null : dictionary.type(typeRef);
        if (type == null) {
            return;
        }
        for (DataDictionaryDefinition.FieldDef nested : type.safeFields()) {
            Object nestedValue = map.get(nested.name());
            String nestedPath = path + "." + nested.name();
            if (nestedValue == null) {
                if (nested.required()) {
                    collector.add(ref, nestedPath,
                            DirtyDataReport.IssueClass.MISSING_REQUIRED,
                            "thiếu trường bắt buộc lồng trong object");
                }
                continue;
            }
            checkValue(dictionary, nested.typeRef(), null, ref, nestedPath,
                    nestedValue, collector);
        }
        for (Object key : map.keySet()) {
            String keyName = String.valueOf(key);
            boolean known = type.safeFields().stream()
                    .anyMatch(f -> keyName.equals(f.name()));
            if (!known) {
                collector.add(ref, path + "." + keyName,
                        DirtyDataReport.IssueClass.UNKNOWN_FIELD,
                        "trường lồng không có trong kiểu " + typeRef);
            }
        }
    }

    private void checkNumeric(String typeRef, String ref, String path,
                              Object value, Collector collector) {
        if (value instanceof Number number) {
            if (FieldTypes.isIntegralType(typeRef)
                    && asDecimal(number).stripTrailingZeros().scale() > 0) {
                wrongType(ref, path, "số nguyên", value, collector);
            }
            return;
        }
        if (value instanceof String text) {
            BigDecimal parsed = parseDecimal(text);
            if (parsed != null && (!FieldTypes.isIntegralType(typeRef)
                    || parsed.stripTrailingZeros().scale() <= 0)) {
                collector.add(ref, path,
                        DirtyDataReport.IssueClass.NUMERIC_AS_STRING,
                        "số đang lưu dạng chuỗi, cần quyết định chuyển đổi tường minh");
            } else {
                wrongType(ref, path, "số", value, collector);
            }
            return;
        }
        wrongType(ref, path, "số", value, collector);
    }

    private void analyzeDuplicates(RecordTypeDefinition definition,
                                   List<LegacyInstanceSample> samples,
                                   Collector collector, Set<String> dirtyRefs) {
        countDuplicates(samples, LegacyInstanceSample::businessKey, null,
                DirtyDataReport.IssueClass.DUPLICATE_BUSINESS_KEY,
                "business_key trùng giữa các bản ghi cũ", collector, dirtyRefs);
        countDuplicates(samples, LegacyInstanceSample::externalId, null,
                DirtyDataReport.IssueClass.DUPLICATE_EXTERNAL_ID,
                "external_id trùng giữa các bản ghi cũ", collector, dirtyRefs);
        for (FieldDef field : definition.safeFields()) {
            if (field == null || !field.unique() || field.computed()) {
                continue;
            }
            countDuplicates(samples,
                    sample -> {
                        Object value = sample.data().get(field.name());
                        return value == null ? null : String.valueOf(value);
                    },
                    field.name(),
                    DirtyDataReport.IssueClass.DUPLICATE_UNIQUE_FIELD,
                    "giá trị trường duy nhất " + field.name() + " trùng giữa các bản ghi cũ",
                    collector, dirtyRefs);
        }
    }

    private void countDuplicates(List<LegacyInstanceSample> samples,
                                 java.util.function.Function<LegacyInstanceSample, String> keyOf,
                                 String field, String issueClass, String detail,
                                 Collector collector, Set<String> dirtyRefs) {
        Map<String, List<String>> byKey = new HashMap<>();
        for (LegacyInstanceSample sample : samples) {
            String key = keyOf.apply(sample);
            if (key != null && !key.isBlank()) {
                byKey.computeIfAbsent(key, k -> new ArrayList<>()).add(sample.ref());
            }
        }
        byKey.values().stream()
                .filter(refs -> refs.size() > 1)
                .forEach(refs -> refs.forEach(ref -> {
                    collector.add(ref, field, issueClass, detail);
                    dirtyRefs.add(ref);
                }));
    }

    private void missingRequired(FieldDef field, LegacyInstanceSample sample,
                                 Collector collector) {
        collector.add(sample.ref(), field.name(),
                DirtyDataReport.IssueClass.MISSING_REQUIRED,
                "thiếu trường bắt buộc và không có mặc định/computed để lấp");
    }

    private void wrongType(String ref, String path, String expected,
                           Object value, Collector collector) {
        collector.add(ref, path, DirtyDataReport.IssueClass.WRONG_TYPE,
                "cần " + expected + ", nhận " + typeName(value));
    }

    private static String typeName(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof String) {
            return "chuỗi";
        }
        if (value instanceof Number) {
            return "số";
        }
        if (value instanceof Boolean) {
            return "boolean";
        }
        if (value instanceof Map) {
            return "object";
        }
        if (value instanceof List) {
            return "mảng";
        }
        return value.getClass().getSimpleName();
    }

    private static boolean isUuid(String text) {
        try {
            UUID.fromString(text.trim());
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean isIsoDate(String text) {
        String value = text.trim();
        try {
            LocalDate.parse(value);
            return true;
        } catch (DateTimeParseException ignored) {
            try {
                OffsetDateTime.parse(value);
                return true;
            } catch (DateTimeParseException e) {
                return false;
            }
        }
    }

    private static BigDecimal asDecimal(Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof Number number) {
            return parseDecimal(number.toString());
        }
        if (value instanceof String text) {
            return parseDecimal(text);
        }
        return null;
    }

    private static BigDecimal parseDecimal(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Gom đếm theo lớp + ví dụ có trần theo lớp và tổng. */
    private static final class Collector {
        private final Map<String, Long> counts = new LinkedHashMap<>();
        private final Map<String, Integer> examplesPerClass = new HashMap<>();
        private final List<DirtyDataReport.Example> examples = new ArrayList<>();
        private long total;

        void add(String ref, String field, String issueClass, String detail) {
            counts.merge(issueClass, 1L, Long::sum);
            total++;
            int perClass = examplesPerClass.getOrDefault(issueClass, 0);
            if (perClass < MAX_EXAMPLES_PER_CLASS && examples.size() < MAX_EXAMPLES) {
                examples.add(new DirtyDataReport.Example(ref, field, issueClass, detail));
                examplesPerClass.put(issueClass, perClass + 1);
            }
        }

        long totalIssues() {
            return total;
        }

        Map<String, Long> counts() {
            return counts;
        }

        List<DirtyDataReport.Example> examples() {
            return examples;
        }
    }
}
