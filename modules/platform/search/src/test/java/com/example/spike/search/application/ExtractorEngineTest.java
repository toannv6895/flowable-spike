package com.example.spike.search.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.expression.application.DefaultExpressionEngine;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * B3 pure-engine tests: scope/extends matching, JSON Pointer walk
 * over Map/List/JSON-string, coercion table, caps, sensitive
 * masking and never-fail warnings. Definitions are built through
 * the real B0 parser so the contract is exercised end to end.
 */
class ExtractorEngineTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final ExtractorTransform TRANSFORM = transform();

    private static ExtractorTransform transform() {
        var engine = new DefaultExpressionEngine();
        return new ExtractorTransform(engine, engine, engine);
    }

    private static ExtractorEngine.Applicable definition(String json) {
        return new ExtractorEngine.Applicable(
                ExtractorDefinitionParser.parse(
                        MAPPER.readTree(json), "ext1"), 3);
    }

    private static ExtractorEngine.Result extract(String json,
                                                  String itemType,
                                                  String own,
                                                  String parent,
                                                  String parentType,
                                                  Map<String, Object>
                                                          variables) {
        return ExtractorEngine.extract(List.of(definition(json)),
                itemType, own, parent, parentType, variables, TRANSFORM);
    }

    @Test
    void customFieldAndVirtualVariableExtract() {
        String json = """
                {"key":"ext1","name":"E","extends":"case-instances",
                 "variableProperties":[{"name":"customerCode",
                   "type":"string","analyzer":"keyword"}],
                 "variableExtractors":[
                   {"filter":{"name":"customerCode",
                     "scopeDefinitionKey":"leaveCase"},
                    "to":"customerCode","type":"string"},
                   {"filter":{"name":"payload",
                     "scopeDefinitionKey":"leaveCase"},
                    "path":"/amount","to":"amount","type":"double"}]}
                """;
        var result = extract(json, "case", "leaveCase", null, null,
                Map.of("customerCode", "KH-01",
                        "payload", Map.of("amount", 1500)));
        assertThat(result.customFields()).containsKey("customerCode");
        assertThat(result.customFields().get("customerCode").value())
                .isEqualTo("KH-01");
        assertThat(result.customFields().get("customerCode")
                .analyzer()).isEqualTo("keyword");
        assertThat(result.customFields().get("customerCode")
                .extractorVersion()).isEqualTo(3);
        assertThat(result.variables()).containsEntry("amount", 1500.0);
        assertThat(result.analyzers())
                .containsEntry("customerCode", "keyword");
        assertThat(result.warnings()).isEmpty();
    }

    @Test
    void scopeMismatchAndExplicitNullScope() {
        String scoped = """
                {"key":"ext1","name":"E","extends":"work",
                 "variableProperties":[{"name":"code","type":"string"}],
                 "variableExtractors":[{"filter":{"name":"code",
                   "scopeDefinitionKey":"otherCase"},"to":"code","type":"string"}]}
                """;
        assertThat(extract(scoped, "case", "leaveCase", null, null,
                Map.of("code", "x")).customFields()).isEmpty();

        String explicitNull = """
                {"key":"ext1","name":"E","extends":"work",
                 "variableProperties":[{"name":"code","type":"string"}],
                 "variableExtractors":[{"filter":{"name":"code",
                   "scopeDefinitionKey":null},"to":"code","type":"string"}]}
                """;
        assertThat(extract(explicitNull, "process", "anyProcess",
                null, null, Map.of("code", "x")).customFields())
                .containsKey("code");
    }

    @Test
    void taskInheritsParentCaseDefinition() {
        String json = """
                {"key":"ext1","name":"E","extends":"case-instances",
                 "variableProperties":[{"name":"code","type":"string"}],
                 "variableExtractors":[{"filter":{"name":"code",
                   "scopeDefinitionKey":"leaveCase"},"to":"code","type":"string"}]}
                """;
        assertThat(extract(json, "task", "approveTask", "leaveCase",
                "case", Map.of("code", "x")).customFields())
                .containsKey("code");
        // Same task under a process parent: no inheritance.
        assertThat(extract(json, "task", "approveTask", "leaveCase",
                "process", Map.of("code", "x")).customFields())
                .isEmpty();
        // Extends tasks + scope = parent case key also applies.
        String taskScoped = json.replace("case-instances", "tasks");
        assertThat(extract(taskScoped, "task", "approveTask",
                "leaveCase", "case", Map.of("code", "x"))
                .customFields()).containsKey("code");
    }

    @Test
    void pathWalkJsonStringListAndEscapes() {
        String json = """
                {"key":"ext1","name":"E","extends":"work",
                 "variableProperties":[],
                 "variableExtractors":[
                   {"filter":{"name":"payload"},
                    "path":"/items/1/name","to":"secondName",
                    "type":"string"},
                   {"filter":{"name":"payload"},
                    "path":"/a~1b","to":"slash","type":"string"},
                   {"filter":{"name":"payload"},
                    "path":"/missing","to":"gone","type":"string"}]}
                """;
        var result = extract(json, "case", "c1", null, null,
                Map.of("payload",
                        "{\"items\":[{\"name\":\"a\"},"
                                + "{\"name\":\"b\"}],\"a/b\":\"v\"}"));
        assertThat(result.variables())
                .containsEntry("secondName", "b")
                .containsEntry("slash", "v")
                .doesNotContainKey("gone");
        assertThat(result.warnings()).anyMatch(
                w -> w.contains("not found"));
    }

    @Test
    void coercionTableAndFailuresWarnNeverThrow() {
        String json = """
                {"key":"ext1","name":"E","extends":"work",
                 "variableProperties":[
                   {"name":"qty","type":"integer"},
                   {"name":"when","type":"date"},
                   {"name":"flag","type":"boolean"}],
                 "variableExtractors":[
                   {"filter":{"name":"qty"},"to":"qty","type":"integer"},
                   {"filter":{"name":"when"},"to":"when","type":"date"},
                   {"filter":{"name":"flag"},"to":"flag","type":"boolean"}]}
                """;
        var ok = extract(json, "case", "c1", null, null, Map.of(
                "qty", "42", "when", "2026-12-27",
                "flag", "TRUE"));
        assertThat(ok.customFields().get("qty").value())
                .isEqualTo(42);
        assertThat(ok.customFields().get("when").value())
                .isInstanceOf(Instant.class);
        assertThat(ok.customFields().get("flag").value())
                .isEqualTo(true);

        var bad = extract(json, "case", "c1", null, null, Map.of(
                "qty", 1.5, "when", "not-a-date", "flag", "yes"));
        assertThat(bad.customFields()).isEmpty();
        assertThat(bad.warnings()).hasSize(3);
    }

    @Test
    void sensitiveAndNonScalarAndKeywordCapBlocked() {
        // Parser rejects sensitive names at deploy; engine must
        // still block a hand-built definition (defense in depth).
        var definition = new ExtractorDefinition("ext1", "E", "work",
                List.of(new ExtractorDefinition.VariableProperty(
                        "code", "string", "keyword"),
                        new ExtractorDefinition.VariableProperty(
                                "blob", "string", "standard")),
                List.of(
                        new ExtractorDefinition.Extractor("apiToken",
                                null, null, null, "code", "string",
                                false, null),
                        new ExtractorDefinition.Extractor("blob",
                                null, null, null, "blob", "string",
                                false, null)),
                MAPPER.createObjectNode());
        var result = ExtractorEngine.extract(
                List.of(new ExtractorEngine.Applicable(definition, 1)),
                "case", "c1", null, null,
                Map.of("apiToken", "s3cr3t",
                        "blob", Map.of("nested", 1)), TRANSFORM);
        assertThat(result.customFields()).isEmpty();
        assertThat(result.warnings()).hasSize(2);
        assertThat(result.warnings().toString())
                .doesNotContain("s3cr3t");

        String keyword = """
                {"key":"ext1","name":"E","extends":"work",
                 "variableProperties":[{"name":"code",
                   "type":"string","analyzer":"keyword"}],
                 "variableExtractors":[{"filter":{"name":"code"},
                   "to":"code","type":"string"}]}
                """;
        var capped = extract(keyword, "case", "c1", null, null,
                Map.of("code", "x".repeat(1025)));
        assertThat(capped.customFields()).isEmpty();
        assertThat(capped.warnings()).anyMatch(
                w -> w.contains("keyword"));
    }

    @Test
    void targetCapAndLaterDefinitionWins() {
        List<ExtractorDefinition.Extractor> extractors =
                new java.util.ArrayList<>();
        List<ExtractorDefinition.VariableProperty> properties =
                new java.util.ArrayList<>();
        Map<String, Object> variables = new LinkedHashMap<>();
        for (int i = 0; i < 105; i++) {
            properties.add(new ExtractorDefinition.VariableProperty(
                    "f" + i, "string", "standard"));
            extractors.add(new ExtractorDefinition.Extractor(
                    "f" + i, null, null, null, "f" + i, "string",
                    false, null));
            variables.put("f" + i, "v" + i);
        }
        var big = new ExtractorDefinition("ext1", "E", "work",
                properties, extractors, MAPPER.createObjectNode());
        var capped = ExtractorEngine.extract(
                List.of(new ExtractorEngine.Applicable(big, 1)),
                "case", "c1", null, null, variables, TRANSFORM);
        assertThat(capped.customFields()).hasSize(100);
        assertThat(capped.warnings()).anyMatch(
                w -> w.contains("cap"));

        String first = """
                {"key":"ext1","name":"E","extends":"work",
                 "variableProperties":[{"name":"code","type":"string"}],
                 "variableExtractors":[{"filter":{"name":"a"},
                   "to":"code","type":"string"}]}
                """;
        var second = new ExtractorEngine.Applicable(
                ExtractorDefinitionParser.parse(MAPPER.readTree(
                        first.replace("ext1", "ext2")
                                .replace("\"a\"", "\"b\"")), "ext2"),
                1);
        var merged = ExtractorEngine.extract(
                List.of(definition(first), second), "case", "c1",
                null, null, Map.of("a", "first", "b", "second"), TRANSFORM);
        assertThat(merged.customFields().get("code").value())
                .isEqualTo("second");
        assertThat(merged.customFields().get("code")
                .extractorKey()).isEqualTo("ext2");
    }

    @Test
    void searchTextAnalyzersFoldVietnamese() {
        assertThat(SearchText.analyze("keyword", "KH 01 Ab"))
                .containsExactly("kh 01 ab");
        assertThat(SearchText.analyze("whitespace", "Nguyễn  Văn"))
                .containsExactly("nguyễn", "văn");
        assertThat(SearchText.analyze("standard",
                "Nguyễn Văn Toàn, Đống Đa"))
                .containsExactly("nguyen", "van", "toan", "dong",
                        "da");
    }

    @Test
    void uuidAndNullSupersetTypes() {
        var definition = new ExtractorDefinition("ext1", "E", "work",
                List.of(new ExtractorDefinition.VariableProperty(
                        "refId", "uuid", "keyword")),
                List.of(new ExtractorDefinition.Extractor("ref",
                        null, null, null, "refId", "uuid", false,
                        null)),
                MAPPER.createObjectNode());
        String uuid = UUID.randomUUID().toString();
        var result = ExtractorEngine.extract(
                List.of(new ExtractorEngine.Applicable(definition, 1)),
                "case", "c1", null, null, Map.of("ref", uuid), TRANSFORM);
        assertThat(result.customFields().get("refId").value())
                .isEqualTo(UUID.fromString(uuid));
    }
}
