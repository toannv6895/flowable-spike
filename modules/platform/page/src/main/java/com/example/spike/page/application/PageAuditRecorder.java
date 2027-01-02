package com.example.spike.page.application;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Single audit writer for the page module: keeps the page->audit
 * coupling in one file (architecture ratchet) while every page
 * surface records through the unified trail. Audit failures never
 * break the business action (the trail itself guarantees that).
 */
@Component
public class PageAuditRecorder {

    private final ObjectProvider<AuditTrail> auditTrail;

    public PageAuditRecorder(ObjectProvider<AuditTrail> auditTrail) {
        this.auditTrail = auditTrail;
    }

    /** CONFIG-category success row (layout/default/share mutations). */
    public void config(String tenantId, String action, String actor,
                       String resourceType, String resourceId,
                       String detail) {
        AuditTrail trail = auditTrail.getIfAvailable();
        if (trail != null) {
            trail.record(AuditTrail.AuditEvent.user(tenantId,
                    AuditDefaults.CONFIG, action, actor, resourceType,
                    resourceId, AuditDefaults.SUCCESS, detail));
        }
    }

    /** EXPORT-category success row with sensitive context. */
    public void export(String tenantId, String action, String actor,
                       String resourceType, String resourceId,
                       String detail, String screen) {
        AuditTrail trail = auditTrail.getIfAvailable();
        if (trail != null) {
            trail.record(AuditTrail.AuditEvent.user(tenantId,
                    AuditDefaults.EXPORT, action, actor, resourceType,
                    resourceId, AuditDefaults.SUCCESS, detail)
                    .withContext(AuditTrail.Context.of("page", screen)
                            .withSensitive(true)));
        }
    }
}
