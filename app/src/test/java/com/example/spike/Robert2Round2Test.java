package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.example.spike.form.application.ConditionEvaluator;
import com.example.spike.form.application.FlwExpressionEvaluator;
import com.example.spike.form.application.FormDefinitionValidator;
import com.example.spike.form.application.FormSubmissionValidator;
import com.example.spike.form.application.FormValidationServiceImpl;
import com.example.spike.form.application.RichTextSanitizer;
import com.example.spike.page.api.ValidationProblem;
import com.example.spike.page.application.PageDefinitionValidator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * Robert 30/12/2026 vòng 2 seeded regression:
 * (1) expressionSemanticsVersion 2 phải được backend đọc đúng phiên bản
 *     (validator + submission computed/default/custom), v1 giữ nguyên;
 * (2) validator Page/Form dùng chung các nhóm trước đây chỉ Form có
 *     (choice/slider/container/computed/outcomes/datasource/depth/
 *     layout/chart/columns/variable) — cùng JSON cùng verdict.
 */
class Robert2Round2Test {

    private final ObjectMapper mapper = new ObjectMapper();
    private final PageDefinitionValidator pageValidator =
            new PageDefinitionValidator(new FormValidationServiceImpl());
    private final FormDefinitionValidator formValidator =
            new FormDefinitionValidator();
    private final FormSubmissionValidator submissionValidator =
            new FormSubmissionValidator(
                    new ConditionEvaluator(new FlwExpressionEvaluator()),
                    new RichTextSanitizer());

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    private List<String> pageProblems(String components) throws Exception {
        return pageProblems(components, "");
    }

    private List<String> pageProblems(String components, String extra)
            throws Exception {
        return pageValidator.validate(json(
                "{\"key\":\"qaPage\",\"name\":\"QA\",\"modelType\":\"page\",\"schemaVersion\":2,\"components\":["
                        + components + "]" + extra + "}"))
                .stream().map(ValidationProblem::description).toList();
    }

    private List<String> formProblems(String components, String extra)
            throws Exception {
        return formValidator.validate(json(
                "{\"key\":\"qaForm\",\"name\":\"QA\",\"components\":["
                        + components + "],\"outcomes\":[{\"value\":\"submit\"}]"
                        + extra + "}"))
                .stream().map(p -> p.description()).toList();
    }

    // --- expression v2 ---------------------------------------------------

    @Test
    void v2OnlyFunctionValidatesAndComputesOnServer() throws Exception {
        String components = """
                {"id":"name","type":"text","variable":"name","label":"Ten"},
                {"id":"clean","type":"text","variable":"clean","label":"Sach",
                 "computed":"trim(name)"}""";
        // v2: trim là hàm chỉ-v2, designer validate được thì deploy được.
        assertThat(formProblems(components,
                ",\"expressionSemanticsVersion\":2")).isEmpty();
        assertThat(pageProblems(components,
                ",\"expressionSemanticsVersion\":2")).isEmpty();
        // v1 (không cờ): vẫn bị từ chối như trước, không đổi hành vi cũ.
        assertThat(formProblems(components, ""))
                .anyMatch(d -> d.contains("computed"));
        // Submission v2 tính lại đúng trim, không rơi về v1.
        JsonNode definition = json("""
                {"key":"v2Form","name":"F","expressionSemanticsVersion":2,
                 "components":[
                   {"id":"name","type":"text","variable":"name","label":"Ten"},
                   {"id":"clean","type":"text","variable":"clean","label":"Sach",
                    "computed":"trim(name)"},
                   {"id":"total","type":"number","variable":"total","label":"Tong",
                    "computed":"a + b"},
                   {"id":"a","type":"number","variable":"a","label":"A"},
                   {"id":"b","type":"number","variable":"b","label":"B"}],
                 "outcomes":[{"value":"submit"}]}""");
        var result = submissionValidator.validate(definition, "submit",
                json("{\"name\":\"  An  \",\"a\":0.1,\"b\":0.2}"));
        assertThat(result.problems()).isEmpty();
        assertThat(result.variables().get("clean").asString()).isEqualTo("An");
        // Decimal chính xác v2: 0.1 + 0.2 = 0.3, không 0.30000000000000004.
        assertThat(result.variables().get("total").decimalValue())
                .isEqualByComparingTo("0.3");
    }

    @Test
    void v2NullPropagatesAndStrictEquality() throws Exception {
        JsonNode definition = json("""
                {"key":"v2Null","name":"F","expressionSemanticsVersion":2,
                 "components":[
                   {"id":"a","type":"number","variable":"a","label":"A"},
                   {"id":"b","type":"number","variable":"b","label":"B"},
                   {"id":"sum","type":"number","variable":"sum","label":"Tong",
                    "computed":"a + b"},
                   {"id":"greeting","type":"text","variable":"greeting",
                    "label":"Chao","defaultValue":"{{trim(name)}}"},
                   {"id":"name","type":"text","variable":"name","label":"Ten"}],
                 "outcomes":[{"value":"submit"}]}""");
        var result = submissionValidator.validate(definition, "submit",
                json("{\"a\":5,\"name\":\"  Binh \"}"));
        assertThat(result.problems()).isEmpty();
        // b vắng mặt: v2 null lan truyền -> sum trống, không ép 5 + 0.
        assertThat(result.variables().hasNonNull("sum")).isFalse();
        assertThat(result.variables().get("greeting").asString())
                .isEqualTo("Binh");
    }

    // --- validator dùng chung ---------------------------------------------

    @Test
    void pageRejectsChoiceWithoutOptionsAndBadSliderLikeForm()
            throws Exception {
        String select = "{\"id\":\"s\",\"type\":\"select\",\"variable\":\"s\","
                + "\"label\":\"Chon\"}";
        assertThat(pageProblems(select)).isNotEmpty();
        assertThat(formProblems(select, "")).isNotEmpty();
        String slider = "{\"id\":\"sl\",\"type\":\"slider\",\"variable\":\"sl\","
                + "\"label\":\"Truot\",\"min\":10,\"max\":5}";
        assertThat(pageProblems(slider))
                .anyMatch(d -> d.toLowerCase().contains("slider")
                        || d.contains("min"));
        assertThat(formProblems(slider, "")).isNotEmpty();
    }

    @Test
    void pageRejectsEmptyContainerComputedCycleAndBadOutcomes()
            throws Exception {
        assertThat(pageProblems(
                "{\"id\":\"t\",\"type\":\"tabs\",\"tabs\":[]}"))
                .anyMatch(d -> d.contains("tabs"));
        String cycle = """
                {"id":"x","type":"number","variable":"x","label":"X","computed":"y + 1"},
                {"id":"y","type":"number","variable":"y","label":"Y","computed":"x + 1"}""";
        assertThat(pageProblems(cycle))
                .anyMatch(d -> d.contains("cycle"));
        assertThat(pageProblems(
                "{\"id\":\"h\",\"type\":\"heading\",\"label\":\"T\"}",
                ",\"outcomes\":[{\"value\":\"a\",\"primary\":true},"
                        + "{\"value\":\"b\",\"primary\":true}]"))
                .isNotEmpty();
    }

    @Test
    void pageRejectsDuplicateVariableMissingVariableAndOffsetLayout()
            throws Exception {
        String dup = """
                {"id":"a","type":"text","variable":"v","label":"A"},
                {"id":"b","type":"text","variable":"v","label":"B"}""";
        assertThat(pageProblems(dup))
                .anyMatch(d -> d.contains("Duplicate component variable"));
        assertThat(pageProblems(
                "{\"id\":\"a\",\"type\":\"text\",\"label\":\"A\"}"))
                .anyMatch(d -> d.contains("variable"));
        // Layout dùng chung: offset một mình (span mặc định 12) bị chặn cả hai.
        String offset = "{\"id\":\"a\",\"type\":\"text\",\"variable\":\"a\","
                + "\"label\":\"A\",\"offset\":1}";
        assertThat(pageProblems(offset))
                .anyMatch(d -> d.contains("span + offset"));
        assertThat(formProblems(offset, ""))
                .anyMatch(d -> d.contains("span + offset"));
    }

    @Test
    void pageRejectsPieChartChartWithoutDataAndDuplicateColumns()
            throws Exception {
        // L25: pie is authorable now; unknown chartType still
        // rejected, pie without data/datasource still rejected.
        assertThat(pageProblems(
                "{\"id\":\"c\",\"type\":\"chart\",\"chartType\":\"pie\","
                        + "\"data\":[{\"label\":\"A\",\"value\":1}]}"))
                        .noneMatch(d -> d.contains("chartType"));
        assertThat(pageProblems(
                "{\"id\":\"c\",\"type\":\"chart\",\"chartType\":\"donut\","
                        + "\"data\":[{\"label\":\"A\",\"value\":1}]}"))
                .anyMatch(d -> d.contains("chartType"));
        assertThat(pageProblems(
                "{\"id\":\"c\",\"type\":\"chart\",\"chartType\":\"pie\"}"))
                .anyMatch(d -> d.contains("Chart requires"));
        assertThat(pageProblems(
                "{\"id\":\"c\",\"type\":\"chart\",\"chartType\":\"bar\"}"))
                .anyMatch(d -> d.contains("Chart requires"));
        assertThat(pageProblems(
                "{\"id\":\"t\",\"type\":\"datatable\","
                        + "\"datasource\":{\"type\":\"tasks\"},"
                        + "\"columns\":[{\"field\":\"name\"},{\"field\":\"name\"}]}"))
                .anyMatch(d -> d.contains("Duplicate column"));
    }

    @Test
    void pageValidatesDatasourceOnSelectAndRegistrySourceId()
            throws Exception {
        // Datasource trên select trước đây bị Page bỏ qua hoàn toàn.
        assertThat(pageProblems(
                "{\"id\":\"s\",\"type\":\"select\",\"variable\":\"s\","
                        + "\"label\":\"Chon\","
                        + "\"datasource\":{\"type\":\"registry\"}}"))
                .anyMatch(d -> d.contains("sourceId"));
        assertThat(formProblems(
                "{\"id\":\"s\",\"type\":\"select\",\"variable\":\"s\","
                        + "\"label\":\"Chon\","
                        + "\"datasource\":{\"type\":\"registry\"}}", ""))
                .anyMatch(d -> d.contains("sourceId"));
        // Static options rỗng bị chặn cả hai bề mặt.
        assertThat(pageProblems(
                "{\"id\":\"t\",\"type\":\"datatable\","
                        + "\"datasource\":{\"type\":\"static\",\"options\":[]}}"))
                .anyMatch(d -> d.contains("static"));
    }

    @Test
    void pageDepthLimitMatchesForm() throws Exception {
        StringBuilder inner = new StringBuilder(
                "{\"id\":\"leaf\",\"type\":\"heading\",\"label\":\"T\"}");
        for (int i = 0; i < 7; i++) {
            inner = new StringBuilder("{\"id\":\"p" + i
                    + "\",\"type\":\"panel\",\"components\":[")
                    .append(inner).append("]}");
        }
        assertThat(pageProblems(inner.toString()))
                .anyMatch(d -> d.contains("nested too deeply"));
        assertThat(formProblems(inner.toString(), ""))
                .anyMatch(d -> d.contains("nested too deeply"));
    }
}
