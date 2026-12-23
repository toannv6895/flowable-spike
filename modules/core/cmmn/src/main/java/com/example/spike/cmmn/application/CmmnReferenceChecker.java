package com.example.spike.cmmn.application;

import com.example.spike.engineshared.api.EngineDefinitionReader;


import java.util.List;
import java.util.regex.Pattern;

import com.example.spike.engineshared.api.EngineDefaults;
import com.example.spike.engineshared.api.EngineModelTypes;
import com.example.spike.engineshared.api.DecisionServiceCatalogPort;
import com.example.spike.engineshared.api.DesignSecurityPolicyPort;
import com.example.spike.engineshared.api.ReferenceCatalogPort;
import com.example.spike.engineshared.api.SlaReferencePort;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.dmn.api.DmnRepositoryService;
import org.flowable.engine.RepositoryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * Tenant-scoped existence checks for the references a CMMN graph can point
 * at: modeling definitions (process/case/decision), form definitions, SLA
 * definitions and pages (case view). Form/page/SLA existence and security
 * policies go through modeling's own driven ports (steps 5 and 7c), so
 * core modeling does not depend on the platform modules; sequence keys
 * have no registry yet and stay format-checked only (known partial).
 */
@Component
public class CmmnReferenceChecker {

    private final EngineDefinitionReader definitionService;
    private final ReferenceCatalogPort formCatalog;
    private final SlaReferencePort slaReferencePort;
    private final ReferenceCatalogPort pageCatalog;
    private final DesignSecurityPolicyPort securityPolicyPort;
    private final RepositoryService processRepositoryService;
    private final CmmnRepositoryService caseRepositoryService;
    private final DmnRepositoryService decisionRepositoryService;
    private final ReferenceCatalogPort decisionCatalog;
    private final ReferenceCatalogPort notificationCatalog;
    private final DecisionServiceCatalogPort decisionServiceCatalog;
    /** True only for the Spring-wired checker: CMMN validate then
     *  materialises the SLA and form seeds (MATERIALISE). Hand-built
     *  checkers had no seed service and never materialised; they
     *  keep that exact behaviour via STORED_ONLY. */
    private final boolean materialiseSeed;

    @Autowired
    public CmmnReferenceChecker(EngineDefinitionReader definitionService,
                                @Qualifier("formReferenceCatalog")
                                ReferenceCatalogPort formCatalog,
                                SlaReferencePort slaReferencePort,
                                @Qualifier("pageReferenceCatalog")
                                ReferenceCatalogPort pageCatalog,
                                DesignSecurityPolicyPort securityPolicyPort,
                                RepositoryService processRepositoryService,
                                CmmnRepositoryService caseRepositoryService,
                                DmnRepositoryService decisionRepositoryService,
                                @Qualifier("decisionServiceReferenceCatalog")
                                ReferenceCatalogPort decisionCatalog,
                                @Qualifier("notificationReferenceCatalog")
                                ReferenceCatalogPort notificationCatalog,
                                DecisionServiceCatalogPort decisionServiceCatalog) {
        this(definitionService, formCatalog, slaReferencePort,
                pageCatalog, securityPolicyPort,
                processRepositoryService, caseRepositoryService,
                decisionRepositoryService, decisionCatalog,
                notificationCatalog, decisionServiceCatalog, true);
    }

    private CmmnReferenceChecker(EngineDefinitionReader definitionService,
                                ReferenceCatalogPort formCatalog,
                                SlaReferencePort slaReferencePort,
                                ReferenceCatalogPort pageCatalog,
                                DesignSecurityPolicyPort securityPolicyPort,
                                RepositoryService processRepositoryService,
                                CmmnRepositoryService caseRepositoryService,
                                DmnRepositoryService decisionRepositoryService,
                                ReferenceCatalogPort decisionCatalog,
                                ReferenceCatalogPort notificationCatalog,
                                DecisionServiceCatalogPort decisionServiceCatalog,
                                boolean materialiseSeed) {
        this.definitionService = definitionService;
        this.formCatalog = formCatalog;
        this.slaReferencePort = slaReferencePort;
        this.pageCatalog = pageCatalog;
        this.securityPolicyPort = securityPolicyPort;
        this.processRepositoryService = processRepositoryService;
        this.caseRepositoryService = caseRepositoryService;
        this.decisionRepositoryService = decisionRepositoryService;
        this.decisionCatalog = decisionCatalog;
        this.notificationCatalog = notificationCatalog;
        this.decisionServiceCatalog = decisionServiceCatalog;
        this.materialiseSeed = materialiseSeed;
    }

    public CmmnReferenceChecker(EngineDefinitionReader definitionService,
                                ReferenceCatalogPort formCatalog,
                                SlaReferencePort slaReferencePort,
                                ReferenceCatalogPort pageCatalog,
                                DesignSecurityPolicyPort securityPolicyPort,
                                RepositoryService processRepositoryService,
                                CmmnRepositoryService caseRepositoryService,
                                DmnRepositoryService decisionRepositoryService,
                                ReferenceCatalogPort decisionCatalog,
                                DecisionServiceCatalogPort decisionServiceCatalog) {
        this(definitionService, formCatalog, slaReferencePort,
                pageCatalog, securityPolicyPort,
                processRepositoryService, caseRepositoryService,
                decisionRepositoryService, decisionCatalog,
                null, decisionServiceCatalog, false);
    }

    public CmmnReferenceChecker(EngineDefinitionReader definitionService,
                                ReferenceCatalogPort formCatalog,
                                SlaReferencePort slaReferencePort,
                                ReferenceCatalogPort pageCatalog,
                                ReferenceCatalogPort decisionCatalog,
                                ReferenceCatalogPort notificationCatalog,
                                DecisionServiceCatalogPort decisionServiceCatalog) {
        this(definitionService, formCatalog, slaReferencePort,
                pageCatalog, null, null, null, null,
                decisionCatalog, notificationCatalog,
                decisionServiceCatalog, false);
    }

    public CmmnReferenceChecker(EngineDefinitionReader definitionService,
                                ReferenceCatalogPort formCatalog,
                                SlaReferencePort slaReferencePort,
                                ReferenceCatalogPort pageCatalog,
                                DesignSecurityPolicyPort securityPolicyPort) {
        this(definitionService, formCatalog, slaReferencePort,
                pageCatalog, securityPolicyPort, null, null, null,
                null, null, null, false);
    }

    /** Convenience for unit tests wiring only some repositories. */
    public CmmnReferenceChecker(EngineDefinitionReader definitionService,
                                ReferenceCatalogPort formCatalog,
                                SlaReferencePort slaReferencePort,
                                ReferenceCatalogPort pageCatalog) {
        this(definitionService, formCatalog, slaReferencePort,
                pageCatalog, null, null, null, null, null, null,
                null, false);
    }

    public boolean securityPolicyExists(String tenantId, String key) {
        // Structural/hand-built wiring without the port keeps the
        // pre-port verdict: no registry wired, no warning.
        return securityPolicyPort == null
                || securityPolicyPort.exists(tenantId, key);
    }

    public boolean processExists(String tenantId, String key) {
        return definitionService.exists(tenantId, EngineModelTypes.BPMN, key);
    }

    public boolean caseExists(String tenantId, String key) {
        return definitionService.exists(tenantId, EngineModelTypes.CMMN, key);
    }

    public boolean decisionExists(String tenantId, String key) {
        return definitionService.exists(tenantId, EngineModelTypes.DMN, key);
    }

    /**
     * Deployed in the engine under the tenant a case runs in. Cases
     * deploy under the explicit tenant (including {@code default}), and
     * the engine resolves a process/case/decision task in that tenant
     * with no cross-tenant fallback unless the model opts in with
     * fallbackToDefaultTenant, so the query mirrors it exactly. BPMN
     * and DMN deploy in the default tenant publish both the blank
     * engine tenant (Work/Form/SLA) and an explicit {@code default}
     * copy (CMMN resolution), so a same-tenant reference deployed
     * through the product resolves here; a blank-only definition from
     * before that pairing truthfully reads as not deployed for CMMN
     * until it is redeployed (wave1b cmmn-regression-adversarial-2 —
     * the old blank-tenant exception here turned a start failure into
     * a green validate, §7.1). A null engine service (unit-test
     * wiring) reports deployed rather than inventing a blocker the
     * test did not set up.
     */
    public boolean processDeployed(String tenantId, String key) {
        if (processRepositoryService == null) {
            return true;
        }
        return processRepositoryService
                .createProcessDefinitionQuery()
                .processDefinitionKey(key)
                .processDefinitionTenantId(effectiveTenant(tenantId))
                .count() > 0;
    }

    public boolean caseDeployed(String tenantId, String key) {
        if (caseRepositoryService == null) {
            return true;
        }
        return caseRepositoryService.createCaseDefinitionQuery()
                .caseDefinitionKey(key)
                .caseDefinitionTenantId(effectiveTenant(tenantId))
                .count() > 0;
    }

    public boolean decisionDeployed(String tenantId, String key) {
        if (decisionRepositoryService == null) {
            return true;
        }
        return decisionRepositoryService.createDecisionQuery()
                .decisionKey(key)
                .decisionTenantId(effectiveTenant(tenantId))
                .count() > 0;
    }

    /** One DMN decision a decision service packages. */
    public record PackagedDecision(String decisionKey, String decisionId) {
    }

    /**
     * Decision-service lookup for validate: {@code exists} mirrors the
     * runtime registry read (latest version, soft-delete honoured, the
     * seed service counts as existing before its first use because the
     * runtime seeds it then); {@code packaged} lists the DMN decisions
     * it runs, or null when no registry is wired (unit tests) and the
     * packaged check must be skipped rather than invented.
     */
    public record DecisionServiceReference(boolean exists,
                                           List<PackagedDecision> packaged) {
    }

    public DecisionServiceReference decisionService(String tenantId,
                                                    String key) {
        if (decisionServiceCatalog == null) {
            return new DecisionServiceReference(true, null);
        }
        // Effective tenant, as before the port: the packaged
        // lookup historically read the default tenant for a
        // blank tenant, unlike the raw-tenant resolvable checks.
        var reference = decisionServiceCatalog.lookup(
                effectiveTenant(tenantId), key);
        return new DecisionServiceReference(reference.exists(),
                reference.packaged().stream()
                        .map(packaged -> new PackagedDecision(
                                packaged.decisionKey(),
                                packaged.decisionId()))
                        .toList());
    }

    /**
     * Whether the DMN model declares the named (sub-)decision. The
     * runtime auto-deploys an existing DMN model on evaluate, so
     * existence of the model plus the decision id in its XML is the
     * startability bar, not a prior deploy.
     */
    public boolean decisionTableHasDecision(String tenantId, String dmnKey,
                                            String decisionId) {
        if (definitionService == null || decisionId == null) {
            return true;
        }
        return definitionService
                .findLatest(effectiveTenant(tenantId), EngineModelTypes.DMN,
                        dmnKey)
                .map(definition -> definition.xml() != null
                        && Pattern.compile("<(?:[A-Za-z0-9_]+:)?decision\\s"
                                        + "[^>]*\\bid=\""
                                        + Pattern.quote(decisionId) + "\"")
                                .matcher(definition.xml()).find())
                .orElse(false);
    }

    private static String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? EngineDefaults.DEFAULT_TENANT : tenantId;
    }

    public boolean formExists(String tenantId, String key) {
        // EXP-W5-5: seed form materialises lazily per tenant, only
        // on the Spring-wired checker (MATERIALISE); hand-built
        // checkers had no seed service and read stored rows only.
        // No null guard, as before the port: an unwired checker
        // fails here exactly as it did without the repository.
        return formCatalog.resolvable(tenantId, key,
                ReferenceCatalogPort.Kind.FORM,
                materialiseSeed
                        ? ReferenceCatalogPort.SeedPolicy.MATERIALISE
                        : ReferenceCatalogPort.SeedPolicy.STORED_ONLY);
    }

    public boolean slaExists(String tenantId, String key) {
        // No null guard, as before: a checker wired without the
        // port fails here exactly as it did without the repository.
        return slaReferencePort.definitionExists(tenantId, key,
                materialiseSeed
                        ? SlaReferencePort.SeedPolicy.MATERIALISE
                        : SlaReferencePort.SeedPolicy.STORED_ONLY);
    }

    /** sr:reference notification key resolves at runtime in the
     *  tenant (latest version live, seed semantics included). */
    public boolean notificationResolvable(String tenantId,
                                          String key) {
        return notificationCatalog == null
                || notificationCatalog.resolvable(tenantId, key,
                        ReferenceCatalogPort.Kind.NOTIFICATION,
                        ReferenceCatalogPort.SeedPolicy
                                .COUNT_AS_EXISTING);
    }

    /** sr:reference decision service key resolves at runtime in
     *  the tenant (latest version live, seed only where its DMN
     *  exists). */
    public boolean decisionServiceResolvable(String tenantId,
                                             String key) {
        Boolean seedDmnPresent = definitionService == null ? null
                : definitionService.exists(tenantId,
                        EngineModelTypes.DMN,
                        ReferenceCatalogPort.DECISION_SEED_DMN_KEY);
        return decisionCatalog == null
                || decisionCatalog.resolvable(tenantId, key,
                        ReferenceCatalogPort.Kind.DECISION_SERVICE,
                        ReferenceCatalogPort.SeedPolicy
                                .COUNT_AS_EXISTING,
                        seedDmnPresent);
    }

    public boolean pageExists(String tenantId, String key) {
        // No null guard, as before the port (see formExists).
        return pageCatalog.resolvable(tenantId, key,
                ReferenceCatalogPort.Kind.PAGE,
                ReferenceCatalogPort.SeedPolicy.STORED_ONLY);
    }
}
