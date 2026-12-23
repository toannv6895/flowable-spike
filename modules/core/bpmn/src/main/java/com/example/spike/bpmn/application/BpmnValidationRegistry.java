package com.example.spike.bpmn.application;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Ordered rule registry for {@link BpmnValidator} (step 7f).
 *
 * <p>ORDER IS BEHAVIOUR: this list is the exact order the pre-split
 * {@code validateProblems} ran its branches in, and the problem
 * list order, message and severity of every rule are unchanged.
 * {@code phase} is metadata only -- never sort or group by phase.
 * The xmlOnly branch is two explicit rules, the second terminal
 * (the old early return, before dedupe); content-missing still
 * falls through to the XML rule, and the XML SLA-reference rule
 * still runs last on the graph path. Dedupe (id + message) stays
 * in the orchestrator after the registry, on both paths.
 */
final class BpmnValidationRegistry {

    record Rule(String phase, String name,
            Predicate<BpmnValidationContext> applies,
            Consumer<BpmnValidationContext> run, boolean terminal) {
    }

    static final List<Rule> RULES = List.of(
            // Model saved through the API with XML and an empty editor
            // graph: deploy runs the XML, so validate judges the XML
            // (conditions, timers, implementations, references) instead
            // of calling the empty graph invalid while deploy succeeds
            // (§7.1). A graph WITH nodes must still agree with the XML
            // (validateContentXmlAgreement, inside the graph rule).
            new Rule("xml-only", "validateXml",
                    ctx -> ctx.xmlOnly,
                    ctx -> BpmnXmlDocumentRules.validateXml(ctx,
                            ctx.tenantId, ctx.key, ctx.xml, ctx.problems),
                    false),
            new Rule("xml-only", "validateXmlOnlyReferences",
                    ctx -> ctx.xmlOnly,
                    ctx -> BpmnXmlReferenceRules.validateXmlOnlyReferences(
                            ctx, ctx.tenantId, ctx.key, ctx.xml,
                            ctx.problems),
                    true),
            new Rule("graph", "validateContentBranch",
                    ctx -> !ctx.xmlOnly,
                    BpmnGraphRules::validateContentBranch,
                    false),
            new Rule("xml", "validateXml",
                    ctx -> !ctx.xmlOnly,
                    ctx -> BpmnXmlDocumentRules.validateXml(ctx,
                            ctx.tenantId, ctx.key, ctx.xml, ctx.problems),
                    false),
            // A graph WITH nodes still deploys the XML, so an XML
            // sla:reference the graph never mentions (no slaKey on the
            // node) must be existence-checked here too, not only on
            // the xmlOnly path: a ghost reference otherwise validates
            // clean, deploys, and only fails process start in the SLA
            // runtime (GF-1 reopen, §7.1 validate ⇔ startable).
            new Rule("xml-reference", "validateXmlSlaReferences",
                    ctx -> !ctx.xmlOnly,
                    ctx -> BpmnXmlReferenceRules.validateXmlSlaReferences(
                            ctx, ctx.tenantId, ctx.xml, ctx.problems),
                    false));

    private BpmnValidationRegistry() {
    }
}
