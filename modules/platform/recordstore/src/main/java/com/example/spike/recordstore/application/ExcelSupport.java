package com.example.spike.recordstore.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.ExcelErrorCodes;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordExcelService.ExcelCellKind;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.domain.FieldTypes;
import com.example.spike.recordstore.domain.ProjectionPolicy;
import com.example.spike.recordstore.infrastructure.JdbcExcelJobRepository;

/**
 * Điểm chung của bề mặt Excel: nạp định nghĩa + chính sách chiếu
 * (taint sensitive), authorize qua cổng GĐ5 duy nhất, chọn cột
 * xuất/nhập theo quyền trường, nhãn VI/EN. Không đường nào ở đây
 * bỏ qua cổng; vắng cổng = đóng như xuất CSV GĐ5.
 */
final class ExcelSupport {

    static final String ADMIN_GROUP = "admin";
    /** Cột hệ thống luôn đứng đầu file xuất. */
    static final List<String> SYSTEM_EXPORT_COLUMNS =
            List.of("id", "status", "businessKey");
    /** Cột hệ thống được phép có trong file nhập. */
    static final Set<String> SYSTEM_IMPORT_COLUMNS =
            Set.of("businessKey", "externalId");
    /** Cột hệ thống bị bỏ qua khi nhập lại file đã xuất. */
    static final Set<String> IGNORED_IMPORT_COLUMNS =
            Set.of("id", "status", "createdAt", "updatedAt",
                    "createdBy", "updatedBy", "rowVersion");

    private final JdbcExcelJobRepository repository;
    private final DataAccessGate gate;

    ExcelSupport(JdbcExcelJobRepository repository,
                 DataAccessGate gate) {
        this.repository = repository;
        this.gate = gate;
    }

    JdbcExcelJobRepository repository() {
        return repository;
    }

    DataAccessGate gate() {
        if (gate == null) {
            throw new RecordStoreException(ErrorCodes.ACCESS_FORBIDDEN,
                    "Excel chưa được bật cho tenant này");
        }
        return gate;
    }

    boolean hasGate() {
        return gate != null;
    }

    static boolean isAdmin(ActorContext actor) {
        return actor.groups().contains(ADMIN_GROUP);
    }

    /** Định nghĩa + chính sách taint của một loại; thiếu = 404. */
    record TypeContext(RecordTypeDefinition definition,
                       ProjectionPolicy policy) {
    }

    TypeContext typeContext(ActorContext actor, String typeKey) {
        RecordTypeDefinition definition = repository
                .definition(actor.tenantId(), typeKey)
                .orElseThrow(() -> new RecordStoreException(
                        ErrorCodes.NOT_FOUND,
                        "Không tìm thấy loại bản ghi"));
        Map<String, RecordTypeDefinition> all = repository
                .definitions(actor.tenantId());
        ProjectionPolicy policy = ProjectionPolicy.of(definition,
                all::get);
        return new TypeContext(definition, policy);
    }

    CompiledAccess authorize(ActorContext actor,
                             RecordTypeDefinition definition,
                             Operation operation) {
        return gate().authorize(actor, definition, operation);
    }

    /**
     * Cột xuất hợp lệ: trường vô hướng/tham chiếu actor đọc đồng
     * nhất, không sensitive/taint, không tập con/quan hệ. Cột yêu
     * cầu ngoài tập này bị chối nêu cột (không oracle giá trị).
     */
    List<FieldDef> exportFields(TypeContext context,
                                CompiledAccess access,
                                List<String> requested) {
        List<FieldDef> allowed = new ArrayList<>();
        for (FieldDef field : context.definition().safeFields()) {
            if (isExportable(context, access, field)) {
                allowed.add(field);
            }
        }
        if (requested == null || requested.isEmpty()) {
            return allowed;
        }
        if (requested.size() > ExcelLimits.MAX_COLUMNS) {
            throw tooLarge("Số cột xuất quá "
                    + ExcelLimits.MAX_COLUMNS + " cột");
        }
        List<FieldDef> chosen = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String name : requested) {
            if (name == null || !seen.add(name)) {
                continue;
            }
            FieldDef field = context.definition().field(name);
            if (field == null || !isExportable(context, access, field)) {
                throw new RecordStoreException(
                        ExcelErrorCodes.COLUMN_NOT_ALLOWED,
                        "Cột " + name
                                + " không thuộc quyền xuất của bạn");
            }
            gate().assertFieldQueryable(access, name);
            chosen.add(field);
        }
        return chosen;
    }

    private boolean isExportable(TypeContext context,
                                 CompiledAccess access, FieldDef field) {
        if (field == null || field.name() == null
                || field.sensitive()
                || context.policy().isHidden(field.name())
                || access.hiddenFields().contains(field.name())
                || access.sensitiveFields().contains(field.name())) {
            return false;
        }
        if (field.effectiveKind() == FieldKind.CHILD_COLLECTION
                || field.effectiveKind() == FieldKind.RELATION) {
            return false;
        }
        return access.readableFieldsUniform().contains(field.name());
    }

    /**
     * Trường ghi được cho mẫu nhập/nhập: ghi đồng nhất theo cổng,
     * không hệ thống duy trì (computed/movement/rollup), không
     * sensitive/taint, không tập con/quan hệ.
     */
    List<FieldDef> writableFields(TypeContext context,
                                  CompiledAccess access) {
        List<FieldDef> out = new ArrayList<>();
        for (FieldDef field : context.definition().safeFields()) {
            if (isWritable(context, access, field)) {
                out.add(field);
            }
        }
        return out;
    }

    boolean isWritable(TypeContext context, CompiledAccess access,
                       FieldDef field) {
        if (field == null || field.name() == null
                || field.sensitive()
                || context.policy().isHidden(field.name())
                || field.systemMaintained()
                || field.effectiveKind() == FieldKind.CHILD_COLLECTION
                || field.effectiveKind() == FieldKind.RELATION
                || FieldTypes.storageKind(field)
                        == FieldTypes.StorageKind.OTHER) {
            return false;
        }
        return access.writableFieldsUniform().contains(field.name());
    }

    /** Nhãn hiển thị theo locale; thiếu nhãn thì tên trường. */
    static String label(FieldDef field, String locale) {
        Map<String, String> labels = field.safeLabels();
        String label = labels.get(locale);
        if (label == null || label.isBlank()) {
            label = labels.get("vi");
        }
        if (label == null || label.isBlank()) {
            label = labels.get("en");
        }
        return label == null || label.isBlank() ? field.name() : label;
    }

    static String typeLabel(RecordTypeDefinition definition,
                            String locale) {
        Map<String, String> labels = definition.safeLabels();
        String label = labels.get(locale);
        if (label == null || label.isBlank()) {
            label = labels.get("vi");
        }
        return label == null || label.isBlank() ? definition.typeKey()
                : label;
    }

    static ExcelCellKind cellKind(FieldDef field) {
        return switch (FieldTypes.storageKind(field)) {
            case NUMERIC -> ExcelCellKind.NUMBER;
            case BOOLEAN -> ExcelCellKind.BOOLEAN;
            case DATE -> ExcelCellKind.DATE;
            case TIMESTAMP -> ExcelCellKind.DATETIME;
            case TEXT, OTHER -> ExcelCellKind.TEXT;
        };
    }

    /** Tên kiểu hiển thị trong trang hướng dẫn mẫu nhập. */
    static String kindLabel(FieldDef field, String locale) {
        boolean en = "en".equals(locale);
        if (field.effectiveKind() == FieldKind.REFERENCE) {
            return en ? "Reference (code or id)"
                    : "Tham chiếu (mã hoặc id)";
        }
        return switch (FieldTypes.storageKind(field)) {
            case NUMERIC -> FieldTypes.isIntegral(field)
                    ? (en ? "Integer" : "Số nguyên")
                    : (en ? "Decimal" : "Số thập phân");
            case BOOLEAN -> en ? "Yes/No" : "Đúng/Sai";
            case DATE -> en ? "Date (yyyy-mm-dd)"
                    : "Ngày (yyyy-mm-dd)";
            case TIMESTAMP -> en ? "Date and time"
                    : "Ngày giờ";
            case TEXT, OTHER -> en ? "Text" : "Chữ";
        };
    }

    static String normalizeLocale(String locale) {
        return locale != null && locale.trim().toLowerCase(Locale.ROOT)
                .startsWith("en") ? "en" : "vi";
    }

    static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Khoá idempotency xác định cho một dòng nhập của một preview. */
    static UUID importClientId(UUID previewId, String sheet,
                               int rowNumber, String rowHash) {
        String seed = previewId + "|" + sheet + "|" + rowNumber + "|"
                + rowHash;
        return UUID.nameUUIDFromBytes(
                seed.getBytes(StandardCharsets.UTF_8));
    }

    static RecordStoreException tooLarge(String message) {
        return new RecordStoreException(ExcelErrorCodes.TOO_LARGE,
                message);
    }

    static RecordStoreException notFoundJob() {
        return new RecordStoreException(ExcelErrorCodes.JOB_NOT_FOUND,
                "Không tìm thấy job Excel");
    }
}
