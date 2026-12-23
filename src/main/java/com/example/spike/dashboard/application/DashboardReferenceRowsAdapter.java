package com.example.spike.dashboard.application;

import java.util.List;

import com.example.spike.dashboard.api.DashboardReferenceRows;
import com.example.spike.dashboard.infrastructure.persistence.DashboardRepository;
import org.springframework.stereotype.Service;

/**
 * DashboardReferenceRows over the dashboard repository, same query
 * and order the design scanner used before (step 6c).
 */
@Service
public class DashboardReferenceRowsAdapter
        implements DashboardReferenceRows {

    private final DashboardRepository dashboards;

    public DashboardReferenceRowsAdapter(
            DashboardRepository dashboards) {
        this.dashboards = dashboards;
    }

    @Override
    public List<Row> rows(String tenant) {
        return dashboards
                .findByTenantIdOrderByFavoriteDescUpdatedAtDesc(tenant)
                .stream()
                .map(row -> new Row(row.getDashboardKey(),
                        row.getWidgetsJson()))
                .toList();
    }
}
