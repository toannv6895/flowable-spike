package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Base64;
import java.util.List;

import com.example.spike.form.application.ConditionEvaluator;
import com.example.spike.form.application.FlwExpressionEvaluator;
import com.example.spike.form.application.FormDefinitionValidator;
import com.example.spike.form.application.FormSubmissionValidator;
import com.example.spike.form.application.RichTextSanitizer;
import com.example.spike.form.domain.ValidationProblem;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * Regression tests for the Form/Page matrix (§11+§12) backend findings:
 * runtime-1/2/3/4/5/6/7/12 and adv-2/3/4/5/11/12/13. Pure unit tests
 * against the validators (no Spring, no stack).
 */
class FormPageMatrixBackendTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final FormDefinitionValidator definitionValidator =
            new FormDefinitionValidator();
    // Existence lookup stub: the seed identities/records these tests use
    // exist; everything else is a ghost (runtime-1 remainder).
    private final FormSubmissionValidator submissionValidator =
            new FormSubmissionValidator(
                    new ConditionEvaluator(new FlwExpressionEvaluator()),
                    new RichTextSanitizer(),
                    new com.example.spike.form.application.PickerExistenceLookup() {
                        private Verdict in(java.util.Set<String> ids, String id) {
                            return ids.contains(id) ? Verdict.EXISTS
                                    : Verdict.NOT_FOUND;
                        }

                        @Override
                        public Verdict userExists(Caller caller, String userId) {
                            return in(java.util.Set.of("olivia", "bob"), userId);
                        }

                        @Override
                        public Verdict groupExists(Caller caller, String groupId) {
                            return in(java.util.Set.of("approvers"), groupId);
                        }

                        @Override
                        public Verdict assignmentKeyExists(Caller caller,
                                                           String type, String key) {
                            return Verdict.NOT_FOUND;
                        }

                        @Override
                        public Verdict recordValuesExist(Caller caller,
                                tools.jackson.databind.JsonNode component,
                                java.util.List<tools.jackson.databind.JsonNode> values,
                                java.util.Map<String, Object> variables) {
                            for (var value : values) {
                                if (!java.util.Set.of("c1").contains(
                                        value.asString())) {
                                    return Verdict.NOT_FOUND;
                                }
                            }
                            return Verdict.EXISTS;
                        }
                    });

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    private JsonNode form(String components) throws Exception {
        return json("{\"key\":\"matrixForm\",\"name\":\"Matrix\",\"components\":["
                + components + "],\"outcomes\":[{\"value\":\"save\",\"primary\":true}]}");
    }

    private List<String> definitionProblems(String components) throws Exception {
        return definitionValidator.validate(form(components)).stream()
                .map(ValidationProblem::problemId).toList();
    }

    private FormSubmissionValidator.Result submit(String components, String variables)
            throws Exception {
        return submissionValidator.validate(form(components), "save", json(variables));
    }

    private static final String STATIC_SELECT = """
            {"id":"s","type":"select","variable":"s","datasource":{"type":"static",
             "options":[{"label":"A","value":"a"},{"label":"B","value":"b"}]}}""";

    // --- runtime-1: static option membership + picker strictness -----------

    @Test
    void staticOptionMembershipEnforcedOnSubmit() throws Exception {
        assertThat(submit(STATIC_SELECT, "{\"s\":\"a\"}").problems()).isEmpty();
        assertThat(submit(STATIC_SELECT, "{\"s\":\"NOT_AN_OPTION\"}").problems())
                .isNotEmpty();
        assertThat(submit(STATIC_SELECT, "{\"s\":123}").problems()).isNotEmpty();

        String multi = """
                {"id":"m","type":"checkboxGroup","variable":"m",
                 "datasource":{"type":"static","options":[
                   {"label":"A","value":"a"},{"label":"B","value":"b"}]}}""";
        assertThat(submit(multi, "{\"m\":[\"a\",\"b\"]}").problems()).isEmpty();
        assertThat(submit(multi, "{\"m\":[\"a\",\"NOT_AN_OPTION\"]}").problems())
                .isNotEmpty();
        assertThat(submit(multi, "{\"m\":[\"a\",\"a\"]}").problems()).isNotEmpty();
    }

    @Test
    void pickerValuesAreTypeAndDuplicateChecked() throws Exception {
        String pickers = """
                {"id":"p","type":"person","variable":"p","required":true},
                {"id":"u","type":"userPicker","variable":"u"},
                {"id":"g","type":"groupOfPeople","variable":"g"},
                {"id":"d","type":"dataObjectSelect","variable":"d",
                 "definitionKey":"customer"}""";
        assertThat(submit(pickers,
                "{\"p\":\"olivia\",\"u\":\"bob\",\"g\":[\"approvers\"],\"d\":\"c1\"}")
                .problems()).isEmpty();
        // Object payloads and duplicates are rejected; ghost existence is
        // covered by FormPickerExistenceTest.
        assertThat(submit(pickers, "{\"p\":\"olivia\",\"u\":{\"anything\":1}}").problems()).isNotEmpty();
        assertThat(submit(pickers, "{\"p\":\"olivia\",\"g\":[\"approvers\",\"approvers\"]}").problems())
                .isNotEmpty();
        assertThat(submit(pickers, "{\"p\":\"  \"}").problems()).isNotEmpty();
        assertThat(submit(pickers, "{\"p\":\"olivia\",\"d\":123}").problems()).isNotEmpty();
    }

    // --- runtime-2: hidden/default server-side ------------------------------

    @Test
    void hiddenIgnoresClientValueAndDefaultAppliesWhenMissing() throws Exception {
        String components = """
                {"id":"h","type":"hidden","variable":"h","defaultValue":"server-intended"},
                {"id":"t","type":"text","variable":"t","defaultValue":"DEF"},
                {"id":"n","type":"number","variable":"n","defaultValue":"{{1 + 2}}"}""";
        var tampered = submit(components, "{\"h\":\"TAMPERED\",\"t\":\"x\",\"n\":5}");
        assertThat(tampered.problems()).isEmpty();
        assertThat(tampered.variables().get("h").asString()).isEqualTo("server-intended");

        var missing = submit(components, "{}");
        assertThat(missing.problems()).isEmpty();
        assertThat(missing.variables().get("h").asString()).isEqualTo("server-intended");
        assertThat(missing.variables().get("t").asString()).isEqualTo("DEF");
        assertThat(missing.variables().get("n").asInt()).isEqualTo(3);
    }

    // --- runtime-3 (BE): subform row defaults/computed ----------------------

    @Test
    void subformRowDefaultsAndComputedApply() throws Exception {
        String components = """
                {"id":"rows","type":"subform","variable":"rows","repeat":true,
                 "components":[
                   {"id":"qty","type":"number","variable":"qty","defaultValue":1},
                   {"id":"price","type":"number","variable":"price"},
                   {"id":"total","type":"number","variable":"total",
                    "computed":"qty * price"},
                   {"id":"panel","type":"panel","components":[
                     {"id":"inner","type":"text","variable":"inner",
                      "defaultValue":"IN"}]}]}""";
        var result = submit(components, "{\"rows\":[{\"price\":10}]}");
        assertThat(result.problems()).isEmpty();
        JsonNode row = result.variables().get("rows").get(0);
        assertThat(row.get("qty").asInt()).isEqualTo(1);
        assertThat(row.get("total").asInt()).isEqualTo(10);
        assertThat(row.get("inner").asString()).isEqualTo("IN");
    }

    // --- runtime-4: computed self/cycle -------------------------------------

    @Test
    void computedSelfReferenceAndCycleRejected() throws Exception {
        assertThat(definitionProblems(
                "{\"id\":\"x\",\"type\":\"number\",\"variable\":\"x\","
                        + "\"computed\":\"x + 1\"}"))
                .contains("invalidExpression");
        assertThat(definitionProblems(
                "{\"id\":\"x\",\"type\":\"number\",\"variable\":\"x\","
                        + "\"computed\":\"y + 1\"},"
                        + "{\"id\":\"y\",\"type\":\"number\",\"variable\":\"y\","
                        + "\"computed\":\"x + 1\"}"))
                .contains("invalidExpression");
        // A plain chain is fine.
        assertThat(definitionProblems(
                "{\"id\":\"a\",\"type\":\"number\",\"variable\":\"a\"},"
                        + "{\"id\":\"b\",\"type\":\"number\",\"variable\":\"b\","
                        + "\"computed\":\"a + 1\"},"
                        + "{\"id\":\"c\",\"type\":\"number\",\"variable\":\"c\","
                        + "\"computed\":\"b + 1\"}"))
                .isEmpty();
    }

    // --- runtime-5: division by zero / empty --------------------------------

    @Test
    void computedDivisionByZeroIsEmptyNot422() throws Exception {
        String components = """
                {"id":"a","type":"number","variable":"a"},
                {"id":"b","type":"number","variable":"b"},
                {"id":"ratio","type":"number","variable":"ratio","computed":"a / b"}""";
        var zero = submit(components, "{\"a\":2,\"b\":0}");
        assertThat(zero.problems()).isEmpty();
        assertThat(zero.variables().has("ratio")).isFalse();

        var empty = submit(components, "{}");
        assertThat(empty.problems()).isEmpty();
        assertThat(empty.variables().has("ratio")).isFalse();

        var ok = submit(components, "{\"a\":6,\"b\":2}");
        assertThat(ok.problems()).isEmpty();
        assertThat(ok.variables().get("ratio").asInt()).isEqualTo(3);
    }

    // --- runtime-6: richText/signature required -----------------------------

    @Test
    void richTextWithoutTextIsEmptyAndSignatureMustBePng() throws Exception {
        String rich = "{\"id\":\"r\",\"type\":\"richText\",\"variable\":\"r\","
                + "\"required\":true}";
        assertThat(submit(rich, "{\"r\":\"<p></p>\"}").problems())
                .anyMatch(p -> "required".equals(p.problemId()));
        assertThat(submit(rich, "{\"r\":\"<script>alert(1)</script>\"}").problems())
                .anyMatch(p -> "required".equals(p.problemId()));
        assertThat(submit(rich, "{\"r\":\"<p>hello</p>\"}").problems()).isEmpty();

        String signature = "{\"id\":\"sig\",\"type\":\"signature\","
                + "\"variable\":\"sig\",\"required\":true}";
        assertThat(submit(signature, "{\"sig\":\"not-a-png\"}").problems()).isNotEmpty();
        assertThat(submit(signature,
                "{\"sig\":\"data:image/svg+xml,<svg onload=alert(1)>\"}").problems())
                .isNotEmpty();
        byte[] png = new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0};
        String dataUri = "data:image/png;base64,"
                + Base64.getEncoder().encodeToString(png);
        assertThat(submit(signature, "{\"sig\":\"" + dataUri + "\"}").problems())
                .isEmpty();
    }

    // --- runtime-7: definition choice/subform/default -----------------------

    @Test
    void unusableChoiceSubformAndDefaultDefinitionsRejected() throws Exception {
        // Select without datasource/options, empty options, duplicate values.
        assertThat(definitionProblems(
                "{\"id\":\"s\",\"type\":\"select\",\"variable\":\"s\"}"))
                .isNotEmpty();
        assertThat(definitionProblems(
                "{\"id\":\"s\",\"type\":\"select\",\"variable\":\"s\","
                        + "\"datasource\":{\"type\":\"static\",\"options\":[]}}"))
                .isNotEmpty();
        assertThat(definitionProblems(
                "{\"id\":\"s\",\"type\":\"select\",\"variable\":\"s\","
                        + "\"datasource\":{\"type\":\"static\",\"options\":["
                        + "{\"label\":\"A\",\"value\":\"a\"},"
                        + "{\"label\":\"A2\",\"value\":\"a\"}]}}"))
                .isNotEmpty();
        assertThat(definitionProblems(STATIC_SELECT)).isEmpty();
        // Empty subform.
        assertThat(definitionProblems(
                "{\"id\":\"rows\",\"type\":\"subform\",\"variable\":\"rows\","
                        + "\"components\":[]}"))
                .isNotEmpty();
        // Defaults of the wrong type / outside the options.
        assertThat(definitionProblems(
                "{\"id\":\"d\",\"type\":\"date\",\"variable\":\"d\","
                        + "\"defaultValue\":\"not-a-date\"}"))
                .isNotEmpty();
        assertThat(definitionProblems(
                "{\"id\":\"n\",\"type\":\"number\",\"variable\":\"n\","
                        + "\"defaultValue\":\"abc\"}"))
                .isNotEmpty();
        assertThat(definitionProblems(
                "{\"id\":\"s\",\"type\":\"select\",\"variable\":\"s\","
                        + "\"defaultValue\":\"zzz\",\"datasource\":{\"type\":\"static\","
                        + "\"options\":[{\"label\":\"A\",\"value\":\"a\"}]}}"))
                .isNotEmpty();
    }

    // --- adv-2: linkTemplate scheme allowlist -------------------------------

    @Test
    void linkTemplateSchemeAllowlist() throws Exception {
        String table = """
                {"id":"t","type":"taskList","columns":[
                  {"name":"name","cellType":"link","linkTemplate":"%s"}]}""";
        assertThat(definitionProblems(table.formatted("/tasks/{id}"))).isEmpty();
        assertThat(definitionProblems(table.formatted("https://example.com/{id}")))
                .isEmpty();
        assertThat(definitionProblems(table.formatted("javascript:alert(1)")))
                .isNotEmpty();
        assertThat(definitionProblems(table.formatted("data:text/html,hi")))
                .isNotEmpty();
        assertThat(definitionProblems(table.formatted("//evil.example/{id}")))
                .isNotEmpty();
    }

    // --- adv-3: iframe https-or-relative contract ---------------------------

    @Test
    void iframeHttpsOrRelativeOnly() throws Exception {
        assertThat(definitionProblems(
                "{\"id\":\"f\",\"type\":\"iframe\",\"src\":\"https://example.com/x\"}"))
                .isEmpty();
        assertThat(definitionProblems(
                "{\"id\":\"f\",\"type\":\"iframe\",\"src\":\"/embed/report\"}"))
                .isEmpty();
        assertThat(definitionProblems(
                "{\"id\":\"f\",\"type\":\"iframe\",\"src\":\"http://example.com/x\"}"))
                .isNotEmpty();
        assertThat(definitionProblems(
                "{\"id\":\"f\",\"type\":\"iframe\",\"src\":\"javascript:alert(1)\"}"))
                .isNotEmpty();
    }

    // --- adv-4: masterDetail source + detail/columns ------------------------

    @Test
    void masterDetailRequiresSourceAndDetailOrColumns() throws Exception {
        assertThat(definitionProblems("{\"id\":\"md\",\"type\":\"masterDetail\"}"))
                .isNotEmpty();
        assertThat(definitionProblems(
                "{\"id\":\"md\",\"type\":\"masterDetail\","
                        + "\"datasource\":{\"type\":\"dataObject\","
                        + "\"definitionKey\":\"customer\"}}"))
                .isNotEmpty();
        assertThat(definitionProblems(
                "{\"id\":\"md\",\"type\":\"masterDetail\","
                        + "\"columns\":[{\"name\":\"name\"}],"
                        + "\"datasource\":{\"type\":\"dataObject\","
                        + "\"definitionKey\":\"customer\"},"
                        + "\"detailComponents\":[{\"id\":\"d\",\"type\":\"textDisplay\","
                        + "\"text\":\"Detail\"}]}"))
                .isEmpty();
    }

    // --- adv-5: legacy script literal assignments ---------------------------

    @Test
    void legacyScriptActionMustBeLiteralAssignments() throws Exception {
        assertThat(definitionProblems(
                "{\"id\":\"b\",\"type\":\"actionButton\",\"label\":\"Run\","
                        + "\"action\":{\"kind\":\"script\",\"script\":\"return 1;\"}}"))
                .isNotEmpty();
        assertThat(definitionProblems(
                "{\"id\":\"b\",\"type\":\"actionButton\",\"label\":\"Run\","
                        + "\"action\":{\"kind\":\"script\","
                        + "\"script\":\"status = 'done'\"}}"))
                .isEmpty();
    }

    // --- adv-11: formKey subform --------------------------------------------

    @Test
    void formKeySubformSelfReferenceRejectedAndRawSubmitRejected()
            throws Exception {
        assertThat(definitionProblems(
                "{\"id\":\"rows\",\"type\":\"subform\",\"variable\":\"rows\","
                        + "\"repeat\":true,\"formKey\":\"matrixForm\"}"))
                .isNotEmpty();
        String referenced = """
                {"id":"rows","type":"subform","variable":"rows","repeat":true,
                 "formKey":"otherForm"}""";
        var result = submit(referenced,
                "{\"rows\":[{\"note\":\"<script>alert(1)</script>\","
                        + "\"isAdmin\":true}]}");
        assertThat(result.problems()).isNotEmpty();
        assertThat(result.variables().has("rows")).isFalse();
    }

    // --- adv-12/13: caps, polling floor, scopeType --------------------------

    @Test
    void capsPollingFloorAndScopeType() throws Exception {
        assertThat(definitionProblems(
                "{\"id\":\"t\",\"type\":\"taskList\",\"maxRows\":100000}"))
                .isNotEmpty();
        assertThat(definitionProblems(
                "{\"id\":\"f\",\"type\":\"iframe\",\"src\":\"/x\",\"height\":1000000000}"))
                .isNotEmpty();
        assertThat(definitionProblems(
                "{\"id\":\"c\",\"type\":\"chart\",\"data\":[{\"label\":\"A\",\"value\":1}],"
                        + "\"pollingSeconds\":0.001}"))
                .isNotEmpty();
        assertThat(definitionProblems(
                "{\"id\":\"c\",\"type\":\"chart\",\"data\":[{\"label\":\"A\",\"value\":1}],"
                        + "\"pollingSeconds\":30}"))
                .isEmpty();
        assertThat(definitionProblems(
                "{\"id\":\"t\",\"type\":\"textDisplay\",\"text\":\"x\","
                        + "\"scopeType\":\"task\"}"))
                .isNotEmpty();
        assertThat(definitionProblems(
                "{\"id\":\"t\",\"type\":\"textDisplay\",\"text\":\"x\","
                        + "\"scopeType\":\"case\"}"))
                .isEmpty();
    }
}
