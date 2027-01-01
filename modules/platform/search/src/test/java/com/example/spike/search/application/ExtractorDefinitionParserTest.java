package com.example.spike.search.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** B0 contract: every validation rule, positive and negative. */
class ExtractorDefinitionParserTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode json(String text) {
        return mapper.readTree(text);
    }

    private ExtractorDefinition parse(String text) {
        return ExtractorDefinitionParser.parse(json(text), null);
    }

    private void invalid(String text, String messagePart) {
        assertThatThrownBy(() -> parse(text))
                .isInstanceOf(ExtractorDefinitionException.class)
                .hasMessageContaining(messagePart)
                .extracting(e -> ((ExtractorDefinitionException) e)
                        .getStatus())
                .isEqualTo(422);
    }

    private static final String VALID = """
            {"key":"loanFields","name":"Loan","extends":"case-instances",
             "futureField":{"x":1},
             "variableProperties":[
               {"name":"customerName","type":"string","analyzer":"standard"},
               {"name":"amount","type":"double"}],
             "variableExtractors":[
               {"filter":{"name":"customer","scopeDefinitionKey":null},
                "path":"/name","to":"customerNameVirtual","type":"string"},
               {"filter":{"name":"loanAmount","scopeDefinitionKey":"loan"},
                "to":"amount","type":"double",
                "transform":true,"transformExpression":"value * 2"}]}
            """;

    @Test
    void validDefinitionParsesAndRoundTripsUnknownFields() {
        ExtractorDefinition definition = parse(VALID);
        assertThat(definition.key()).isEqualTo("loanFields");
        assertThat(definition.extendsType()).isEqualTo("case-instances");
        assertThat(definition.variableProperties()).hasSize(2);
        assertThat(definition.variableProperties().get(1).analyzer())
                .isEqualTo("keyword");
        assertThat(definition.variableExtractors().get(0)
                .scopeDefinitionKey()).isNull();
        assertThat(definition.variableExtractors().get(0)
                .pathSegments()).containsExactly("name");
        assertThat(definition.variableExtractors().get(1)
                .customFieldMode()).isTrue();
        assertThat(definition.content().path("futureField").path("x")
                .asInt()).isEqualTo(1);
        // Explicit-null scope survives verbatim.
        assertThat(definition.content().path("variableExtractors")
                .get(0).path("filter").get("scopeDefinitionKey")
                .isNull()).isTrue();
    }

    @Test
    void extendsEnumEnforced() {
        for (String type : new String[] {"tasks", "case-instances",
                "process-instances", "work"}) {
            assertThat(parse("{\"key\":\"k\",\"extends\":\"" + type
                    + "\"}").extendsType()).isEqualTo(type);
        }
        invalid("{\"key\":\"k\",\"extends\":\"cases\"}", "extends");
        invalid("{\"key\":\"k\"}", "extends");
    }

    @Test
    void keyValidation() {
        invalid("{\"extends\":\"work\"}", "key");
        invalid("{\"key\":\"1bad\",\"extends\":\"work\"}", "key");
        assertThatThrownBy(() -> ExtractorDefinitionParser.parse(
                json("{\"key\":\"other\",\"extends\":\"work\"}"), "k"))
                .isInstanceOf(ExtractorDefinitionException.class)
                .hasMessageContaining("path key");
    }

    @Test
    void variablePropertyRules() {
        invalid(prop("{\"name\":\"1x\",\"type\":\"string\"}"), "name");
        invalid(prop("{\"name\":\"status\",\"type\":\"string\"}"),
                "reserved");
        invalid(prop("{\"name\":\"apiToken\",\"type\":\"string\"}"),
                "sensitive");
        invalid(prop("{\"name\":\"f\",\"type\":\"text\"}"), "type");
        invalid(prop("{\"name\":\"f\",\"type\":\"string\","
                + "\"analyzer\":\"ngram\"}"), "analyzer");
        invalid(prop("{\"name\":\"f\",\"type\":\"long\","
                + "\"analyzer\":\"standard\"}"), "string fields only");
        invalid("{\"key\":\"k\",\"extends\":\"work\","
                + "\"variableProperties\":[{\"name\":\"f\","
                + "\"type\":\"string\"},{\"name\":\"f\","
                + "\"type\":\"string\"}]}", "Duplicate");
    }

    private String prop(String entry) {
        return "{\"key\":\"k\",\"extends\":\"work\","
                + "\"variableProperties\":[" + entry + "]}";
    }

    @Test
    void filterRules() {
        invalid(extractor("{\"filter\":{\"name\":\"v\",\"type\":\"x\"},"
                + "\"path\":\"/a\",\"to\":\"t\",\"type\":\"string\"}"),
                "not supported");
        invalid(extractor("{\"filter\":{},\"path\":\"/a\",\"to\":\"t\","
                + "\"type\":\"string\"}"), "filter.name");
        invalid(extractor("{\"filter\":{\"name\":\"userPassword\"},"
                + "\"path\":\"/a\",\"to\":\"t\",\"type\":\"string\"}"),
                "sensitive");
        invalid(extractor("{\"filter\":{\"name\":\"v\","
                + "\"scopeDefinitionKey\":\" \"},\"path\":\"/a\","
                + "\"to\":\"t\",\"type\":\"string\"}"),
                "scopeDefinitionKey");
        invalid(extractor("{\"path\":\"/a\",\"to\":\"t\","
                + "\"type\":\"string\"}"), "filter");
    }

    private String extractor(String entry) {
        return "{\"key\":\"k\",\"extends\":\"work\","
                + "\"variableExtractors\":[" + entry + "]}";
    }

    @Test
    void pathRules() {
        invalid(extractor(pathEntry("\"a/b\"")), "JSON Pointer");
        invalid(extractor(pathEntry("\"\"")), "JSON Pointer");
        invalid(extractor(pathEntry("\"/a//b\"")), "empty segment");
        invalid(extractor(pathEntry("\"/a~2b\"")), "escape");
        invalid(extractor(pathEntry("\"/customer/password\"")),
                "sensitive");
        invalid(extractor(pathEntry("\"/" + "a".repeat(512) + "\"")),
                "512");
        String deep = "/" + "a/".repeat(32) + "a";
        invalid(extractor(pathEntry("\"" + deep + "\"")), "depth");
        ExtractorDefinition ok = parse(extractor(
                pathEntry("\"/a~1b/c~0d/0\"")));
        assertThat(ok.variableExtractors().get(0).pathSegments())
                .containsExactly("a/b", "c~d", "0");
    }

    private String pathEntry(String pathJson) {
        return "{\"filter\":{\"name\":\"v\"},\"path\":" + pathJson
                + ",\"to\":\"t\",\"type\":\"string\"}";
    }

    @Test
    void targetModeRules() {
        // Custom field not declared.
        invalid(extractor("{\"filter\":{\"name\":\"v\"},\"to\":\"t\","
                + "\"type\":\"string\"}"), "declared");
        // Declared but type mismatch.
        invalid("{\"key\":\"k\",\"extends\":\"work\","
                + "\"variableProperties\":[{\"name\":\"t\","
                + "\"type\":\"long\"}],\"variableExtractors\":["
                + "{\"filter\":{\"name\":\"v\"},\"to\":\"t\","
                + "\"type\":\"string\"}]}", "does not match");
        // Virtual variable overlapping declared field.
        invalid("{\"key\":\"k\",\"extends\":\"work\","
                + "\"variableProperties\":[{\"name\":\"t\","
                + "\"type\":\"string\"}],\"variableExtractors\":["
                + "{\"filter\":{\"name\":\"v\"},\"path\":\"/a\","
                + "\"to\":\"t\",\"type\":\"string\"}]}", "overlaps");
        // Duplicate target across modes.
        invalid("{\"key\":\"k\",\"extends\":\"work\","
                + "\"variableExtractors\":["
                + "{\"filter\":{\"name\":\"a\"},\"path\":\"/x\","
                + "\"to\":\"t\",\"type\":\"string\"},"
                + "{\"filter\":{\"name\":\"b\"},\"path\":\"/y\","
                + "\"to\":\"t\",\"type\":\"string\"}]}",
                "Duplicate extractor target");
        invalid(extractor("{\"filter\":{\"name\":\"v\"},"
                + "\"path\":\"/a\",\"to\":\"secretValue\","
                + "\"type\":\"string\"}"), "sensitive");
    }

    @Test
    void transformFlagPairing() {
        invalid(extractor("{\"filter\":{\"name\":\"v\"},"
                + "\"path\":\"/a\",\"to\":\"t\",\"type\":\"string\","
                + "\"transform\":true}"), "transformExpression");
        invalid(extractor("{\"filter\":{\"name\":\"v\"},"
                + "\"path\":\"/a\",\"to\":\"t\",\"type\":\"string\","
                + "\"transformExpression\":\"upper(value)\"}"),
                "transform: true");
        invalid(extractor("{\"filter\":{\"name\":\"v\"},"
                + "\"path\":\"/a\",\"to\":\"t\",\"type\":\"string\","
                + "\"transform\":\"yes\","
                + "\"transformExpression\":\"upper(value)\"}"),
                "boolean");
    }

    @Test
    void capsEnforced() {
        StringBuilder props = new StringBuilder();
        for (int i = 0; i < 51; i++) {
            props.append(i == 0 ? "" : ",")
                    .append("{\"name\":\"f").append(i)
                    .append("\",\"type\":\"string\"}");
        }
        invalid("{\"key\":\"k\",\"extends\":\"work\","
                + "\"variableProperties\":[" + props + "]}", "50");
        StringBuilder extractors = new StringBuilder();
        for (int i = 0; i < 101; i++) {
            extractors.append(i == 0 ? "" : ",")
                    .append("{\"filter\":{\"name\":\"v\"},"
                            + "\"path\":\"/a\",\"to\":\"t").append(i)
                    .append("\",\"type\":\"string\"}");
        }
        invalid("{\"key\":\"k\",\"extends\":\"work\","
                + "\"variableExtractors\":[" + extractors + "]}", "100");
    }

    @Test
    void variablePropertiesObjectMapShapeParsesCanonically() {
        // Documented Flowable shape {field:{type,analyzer}} must
        // parse to the same canonical list as the authoring array,
        // and the stored content keeps the object shape verbatim.
        ExtractorDefinition definition = parse("""
                {"key":"loanFields","extends":"case-instances",
                 "variableProperties":{
                   "customerName":{"type":"string","analyzer":"standard"},
                   "amount":{"type":"double"}},
                 "variableExtractors":[
                   {"filter":{"name":"loanAmount"},"to":"amount",
                    "type":"double"}]}
                """);
        assertThat(definition.variableProperties())
                .extracting(ExtractorDefinition.VariableProperty::name)
                .containsExactly("customerName", "amount");
        assertThat(definition.variableProperties().get(0).analyzer())
                .isEqualTo("standard");
        assertThat(definition.variableProperties().get(1).analyzer())
                .isEqualTo("keyword");
        assertThat(definition.content().path("variableProperties")
                .isObject()).isTrue();
        // Same validation in object shape: reserved, sensitive,
        // bad analyzer, non-object spec, mismatched inner name.
        invalid("{\"key\":\"k\",\"extends\":\"work\","
                + "\"variableProperties\":{\"status\":"
                + "{\"type\":\"string\"}}}",
                "reserved");
        invalid("{\"key\":\"k\",\"extends\":\"work\","
                + "\"variableProperties\":{\"apiToken\":"
                + "{\"type\":\"string\"}}}",
                "sensitive");
        invalid("{\"key\":\"k\",\"extends\":\"work\","
                + "\"variableProperties\":{\"amount\":"
                + "{\"type\":\"double\",\"analyzer\":\"standard\"}}}",
                "string fields only");
        invalid("{\"key\":\"k\",\"extends\":\"work\","
                + "\"variableProperties\":{\"amount\":\"double\"}}",
                "must be an object");
        invalid("{\"key\":\"k\",\"extends\":\"work\","
                + "\"variableProperties\":{\"amount\":"
                + "{\"name\":\"other\",\"type\":\"double\"}}}",
                "must match");
        invalid("{\"key\":\"k\",\"extends\":\"work\","
                + "\"variableProperties\":\"amount\"}",
                "array or an object map");
    }
}
