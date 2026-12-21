package com.example.spike.modeling.application;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.modeling.domain.ModelingException;
import org.flowable.cmmn.converter.CmmnXmlConverter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.xml.sax.SAXParseException;

/**
 * Dry-run of the same CMMN schema validation the engine applies at
 * deploy time, so Validate and Deploy agree (validate/deploy agreement):
 * XML that is well-formed but breaks the CMMN XSD (unknown attribute,
 * wrong element order, attribute on the wrong element) is reported by
 * Validate with its line/column instead of failing only at deploy
 * with a generic message.
 *
 * <p>Deploy does not hand the stored XML to the engine as-is: the
 * {@link CmmnDeployCompiler} pipeline first compiles case file items,
 * discretionary items (planningTable), http and model-type tasks to
 * the form the converter accepts. The schema gate therefore checks
 * the compiled XML too: a stored model the compiler normalises (for
 * example a planningTable before a sentry inside a stage, which the
 * raw XSD sequence rejects but which deployed and started fine
 * before this gate existed) must not become undeployable. When both
 * forms fail, the stored-XML error is reported (its line/column point
 * into the modeller's XML) unless it only names a compilable
 * construct and the compiled error names the real blocker.
 */
@Component
public class CmmnXmlSchemaChecker {

    private static final Pattern SCHEMA_CODE_PREFIX =
            Pattern.compile("^cvc-[\\w.-]+:\\s*");
    private static final Pattern QUOTED_NAMESPACE_PREFIX =
            Pattern.compile("'\\w+:([\\w.-]+)'");
    private static final Pattern QUOTED_BRACED_NAMESPACE =
            Pattern.compile("'\\{[^}]*:([\\w.-]+)\\}'");
    private static final Pattern EXPECTED_ELEMENT_LIST =
            Pattern.compile("\\s*One of '\\{[^}]*\\}' is expected\\.?");
    private static final Pattern NAMESPACE_URI =
            Pattern.compile("\"https?://[^\"]*\"");
    private static final Pattern FIRST_QUOTED =
            Pattern.compile("'([^']+)'");

    private final CmmnDeployCompiler deployCompiler;

    @Autowired
    public CmmnXmlSchemaChecker(CmmnDeployCompiler deployCompiler) {
        this.deployCompiler = deployCompiler;
    }

    /** Stateless default for manual construction (validator/tests). */
    public CmmnXmlSchemaChecker() {
        this(CmmnDeployCompiler.createDefault());
    }

    /** Empty when the XML (as deploy compiles it) passes the schema. */
    public Optional<String> schemaProblem(String xml) {
        Optional<String> rawProblem = check(xml);
        String compiled;
        try {
            compiled = deployCompiler.compile(xml);
        } catch (ModelingException e) {
            // A shape the compiler blocks outright (e.g. a case-file
            // transition with no runtime equivalent) blocks deploy
            // with this same message; Validate must agree instead of
            // calling the model valid.
            return Optional.of(e.getMessage());
        }
        if (compiled == null || compiled.equals(xml)) {
            return rawProblem;
        }
        Optional<String> compiledProblem = check(compiled);
        if (compiledProblem.isEmpty()) {
            // Compiler normalises the stored form: deployable, so
            // Validate must not block it (no breaking old models).
            return Optional.empty();
        }
        if (rawProblem.isEmpty()) {
            return compiledProblem;
        }
        // Both fail: prefer the stored-XML error for its accurate
        // position, unless it names a different element/attribute
        // than the compiled error (the raw error then only reflects
        // a compilable construct, e.g. planningTable ordering, and
        // would send the modeller to the wrong place).
        return sameQuotedToken(rawProblem.get(), compiledProblem.get())
                ? rawProblem : compiledProblem;
    }

    private Optional<String> check(String xml) {
        try {
            new CmmnXmlConverter().validateModel(() -> new ByteArrayInputStream(
                    xml.getBytes(StandardCharsets.UTF_8)));
            return Optional.empty();
        } catch (Exception e) {
            return Optional.of(describe(e));
        }
    }

    private boolean sameQuotedToken(String first, String second) {
        return firstQuoted(first).equals(firstQuoted(second));
    }

    private String firstQuoted(String message) {
        Matcher matcher = FIRST_QUOTED.matcher(message);
        return matcher.find() ? matcher.group(1) : "";
    }

    private String describe(Exception error) {
        SAXParseException parse = null;
        for (Throwable cause = error; cause != null;
                cause = cause.getCause()) {
            if (cause instanceof SAXParseException sax) {
                parse = sax;
                break;
            }
        }
        String detail = clean(parse != null ? parse.getMessage()
                : error.getMessage());
        String position = parse != null && parse.getLineNumber() > 0
                ? " at line " + parse.getLineNumber()
                        + ", column " + Math.max(parse.getColumnNumber(), 1)
                : "";
        return "CMMN XML does not match the CMMN schema" + position
                + (detail.isBlank() ? "" : ": " + detail)
                + ". Fix the XML before deploying.";
    }

    /** Schema wording without cvc codes, namespace URIs or prefixes. */
    private String clean(String message) {
        if (message == null) {
            return "";
        }
        String cleaned = SCHEMA_CODE_PREFIX.matcher(message.trim())
                .replaceFirst("");
        cleaned = EXPECTED_ELEMENT_LIST.matcher(cleaned).replaceAll(
                " — check the element order and content here");
        cleaned = QUOTED_BRACED_NAMESPACE.matcher(cleaned)
                .replaceAll("'$1'");
        cleaned = QUOTED_NAMESPACE_PREFIX.matcher(cleaned)
                .replaceAll("'$1'");
        cleaned = NAMESPACE_URI.matcher(cleaned).replaceAll("the CMMN namespace");
        return cleaned.replaceAll("\\s+", " ").trim()
                .replaceAll("\\.$", "");
    }
}
