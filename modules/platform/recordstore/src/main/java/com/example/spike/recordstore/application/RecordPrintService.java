package com.example.spike.recordstore.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.PrintRenderView;
import com.example.spike.recordstore.api.PrintTemplateDefinition;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Mẫu in một bản ghi (GĐ6 đội B, gd6-design §3.4): draft →
 * publish đóng băng hash; render đọc qua cổng READ theo hàng của
 * {@link RecordStore#get}/{@link RecordStore#children} tại thời
 * điểm in — trường ẩn vắng cả nhãn vì dữ liệu trả về đã mặt nạ
 * theo hàng, mẫu in không tự mở trường. PDF server không v1.
 */
@Service
@Profile("postgres")
public class RecordPrintService {

    private static final Logger LOG =
            LoggerFactory.getLogger(RecordPrintService.class);

    /** Lưu trữ mẫu in (V54), một draft + một published. */
    public interface PrintTemplateRepository {
        Optional<PrintTemplateDefinition> findDraft(String tenantId,
                                                    String key);

        Optional<PrintTemplateDefinition> findPublished(String tenantId,
                                                        String key);

        List<PrintTemplateDefinition> findCurrent(String tenantId);

        int maxVersion(String tenantId, String key);

        PrintTemplateDefinition upsertDraft(
                PrintTemplateDefinition draft, String actorId,
                Instant now);

        boolean markPublished(PrintTemplateDefinition published,
                              String actorId, Instant now);
    }

    private final PrintTemplateRepository repository;
    private final RecordStore store;
    private final ObjectMapper mapper = new ObjectMapper();

    public RecordPrintService(PrintTemplateRepository repository,
                              RecordStore store) {
        this.repository = repository;
        this.store = store;
    }

    public List<PrintTemplateDefinition> list(ActorContext actor) {
        return repository.findCurrent(actor.tenantId()).stream()
                .filter(def -> canSeeType(actor, def))
                .toList();
    }

    public PrintTemplateDefinition get(ActorContext actor, String key) {
        PrintTemplateDefinition def = repository
                .findDraft(actor.tenantId(), key)
                .or(() -> repository.findPublished(actor.tenantId(), key))
                .orElseThrow(() -> notFound());
        if (!canSeeType(actor, def)) {
            throw notFound();
        }
        return def;
    }

    /**
     * Draft/published tách riêng cho cài template (cùng package):
     * cài gói phải phân biệt published đúng nội dung (đã cài, giữ
     * nguyên draft đang soạn bản mới) với draft trùng mã khác nội
     * dung (xung đột, không ghi đè) — list/get gộp draft-trước
     * không đủ. Chỉ admin/designer như soạn/publish mẫu in.
     */
    Optional<PrintTemplateDefinition> draftOf(ActorContext actor,
                                   String key) {
        RecordReportService.requireDesigner(actor);
        return repository.findDraft(actor.tenantId(), key);
    }

    Optional<PrintTemplateDefinition> publishedOf(ActorContext actor,
                                       String key) {
        RecordReportService.requireDesigner(actor);
        return repository.findPublished(actor.tenantId(), key);
    }

    public PrintTemplateDefinition saveDraft(ActorContext actor,
                                             PrintTemplateDefinition draft) {
        RecordReportService.requireDesigner(actor);
        String key = RecordReportService.requireKey(
                draft == null ? null : draft.templateKey());
        int version = repository.findDraft(actor.tenantId(), key)
                .map(PrintTemplateDefinition::version)
                .orElseGet(() -> repository.maxVersion(actor.tenantId(),
                        key) + 1);
        PrintTemplateDefinition normalized = new PrintTemplateDefinition(
                actor.tenantId(), key, version,
                PrintTemplateDefinition.Status.DRAFT, draft.labels(),
                RecordReportService.trim(draft.typeKey()),
                RecordReportService.trim(draft.title()), draft.fields(),
                RecordReportService.trim(draft.childField()),
                draft.childFields(), draft.totalFields(), null);
        PrintTemplateDefinition saved = repository.upsertDraft(normalized,
                actor.userId(), Instant.now());
        LOG.info("audit record-print draft tenant={} actor={} key={}",
                actor.tenantId(), actor.userId(), key);
        return saved;
    }

    public List<String> validate(ActorContext actor, String key) {
        return issues(actor, requireDraft(actor, key));
    }

    public PrintTemplateDefinition publish(ActorContext actor,
                                           String key) {
        RecordReportService.requireDesigner(actor);
        PrintTemplateDefinition draft = requireDraft(actor, key);
        List<String> issues = issues(actor, draft);
        if (!issues.isEmpty()) {
            throw RecordReportService.invalid(
                    "Mẫu in chưa publish được: "
                            + String.join("; ", issues));
        }
        PrintTemplateDefinition published = new PrintTemplateDefinition(
                draft.tenantId(), draft.templateKey(), draft.version(),
                PrintTemplateDefinition.Status.PUBLISHED, draft.labels(),
                draft.typeKey(), draft.title(), draft.fields(),
                draft.childField(), draft.childFields(),
                draft.totalFields(), contentHash(draft));
        if (!repository.markPublished(published, actor.userId(),
                Instant.now())) {
            throw RecordReportService.invalid(
                    "Draft vừa bị publish bởi thao tác khác, nạp lại");
        }
        LOG.info("audit record-print publish tenant={} actor={} key={} "
                        + "version={}", actor.tenantId(), actor.userId(),
                key, published.version());
        return published;
    }

    /**
     * Dữ liệu in đã qua cổng: bản ghi ngoài phạm vi = 404 thống
     * nhất; trường không có trong dữ liệu mặt nạ theo hàng thì
     * vắng cả nhãn; reference hiện mã nghiệp vụ của đích nếu đọc
     * được, ngoài phạm vi hiện cờ ẩn, không UUID thô.
     */
    public PrintRenderView render(ActorContext actor, String key,
                                  String typeKey, UUID id) {
        PrintTemplateDefinition template = repository
                .findPublished(actor.tenantId(), key)
                .orElseThrow(() -> notFound());
        if (!template.typeKey().equals(typeKey)) {
            throw notFound();
        }
        RecordTypeDefinition definition = store.definition(actor, typeKey)
                .orElseThrow(() -> notFound());
        RecordView record = store.get(actor, typeKey, id)
                .orElseThrow(() -> new RecordStoreException(
                        ErrorCodes.NOT_FOUND, "Không tìm thấy bản ghi"));
        List<PrintRenderView.PrintField> fields = printFields(actor,
                definition, template.fields(), record.data());
        List<List<PrintRenderView.PrintField>> childRows = new ArrayList<>();
        List<PrintRenderView.PrintField> totals = new ArrayList<>();
        if (template.childField() != null) {
            FieldDef childDef = definition.field(template.childField());
            String childType = childDef == null || childDef.child() == null
                    ? null : childDef.child().childTypeKey();
            RecordTypeDefinition childDefinition = childType == null
                    ? null
                    : store.definition(actor, childType).orElse(null);
            // D3: đọc hết dòng con theo trang keyset trong trần
            // governor — một trang bị cắt từng in thiếu dòng và tổng
            // tiền nhỏ hơn thực tế. Vượt trần là lỗi rõ, không âm
            // thầm in dữ liệu thiếu.
            Map<String, BigDecimal> sums = new LinkedHashMap<>();
            String cursor = null;
            int fetched = 0;
            do {
                RecordPage children = store.children(actor, id,
                        template.childField(),
                        new RecordQuery(null, List.of(), cursor,
                                ReportLimits.MAX_PRINT_CHILD_ROWS,
                                null));
                if (children.totalCount()
                        > ReportLimits.MAX_PRINT_CHILD_ROWS) {
                    throw RecordReportService.invalid(
                            "Đơn có " + children.totalCount()
                                    + " dòng con, vượt trần in "
                                    + ReportLimits.MAX_PRINT_CHILD_ROWS
                                    + " dòng — không in bảng thiếu");
                }
                for (RecordView child : children.items()) {
                    childRows.add(printFields(actor, childDefinition,
                            template.childFields(), child.data()));
                    for (String totalField : template.totalFields()) {
                        BigDecimal value = decimal(
                                child.data().get(totalField));
                        if (value != null) {
                            sums.merge(totalField, value,
                                    BigDecimal::add);
                        }
                    }
                }
                fetched += children.items().size();
                cursor = children.nextCursor();
            } while (cursor != null && fetched < ReportLimits
                    .MAX_PRINT_CHILD_ROWS);
            for (String totalField : template.totalFields()) {
                if (!sums.containsKey(totalField)) {
                    continue;
                }
                FieldDef field = childDefinition == null ? null
                        : childDefinition.field(totalField);
                totals.add(new PrintRenderView.PrintField(totalField,
                        field == null ? Map.of("vi", totalField,
                                "en", totalField)
                                : field.safeLabels(),
                        sums.get(totalField).stripTrailingZeros()
                                .toPlainString()));
            }
        }
        LOG.info("audit record-print render tenant={} actor={} key={} "
                        + "type={}", actor.tenantId(), actor.userId(), key,
                typeKey);
        return new PrintRenderView(template.templateKey(),
                template.version(), typeKey,
                template.title() == null
                        ? label(template.labels(), template.templateKey())
                        : template.title(),
                record.status(), record.businessKey(), fields,
                template.childField(), childRows, totals, Instant.now());
    }

    private List<PrintRenderView.PrintField> printFields(
            ActorContext actor, RecordTypeDefinition definition,
            List<String> names, Map<String, Object> data) {
        List<PrintRenderView.PrintField> out = new ArrayList<>();
        if (data == null) {
            return out;
        }
        for (String name : names) {
            if (!data.containsKey(name)) {
                // Trường ẩn theo hàng vắng cả nhãn.
                continue;
            }
            FieldDef field = definition == null ? null
                    : definition.field(name);
            out.add(new PrintRenderView.PrintField(name,
                    field == null ? Map.of("vi", name, "en", name)
                            : field.safeLabels(),
                    displayValue(actor, field, data.get(name))));
        }
        return out;
    }

    private String displayValue(ActorContext actor, FieldDef field,
                                Object value) {
        if (value == null) {
            return "";
        }
        if (field != null
                && field.effectiveKind() == FieldKind.REFERENCE
                && field.reference() != null) {
            try {
                UUID targetId = UUID.fromString(value.toString());
                return store.get(actor,
                        field.reference().targetTypeKey(), targetId)
                        .map(target -> target.businessKey() == null
                                ? firstTextValue(target)
                                : target.businessKey())
                        .orElse("—");
            } catch (RuntimeException e) {
                return "—";
            }
        }
        if (value instanceof Boolean bool) {
            return bool ? "Có" : "Không";
        }
        if (value instanceof Map<?, ?> || value instanceof List<?>) {
            return "";
        }
        return value.toString();
    }

    private String firstTextValue(RecordView target) {
        return target.data().values().stream()
                .filter(v -> v instanceof String text
                        && !text.isBlank())
                .map(Object::toString)
                .findFirst()
                .orElse("—");
    }

    private List<String> issues(ActorContext actor,
                                PrintTemplateDefinition draft) {
        List<String> issues = new ArrayList<>();
        if (draft.typeKey() == null) {
            issues.add("Chưa chọn loại bản ghi");
            return issues;
        }
        Optional<RecordTypeDefinition> definition = store
                .definition(actor, draft.typeKey());
        if (definition.isEmpty()) {
            issues.add("Loại bản ghi không tồn tại hoặc ngoài phạm vi");
            return issues;
        }
        RecordTypeDefinition def = definition.get();
        if (draft.fields().isEmpty()) {
            issues.add("Mẫu in cần ít nhất một trường");
        }
        if (draft.fields().size() + draft.childFields().size()
                > ReportLimits.MAX_PRINT_FIELDS) {
            issues.add("Mẫu in tối đa " + ReportLimits.MAX_PRINT_FIELDS
                    + " trường");
        }
        for (String name : draft.fields()) {
            FieldDef field = def.field(name);
            if (field == null) {
                issues.add("Trường in không có trong loại bản ghi: "
                        + name);
            } else if (field.effectiveKind()
                    == FieldKind.CHILD_COLLECTION
                    || field.effectiveKind() == FieldKind.RELATION) {
                issues.add("Trường tập con/quan hệ không in dạng trường "
                        + "đơn: " + name);
            }
        }
        if (draft.childField() != null) {
            FieldDef child = def.field(draft.childField());
            if (child == null || child.effectiveKind()
                    != FieldKind.CHILD_COLLECTION
                    || child.child() == null) {
                issues.add("Bảng dòng con phải là trường tập dòng con");
            } else {
                Optional<RecordTypeDefinition> childDef = store
                        .definition(actor, child.child().childTypeKey());
                if (childDef.isEmpty()) {
                    issues.add("Loại dòng con ngoài phạm vi");
                } else {
                    for (String name : draft.childFields()) {
                        if (childDef.get().field(name) == null) {
                            issues.add("Trường dòng con không tồn tại: "
                                    + name);
                        }
                    }
                    for (String name : draft.totalFields()) {
                        FieldDef field = childDef.get().field(name);
                        if (field == null || field.sensitive()) {
                            issues.add("Trường tổng phải là trường số "
                                    + "không nhạy cảm của dòng con: "
                                    + name);
                        }
                    }
                }
            }
        }
        return issues;
    }

    private boolean canSeeType(ActorContext actor,
                               PrintTemplateDefinition def) {
        return RecordReportService.isDesigner(actor)
                || (def.typeKey() != null
                        && store.definition(actor, def.typeKey())
                                .isPresent());
    }

    private PrintTemplateDefinition requireDraft(ActorContext actor,
                                                 String key) {
        return repository.findDraft(actor.tenantId(), key)
                .orElseThrow(() -> RecordReportService.invalid(
                        "Không có bản nháp mẫu in để kiểm tra/publish"));
    }

    private String contentHash(PrintTemplateDefinition def) {
        try {
            Map<String, Object> content = mapper.convertValue(def,
                    new TypeReference<Map<String, Object>>() {
                    });
            content.remove("contentHash");
            content.remove("status");
            content.remove("version");
            content.remove("tenantId");
            byte[] json = mapper.writeValueAsBytes(sortDeep(content));
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256").digest(json));
        } catch (Exception e) {
            throw RecordReportService.invalid(
                    "Không đóng băng được nội dung mẫu in");
        }
    }

    private static Object sortDeep(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new java.util.TreeMap<>();
            map.forEach((k, v) -> sorted.put(String.valueOf(k),
                    sortDeep(v)));
            return sorted;
        }
        if (value instanceof List<?> list) {
            return list.stream()
                    .map(RecordPrintService::sortDeep).toList();
        }
        return value;
    }

    private static BigDecimal decimal(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return new BigDecimal(value.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String label(Map<String, String> labels,
                                String fallback) {
        String value = labels.get("vi");
        if (value == null || value.isBlank()) {
            value = labels.get("en");
        }
        return value == null || value.isBlank() ? fallback : value;
    }

    private static RecordStoreException notFound() {
        return new RecordStoreException(ErrorCodes.NOT_FOUND,
                "Không tìm thấy mẫu in");
    }
}
