package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import com.example.spike.form.application.FormP0GridValidator;
import com.example.spike.form.api.ValidationProblem;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** P0 slice B: gridData/propertyGrid/splitter/masterDetail contract. */
class FormP0GridElementsTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    @Test
    void definitionValidationRejectsBadConfigs() throws Exception {
        List<ValidationProblem> problems = new java.util.ArrayList<>();
        FormP0GridValidator.validateDefinition(json("""
                {"id":"g","type":"gridData","label":"G","variable":"sel",
                 "gridData":{"rowKeyField":"bad field!"},"selectable":"many"}
                """), "gridData", problems);
        assertThat(problems).hasSizeGreaterThanOrEqualTo(3);

        problems.clear();
        FormP0GridValidator.validateDefinition(json("""
                {"id":"p","type":"propertyGrid","label":"P","variable":"attrs",
                 "propertyGrid":{"fields":[
                   {"name":"name","type":"text"},
                   {"name":"name","type":"bogus"},
                   {"name":"level","type":"select"}]}}
                """), "propertyGrid", problems);
        assertThat(problems).hasSizeGreaterThanOrEqualTo(3);

        problems.clear();
        FormP0GridValidator.validateDefinition(json("""
                {"id":"s","type":"splitter","label":"S",
                 "splitter":{"orientation":"diagonal","sizes":[1,99]},
                 "sections":[{"label":"A","components":[]}]}
                """), "splitter", problems);
        assertThat(problems).hasSizeGreaterThanOrEqualTo(3);

        problems.clear();
        FormP0GridValidator.validateDefinition(json("""
                {"id":"m","type":"masterDetail","label":"M",
                 "masterDetail":{"layout":"splitter","sizes":[45,55],
                   "searchFields":["code","name"],"rowKeyField":"code"},
                 "query":{"source":"dataObject","definitionKey":"customer",
                   "filters":[]},
                 "columns":[{"name":"code","label":"Code"}],
                 "detailComponents":[]}
                """), "masterDetail", problems);
        assertThat(problems).isEmpty();
    }

    @Test
    void propertyGridSubmissionStripsPermissionAndCoerces()
            throws Exception {
        JsonNode component = json("""
                {"id":"p","type":"propertyGrid","label":"P","variable":"attrs",
                 "propertyGrid":{"fields":[
                   {"name":"name","type":"text","required":true},
                   {"name":"qty","type":"number","min":0,"max":10},
                   {"name":"cost","type":"number","sensitive":true,
                    "permissionGroups":["accounting"]},
                   {"name":"level","type":"select",
                    "options":[{"label":"A","value":"a"}]}]}}
                """);
        List<ValidationProblem> problems = new java.util.ArrayList<>();
        JsonNode cleaned = FormP0GridValidator.cleanSubmission(component,
                "propertyGrid",
                json("{\"name\":\"An\",\"qty\":\"3\",\"cost\":5,"
                        + "\"level\":\"a\",\"junk\":1}"),
                "attrs", Set.of("sales"), false, problems);
        assertThat(problems).isEmpty();
        assertThat(cleaned.toString())
                .isEqualTo("{\"name\":\"An\",\"qty\":3,\"level\":\"a\"}");

        problems.clear();
        JsonNode rejected = FormP0GridValidator.cleanSubmission(component,
                "propertyGrid", json("{\"qty\":99}"), "attrs",
                Set.of("sales"), false, problems);
        assertThat(rejected).isNotNull();
        assertThat(problems).hasSize(2);
    }

    @Test
    void gridDataPermissionAndSelectionShape() throws Exception {
        JsonNode component = json("""
                {"id":"g","type":"gridData","label":"G","variable":"sel",
                 "permissionGroups":["accounting"],
                 "query":{"source":"dataObject","definitionKey":"customer",
                   "filters":[]}}
                """);
        List<ValidationProblem> problems = new java.util.ArrayList<>();
        JsonNode denied = FormP0GridValidator.cleanSubmission(component,
                "gridData", json("\"KH01\""), "sel", Set.of("sales"),
                false, problems);
        assertThat(denied).isNull();
        assertThat(problems).singleElement()
                .extracting(ValidationProblem::problemId)
                .isEqualTo("componentPermissionDenied");

        problems.clear();
        JsonNode allowed = FormP0GridValidator.cleanSubmission(component,
                "gridData", json("\"KH01\""), "sel",
                Set.of("accounting"), false, problems);
        assertThat(problems).isEmpty();
        assertThat(allowed.asString()).isEqualTo("KH01");
    }

    @Test
    void sensitivePropertyMaskedForAudit() throws Exception {
        JsonNode components = json("""
                [{"id":"s","type":"splitter","label":"S","sections":[
                  {"label":"A","components":[
                    {"id":"p","type":"propertyGrid","label":"P",
                     "variable":"attrs","propertyGrid":{"fields":[
                       {"name":"name","type":"text"},
                       {"name":"secret","type":"password"}]}}]},
                  {"label":"B","components":[]}]}]
                """);
        ObjectNode variables = (ObjectNode) json(
                "{\"attrs\":{\"name\":\"An\",\"secret\":\"x\"}}");
        FormP0GridValidator.maskSensitiveProperties(components, variables,
                "••••••");
        assertThat(variables.path("attrs").path("secret").asString())
                .isEqualTo("••••••");
        assertThat(variables.path("attrs").path("name").asString())
                .isEqualTo("An");
    }
}
