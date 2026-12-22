package com.example.spike.decisionservice.domain;

/**
 * Decision service model vocabulary. Observed demo [2026-12-18]: DRD
 * stencil content with an ExpandedDecisionService holding
 * OutputDecisions/EncapsulatedDecisions sections; each Decision shape
 * carries {@code properties.decisiontablereference={id,key}} (usually
 * the whole table). Empty service validates {@code noDecisionService},
 * an unlinked decision {@code decisionWithoutDecisionTable}; a
 * decision task referencing a decision service excludes a decision
 * table. Local content [own, concept-compatible]:
 * {@code {key,name,description,outputDecisions:[entry],
 * encapsulatedDecisions:[entry],inputMappings,outputMappings}} where
 * entry is a DMN key string or
 * {@code {decisionKey,decisionId?,inputMappings:[{source,target}],
 * outputMappings:[{source,target}]}}; the observed
 * decisiontablereference shape is also accepted per entry. Unknown
 * fields (stencil data) round-trip verbatim.
 */
public final class DecisionServiceConstants {

    public static final String MODEL_KEY_PATTERN =
            "[A-Za-z][A-Za-z0-9_-]*";
    public static final String SEED_KEY = "loanDecisionService";
    public static final String SEED_NAME = "Loan Decision Service";
    /** DMN model key the seed decision service packages. */
    public static final String SEED_DECISION_KEY = "loanDecision";
    /** DMN model the seed service evaluates; the seed only
     *  materialises in tenants that carry this DMN. */
    public static final String SEED_DMN_KEY = "loanDecision";

    public static final String ERR_NOT_FOUND =
            "DECISION_SERVICE_NOT_FOUND";
    public static final String ERR_INVALID =
            "DECISION_SERVICE_INVALID";
    public static final String ERR_CONFLICT =
            "DECISION_SERVICE_CONFLICT";
    public static final String ERR_NO_DECISION_SERVICE =
            "noDecisionService";
    public static final String ERR_DECISION_WITHOUT_TABLE =
            "decisionWithoutDecisionTable";
    public static final String ERR_CYCLE = "DECISION_SERVICE_CYCLE";
    public static final String ERR_DUPLICATE_ENTRY =
            "DECISION_SERVICE_DUPLICATE_ENTRY";
    public static final String ERR_DMN_NOT_FOUND =
            "DECISION_SERVICE_DMN_NOT_FOUND";

    private DecisionServiceConstants() {
    }
}
