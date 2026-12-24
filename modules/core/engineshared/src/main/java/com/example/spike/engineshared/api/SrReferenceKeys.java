package com.example.spike.engineshared.api;

/**
 * sr:reference attribute names shared with the editor (Lifecycle P2/P3
 * props). The extension element lives in namespace
 * {@code http://orchestrate.example/sr} with prefix {@code sr}; the delegate
 * accepts either the prefix or a namespace ending in {@code /sr}.
 * Step 8a (cluster A): moved verbatim from {@code notification.api}
 * to {@code engineshared.api}; every constant value is unchanged
 * (pin test on {@code DECISION_SERVICE_KEY} keeps its value).
 */
public final class SrReferenceKeys {
    public static final String NAMESPACE = "http://orchestrate.example/sr";
    public static final String PREFIX = "sr";
    public static final String REFERENCE = "reference";

    public static final String ASSIGNEE_TYPE = "assigneeType";
    public static final String ASSIGNEE_EXPRESSION = "assigneeExpression";
    public static final String ROUTING_DECISION_KEY = "routingDecisionKey";
    public static final String AUTOMATION_KIND = "automationKind";
    public static final String DOCUMENT_TEMPLATE = "documentTemplate";
    public static final String DOCUMENT_NAME = "documentName";
    // DOC-09 Generate Document: template model key + output shaping.
    public static final String DOCUMENT_TEMPLATE_KEY = "documentTemplateKey";
    public static final String DOCUMENT_OUTPUT_FORMAT = "documentOutputFormat";
    public static final String DOCUMENT_OUTPUT_VARIABLE = "documentOutputVariable";
    public static final String DOCUMENT_COUNTRY = "documentCountry";
    public static final String DOCUMENT_LANGUAGE = "documentLanguage";
    public static final String DUPLICATE_KEY_FIELDS = "duplicateKeyFields";
    public static final String UPDATE_VARIABLES = "updateVariables";
    public static final String EMAIL_TO = "emailTo";
    public static final String EMAIL_SUBJECT = "emailSubject";
    public static final String EMAIL_BODY = "emailBody";
    public static final String APPROVAL_LINK_ENABLED = "approvalLinkEnabled";
    // Model types đợt 2 task props (sr:reference).
    public static final String NOTIFICATION_KEY = "notificationKey";
    public static final String CUSTOM_EVENT_KEY = "customEventKey";
    public static final String DECISION_SERVICE_KEY = "decisionServiceKey";
    public static final String DECISION_KEY = "decisionKey";
    public static final String WAIT_FOR_CHILD = "waitForChild";

    // Audit task props (sr:reference): auditTask="true" marks the node,
    // auditType is required (deploy 422 without it); content/payload
    // support ${variable} templates resolved at runtime.
    public static final String AUDIT_TASK = "auditTask";
    public static final String AUDIT_TYPE = "auditType";
    public static final String AUDIT_SUB_TYPE = "auditSubType";
    public static final String AUDIT_CONTENT = "auditContent";
    public static final String AUDIT_CATEGORY = "auditCategory";
    public static final String AUDIT_PAYLOAD = "auditPayload";
    public static final String AUDIT_CREATOR = "auditCreator";

    // AssignmentTarget + authority enforcement (editor writes these on the
    // task node; backend reads them at validate/deploy/complete time).
    public static final String ASSIGNMENT_TARGET = "assignmentTarget";
    public static final String AUTHORITY_ENFORCE = "authorityEnforce";
    public static final String AUTHORITY_AMOUNT_VARIABLE = "authorityAmountVariable";
    public static final String SEGREGATION_OF_DUTIES = "segregationOfDuties";

    /** Variables the automation delegate writes back to the execution. */
    public static final String VAR_EMAIL_STATUS = "emailStatus";
    public static final String VAR_EMAIL_QUEUE_ID = "emailQueueId";
    public static final String VAR_GENERATED_DOCUMENT = "generatedDocument";
    public static final String VAR_DOCUMENT_NAME = "documentName";
    public static final String VAR_GENERATED_DOCUMENT_ID = "generatedDocumentId";
    public static final String VAR_DUPLICATE_COUNT = "duplicateCount";
    public static final String VAR_DUPLICATE_FOUND = "duplicateFound";
    public static final String VAR_DUPLICATE_IDS = "duplicateIds";

    /**
     * The one sr-extension recognition rule (INT-REV-RUNTIME-6),
     * mirroring {@link SlaReferenceSyntax}: an extension element is
     * ours when its prefix is the canonical {@code sr}, or any prefix
     * bound to a namespace ending {@code /sr}, {@code :sr} or
     * {@code /service-registry} (the seed/editor URIs). A vendor
     * prefix bound to a vendor namespace is not an sr extension,
     * however its local name reads. Runtime ({@link SrReference})
     * and authoring validation share this method so validate and
     * runtime can never disagree about which element is ours.
     * Only engineshared (owner), bpmn and the existing
     * SrReferenceKeys consumers may reference this class
     * (ADR-0006); ArchitectureRatchetTest enforces the allowlist.
     */
    public static boolean isSrElement(String namespace, String prefix) {
        if (PREFIX.equals(prefix)) {
            return true;
        }
        return namespace != null && (namespace.equals(NAMESPACE)
                || namespace.endsWith("/sr")
                || namespace.endsWith(":sr")
                || namespace.endsWith("/service-registry"));
    }

    private SrReferenceKeys() {
    }
}
