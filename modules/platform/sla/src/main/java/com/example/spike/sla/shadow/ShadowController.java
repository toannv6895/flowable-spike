package com.example.spike.sla.shadow;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.sla.api.SlaException;
import com.example.spike.sla.application.SlaAccessControl;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Shadow differential read surface. Fail-closed twice over: the
 * caller needs the same {@code access-slas} permission as every SLA
 * verb, and when the gate does not allow the caller's tenant the
 * endpoints answer 404, indistinguishable from not existing.
 */
@RestController
@RequestMapping(ShadowConstants.API_BASE)
public class ShadowController {

    private final SlaAccessControl accessControl;
    private final ShadowDifferentialService differential;
    private final ShadowCorpusRunner corpusRunner;

    public ShadowController(SlaAccessControl accessControl,
                            ShadowDifferentialService differential,
                            ShadowCorpusRunner corpusRunner) {
        this.accessControl = accessControl;
        this.differential = differential;
        this.corpusRunner = corpusRunner;
    }

    private String requireShadowTenant(String user, String tenant,
                                       String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        String tenantId = identity.effectiveTenant();
        if (!differential.gate().isEnabledFor(tenantId)) {
            throw new SlaException("SLA_SHADOW_NOT_FOUND", 404,
                    "Shadow differential is not enabled for this tenant");
        }
        return tenantId;
    }

    @GetMapping("/metrics")
    public ShadowDifferentialService.Snapshot metrics(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        requireShadowTenant(user, tenant, groups);
        return differential.snapshot();
    }

    @PostMapping("/corpus/run")
    public ShadowCorpusRunner.Report runCorpus(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        requireShadowTenant(user, tenant, groups);
        return corpusRunner.run();
    }
}
