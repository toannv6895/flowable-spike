package com.example.spike.report.api;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Dataset contract between a report definition and the server-side data
 * layer. Templates never carry SQL, URLs or credentials: they name a
 * registered source, the server resolves it under the caller's tenant and
 * permissions, binds parameters by type and returns already-authorised
 * rows. Sensitive fields the caller may not see are removed before rows
 * reach the renderer, not merely hidden in the UI.
 */
public final class ReportDatasetContract {

    private ReportDatasetContract() {
    }

    /** Registered source kinds a definition may reference. */
    public enum SourceType {
        RECORD_TYPE, GRID_VIEW, SAVED_QUERY, DATA_OBJECT
    }

    /** One typed parameter value bound by the server, never concatenated. */
    public record BoundParameter(String key, String type, Object value) {
    }

    /**
     * Resolution request. {@code visibleFieldKeys} is the caller's field
     * allowlist after RBAC/ABAC; {@code tenantMaxRows} caps the definition's
     * own {@code maxRows}.
     */
    public record ResolveRequest(
            String tenantId,
            String reportKey,
            SourceType sourceType,
            String sourceKey,
            List<BoundParameter> parameters,
            Set<String> visibleFieldKeys,
            int definitionMaxRows,
            int tenantMaxRows) {
    }

    /**
     * Authorised rows. {@code truncated} must stay false: exceeding the row
     * cap is an explicit error or a background job, never a silent cut.
     */
    public record ResolvedDataset(
            List<Map<String, Object>> rows,
            List<String> fieldKeys,
            boolean truncated) {
    }

    /** Implemented by the data layer; the report module stays data-blind. */
    public interface Resolver {
        ResolvedDataset resolve(ResolveRequest request);
    }

    /** Audit facts recorded for every view/print/export. */
    public record AuditEntry(
            String reportKey,
            String version,
            Map<String, String> maskedParameters,
            int rowCount,
            String format,
            long durationMillis,
            boolean success) {
    }
}
