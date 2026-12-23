package com.example.spike.sla.engine;

/**
 * Extension element used to attach an SLA to a user task, human task, case
 * or process:
 * <pre>
 * &lt;sla:reference key="loanApplicationSLA" version="2"/&gt;
 * </pre>
 * version is optional; without it the latest deployed version is resolved
 * and snapshotted on the SLA instance.
 */
public final class ExtensionElements {
    public static final String REFERENCE = "reference";
    public static final String ATTR_KEY = "key";
    public static final String ATTR_VERSION = "version";

    private ExtensionElements() {
    }
}
