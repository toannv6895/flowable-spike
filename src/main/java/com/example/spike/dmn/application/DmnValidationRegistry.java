package com.example.spike.dmn.application;

import java.util.List;
import java.util.function.Consumer;

/**
 * The DMN validation rule table (step 7 design s5.1). The list order
 * is the exact former {@code DmnValidator.validateProblems} order and
 * IS behaviour: problem order, branch short-circuits and side
 * effects follow it. {@code phase} is metadata only - never sort or
 * group by phase. Branching (content present/absent, XML model
 * present/absent) is an explicit guard inside each rule, verbatim
 * from the former orchestrator. Dedupe ({@code distinct()}) stays in
 * the facade after the table runs.
 */
final class DmnValidationRegistry {

    enum Phase {
        XML, CONTENT, TABLE, REFERENCE, COMPARISON
    }

    record Rule(String name, Phase phase,
                Consumer<DmnValidationContext> action) {
    }

    static final List<Rule> RULES = List.of(
            new Rule("xml-presence-and-parse", Phase.XML,
                    DmnXmlRules::xmlPresenceAndParse),
            new Rule("content-detection", Phase.CONTENT,
                    DmnContentRules::detectContent),
            new Rule("content-tables", Phase.CONTENT,
                    DmnContentRules::buildContentTables),
            new Rule("content-table-rules", Phase.TABLE,
                    DmnTableRules::validateContentTables),
            new Rule("content-references-or-missing", Phase.REFERENCE,
                    DmnContentRules::validateContentReferencesOrMissing),
            new Rule("xml-model-rules", Phase.XML,
                    DmnXmlRules::validateXmlModel),
            new Rule("content-xml-comparison", Phase.COMPARISON,
                    DmnComparisonRules::compareContentXml));

    private DmnValidationRegistry() {
    }

    static void run(DmnValidationContext context) {
        for (Rule rule : RULES) {
            rule.action().accept(context);
        }
    }
}
