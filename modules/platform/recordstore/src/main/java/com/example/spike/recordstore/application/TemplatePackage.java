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
                              List<Dependency> dependsOn) {

    /**
     * Gói phụ thuộc phải cài trước trong cùng tenant (manifest
     * {@code dependsOn}): gói này được phép tham chiếu loại/hành
     * động/báo cáo của gói phụ thuộc; preview/cài bị chặn khi gói
     * phụ thuộc chưa cài đủ version tối thiểu. Không tự cài ngầm.
     */
    public record Dependency(String templateKey, int minVersion) {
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
                sampleRows, screens, List.of(), List.of(), List.of());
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
                List.of(), List.of(), List.of());
    }

    /** Constructor tương thích gói chưa khai phụ thuộc. */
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
                surfaceAccess, approvals, List.of());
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
        dependsOn = dependsOn == null ? List.of()
                : List.copyOf(dependsOn);
    }

    public RecordTemplateSummary summary() {
        return new RecordTemplateSummary(templateKey, version, labels,
                descriptions, domainLabels, types.size(),
                actions.size(), grants.size(), reports.size(),
                printTemplates.size(), sampleRows.size(),
                screens.size(),
                types.stream().map(RecordTypeDefinition::typeKey)
                        .toList(),
                dependsOn.stream().map(Dependency::templateKey)
                        .toList());
    }
}
