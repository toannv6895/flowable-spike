package com.example.spike.cmmn.application;

import com.example.spike.engineshared.api.XmlDom;

import com.example.spike.engineshared.api.ModelElementCatalog;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.engineshared.api.EngineException;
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

    /** Empty when the XML (as deploy compiles it) passes the schema. */
    public Optional<String> schemaProblem(String xml) {
        // INT-REV-RUNTIME-3: judge every plain attribute in
        // the DOM against the compiler's declared/governing
        // map, not only the first XSD error against a
        // name-only whitelist — processRef before bogusAttr
        // used to let bogusAttr through silently (the
        // compiler strips it), while plain formKey the
        // compiler converts was blocked. Verdict must not
        // depend on attribute order.
        Optional<String> plainProblem = unknownPlainAttribute(xml);
        if (plainProblem.isPresent()) {
            return plainProblem;
        }
        Optional<String> rawProblem = check(xml);
        String compiled;
        try {
            compiled = deployCompiler.compile(xml);
        } catch (EngineException e) {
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
            // Validate must not block it (no breaking old models) —
            // unless the stored form carries a plain attribute the
            // schema does not allow on that element and the compiler
            // merely stripped it (wave-2 root-fix strip): silently
            // dropping a modeller's attribute is not normalising a
            // compilable construct, so the raw schema error stands
            // (wave1b schema gate). Governing plain forms the
            // compiler rewrites (processRef, implementation, ...)
            // stay compilable.
            return rawProblem.filter(
                    CmmnXmlSchemaChecker::unknownPlainAttributeMessage);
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

    private static final Pattern ATTRIBUTE_NOT_ALLOWED =
            Pattern.compile("Attribute '([^']+)' is not allowed"
                    + " to appear in element '([^']+)'");

    /**
     * Fallback for a raw XSD unknown-attribute error the DOM
     * scan did not judge (element outside the declared map):
     * governing forms for that element stay compilable.
     */
    private static boolean unknownPlainAttributeMessage(
            String problem) {
        Matcher matcher = ATTRIBUTE_NOT_ALLOWED.matcher(problem);
        return matcher.find()
                && !ModelElementCatalog.cmmnPlainAttributeGoverning(
                                matcher.group(2), matcher.group(1));
    }

    /**
     * First plain attribute on a CMMN model element that is
     * neither XSD-declared there nor a governing form the
     * compiler converts on that element
     * (INT-REV-RUNTIME-3). Vendor/extension metadata is not
     * judged; unparsable XML is the XSD check's to name.
     */
    private static Optional<String> unknownPlainAttribute(
            String xml) {
        if (xml == null || xml.isBlank()) {
            return Optional.empty();
        }
        try {
            var document = XmlDom.parse(xml);
            java.util.Map<String, Integer> occurrence =
                    new java.util.HashMap<>();
            for (var element : XmlDom.allElements(document)) {
                int elementIndex = occurrence.merge(
                        element.getLocalName(), 1, Integer::sum) - 1;
                if (!ModelElementCatalog.isModelElementFor(
                        element, "CMMN")
                        || ModelElementCatalog.hasExtensionAncestor(element)) {
                    continue;
                }
                var attrs = element.getAttributes();
                for (int i = 0; i < attrs.getLength(); i++) {
                    var attr = attrs.item(i);
                    String ns = attr.getNamespaceURI();
                    if (ns != null && !ns.isBlank()) {
                        continue;
                    }
                    String local = attr.getLocalName() == null
                            ? attr.getNodeName()
                            : attr.getLocalName();
                    if ("xmlns".equals(local)) {
                        continue;
                    }
                    if (!ModelElementCatalog.cmmnPlainAttributeGoverning(
                                    element.getLocalName(),
                                    local)) {
                        return Optional.of(
                                "CMMN XML does not match the CMMN"
                                        + " schema"
                                        + position(xml,
                                                element.getLocalName(),
                                                elementIndex, local)
                                        + ": Attribute '"
                                        + local
                                        + "' is not allowed to"
                                        + " appear in element '"
                                        + element.getLocalName()
                                        + "'. Fix the XML before"
                                        + " deploying.");
                    }
                }
            }
        } catch (Exception e) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    /**
     * Line/column of {@code attribute} on the offending
     * element occurrence (INT-REV-QA2-1): the first
     * {@code attr=} in the document pointed at an earlier
     * same-named attribute on a valid element. Locate the
     * nth start tag with this local name (DOM document order)
     * and the attribute inside that tag; fall back to the
     * first occurrence when the text search cannot align.
     */
    private static String position(String xml, String element,
            int elementIndex, String attribute) {
        // INT-REV-QA2-1 (reopen): a fake start tag inside an XML
        // comment/CDATA/processing instruction must not consume an
        // occurrence index. Mask those spans (offsets and newlines
        // preserved) before counting tags or searching attributes.
        String masked = maskNonMarkup(xml);
        int index = -1;
        Matcher tags = Pattern.compile(
                "<(?:[\\w.-]+:)?" + Pattern.quote(element)
                        + "(?=[\\s/>])").matcher(masked);
        for (int i = 0; i <= elementIndex && tags.find(); i++) {
            if (i == elementIndex) {
                int tagEnd = masked.indexOf('>', tags.start());
                int attrIndex = masked.indexOf(attribute + "=",
                        tags.start());
                if (attrIndex >= 0
                        && (tagEnd < 0 || attrIndex < tagEnd)) {
                    index = attrIndex;
                }
            }
        }
        if (index < 0) {
            index = masked.indexOf(attribute + "=");
        }
        if (index < 0) {
            index = masked.indexOf(attribute);
        }
        if (index < 0) {
            return "";
        }
        int line = 1;
        int lineStart = 0;
        for (int i = 0; i < index; i++) {
            if (xml.charAt(i) == '\n') {
                line++;
                lineStart = i + 1;
            }
        }
        return " at line " + line + ", column "
                + (index - lineStart + 1);
    }

    /**
     * Same-length copy of {@code xml} with comment, CDATA and
     * processing-instruction spans blanked to spaces (newlines
     * kept), so text searches see only real markup at the original
     * offsets. An unterminated span masks to end of input, matching
     * how a parser would reject the document anyway.
     */
    private static String maskNonMarkup(String xml) {
        char[] masked = xml.toCharArray();
        int i = 0;
        while (i < masked.length) {
            int end = -1;
            if (xml.startsWith("<!--", i)) {
                int close = xml.indexOf("-->", i + 4);
                end = close < 0 ? masked.length : close + 3;
            } else if (xml.startsWith("<![CDATA[", i)) {
                int close = xml.indexOf("]]>", i + 9);
                end = close < 0 ? masked.length : close + 3;
            } else if (xml.startsWith("<?", i)) {
                int close = xml.indexOf("?>", i + 2);
                end = close < 0 ? masked.length : close + 2;
            }
            if (end < 0) {
                i++;
                continue;
            }
            for (int j = i; j < end; j++) {
                if (masked[j] != '\n' && masked[j] != '\r') {
                    masked[j] = ' ';
                }
            }
            i = end;
        }
        return new String(masked);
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
