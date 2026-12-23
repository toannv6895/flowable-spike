package com.example.spike.cmmn.application;

import com.example.spike.engineshared.api.ModelTaskCompiler;

import com.example.spike.engineshared.api.HttpTaskCompiler;

import org.springframework.stereotype.Component;

/**
 * The single CMMN compile pipeline deploy runs before handing XML to
 * the engine: case file items, discretionary items (planningTable),
 * http tasks and model-type tasks compile to forms the OSS converter
 * accepts, while the stored XML keeps the standard/editor form.
 * Validate's schema dry-run runs this same pipeline, so a model the
 * compiler normalises (e.g. a planningTable before a sentry inside a
 * stage, which the raw XSD sequence rejects) is not blocked by
 * Validate/Deploy after previously deploying fine
 * (validate ⇔ deployable, no breaking existing models).
 */
@Component
public class CmmnDeployCompiler {

    private final CaseFileCompiler caseFileCompiler;
    private final DiscretionaryItemCompiler discretionaryItemCompiler;
    private final HttpTaskCompiler httpTaskCompiler;
    private final ModelTaskCompiler modelTypeTaskCompiler;

    public CmmnDeployCompiler(CaseFileCompiler caseFileCompiler,
                              DiscretionaryItemCompiler discretionaryItemCompiler,
                              HttpTaskCompiler httpTaskCompiler,
                              ModelTaskCompiler modelTypeTaskCompiler) {
        this.caseFileCompiler = caseFileCompiler;
        this.discretionaryItemCompiler = discretionaryItemCompiler;
        this.httpTaskCompiler = httpTaskCompiler;
        this.modelTypeTaskCompiler = modelTypeTaskCompiler;
    }

    /** Stateless default pipeline for manual construction in tests. */
    public static CmmnDeployCompiler createDefault(
            ModelTaskCompiler modelTaskCompiler) {
        return new CmmnDeployCompiler(new CaseFileCompiler(),
                new DiscretionaryItemCompiler(), new HttpTaskCompiler(),
                modelTaskCompiler);
    }

    /** Compile for the default tenant (schema dry-run, tests). */
    public String compile(String xml) {
        return compile(xml, null);
    }

    /**
     * Compile for one tenant: the model-type compiler's processTask
     * fallback injection is tenant-aware (IDREF28) — compiling a
     * non-default tenant's case as default would inject
     * fallbackToDefaultTenant=true and let it run another tenant's
     * process (§7.4 fail-closed).
     */
    public String compile(String xml, String tenantId) {
        return modelTypeTaskCompiler.compile(httpTaskCompiler.compile(
                discretionaryItemCompiler.compile(
                        caseFileCompiler.compile(xml))), tenantId);
    }
}
