package com.example.spike.recordstore.application;

import java.util.List;
import java.util.Map;

import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.DataActionDefinition;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.RecordApprovalBinding;
import com.example.spike.recordstore.api.RecordTemplateSummary;

/**
 * Một gói template đã nạp từ resources (GĐ6 đội D): thuần dữ liệu
 * khai báo — loại/trường/quan hệ, hành động, grant chính sách, định
 * nghĩa báo cáo/mẫu in (dữ liệu chờ bề mặt đội B), dữ liệu mẫu.
 * Không class miền nào trong core; mọi khái niệm nghiệp vụ nằm
 * trong JSON của gói.
 */
public record TemplatePackage(String templateKey, int version,
                              Map<String, String> labels,
                              Map<String, String> descriptions,
                              Map<String, String> domainLabels,
                              WorkspaceApp workspaceApp,
                              List<RecordTypeDefinition> types,
                              List<DataActionDefinition> actions,
                              List<DataGrant> grants,
                              List<NamedDefinition> reports,
                              List<NamedDefinition> printTemplates,
                              List<SampleRow> sampleRows,
                              List<ScreenDefinition> screens,
                              List<SurfaceAccess> surfaceAccess,
                              List<RecordApprovalBinding> approvals,
                              String kind,
                              List<Dependency> dependsOn,
                              Map<String, Object> appShell,
                              List<Persona> personas,
                              List<ModelDefinition> models) {

    /** Gói ứng dụng trọn vẹn (shell/menu/persona/model) hay gói bản ghi. */
    public static final String KIND_APPLICATION = "application";
    public static final String KIND_RECORD = "record";

    /** Phụ thuộc gói khác: cài trước, tối thiểu version này. */
    public record Dependency(String templateKey, int minVersion) {
    }

    /**
     * Persona mẫu của gói (personas.json): binding đặt tên trên
     * group/role tenant có sẵn, dùng cho menu/placeholder/access.
     * Không tạo tài khoản, không cấp quyền ngoài surface-access.
     */
    public record Persona(String key, Map<String, String> labels,
                          List<String> groups, List<String> roles) {
        public Persona {
            labels = labels == null ? Map.of() : Map.copyOf(labels);
            groups = groups == null ? List.of() : List.copyOf(groups);
            roles = roles == null ? List.of() : List.copyOf(roles);
        }
    }

    /**
     * Model đóng gói (models.json): định nghĩa snapshot của module
     * sở hữu (bpmn/cmmn/dmn/report/dashboardComponent/
     * dataDictionary/dataObject/masterData/service/sla/
     * notification/query/action), deploy qua cổng
     * {@code TemplateModelPublisher}. Không secret trong gói.
     */
    public record ModelDefinition(String modelType, String key,
                                  Map<String, String> labels,
                                  Map<String, Object> definition) {
        public ModelDefinition {
            labels = labels == null ? Map.of() : Map.copyOf(labels);
            // Map.copyOf cấm value null; definition snapshot của
            // module sở hữu có thể chứa null tường minh (subType).
            definition = definition == null ? Map.of()
                    : java.util.Collections.unmodifiableMap(
                            new java.util.LinkedHashMap<>(definition));
        }
    }

    /** Kind khai tường minh application (loader bắt app.json). */
    public boolean isApplication() {
        return KIND_APPLICATION.equals(kind);
    }

    /**
     * Kind hiển thị ở catalog suy từ cấu trúc thật: gói có
     * workspace/app đích là ứng dụng người dùng mở
     * được sau cài, dù manifest không khai kind; gói chỉ dữ liệu/
     * hành động là Dữ liệu. Không đổi semantics loader (gói
     * application khai tường minh vẫn bắt buộc app.json).
     */
    public String effectiveKind() {
        return isApplication() || workspaceApp != null
                || !appShell.isEmpty()
                ? KIND_APPLICATION : KIND_RECORD;
    }



    /**
     * Quyền bề mặt (RBAC) gói yêu cầu cho một group tenant
     * (surface-access.json): permission cụ thể, không wildcard;
     * cài template cấp role + assignment qua
     * {@code TemplateSurfaceAccessPort}, preview nêu rõ trước khi
     * admin cài. Không khai = gói không tự cấp bề mặt nào.
     */
    public record SurfaceAccess(String group,
                                Map<String, String> labels,
                                List<String> permissions) {
        public SurfaceAccess {
            labels = labels == null ? Map.of() : Map.copyOf(labels);
            permissions = permissions == null ? List.of()
                    : List.copyOf(permissions);
        }
    }

    /** Constructor cũ (gói không khai bề mặt) cho test/caller cũ. */
    public TemplatePackage(String templateKey, int version,
                           Map<String, String> labels,
                           Map<String, String> descriptions,
                           Map<String, String> domainLabels,
                           List<RecordTypeDefinition> types,
                           List<DataActionDefinition> actions,
                           List<DataGrant> grants,
                           List<NamedDefinition> reports,
                           List<NamedDefinition> printTemplates,
                           List<SampleRow> sampleRows,
                           List<ScreenDefinition> screens) {
        this(templateKey, version, labels, descriptions, domainLabels,
                null, types, actions, grants, reports, printTemplates,
                sampleRows, screens, List.of(), List.of(),
                KIND_RECORD, List.of(), Map.of(), List.of(),
                List.of());
    }

    /**
     * Workspace/app đích của màn hình trong gói (manifest
     * {@code workspace}/{@code app}): khi cài, Biểu mẫu/Trang mẫu
     * của gói được đăng ký vào đúng workspace/app này thay vì app
     * mẫu mặc định của tenant. Gói cũ không khai thì {@code null}
     * và hành vi cũ giữ nguyên. Tên hiển thị lấy nhãn {@code vi},
     * thiếu thì {@code en}, thiếu nữa thì mã.
     */
    public record WorkspaceApp(String workspaceKey,
                               Map<String, String> workspaceLabels,
                               String appKey,
                               Map<String, String> appLabels) {
        public WorkspaceApp {
            workspaceLabels = workspaceLabels == null ? Map.of()
                    : Map.copyOf(workspaceLabels);
            appLabels = appLabels == null ? Map.of()
                    : Map.copyOf(appLabels);
        }

        public String workspaceName() {
            return displayName(workspaceLabels, workspaceKey);
        }

        public String appName() {
            return displayName(appLabels, appKey);
        }

        private static String displayName(
                Map<String, String> labels, String key) {
            String name = labels.getOrDefault("vi",
                    labels.get("en"));
            return name == null || name.isBlank() ? key : name;
        }
    }

    /** Constructor tương thích gói chưa khai bề mặt/duyệt. */
    public TemplatePackage(String templateKey, int version,
                           Map<String, String> labels,
                           Map<String, String> descriptions,
                           Map<String, String> domainLabels,
                           WorkspaceApp workspaceApp,
                           List<RecordTypeDefinition> types,
                           List<DataActionDefinition> actions,
                           List<DataGrant> grants,
                           List<NamedDefinition> reports,
                           List<NamedDefinition> printTemplates,
                           List<SampleRow> sampleRows,
                           List<ScreenDefinition> screens) {
        this(templateKey, version, labels, descriptions,
                domainLabels, workspaceApp, types, actions, grants,
                reports, printTemplates, sampleRows, screens,
                List.of(), List.of(), KIND_RECORD, List.of(),
                Map.of(), List.of(), List.of());
    }

    /** Constructor tương thích trước manifest v2 (marketplace). */
    public TemplatePackage(String templateKey, int version,
                           Map<String, String> labels,
                           Map<String, String> descriptions,
                           Map<String, String> domainLabels,
                           WorkspaceApp workspaceApp,
                           List<RecordTypeDefinition> types,
                           List<DataActionDefinition> actions,
                           List<DataGrant> grants,
                           List<NamedDefinition> reports,
                           List<NamedDefinition> printTemplates,
                           List<SampleRow> sampleRows,
                           List<ScreenDefinition> screens,
                           List<SurfaceAccess> surfaceAccess,
                           List<RecordApprovalBinding> approvals) {
        this(templateKey, version, labels, descriptions,
                domainLabels, workspaceApp, types, actions, grants,
                reports, printTemplates, sampleRows, screens,
                surfaceAccess, approvals, KIND_RECORD, List.of(),
                Map.of(), List.of(), List.of());
    }

    /** Định nghĩa báo cáo/mẫu in đóng gói: khoá + nhãn + thân JSON. */
    public record NamedDefinition(String key,
                                  Map<String, String> labels,
                                  Map<String, Object> definition) {
    }

    /**
     * Một dòng dữ liệu mẫu. {@code sampleKey} là khoá ổn định trong
     * gói để tham chiếu chéo ({@code $sample:<sampleKey>} trong
     * data) và sinh clientId idempotent khi cài; dữ liệu mẫu đi qua
     * cổng ghi như bản ghi thường, không seed thẳng bảng.
     */
    /**
     * Một Biểu mẫu/Trang mẫu đóng gói (definitions.json của gói, đã
     * chuyển sang schema element hiện có + field recordBinding bởi
     * {@link TemplateScreenConverter}): publish khi cài gói qua
     * cổng {@code TemplateScreenPublisher} của bề mặt Design.
     */
    public record ScreenDefinition(String key, String modelType,
                                   Map<String, String> labels,
                                   Map<String, Object> schema) {
        public ScreenDefinition {
            labels = labels == null ? Map.of() : Map.copyOf(labels);
            schema = schema == null ? Map.of() : Map.copyOf(schema);
        }
    }

    public record SampleRow(String sampleKey, String typeKey,
                            String parentSampleKey, String businessKey,
                            Map<String, Object> data,
                            Map<String, List<String>> relations) {
        public Map<String, Object> safeData() {
            return data == null ? Map.of() : data;
        }

        public Map<String, List<String>> safeRelations() {
            return relations == null ? Map.of() : relations;
        }
    }

    public TemplatePackage {
        labels = labels == null ? Map.of() : Map.copyOf(labels);
        descriptions = descriptions == null ? Map.of()
                : Map.copyOf(descriptions);
        domainLabels = domainLabels == null ? Map.of()
                : Map.copyOf(domainLabels);
        types = types == null ? List.of() : List.copyOf(types);
        actions = actions == null ? List.of() : List.copyOf(actions);
        grants = grants == null ? List.of() : List.copyOf(grants);
        reports = reports == null ? List.of() : List.copyOf(reports);
        printTemplates = printTemplates == null ? List.of()
                : List.copyOf(printTemplates);
        sampleRows = sampleRows == null ? List.of()
                : List.copyOf(sampleRows);
        screens = screens == null ? List.of() : List.copyOf(screens);
        surfaceAccess = surfaceAccess == null ? List.of()
                : List.copyOf(surfaceAccess);
        approvals = approvals == null ? List.of()
                : List.copyOf(approvals);
        kind = kind == null || kind.isBlank() ? KIND_RECORD : kind;
        dependsOn = dependsOn == null ? List.of()
                : List.copyOf(dependsOn);
        appShell = appShell == null ? Map.of() : Map.copyOf(appShell);
        personas = personas == null ? List.of() : List.copyOf(personas);
        models = models == null ? List.of() : List.copyOf(models);
    }

    private static int menuCount(Map<String, Object> appShell) {
        Object menu = appShell.get("menu");
        return menu instanceof List<?> list ? list.size() : 0;
    }

    public RecordTemplateSummary summary() {
        return new RecordTemplateSummary(templateKey, version, labels,
                descriptions, domainLabels, types.size(),
                actions.size(), grants.size(), reports.size(),
                printTemplates.size(), sampleRows.size(),
                screens.size(),
                types.stream().map(RecordTypeDefinition::typeKey)
                        .toList(),
                effectiveKind(),
                dependsOn.stream()
                        .map(d -> new RecordTemplateSummary.Dependency(
                                d.templateKey(), d.minVersion()))
                        .toList(),
                models.size(), personas.size(),
                menuCount(appShell),
                workspaceApp == null ? null
                        : workspaceApp.appKey())
                .withPersonaLabels(personas.stream()
                        .map(Persona::labels).toList());
    }
}
