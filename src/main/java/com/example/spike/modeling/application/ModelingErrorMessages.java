package com.example.spike.modeling.application;

import java.util.regex.Pattern;

/**
 * Turns engine/parser exception messages into plain language safe to
 * show a user: no Java exception class names, no internal instance ids,
 * no parser internals. The first human-readable sentence is kept when
 * one exists; otherwise a generic, actionable message is returned.
 */
public final class ModelingErrorMessages {

    private static final Pattern UUID = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-"
                    + "[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern EXCEPTION_CLASS = Pattern.compile(
            "\\b(?:[a-z][\\w]*\\.)+[A-Z][\\w]*(?:Exception|Error)\\b:?\\s*");
    private static final Pattern INTERNAL_DETAIL = Pattern.compile(
            "(?i)rollback-only|silently rolled back|transaction.*"
                    + "(?:marked|aborted)|could not execute statement"
                    + "|constraint violation|deadlock|lock wait timeout");
    /** Engine wording for an unresolvable expression root (bean/variable). */
    private static final Pattern UNKNOWN_PROPERTY = Pattern.compile(
            "(?i)unknown property used in expression");
    /** Engine wording for a malformed EL/JUEL expression: the raw text
     *  ("Error parsing '${approved &&}': syntax error at position 13")
     *  is parser internals, never user language. */
    private static final Pattern EXPRESSION_PARSE = Pattern.compile(
            "(?i)error parsing|syntax error at position"
                    + "|expression.*(?:pars|syntax)|pars.*expression");
    private static final Pattern PARSER_DETAIL = Pattern.compile(
            "(?i)\\b(?:nested error|parseerror|line:\\s*\\d+|column:\\s*\\d+"
                    + "|linenumber:\\s*\\d+|columnnumber:\\s*\\d+"
                    + "|unparsable content)\\b.*$");
    /** Raw XSD validation detail (cvc-*, ID/IDREF binding) is parser
     * internals, never user language. */
    private static final Pattern XSD_DETAIL = Pattern.compile(
            "(?i)\\bcvc-[\\w.]+\\b|ID/IDREF binding|\\bIDREF\\b");
    /** Engine model-validation dump ("Errors while parsing:
     *  [Validation set: 'flowable-executable-process' | Problem:
     *  'flowable-dmntask-no-decision-table-key'] ..."): internal
     *  validation-set/problem codes, never user language. */
    private static final Pattern ENGINE_VALIDATION_DUMP = Pattern.compile(
            "(?i)errors while parsing|validation set:|problem:\\s*'"
                    + "flowable-[\\w-]+'");
    private static final Pattern DMN_NO_DECISION_TABLE = Pattern.compile(
            "(?i)flowable-dmntask-no-decision-table-key");

    private ModelingErrorMessages() {
    }

    /**
     * Plain-language detail for an engine-command failure: our
     * own delegates' clear messages (an sr:reference expression
     * key that could not be evaluated or resolved to no key,
     * W2-BPMN-REV-IDREF18) survive the engine wrapping in the
     * cause chain and are surfaced as-is; everything else goes
     * through {@link #clean(String, String)}.
     */
    public static String clean(Throwable failure, String fallback) {
        for (Throwable cause = failure; cause != null;
                cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message != null && message.contains("expression '")
                    && (message.contains("could not be evaluated")
                            || message.contains("resolved to"))) {
                return message;
            }
        }
        return clean(failure == null ? null : failure.getMessage(),
                fallback);
    }

    /** Plain-language version of an engine/parser failure message. */
    public static String clean(String message, String fallback) {
        if (message == null || message.isBlank()) {
            return fallback;
        }
        // Platform delegate without its config (already-deployed
        // model from before validate blocked it): plain language,
        // never the config key / extension name.
        if (message.contains("no auditType")) {
            return "an audit task has no audit type selected; "
                    + "set the audit type before starting";
        }
        if (message.contains("sr:service")
                || message.contains("SERVICE_NOT_CONFIGURED")) {
            return "a service task has no service or operation "
                    + "selected; choose both before starting";
        }
        if (DMN_NO_DECISION_TABLE.matcher(message).find()) {
            return "a decision task has no decision table or decision "
                    + "service selected; choose one before deploying";
        }
        if (INTERNAL_DETAIL.matcher(message).find()
                || XSD_DETAIL.matcher(message).find()
                || ENGINE_VALIDATION_DUMP.matcher(message).find()
                || EXPRESSION_PARSE.matcher(message).find()
                || UNKNOWN_PROPERTY.matcher(message).find()) {
            // Never echo the raw ${...} expression back to the user.
            return fallback;
        }
        String cleaned = PARSER_DETAIL.matcher(message).replaceAll("");
        cleaned = EXCEPTION_CLASS.matcher(cleaned).replaceAll("");
        cleaned = UUID.matcher(cleaned).replaceAll("…");
        cleaned = cleaned.replaceAll("\\s+", " ").trim();
        // Drop trailing engine context fragments ("with PlanItemInstance
        // with id: …, name: …") that only carry internal ids.
        int context = cleaned.indexOf(" with PlanItemInstance");
        if (context > 0) {
            cleaned = cleaned.substring(0, context).trim();
        }
        cleaned = cleaned.replaceAll("[\\s:;,.-]+$", "").trim();
        if (cleaned.length() < 8 || cleaned.contains("…")) {
            // Nothing human-readable survived (or ids were the content):
            // prefer the actionable fallback, keeping a clean prefix.
            return cleaned.length() >= 8 && !cleaned.startsWith("…")
                    ? fallback + " (" + cleaned + ")"
                    : fallback;
        }
        return cleaned;
    }
}
