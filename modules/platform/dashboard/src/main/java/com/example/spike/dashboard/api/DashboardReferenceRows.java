package com.example.spike.dashboard.api;

import java.util.List;

/**
 * Dashboard widget rows for the design reference scan (step 6c,
 * DL-6-9): every dashboard of the tenant in repository order, raw
 * widgets JSON for textual reference matching. Consumer modules
 * are allowlisted in ArchitectureRatchetTest (design only).
 */
public interface DashboardReferenceRows {

    record Row(String key, String widgetsJson) {
    }

    List<Row> rows(String tenant);
}
