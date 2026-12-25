package com.example.spike.report.domain;

import com.example.spike.report.api.ReportDatasetContract.ResolvedDataset;
import com.example.spike.report.api.ReportDatasetContract.ResolveRequest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Last fail-closed gate between the data layer and the renderer: strips
 * fields outside the caller's allowlist (sensitive-field masking happens
 * here, in data, not in the UI) and refuses oversized or truncated
 * datasets instead of silently cutting rows.
 */
public final class ReportDatasetGuard {

    /** Raised when a dataset would exceed its authorised row cap. */
    public static final class RowLimitExceeded extends RuntimeException {
        public RowLimitExceeded(int cap) {
            super("Dữ liệu vượt giới hạn " + cap
                    + " dòng; hãy thu hẹp bộ lọc hoặc chạy nền");
        }
    }

    public ResolvedDataset guard(ResolveRequest request, ResolvedDataset dataset) {
        int cap = Math.min(request.definitionMaxRows(), request.tenantMaxRows());
        if (cap < 1) {
            throw new RowLimitExceeded(cap);
        }
        if (dataset.truncated() || dataset.rows().size() > cap) {
            throw new RowLimitExceeded(cap);
        }
        Set<String> visible = request.visibleFieldKeys();
        List<String> fieldKeys = new ArrayList<>();
        for (String key : dataset.fieldKeys()) {
            if (visible.contains(key)) {
                fieldKeys.add(key);
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>(dataset.rows().size());
        for (Map<String, Object> row : dataset.rows()) {
            Map<String, Object> kept = new LinkedHashMap<>();
            for (String key : fieldKeys) {
                kept.put(key, row.get(key));
            }
            rows.add(kept);
        }
        return new ResolvedDataset(rows, fieldKeys, false);
    }

    /** Masks parameter values for audit logs: keeps keys, hides values. */
    public Map<String, String> maskParameters(Map<String, Object> parameters,
                                              Set<String> sensitiveKeys) {
        Map<String, String> masked = new LinkedHashMap<>();
        parameters.forEach((key, value) -> masked.put(key,
                sensitiveKeys.contains(key) || value == null ? "***" : String.valueOf(value)));
        return masked;
    }
}
