package com.example.spike.audit.application;

import java.util.Map;

import com.example.spike.audit.api.AuditIndexAdmin;
import org.springframework.stereotype.Component;

/**
 * Adapter behind {@link AuditIndexAdmin}: delegates verbatim to the
 * status/rebuild/app-log services (step 6a). No semantics of its own.
 */
@Component
public class AuditIndexAdminAdapter implements AuditIndexAdmin {

    private final AuditIndexStatusService statusService;
    private final AuditIndexRebuildService rebuildService;
    private final AppLogSearchService appLogSearchService;

    public AuditIndexAdminAdapter(AuditIndexStatusService statusService,
                                  AuditIndexRebuildService rebuildService,
                                  AppLogSearchService appLogSearchService) {
        this.statusService = statusService;
        this.rebuildService = rebuildService;
        this.appLogSearchService = appLogSearchService;
    }

    @Override
    public Map<String, Object> indexStatus(String tenantId) {
        return statusService.status(tenantId);
    }

    @Override
    public boolean rebuildAvailable() {
        return rebuildService.isAvailable();
    }

    @Override
    public RebuildResult rebuild(String tenantId) {
        return rebuildService.rebuild(tenantId);
    }

    @Override
    public AppLogResult appLogSearch(AppLogFilters filters) {
        return appLogSearchService.search(filters);
    }
}
