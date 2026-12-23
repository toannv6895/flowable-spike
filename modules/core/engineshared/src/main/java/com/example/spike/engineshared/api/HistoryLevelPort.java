package com.example.spike.engineshared.api;

/**
 * Driven port (step 7c, cluster A): overlay the per-model
 * history level onto the deploy copy of a model's XML, without
 * core depending on the history module.
 *
 * <p>Contract, verbatim from the pre-port behaviour: the adapter
 * delegates to the history module's level config exactly as the
 * runtimes called it — effective-tenant normalisation
 * (null/blank → {@code default}) and the XML transform happen
 * inside the history module, a model without a stored config
 * keeps the engine global level (XML returned unchanged), and
 * exceptions propagate unchanged into the deploy path. The
 * tenant and key are passed verbatim by the caller. Decision
 * audit recording is not part of this port; it stays with the
 * design controller (step 7c2).
 */
public interface HistoryLevelPort {

    /** Model kinds carrying a per-model history level. */
    enum ModelKind {
        BPMN,
        CMMN
    }

    String applyToXml(String tenantId, ModelKind kind, String key,
                      String xml);
}
