package com.example.spike.report.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.ReportContentHash;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportFlowLayout;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Source tab backend (parity28-d D4): view/edit the canonical
 * definition as structured JSON text with line-precise parse
 * errors, validate before apply, and apply safely into the IR.
 * JRXML source stays a generated view: applying JRXML goes
 * through ReportJrxmlService fence (foreign = inventory/findings
 * only, H-2) and requires explicit overwrite confirmation when
 * the open report would be replaced (H-9). Permissions never
 * travel through source apply (same rule as JRXML import).
 */
public final class ReportSourceService {

    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();
    private final ReportJrxmlService jrxmlService =
            new ReportJrxmlService();
    private final ObjectMapper mapper = new ObjectMapper();

    public record SourceError(String code, String path,
                              String message, int line, int column) {
    }

    public record ValidateResult(boolean valid,
                                 List<SourceError> errors,
                                 Map<String, Object> definition,
                                 String contentHash) {
    }

    public record ApplyResult(Map<String, Object> definition,
                              String contentHash,
                              List<String> notes) {
    }

    /** Pretty canonical definition text for the Source tab. */
    public String definitionText(Map<String, Object> definition) {
        try {
            return mapper.writerWithDefaultPrettyPrinter()
                    .writeValueAsString(definition);
        } catch (JacksonException e) {
            throw new IllegalArgumentException(
                    "Không tạo được văn bản nguồn từ định nghĩa");
        }
    }

    /** Parse + validate definition source text; never mutates. */
    public ValidateResult validateDefinitionSource(String text) {
        if (text == null || text.isBlank()) {
            return new ValidateResult(false,
                    List.of(new SourceError("SOURCE_EMPTY", "$",
                            "Nguồn định nghĩa trống", 1, 1)),
                    null, null);
        }
        Map<String, Object> definition;
        try {
            definition = mapper.readValue(text,
                    new TypeReference<Map<String, Object>>() {
                    });
        } catch (JacksonException e) {
            int line = e.getLocation() == null ? 1
                    : e.getLocation().getLineNr();
            int column = e.getLocation() == null ? 1
                    : e.getLocation().getColumnNr();
            return new ValidateResult(false,
                    List.of(new SourceError("SOURCE_PARSE", "$",
                            "JSON không hợp lệ tại dòng " + line
                                    + ", cột " + column
                                    + ": kiểm tra dấu ngoặc, dấu phẩy"
                                    + " và chuỗi chưa đóng quanh vị trí này",
                            line, column)),
                    null, null);
        }
        if (definition == null) {
            return new ValidateResult(false,
                    List.of(new SourceError("SOURCE_EMPTY", "$",
                            "Nguồn định nghĩa trống", 1, 1)),
                    null, null);
        }
        Map<String, Object> cleaned = cleaned(definition);
        Map<String, Object> migrated =
                ReportFlowLayout.migrate(cleaned);
        // SPI elements expand for validation; registry refusal is
        // a source error, not a silent drop.
        Map<String, Object> expanded;
        try {
            expanded = ReportSpiRegistry.current()
                    .expand(migrated, null);
        } catch (IllegalArgumentException refused) {
            return new ValidateResult(false,
                    List.of(new SourceError("SOURCE_SPI", "$.bands",
                            refused.getMessage(), 1, 1)),
                    null, null);
        }
        List<SourceError> errors = new ArrayList<>();
        for (ReportValidationError error
                : validator.validate(expanded)) {
            errors.add(new SourceError(error.code(), error.path(),
                    error.message(),
                    lineOfPath(text, error.path()), 1));
        }
        boolean valid = errors.isEmpty();
        return new ValidateResult(valid, List.copyOf(errors),
                valid ? migrated : null,
                valid ? ReportContentHash.of(migrated) : null);
    }

    /**
     * Apply definition source. Overwrite guard (H-9): when the
     * caller supplies the hash of the currently open definition
     * and the applied content differs, explicit confirmation is
     * required.
     */
    public ApplyResult applyDefinitionSource(String text,
                                             String currentHash,
                                             boolean confirmOverwrite) {
        ValidateResult result = validateDefinitionSource(text);
        if (!result.valid()) {
            // Sanitized: first VN reason only, never the raw
            // error list (codes/paths) in a toast (QAD-D2).
            throw new IllegalArgumentException(
                    "Nguồn định nghĩa không hợp lệ: "
                            + result.errors().get(0).message());
        }
        List<String> notes = new ArrayList<>();
        if (currentHash != null && !currentHash.isBlank()
                && !currentHash.equals(result.contentHash())) {
            if (!confirmOverwrite) {
                throw new IllegalStateException(
                        "Áp dụng nguồn sẽ ghi đè định nghĩa đang mở;"
                                + " cần xác nhận ghi đè");
            }
            notes.add("Đã ghi đè định nghĩa đang mở theo xác nhận");
        }
        notes.add("Quyền (permissions) không đi qua nguồn;"
                + " quyền hiện tại được giữ nguyên");
        return new ApplyResult(result.definition(),
                result.contentHash(), List.copyOf(notes));
    }

    /**
     * Apply JRXML source through the fence. Foreign/hostile JRXML
     * returns findings and no definition (H-2: inventory visible,
     * never silent). Overwrite guard as above (H-9).
     */
    public ApplyResult applyJrxmlSource(String jrxml,
                                        String currentHash,
                                        boolean confirmOverwrite) {
        ReportJrxmlService.ImportResult imported =
                jrxmlService.importJrxml(jrxml);
        if (imported.definition() == null) {
            // First VN finding stays visible (H-2: foreign
            // JRXML refusal is never silent); the raw findings/
            // losses lists do not travel in the toast (QAD-D2).
            throw new IllegalArgumentException(
                    "JRXML không khôi phục được định nghĩa: "
                            + (imported.findings().isEmpty()
                                    ? "xem phần mất mát ở bản"
                                            + " xem trước nhập"
                                    : imported.findings().get(0)));
        }
        String hash = ReportContentHash.of(imported.definition());
        List<String> notes = new ArrayList<>(imported.losses());
        if (currentHash != null && !currentHash.isBlank()
                && !currentHash.equals(hash)) {
            if (!confirmOverwrite) {
                throw new IllegalStateException(
                        "Nhập JRXML sẽ ghi đè định nghĩa đang mở;"
                                + " cần xác nhận ghi đè");
            }
            notes.add("Đã ghi đè định nghĩa đang mở theo xác nhận");
        }
        return new ApplyResult(imported.definition(), hash,
                List.copyOf(notes));
    }

    private static Map<String, Object> cleaned(
            Map<String, Object> definition) {
        Map<String, Object> copy = new LinkedHashMap<>(definition);
        copy.remove("permissions");
        return copy;
    }

    /** Best-effort line for a JSON path like $.bands[0].elements. */
    static int lineOfPath(String text, String path) {
        if (text == null || path == null) {
            return 1;
        }
        String[] parts = path.replaceAll("\\[\\d+\\]", "")
                .split("\\.");
        String key = parts.length == 0 ? ""
                : parts[parts.length - 1];
        if (key.isBlank() || "$".equals(key)) {
            return 1;
        }
        String needle = "\"" + key + "\"";
        int index = text.indexOf(needle);
        if (index < 0) {
            return 1;
        }
        int line = 1;
        for (int i = 0; i < index; i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }
}
