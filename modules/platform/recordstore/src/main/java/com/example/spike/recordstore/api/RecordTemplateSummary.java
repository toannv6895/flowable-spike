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
                                    Integer installedVersion,
                                    boolean rollbackAvailable,
                                    Integer rollbackVersion,
                                    List<Map<String, String>>
                                            personaLabels,
                                    List<String>
                                            installedCloneSuffixes) {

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
        personaLabels = personaLabels == null ? List.of()
                : personaLabels.stream()
                        .map(m -> m == null ? Map.<String, String>of()
                                : Map.copyOf(m))
                        .toList();
        installedCloneSuffixes = installedCloneSuffixes == null
                ? List.of() : List.copyOf(installedCloneSuffixes);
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
                typeKeys, "record", List.of(), 0, 0, 0, null, null,
                false, null, List.of(), List.of());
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
                menuCount, appKey, null, false, null, List.of(),
                List.of());
    }

    public RecordTemplateSummary withInstalledVersion(
            Integer installed) {
        return withTenantState(installed, installedCloneSuffixes,
                rollbackAvailable, rollbackVersion);
    }

    /** Gắn trạng thái thật của tenant: bản đã cài, bản sao, rollback. */
    public RecordTemplateSummary withTenantState(
            Integer installed, List<String> cloneSuffixes,
            boolean canRollback, Integer rollbackToVersion) {
        return new RecordTemplateSummary(templateKey, version, labels,
                descriptions, domainLabels, typeCount, actionCount,
                grantCount, reportCount, printTemplateCount,
                sampleRowCount, screenCount, typeKeys, kind, dependsOn,
                modelCount, personaCount, menuCount, appKey, installed,
                canRollback, rollbackToVersion, personaLabels,
                cloneSuffixes);
    }

    public RecordTemplateSummary withPersonaLabels(
            List<Map<String, String>> labelsByPersona) {
        return new RecordTemplateSummary(templateKey, version, labels,
                descriptions, domainLabels, typeCount, actionCount,
                grantCount, reportCount, printTemplateCount,
                sampleRowCount, screenCount, typeKeys, kind, dependsOn,
                modelCount, personaCount, menuCount, appKey,
                installedVersion, rollbackAvailable, rollbackVersion,
                labelsByPersona, installedCloneSuffixes);
    }

    /** Có bản mới hơn bản đã cài ở tenant này hay không. */
    public boolean upgradeAvailable() {
        return installedVersion != null && installedVersion < version;
    }
}
