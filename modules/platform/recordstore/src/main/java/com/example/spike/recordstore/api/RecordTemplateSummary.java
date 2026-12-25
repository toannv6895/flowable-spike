package com.example.spike.recordstore.api;

import java.util.List;
import java.util.Map;

/**
 * Tóm tắt một gói template đóng sẵn cho catalog marketplace: siêu dữ
 * liệu hiển thị + số lượng thành phần + phụ thuộc. Gói là dữ liệu
 * trong resources, không code miền. {@code installedVersion} chỉ có
 * ở catalog theo tenant (null = chưa cài ở tenant này).
 */
public record RecordTemplateSummary(String templateKey, int version,
                                    Map<String, String> labels,
                                    Map<String, String> descriptions,
                                    Map<String, String> domainLabels,
                                    int typeCount, int actionCount,
                                    int grantCount, int reportCount,
                                    int printTemplateCount,
                                    int sampleRowCount,
                                    int screenCount,
                                    List<String> typeKeys,
                                    String kind,
                                    List<Dependency> dependsOn,
                                    int modelCount, int personaCount,
                                    int menuCount, String appKey,
                                    Integer installedVersion) {

    /** Phụ thuộc gói khác kèm version tối thiểu. */
    public record Dependency(String templateKey, int minVersion) {
    }

    public RecordTemplateSummary {
        labels = labels == null ? Map.of() : Map.copyOf(labels);
        descriptions = descriptions == null ? Map.of()
                : Map.copyOf(descriptions);
        domainLabels = domainLabels == null ? Map.of()
                : Map.copyOf(domainLabels);
        typeKeys = typeKeys == null ? List.of() : List.copyOf(typeKeys);
        kind = kind == null || kind.isBlank() ? "record" : kind;
        dependsOn = dependsOn == null ? List.of()
                : List.copyOf(dependsOn);
    }

    /** Constructor tương thích trước marketplace. */
    public RecordTemplateSummary(String templateKey, int version,
                                 Map<String, String> labels,
                                 Map<String, String> descriptions,
                                 Map<String, String> domainLabels,
                                 int typeCount, int actionCount,
                                 int grantCount, int reportCount,
                                 int printTemplateCount,
                                 int sampleRowCount, int screenCount,
                                 List<String> typeKeys) {
        this(templateKey, version, labels, descriptions, domainLabels,
                typeCount, actionCount, grantCount, reportCount,
                printTemplateCount, sampleRowCount, screenCount,
                typeKeys, "record", List.of(), 0, 0, 0, null, null);
    }

    /** Constructor catalog chưa gắn trạng thái cài theo tenant. */
    public RecordTemplateSummary(String templateKey, int version,
                                 Map<String, String> labels,
                                 Map<String, String> descriptions,
                                 Map<String, String> domainLabels,
                                 int typeCount, int actionCount,
                                 int grantCount, int reportCount,
                                 int printTemplateCount,
                                 int sampleRowCount, int screenCount,
                                 List<String> typeKeys, String kind,
                                 List<Dependency> dependsOn,
                                 int modelCount, int personaCount,
                                 int menuCount, String appKey) {
        this(templateKey, version, labels, descriptions, domainLabels,
                typeCount, actionCount, grantCount, reportCount,
                printTemplateCount, sampleRowCount, screenCount,
                typeKeys, kind, dependsOn, modelCount, personaCount,
                menuCount, appKey, null);
    }

    public RecordTemplateSummary withInstalledVersion(
            Integer installed) {
        return new RecordTemplateSummary(templateKey, version, labels,
                descriptions, domainLabels, typeCount, actionCount,
                grantCount, reportCount, printTemplateCount,
                sampleRowCount, screenCount, typeKeys, kind, dependsOn,
                modelCount, personaCount, menuCount, appKey, installed);
    }

    /** Có bản mới hơn bản đã cài ở tenant này hay không. */
    public boolean upgradeAvailable() {
        return installedVersion != null && installedVersion < version;
    }
}
