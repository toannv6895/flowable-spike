package com.example.spike.form.engine;

/**
 * Extension element used to attach a form to a BPMN user task, a CMMN human
 * task, a whole process (on the {@code <process>} element) or a whole case
 * (on the CMMN {@code <case>} element, or its {@code <casePlanModel>}),
 * mirroring {@code sla:reference}:
 * <pre>
 * &lt;definitions xmlns:form="http://example.com/form" ...&gt;
 *   &lt;userTask id="review"&gt;
 *     &lt;extensionElements&gt;&lt;form:reference key="loanApplication" version="2"/&gt;&lt;/extensionElements&gt;
 *   &lt;/userTask&gt;
 * </pre>
 * version is optional; without it the latest deployed version is resolved.
 * The standard Flowable {@code flowable:formKey="loanApplication"} attribute
 * is honoured as a fallback when no form:reference is present.
 */
public final class ExtensionElements {
    public static final String NAMESPACE = "http://example.com/form";
    public static final String PREFIX = "form";
    public static final String REFERENCE = "reference";
    public static final String ATTR_KEY = "key";
    public static final String ATTR_VERSION = "version";

    private ExtensionElements() {
    }
}
