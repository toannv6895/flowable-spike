package com.example.spike.engineshared.api;

/**
 * The one SLA-reference recognition rule (step 5, adversarial M1):
 * an extension element is an {@code sla:reference} when its prefix is
 * the canonical {@code sla}, or any prefix bound to a namespace
 * ending {@code /sla} or {@code :sla}.
 *
 * <p>Recognition is a pure syntax contract shared by authoring
 * validation and the SLA runtime, not a capability that needs a
 * bean: it lives here as a static rule so structural-only validation
 * (no existence port wired) recognises references exactly
 * as before, and the runtime delegates to this same method. There
 * must never be a second copy of this rule — a reference the runtime
 * reads but the validator cannot see validates clean and deploys
 * (GF-1 ghost alias; F-5-11 for CMMN). Only engineshared (owner),
 * bpmn, cmmn and sla may reference this class (ADR-0001);
 * ArchitectureRatchetTest enforces the allowlist.
 */
public final class SlaReferenceSyntax {

    private SlaReferenceSyntax() {
    }

    public static boolean isSlaReferenceElement(String namespace,
                                                String prefix) {
        if ("sla".equals(prefix)) {
            return true;
        }
        return namespace != null
                && (namespace.endsWith("/sla")
                        || namespace.endsWith(":sla"));
    }
}
