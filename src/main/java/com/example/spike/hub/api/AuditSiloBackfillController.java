package com.example.spike.hub.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.hub.application.AuditSiloBackfillService;
import com.example.spike.hub.application.HubAccessControl;
import com.example.spike.platform.audit.AuditDefaults;
import com.example.spike.platform.audit.UnifiedAuditService;
import com.example.spike.serviceregistry.api.ApiHeaders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Hub operator action: backfill historical silo audit rows (event
 * registry / SLA / data object) into the unified audit trail +
 * Quickwit outbox. Same gate as audit-index rebuild
 * ({@link HubAccessControl}: access-hub/admin, no system bypass);
 * tenant comes from the caller identity, never a parameter.
 *
 * <pre>POST /api/hub/audit-backfill?limit=500
 *   -&gt; {tenantId, sources:[{source, scanned, created, skipped,
 *        exhausted}]}</pre>
 *
 * Idempotent and bounded per source; repeat until every source
 * reports {@code exhausted=true}.
 */
@RestController
public class AuditSiloBackfillController {

    private final AuditSiloBackfillService backfillService;
    private final HubAccessControl hubAccessControl;
    private final UnifiedAuditService audit;

    public AuditSiloBackfillController(
            AuditSiloBackfillService backfillService,
            HubAccessControl hubAccessControl,
            UnifiedAuditService audit) {
        this.backfillService = backfillService;
        this.hubAccessControl = hubAccessControl;
        this.audit = audit;
    }

    @PostMapping("/api/hub/audit-backfill")
    public Map<String, Object> backfill(
            @RequestParam(required = false,
                    defaultValue = "" + AuditSiloBackfillService.DEFAULT_LIMIT)
            int limit,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = hubAccessControl.requireWrite(user, tenant, groups,
                        HubAccessControl.PERM_AUDIT_BACKFILL);
        var result = backfillService.backfill(identity.effectiveTenant(),
                limit);
        audit.record(identity.effectiveTenant(), AuditDefaults.HUB,
                "audit-backfill.run", identity.userId(), "auditBackfill",
                null, AuditDefaults.SUCCESS,
                // Structured detail: the UI renders it in the
                // reader's locale, never raw English (adv-7).
                "created=" + result.created() + " sources="
                        + result.sources().size());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("tenantId", result.tenantId());
        List<Map<String, Object>> sources = result.sources().stream()
                .map(source -> {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("source", source.source());
                    entry.put("scanned", source.scanned());
                    entry.put("created", source.created());
                    entry.put("skipped", source.skipped());
                    entry.put("exhausted", source.exhausted());
                    return entry;
                }).toList();
        body.put("sources", sources);
        return body;
    }
}
