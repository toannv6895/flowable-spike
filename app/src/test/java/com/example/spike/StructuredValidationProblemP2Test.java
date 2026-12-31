package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.example.spike.form.application.FormDefinitionValidator;
import com.example.spike.form.application.FormValidationServiceImpl;
import com.example.spike.page.application.PageDefinitionValidator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * Page/Form P2 V1/V2 seeded: structured errors code/path/message/
 * suggestion dùng chung, Page không làm mất variable/path của Form,
 * lỗi cũ (problemId/description) giữ nguyên.
 */
class StructuredValidationProblemP2Test {

    private final ObjectMapper mapper = new ObjectMapper();
    private final FormDefinitionValidator formValidator =
            new FormDefinitionValidator();
    private final PageDefinitionValidator pageValidator =
            new PageDefinitionValidator(new FormValidationServiceImpl());

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    @Test
    void formProblemsAreStructuredWithNestedPath() throws Exception {
        var problems = formValidator.validate(json(
                "{\"key\":\"qaForm\",\"name\":\"QA\",\"components\":["
                        + "{\"id\":\"p1\",\"type\":\"panel\",\"label\":\"P\","
                        + "\"components\":[{\"id\":\"l1\",\"type\":\"link\","
                        + "\"label\":\"Mo\",\"href\":\"javascript:alert(1)\"}]}"
                        + "],\"outcomes\":[]}"));
        assertThat(problems).isNotEmpty();
        var link = problems.stream()
                .filter(p -> p.description().contains("Link href"))
                .findFirst().orElseThrow();
        assertThat(link.code()).isEqualTo(link.problemId());
        assertThat(link.message()).isEqualTo(link.description());
        assertThat(link.path()).isEqualTo("components[0].components[0]");
        assertThat(link.suggestion()).isNotBlank()
                .doesNotContain(link.code());
        // Mọi problem đều structured, không problem nào thiếu code/message.
        assertThat(problems).allSatisfy(p -> {
            assertThat(p.code()).isNotBlank();
            assertThat(p.message()).isNotBlank();
            assertThat(p.suggestion()).isNotBlank();
        });
    }

    @Test
    void pageProblemsKeepFormVariableAndPath() throws Exception {
        String component = "{\"id\":\"l1\",\"type\":\"link\",\"label\":\"Mo\","
                + "\"href\":\"javascript:alert(1)\"}";
        var pageProblems = pageValidator.validate(json(
                "{\"key\":\"qaPage\",\"name\":\"QA\",\"modelType\":\"page\","
                        + "\"schemaVersion\":2,\"components\":["
                        + component + "]}"));
        var link = pageProblems.stream()
                .filter(p -> p.description().contains("Link href"))
                .findFirst().orElseThrow();
        assertThat(link.code()).isEqualTo(link.problemId());
        assertThat(link.message()).isEqualTo(link.description());
        assertThat(link.path()).isEqualTo("components[0]");
        assertThat(link.suggestion()).isNotBlank()
                .doesNotContain(link.code());
        assertThat(pageProblems).allSatisfy(p -> {
            assertThat(p.code()).isNotBlank();
            assertThat(p.message()).isNotBlank();
            assertThat(p.suggestion()).isNotBlank();
            assertThat(p.path()).isNotBlank();
        });
    }

    @Test
    void topLevelProblemsHaveFieldPathAndOldErrorsKept() throws Exception {
        var formProblems = formValidator.validate(json(
                "{\"components\":[]}"));
        List<String> ids = formProblems.stream()
                .map(p -> p.problemId()).toList();
        assertThat(ids).contains("missingKey", "missingName",
                "invalidComponents");
        assertThat(formProblems.stream()
                .filter(p -> p.problemId().equals("missingKey"))
                .findFirst().orElseThrow().path()).isEqualTo("key");
        assertThat(formProblems.stream()
                .filter(p -> p.problemId().equals("missingName"))
                .findFirst().orElseThrow().path()).isEqualTo("name");

        var pageProblems = pageValidator.validate(json(
                "{\"components\":[]}"));
        assertThat(pageProblems.stream().map(p -> p.problemId()).toList())
                .contains("missingKey", "missingName", "invalidComponents");
        assertThat(pageProblems).allSatisfy(p ->
                assertThat(p.path()).isNotBlank());
    }

    @Test
    void structuredFieldsSerializeAndLegacyFieldsKept() throws Exception {
        var problem = com.example.spike.form.api.ValidationProblem
                .ofVariable("required", "code", "Code is required")
                .atPath("components[0]");
        String json = mapper.writeValueAsString(problem);
        assertThat(json).contains("\"problemId\":\"required\"")
                .contains("\"variable\":\"code\"")
                .contains("\"description\":\"Code is required\"")
                .contains("\"code\":\"required\"")
                .contains("\"path\":\"components[0]\"")
                .contains("\"message\":\"Code is required\"")
                .contains("\"suggestion\":");
        var pageProblem = com.example.spike.page.api.ValidationProblem
                .from(problem);
        assertThat(pageProblem.variable()).isEqualTo("code");
        assertThat(pageProblem.path()).isEqualTo("components[0]");
    }

    @Test
    void duplicateIdPathPointsAtSecondComponentBothValidators()
            throws Exception {
        String components = "[{\"id\":\"a\",\"type\":\"text\",\"label\":\"A\","
                + "\"variable\":\"a\"},{\"id\":\"a\",\"type\":\"text\","
                + "\"label\":\"B\",\"variable\":\"b\"}]";
        var formProblems = formValidator.validate(json(
                "{\"key\":\"qaForm\",\"name\":\"QA\",\"components\":"
                        + components + ",\"outcomes\":[]}"));
        assertThat(formProblems.stream()
                .filter(p -> p.problemId().equals("duplicateComponentId"))
                .findFirst().orElseThrow().path())
                .isEqualTo("components[1]");
        var pageProblems = pageValidator.validate(json(
                "{\"key\":\"qaPage\",\"name\":\"QA\",\"components\":"
                        + components + "}"));
        assertThat(pageProblems.stream()
                .filter(p -> p.problemId().equals("duplicateComponentId"))
                .findFirst().orElseThrow().path())
                .isEqualTo("components[1]");
    }
}
