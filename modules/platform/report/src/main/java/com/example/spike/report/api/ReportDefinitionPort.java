package com.example.spike.report.api;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Cổng định nghĩa báo cáo cho module khác (app-package/marketplace
 * deploy report đóng gói): chỉ biên API, không chạm domain/store
 * nội bộ của report.
 */
public interface ReportDefinitionPort {

    record Version(int version, String status,
                   Map<String, Object> definition) {
    }

    int saveDraftVersion(String tenant, String user,
                         Set<String> groups,
                         Map<String, Object> definition);

    /**
     * Declared parameter-default errors only (code
     * {@code REPORT_PARAMETER_DEFAULT}, messages never echo the
     * raw value). Save paths that store a report definition
     * outside the report store — the design-model registry
     * content, app-package import/deploy snapshots — run this
     * before persisting so a mistyped default cannot slip in
     * through a side door while validate/draft/render refuse
     * it. Narrow by design: an incomplete draft (no source,
     * wide table) is not judged here.
     */
    List<ReportValidationError> parameterDefaultErrors(
            Map<String, Object> definition);

    int publishVersion(String tenant, String user,
                       Set<String> groups, String reportKey);

    List<Version> versions(String tenant, String user,
                           Set<String> groups, String reportKey);

    void replaceAclEntries(String tenant, String user,
                           Set<String> groups, String reportKey,
                           List<ReportAclEntry> entries);
}
