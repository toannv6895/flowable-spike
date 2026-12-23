package com.example.spike.engineshared.api;

/**
 * Model-type task compilation facade (step 7d, design sections
 * 3.3/5.2): the single document pipeline that rewrites editor
 * model-type tasks to the delegate form the engines run, for every
 * document kind including mixed/wrong-model documents (no dispatch
 * by standard). Consumers are bpmn and cmmn deploy paths only.
 * Semantics are exactly the pipeline's: unchanged XML returns
 * byte-identical, a compile failure fails open to the stored XML
 * so the engine reports the real error, and the tenant-aware
 * processTask fallback injection is preserved.
 */
public interface ModelTaskCompiler {

    /** Compile for the default tenant. */
    String compile(String xml);

    /** Compile for one tenant (fallback injection is tenant-aware). */
    String compile(String xml, String tenantId);

    /** Bare businessRuleTask with no governing table/delegate. */
    default boolean hasBareBusinessRuleTask(String xml) {
        return ModelElementCatalog.hasBareBusinessRuleTask(xml);
    }
}
