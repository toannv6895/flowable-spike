package com.example.spike.recordstore.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.DataActionDefinition;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.RecordApprovalBinding;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.TemplateErrorCodes;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Nạp + kiểm tĩnh một gói template từ các file JSON của gói
 * (manifest/types/actions/grants/reports/print-templates/sample).
 * Kiểm ở đây là kiểm hình dạng gói (khoá duy nhất, tham chiếu nội
 * gói, trần governor); kiểm nghiệp vụ định nghĩa vẫn thuộc
 * validator + publish của GĐ1/GĐ2/GĐ5 khi cài — loader không cấp
 * đường tắt nào.
 *
 * <p>Trường trong {@code types.json} được phép lược thuộc tính mặc
 * định (required/unique/… = false, projectable = true) và biểu
 * thức viết dạng chuỗi; loader điền đủ hình dạng
 * {@link FieldDef} trước khi chuyển đổi.
 */
@Component
public class TemplatePackageLoader {

    public static final String MANIFEST = "template.json";
    public static final String TYPES = "types.json";
    public static final String ACTIONS = "actions.json";
    public static final String GRANTS = "grants.json";
    public static final String REPORTS = "reports.json";
    public static final String PRINT_TEMPLATES = "print-templates.json";
    public static final String SAMPLE = "sample.json";
    public static final String DEFINITIONS = "definitions.json";
    public static final String SURFACE_ACCESS =
            "surface-access.json";
    public static final String APPROVALS = "approvals.json";
    public static final String APP = "app.json";
    public static final String PERSONAS = "personas.json";
    public static final String MODELS = "models.json";

    /** Model type đóng gói được, theo thứ tự deploy app-package. */
    public static final List<String> MODEL_DEPLOY_ORDER = List.of(
            "dataDictionary", "dataObject", "masterData", "service",
            "notification", "sla", "query", "action",
            "dashboardComponent", "report", "dmn", "bpmn", "cmmn");

    /** Nguồn dữ liệu hệ thống cho field Trang mẫu (valueSource). */
    public static final Set<String> SYSTEM_SOURCES = Set.of(
            "currentUser", "currentCase", "currentTask", "orgUnit",
            "process", "document");

    /** Nguồn dữ liệu custom cho field Trang mẫu (valueSource). */
    public static final Set<String> CUSTOM_SOURCES = Set.of(
            "recordType", "dataObject", "dataDictionary",
            "masterData", "service");

    private final ObjectMapper mapper = new ObjectMapper();

    public TemplatePackage load(Map<String, String> files) {
        JsonNode manifest = read(files, MANIFEST, true);
        String key = text(manifest, "templateKey");
        int version = manifest.path("version").asInt(0);
        if (key == null || key.isBlank() || version < 1) {
            throw invalid("Manifest gói thiếu templateKey/version");
        }
        List<RecordTypeDefinition> types = types(files);
        List<DataActionDefinition> actions = convertList(files, ACTIONS,
                new TypeReference<List<DataActionDefinition>>() {
                });
        List<DataGrant> grants = convertList(files, GRANTS,
                new TypeReference<List<DataGrant>>() {
                });
        List<TemplatePackage.NamedDefinition> reports =
                convertList(files, REPORTS,
                        new TypeReference<
                                List<TemplatePackage.NamedDefinition>>() {
                        });
        List<TemplatePackage.NamedDefinition> prints =
                convertList(files, PRINT_TEMPLATES,
                        new TypeReference<
                                List<TemplatePackage.NamedDefinition>>() {
                        });
        List<TemplatePackage.SampleRow> sample = convertList(files,
                SAMPLE, new TypeReference<
                        List<TemplatePackage.SampleRow>>() {
                });
        List<TemplatePackage.ScreenDefinition> screens =
                screens(files);
        List<TemplatePackage.SurfaceAccess> surfaceAccess =
                convertList(files, SURFACE_ACCESS,
                        new TypeReference<
                                List<TemplatePackage.SurfaceAccess>>() {
                        });
        List<RecordApprovalBinding> approvals = convertList(files,
                APPROVALS, new TypeReference<
                        List<RecordApprovalBinding>>() {
                        });
        TemplatePackage pkg = new TemplatePackage(key, version,
                stringMap(manifest.get("labels")),
                stringMap(manifest.get("descriptions")),
                stringMap(manifest.get("domainLabels")),
                workspaceApp(manifest),
                topoSort(types), actions, grants, reports, prints,
                sample, screens, surfaceAccess, approvals,
                text(manifest, "kind"), dependencies(manifest, key),
                appShell(files),
                convertList(files, PERSONAS,
                        new TypeReference<
                                List<TemplatePackage.Persona>>() {
                        }),
                convertList(files, MODELS,
                        new TypeReference<
                                List<TemplatePackage.ModelDefinition>>() {
                        }));
        validate(pkg);
        return pkg;
    }

    /**
     * Workspace/app đích tuỳ chọn trong manifest: khai thì phải đủ
     * cả hai, mã đúng dạng mã Design và có nhãn hiển thị; khai
     * nửa vời là cấu hình chết, chặn ngay tại loader thay vì để
     * màn hình rơi vào app mặc định lúc cài.
     */
    private TemplatePackage.WorkspaceApp workspaceApp(
            JsonNode manifest) {
        JsonNode workspace = manifest.get("workspace");
        JsonNode app = manifest.get("app");
        boolean hasWorkspace = workspace != null
                && !workspace.isNull();
        boolean hasApp = app != null && !app.isNull();
        if (!hasWorkspace && !hasApp) {
            return null;
        }
        if (!hasWorkspace || !hasApp || !workspace.isObject()
                || !app.isObject()) {
            throw invalid("Manifest khai workspace/app phải đủ "
                    + "cả hai dạng object");
        }
        String workspaceKey = text(workspace, "key");
        String appKey = text(app, "key");
        if (!validDesignKey(workspaceKey)
                || !validDesignKey(appKey)) {
            throw invalid("Mã workspace/app trong manifest phải "
                    + "dạng [A-Za-z][A-Za-z0-9_-]*, tối đa 64 ký tự");
        }
        Map<String, String> workspaceLabels =
                stringMap(workspace.get("labels"));
        Map<String, String> appLabels =
                stringMap(app.get("labels"));
        if (workspaceLabels.isEmpty() || appLabels.isEmpty()) {
            throw invalid("Workspace/app trong manifest thiếu "
                    + "labels hiển thị");
        }
        return new TemplatePackage.WorkspaceApp(workspaceKey,
                workspaceLabels, appKey, appLabels);
    }

    /**
     * Phụ thuộc gói tuỳ chọn trong manifest: khai thì mỗi mục phải
     * có mã gói hợp lệ, version tối thiểu >= 1, không tự phụ thuộc,
     * không trùng. Khai nửa vời là cấu hình chết, chặn tại loader.
     */
    private List<TemplatePackage.Dependency> dependencies(
            JsonNode manifest, String ownKey) {
        JsonNode node = manifest.get("dependsOn");
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw invalid("Manifest dependsOn phải là mảng");
        }
        List<TemplatePackage.Dependency> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode entry : node) {
            String depKey = entry != null && entry.isObject()
                    ? text(entry, "templateKey") : null;
            int minVersion = entry != null && entry.isObject()
                    ? entry.path("minVersion").asInt(0) : 0;
            if (depKey == null || !validDesignKey(depKey)
                    || minVersion < 1 || depKey.equals(ownKey)
                    || !seen.add(depKey)) {
                throw invalid("Manifest dependsOn không hợp lệ: "
                        + entry);
            }
            out.add(new TemplatePackage.Dependency(depKey,
                    minVersion));
        }
        return out;
    }

    /** Vỏ ứng dụng app.json giữ dạng map để đổi tên cloneSuffix. */
    private Map<String, Object> appShell(Map<String, String> files) {
        JsonNode root = read(files, APP, false);
        if (root == null) {
            return Map.of();
        }
        if (!root.isObject()) {
            throw invalid(APP + " phải là object");
        }
        return mapper.convertValue(root,
                new TypeReference<Map<String, Object>>() {
                });
    }

    private static boolean validDesignKey(String key) {
        return key != null && key.length() <= 64
                && key.matches("[A-Za-z][A-Za-z0-9_-]*");
    }

    // ---- Đọc + chuẩn hoá ----

    private List<RecordTypeDefinition> types(Map<String, String> files) {
        JsonNode root = read(files, TYPES, true);
        if (!root.isArray()) {
            throw invalid(TYPES + " phải là mảng định nghĩa loại");
        }
        ArrayNode normalized = mapper.createArrayNode();
        for (JsonNode type : root) {
            ObjectNode copy = ((ObjectNode) type).deepCopy();
            copy.putIfAbsent("version",
                    mapper.getNodeFactory().numberNode(0));
            copy.putIfAbsent("status", mapper.getNodeFactory()
                    .textNode("DRAFT"));
            JsonNode fields = copy.get("fields");
            if (fields != null && fields.isArray()) {
                for (JsonNode field : fields) {
                    normalizeField((ObjectNode) field);
                }
            }
            normalized.add(copy);
        }
        List<RecordTypeDefinition> converted = mapper.convertValue(
                normalized,
                new TypeReference<List<RecordTypeDefinition>>() {
                });
        // Jackson chọn constructor tương thích cũ của FieldDef và
        // đánh rơi movement/rollup (finding ngoài cụm D, báo
        // integrator): gắn lại thủ công từ cây JSON gốc như
        // DefinitionRepository của recordstore đã làm.
        List<RecordTypeDefinition> out = new ArrayList<>();
        for (int i = 0; i < converted.size(); i++) {
            RecordTypeDefinition type = converted.get(i);
            JsonNode rawFields = normalized.get(i).get("fields");
            List<FieldDef> fields = new ArrayList<>();
            for (int j = 0; j < type.safeFields().size(); j++) {
                FieldDef field = type.safeFields().get(j);
                JsonNode raw = rawFields == null ? null
                        : rawFields.get(j);
                fields.add(reattach(field, raw));
            }
            out.add(new RecordTypeDefinition(type.tenantId(),
                    type.typeKey(), type.version(), type.status(),
                    type.dictionaryKey(), fields,
                    type.safeAllowedGroups(), type.initialStatus(),
                    type.contentHash(), type.safeLabels(),
                    type.safeTransitions(), type.safeConstraints(),
                    type.safeLockedStatuses()));
        }
        return out;
    }

    private FieldDef reattach(FieldDef field, JsonNode raw) {
        if (raw == null) {
            return field;
        }
        FieldDef.MovementDef movement = field.movement();
        if (movement == null && raw.hasNonNull("movement")) {
            movement = mapper.convertValue(raw.get("movement"),
                    FieldDef.MovementDef.class);
        }
        FieldDef.RollupDef rollup = field.rollup();
        if (rollup == null && raw.hasNonNull("rollup")) {
            rollup = mapper.convertValue(raw.get("rollup"),
                    FieldDef.RollupDef.class);
        }
        if (movement == field.movement() && rollup == field.rollup()) {
            return field;
        }
        return new FieldDef(field.name(), field.typeRef(),
                field.effectiveKind(), field.required(), field.unique(),
                field.indexed(), field.searchable(),
                field.aggregatable(), field.defaultExpression(),
                field.computedExpression(), field.pattern(),
                field.minValue(), field.maxValue(),
                field.requiredWhen(), field.reference(), field.child(),
                field.safeLabels(), field.order(), field.projectable(),
                field.sensitive(), movement, rollup);
    }

    private void normalizeField(ObjectNode field) {
        field.putIfAbsent("kind", mapper.getNodeFactory()
                .textNode("SCALAR"));
        for (String flag : List.of("required", "unique", "indexed",
                "searchable", "aggregatable", "sensitive")) {
            field.putIfAbsent(flag,
                    mapper.getNodeFactory().booleanNode(false));
        }
        field.putIfAbsent("projectable",
                mapper.getNodeFactory().booleanNode(true));
        // Điền đủ mọi thuộc tính FieldDef: thiếu thuộc tính khiến
        // Jackson chọn constructor tương thích cũ và đánh rơi
        // movement/rollup (kiểm chứng HTTP GĐ6-D).
        for (String nullable : List.of("typeRef", "pattern",
                "minValue", "maxValue", "reference", "child",
                "movement", "rollup")) {
            if (!field.has(nullable)) {
                field.putNull(nullable);
            }
        }
        field.putIfAbsent("order",
                mapper.getNodeFactory().numberNode(0));
        if (!"SCALAR".equals(field.path("kind").asText())) {
            // Reference/child/relation không khai typeRef vô hướng
            // (validator GĐ1).
            field.putNull("typeRef");
        }
        for (String expr : List.of("defaultExpression",
                "computedExpression", "requiredWhen")) {
            JsonNode value = field.get(expr);
            if (value != null && value.isTextual()) {
                ObjectNode node = mapper.createObjectNode();
                node.put("source", value.asText());
                node.putNull("astHash");
                node.put("semanticsVersion", 2);
                node.put("legacy", false);
                field.set(expr, node);
            }
        }
    }

    /**
     * Biểu mẫu/Trang mẫu của gói: file tuỳ chọn (gói cũ không có
     * thì không màn hình), hợp đồng giàu chuyển sang schema hiện
     * có ngay tại loader để executor chỉ publish.
     */
    private List<TemplatePackage.ScreenDefinition> screens(
            Map<String, String> files) {
        JsonNode root = read(files, DEFINITIONS, false);
        if (root == null) {
            return List.of();
        }
        return new TemplateScreenConverter().convert(root);
    }

    private <T> List<T> convertList(Map<String, String> files,
                                    String name,
                                    TypeReference<List<T>> type) {
        JsonNode root = read(files, name, false);
        if (root == null) {
            return List.of();
        }
        if (!root.isArray()) {
            throw invalid(name + " phải là mảng");
        }
        return mapper.convertValue(root, type);
    }

    private JsonNode read(Map<String, String> files, String name,
                          boolean required) {
        String content = files.get(name);
        if (content == null || content.isBlank()) {
            if (required) {
                throw invalid("Gói thiếu file " + name);
            }
            return null;
        }
        try {
            return mapper.readTree(content);
        } catch (RuntimeException e) {
            throw invalid("File " + name + " không phải JSON hợp lệ");
        }
    }

    private Map<String, String> stringMap(JsonNode node) {
        if (node == null || !node.isObject()) {
            return Map.of();
        }
        return mapper.convertValue(node,
                new TypeReference<Map<String, String>>() {
                });
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || !value.isTextual() ? null
                : value.asText();
    }

    // ---- Kiểm tĩnh gói ----

    /** Loại đích tham chiếu/dòng con phải publish trước loại trỏ tới. */
    static List<RecordTypeDefinition> topoSort(
            List<RecordTypeDefinition> types) {
        Map<String, RecordTypeDefinition> byKey = new LinkedHashMap<>();
        for (RecordTypeDefinition type : types) {
            if (byKey.put(type.typeKey(), type) != null) {
                throw invalid("Trùng mã loại trong gói: "
                        + type.typeKey());
            }
        }
        List<RecordTypeDefinition> out = new ArrayList<>();
        Set<String> done = new HashSet<>();
        Set<String> visiting = new HashSet<>();
        for (RecordTypeDefinition type : types) {
            visit(type, byKey, done, visiting, out);
        }
        return out;
    }

    private static void visit(RecordTypeDefinition type,
                              Map<String, RecordTypeDefinition> byKey,
                              Set<String> done, Set<String> visiting,
                              List<RecordTypeDefinition> out) {
        if (done.contains(type.typeKey())) {
            return;
        }
        if (!visiting.add(type.typeKey())) {
            throw invalid("Tham chiếu vòng giữa các loại trong gói tại "
                    + type.typeKey());
        }
        for (FieldDef field : type.safeFields()) {
            String target = null;
            if (field.reference() != null) {
                target = field.reference().targetTypeKey();
            } else if (field.child() != null) {
                target = field.child().childTypeKey();
            }
            RecordTypeDefinition dep = target == null ? null
                    : byKey.get(target);
            if (dep != null && !dep.typeKey().equals(type.typeKey())) {
                visit(dep, byKey, done, visiting, out);
            }
        }
        visiting.remove(type.typeKey());
        done.add(type.typeKey());
        out.add(type);
    }

    private void validate(TemplatePackage pkg) {
        if (pkg.types().isEmpty()
                || pkg.types().size()
                        > TemplateLimits.MAX_TYPES_PER_PACKAGE) {
            throw invalid("Gói phải có 1.."
                    + TemplateLimits.MAX_TYPES_PER_PACKAGE + " loại");
        }
        if (pkg.actions().size()
                > TemplateLimits.MAX_ACTIONS_PER_PACKAGE
                || pkg.grants().size()
                        > TemplateLimits.MAX_GRANTS_PER_PACKAGE
                || pkg.sampleRows().size()
                        > TemplateLimits.MAX_SAMPLE_ROWS_PER_PACKAGE) {
            throw invalid("Gói vượt trần thành phần cho phép");
        }
        Set<String> typeKeys = new HashSet<>();
        pkg.types().forEach(t -> typeKeys.add(t.typeKey()));
        Set<String> actionKeys = new HashSet<>();
        for (DataActionDefinition action : pkg.actions()) {
            if (!actionKeys.add(action.actionKey())) {
                throw invalid("Trùng mã hành động trong gói: "
                        + action.actionKey());
            }
            if (action.targetTypeKey() != null
                    && !typeKeys.contains(action.targetTypeKey())
                    && pkg.dependsOn().isEmpty()) {
                throw invalid("Hành động " + action.actionKey()
                        + " trỏ loại ngoài gói (khai dependsOn nếu "
                        + "loại thuộc gói phụ thuộc)");
            }
        }
        for (DataGrant grant : pkg.grants()) {
            if (!typeKeys.contains(grant.typeKey())
                    && pkg.dependsOn().isEmpty()) {
                throw invalid("Grant trỏ loại ngoài gói: "
                        + grant.typeKey());
            }
        }
        Set<String> sampleKeys = new HashSet<>();
        Map<String, TemplatePackage.SampleRow> bySample =
                new HashMap<>();
        for (TemplatePackage.SampleRow row : pkg.sampleRows()) {
            if (!sampleKeys.add(row.sampleKey())) {
                throw invalid("Trùng khoá dữ liệu mẫu: "
                        + row.sampleKey());
            }
            if (!typeKeys.contains(row.typeKey())) {
                throw invalid("Dữ liệu mẫu trỏ loại ngoài gói: "
                        + row.typeKey());
            }
            bySample.put(row.sampleKey(), row);
        }
        for (TemplatePackage.SampleRow row : pkg.sampleRows()) {
            if (row.parentSampleKey() != null
                    && !bySample.containsKey(row.parentSampleKey())) {
                throw invalid("Dữ liệu mẫu " + row.sampleKey()
                        + " trỏ cha không tồn tại trong gói");
            }
        }
        validateScreens(pkg, typeKeys, actionKeys);
        validateSurfaceAccess(pkg);
        validateMarketplace(pkg);
    }

    /**
     * Manifest v2 marketplace: kind/dependsOn, app.json chỉ
     * menu/menu con trỏ Trang mẫu chi tiết hoặc placeholder,
     * personas, models không secret. Sai hình dạng chặn tại loader
     * (fail-closed), không để cấu hình chết vào tenant.
     */
    private void validateMarketplace(TemplatePackage pkg) {
        if (!TemplatePackage.KIND_RECORD.equals(pkg.kind())
                && !TemplatePackage.KIND_APPLICATION.equals(pkg.kind())) {
            throw invalid("kind gói phải là application hoặc record");
        }
        Set<String> depKeys = new HashSet<>();
        for (TemplatePackage.Dependency dep : pkg.dependsOn()) {
            if (dep.templateKey().equals(pkg.templateKey())
                    || !depKeys.add(dep.templateKey())) {
                throw invalid("dependsOn trùng hoặc tự phụ thuộc: "
                        + dep.templateKey());
            }
        }
        if (pkg.personas().size()
                > TemplateLimits.MAX_PERSONAS_PER_PACKAGE
                || pkg.models().size()
                        > TemplateLimits.MAX_MODELS_PER_PACKAGE) {
            throw invalid("Gói vượt trần persona/model cho phép");
        }
        Set<String> personaKeys = new HashSet<>();
        for (TemplatePackage.Persona persona : pkg.personas()) {
            if (persona.key() == null
                    || !persona.key().matches("[A-Za-z][A-Za-z0-9_-]*")
                    || !personaKeys.add(persona.key())
                    || persona.groups().isEmpty()
                    || persona.labels().isEmpty()) {
                throw invalid("Persona thiếu mã/nhãn/group hoặc trùng: "
                        + persona.key());
            }
        }
        Set<String> modelKeys = new HashSet<>();
        for (TemplatePackage.ModelDefinition model : pkg.models()) {
            if (!MODEL_DEPLOY_ORDER.contains(model.modelType())
                    || model.key() == null
                    || !model.key().matches("[A-Za-z][A-Za-z0-9_-]*")
                    || !modelKeys.add(model.modelType() + "/"
                            + model.key())
                    || model.definition().isEmpty()) {
                throw invalid("Model đóng gói không hợp lệ: "
                        + model.modelType() + "/" + model.key());
            }
            rejectSecrets(mapper.valueToTree(model.definition()),
                    model.modelType() + "/" + model.key());
        }
        if (pkg.isApplication()) {
            if (pkg.workspaceApp() == null || pkg.appShell().isEmpty()) {
                throw invalid("Gói application phải khai workspace/app"
                        + " và app.json");
            }
            validateAppShell(pkg, personaKeys);
        } else if (!pkg.appShell().isEmpty()) {
            validateAppShell(pkg, personaKeys);
        }
    }

    /** Cấm secret/credential thật trong gói; chỉ secretRef tham chiếu. */
    private void rejectSecrets(JsonNode node, String where) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            node.properties().forEach(entry -> {
                String field = entry.getKey().toLowerCase();
                JsonNode value = entry.getValue();
                boolean secretField = field.contains("password")
                        || field.contains("credential")
                        || field.equals("secret")
                        || field.equals("token")
                        || field.contains("apikey")
                        || field.contains("api_key");
                if (secretField && value.isTextual()
                        && !value.asText().isBlank()) {
                    throw invalid("Gói không được chứa secret tại "
                            + where + "." + entry.getKey());
                }
                rejectSecrets(value, where);
            });
        } else if (node.isArray()) {
            node.forEach(child -> rejectSecrets(child, where));
        }
    }

    @SuppressWarnings("unchecked")
    private void validateAppShell(TemplatePackage pkg,
                                  Set<String> personaKeys) {
        Set<String> pageKeys = new HashSet<>();
        pkg.screens().stream()
                .filter(screen -> "page".equals(screen.modelType()))
                .forEach(screen -> pageKeys.add(screen.key()));
        JsonNode app = mapper.valueToTree(pkg.appShell());
        Set<String> placeholderKeys = new HashSet<>();
        for (JsonNode placeholder : app.path("placeholders")) {
            String key = text(placeholder, "key");
            if (key == null || !placeholderKeys.add(key)) {
                throw invalid("Placeholder thiếu/trùng mã: " + key);
            }
            String fallback = text(placeholder, "fallbackPageKey");
            if (fallback != null && !pageKeys.contains(fallback)) {
                throw invalid("Placeholder " + key
                        + " fallback trỏ Trang mẫu ngoài gói: "
                        + fallback);
            }
            for (JsonNode binding : placeholder.path("bindings")) {
                String pageKey = text(binding, "pageKey");
                if (pageKey == null || !pageKeys.contains(pageKey)) {
                    throw invalid("Placeholder " + key
                            + " binding trỏ Trang mẫu ngoài gói: "
                            + pageKey);
                }
                for (JsonNode persona : binding.path("personas")) {
                    if (!personaKeys.contains(persona.asText())) {
                        throw invalid("Placeholder " + key
                                + " trỏ persona ngoài gói: "
                                + persona.asText());
                    }
                }
            }
        }
        JsonNode menu = app.path("menu");
        if (!menu.isArray() || menu.isEmpty()) {
            throw invalid("app.json phải có menu không rỗng");
        }
        Set<String> nodeIds = new HashSet<>();
        for (JsonNode node : menu) {
            validateMenuNode(node, 1, pageKeys, placeholderKeys,
                    personaKeys, nodeIds);
        }
        String landing = text(app, "landingPageKey");
        if (landing != null && !pageKeys.contains(landing)
                && !placeholderKeys.contains(landing)) {
            throw invalid("landingPageKey ngoài gói: " + landing);
        }
        for (JsonNode persona : app.path("access").path("personas")) {
            if (!personaKeys.contains(persona.asText())) {
                throw invalid("access trỏ persona ngoài gói: "
                        + persona.asText());
            }
        }
    }

    private void validateMenuNode(JsonNode node, int depth,
                                  Set<String> pageKeys,
                                  Set<String> placeholderKeys,
                                  Set<String> personaKeys,
                                  Set<String> nodeIds) {
        if (depth > 3) {
            throw invalid("Menu ứng dụng tối đa 3 cấp");
        }
        String id = text(node, "id");
        String type = text(node, "type");
        if (id == null || !nodeIds.add(id)) {
            throw invalid("Node menu thiếu/trùng id: " + id);
        }
        if (!Set.of("menu", "submenu", "item").contains(type)) {
            throw invalid("Application chỉ menu/menu con/mục Trang"
                    + " mẫu, không target loại khác: " + type);
        }
        if (node.hasNonNull("targetKind")
                || node.hasNonNull("targetKey")
                || node.hasNonNull("path")) {
            throw invalid("Node menu " + id
                    + " chỉ được trỏ pageKey/placeholderKey");
        }
        for (JsonNode persona : node.path("personas")) {
            if (!personaKeys.contains(persona.asText())) {
                throw invalid("Menu " + id + " trỏ persona ngoài gói: "
                        + persona.asText());
            }
        }
        if ("item".equals(type)) {
            String pageKey = text(node, "pageKey");
            String placeholderKey = text(node, "placeholderKey");
            if ((pageKey == null) == (placeholderKey == null)) {
                throw invalid("Mục menu " + id
                        + " phải có đúng một pageKey/placeholderKey");
            }
            if (pageKey != null && !pageKeys.contains(pageKey)) {
                throw invalid("Menu " + id
                        + " trỏ Trang mẫu ngoài gói: " + pageKey);
            }
            if (placeholderKey != null
                    && !placeholderKeys.contains(placeholderKey)) {
                throw invalid("Menu " + id
                        + " trỏ placeholder ngoài gói: "
                        + placeholderKey);
            }
            if (node.path("children").isArray()
                    && !node.path("children").isEmpty()) {
                throw invalid("Mục menu lá " + id
                        + " không có menu con");
            }
            return;
        }
        JsonNode children = node.path("children");
        if (!children.isArray() || children.isEmpty()) {
            throw invalid("Menu " + id + " phải có menu con");
        }
        for (JsonNode child : children) {
            validateMenuNode(child, depth + 1, pageKeys,
                    placeholderKeys, personaKeys, nodeIds);
        }
    }

    /**
     * Khai báo bề mặt là yêu cầu cấp quyền khi cài: group duy
     * nhất, permission cụ thể dạng module:resource:action, không
     * wildcard — gói không bao giờ tự cấp quyền quản trị hay mẫu
     * rộng; permission có thật trong registry hay không do impl
     * RBAC kiểm fail-closed lúc preview/cài.
     */
    private void validateSurfaceAccess(TemplatePackage pkg) {
        if (pkg.surfaceAccess().size()
                > TemplateLimits.MAX_SURFACE_ACCESS_PER_PACKAGE) {
            throw invalid("Gói vượt trần khai báo bề mặt cho phép");
        }
        Set<String> groups = new HashSet<>();
        java.util.regex.Pattern permission =
                java.util.regex.Pattern.compile(
                        "[a-z][a-z0-9-]*(:[a-z][a-z0-9-]*){2,3}");
        for (TemplatePackage.SurfaceAccess access
                : pkg.surfaceAccess()) {
            String group = access.group();
            if (group == null || group.isBlank()
                    || !groups.add(group.trim())) {
                throw invalid("Khai báo bề mặt thiếu/trùng group");
            }
            if (access.permissions().isEmpty()
                    || access.permissions().size()
                            > TemplateLimits.MAX_SURFACE_PERMISSIONS) {
                throw invalid("Khai báo bề mặt của group " + group
                        + " phải có 1.."
                        + TemplateLimits.MAX_SURFACE_PERMISSIONS
                        + " permission");
            }
            Set<String> seen = new HashSet<>();
            for (String key : access.permissions()) {
                if (key == null
                        || !permission.matcher(key).matches()
                        || !seen.add(key)) {
                    throw invalid("Permission bề mặt không hợp lệ: "
                            + key);
                }
            }
        }
    }

    /**
     * Màn hình của gói chỉ tham chiếu định nghĩa trong gói (loại/
     * hành động/báo cáo/mẫu in): publish màn hình trỏ ra ngoài gói
     * là cấu hình chết, chặn ngay tại loader.
     */
    private void validateScreens(TemplatePackage pkg,
                                 Set<String> typeKeys,
                                 Set<String> actionKeys) {
        Set<String> screenKeys = new HashSet<>();
        Set<String> reportKeys = new HashSet<>();
        pkg.reports().forEach(r -> reportKeys.add(r.key()));
        Set<String> printKeys = new HashSet<>();
        pkg.printTemplates().forEach(p -> printKeys.add(p.key()));
        boolean externalAllowed = !pkg.dependsOn().isEmpty();
        for (TemplatePackage.ScreenDefinition screen : pkg.screens()) {
            if (!screenKeys.add(screen.key())) {
                throw invalid("Trùng mã màn hình trong gói: "
                        + screen.key());
            }
            JsonNode schema = mapper.valueToTree(screen.schema());
            for (JsonNode component : allComponents(
                    schema.path("components"))) {
                JsonNode binding = component.get("recordBinding");
                if (binding != null && binding.isObject()
                        && !externalAllowed) {
                    checkScreenRef(screen, "loại bản ghi",
                            text(binding, "typeKey"), typeKeys);
                    checkScreenRef(screen, "hành động",
                            text(binding, "actionKey"), actionKeys);
                    checkScreenRef(screen, "báo cáo",
                            text(binding, "reportKey"), reportKeys);
                    checkScreenRef(screen, "mẫu in",
                            text(binding, "printTemplateKey"),
                            printKeys);
                }
                JsonNode source = component.get("valueSource");
                if (source != null && source.isObject()) {
                    if (!externalAllowed) {
                        checkScreenRef(screen, "loại bản ghi",
                                text(source, "typeKey"), typeKeys);
                    }
                    validateValueSource(screen, source, typeKeys,
                            externalAllowed);
                }
            }
        }
    }

    /**
     * Nguồn dữ liệu field Trang mẫu: hệ thống (currentUser/
     * currentCase/currentTask/orgUnit/process/document) hoặc
     * custom (recordType/dataObject/dataDictionary/masterData/
     * service) khai ngay trên field; không trang nguồn dữ liệu
     * riêng. Custom recordType phải trỏ loại trong gói.
     */
    private void validateValueSource(
            TemplatePackage.ScreenDefinition screen, JsonNode source,
            Set<String> typeKeys, boolean externalAllowed) {
        String kind = text(source, "kind");
        if ("system".equals(kind)) {
            String systemSource = text(source, "source");
            if (!SYSTEM_SOURCES.contains(systemSource)
                    || text(source, "field") == null) {
                throw invalid("Màn hình " + screen.key()
                        + " valueSource hệ thống không hợp lệ: "
                        + systemSource);
            }
        } else if ("custom".equals(kind)) {
            String sourceType = text(source, "sourceType");
            String sourceKey = text(source, "sourceKey");
            if (!CUSTOM_SOURCES.contains(sourceType)
                    || sourceKey == null || sourceKey.isBlank()) {
                throw invalid("Màn hình " + screen.key()
                        + " valueSource custom không hợp lệ: "
                        + sourceType);
            }
            if ("recordType".equals(sourceType) && !externalAllowed
                    && !typeKeys.contains(sourceKey)) {
                throw invalid("Màn hình " + screen.key()
                        + " valueSource custom trỏ loại ngoài gói: "
                        + sourceKey);
            }
        }
    }

    /** Mọi element kể cả lồng trong container (tabs/panel/...). */
    private List<JsonNode> allComponents(JsonNode components) {
        List<JsonNode> out = new ArrayList<>();
        if (components != null && components.isArray()) {
            for (JsonNode component : components) {
                out.add(component);
                out.addAll(allComponents(
                        component.path("components")));
                for (String groupField : List.of("tabs", "sections",
                        "steps")) {
                    for (JsonNode group : component
                            .path(groupField)) {
                        out.addAll(allComponents(
                                group.path("components")));
                    }
                }
            }
        }
        return out;
    }

    private void checkScreenRef(
            TemplatePackage.ScreenDefinition screen, String kind,
            String key, Set<String> known) {
        if (key != null && !key.isBlank() && !known.contains(key)) {
            throw invalid("Màn hình " + screen.key() + " trỏ " + kind
                    + " ngoài gói: " + key);
        }
    }

    private static RecordStoreException invalid(String message) {
        return new RecordStoreException(TemplateErrorCodes.INVALID,
                message);
    }
}
