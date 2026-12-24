package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import com.example.spike.form.application.AttachmentSubmissionValidator;
import com.example.spike.form.application.ConditionEvaluator;
import com.example.spike.form.application.FlwExpressionEvaluator;
import com.example.spike.form.application.FormDefinitionValidator;
import com.example.spike.form.application.FormSubmissionValidator;
import com.example.spike.form.application.RichTextSanitizer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Nghiệm thu đối kháng P1: fail-closed kiểu dữ liệu + khoá lạ. */
class FormP1QaGateTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final FormDefinitionValidator definitions =
            new FormDefinitionValidator();
    private final FormSubmissionValidator submissions =
            new FormSubmissionValidator(
                    new ConditionEvaluator(new FlwExpressionEvaluator()),
                    new RichTextSanitizer());

    private JsonNode form(String component) throws Exception {
        return mapper.readTree("{\"key\":\"q\",\"name\":\"Q\",\"components\":["
                + component
                + "],\"outcomes\":[{\"value\":\"submit\",\"label\":\"Gửi\"}]}");
    }

    private int defProblems(String component) throws Exception {
        return definitions.validate(form(component)).size();
    }

    private int subProblems(String component, String vars) throws Exception {
        var context = new AttachmentSubmissionValidator.Context(
                "default", "u1", false, null, null, Set.of("approver"));
        return submissions.validate(form(component), "submit",
                mapper.readTree(vars), context).problems().size();
    }

    @Test
    void definitionRejectsWrongTypedEnumBoolAndLocalized() throws Exception {
        assertThat(defProblems("{\"id\":\"a\",\"type\":\"auditDiff\","
                + "\"label\":\"A\",\"auditDiff\":{\"mode\":123}}"))
                .isPositive();
        assertThat(defProblems("{\"id\":\"a\",\"type\":\"cardList\","
                + "\"label\":\"C\",\"variable\":\"v\",\"cardList\":"
                + "{\"layout\":123,\"selectable\":\"false\"}}"))
                .isPositive();
        assertThat(defProblems("{\"id\":\"a\",\"type\":\"miniChart\","
                + "\"label\":\"M\",\"miniChart\":{\"kind\":123,\"unit\":5}}"))
                .isPositive();
        assertThat(defProblems("{\"id\":\"a\",\"type\":\"documentGallery\","
                + "\"label\":\"D\",\"documentGallery\":{\"layout\":123}}"))
                .isPositive();
        assertThat(defProblems("{\"id\":\"a\",\"type\":\"orgChart\","
                + "\"label\":\"O\",\"orgChart\":{\"nodes\":[{\"id\":\"x\","
                + "\"name\":\"X\",\"presence\":5,\"parentId\":7}]}}"))
                .isPositive();
        assertThat(defProblems("{\"id\":\"a\",\"type\":\"unitDuration\","
                + "\"label\":\"U\",\"variable\":\"v\",\"unitDuration\":"
                + "{\"mode\":\"unit\",\"step\":-1}}")).isPositive();
    }

    @Test
    void definitionRejectsMisplacedClusterBConfig() throws Exception {
        assertThat(defProblems("{\"id\":\"a\",\"type\":\"text\","
                + "\"label\":\"T\",\"variable\":\"v\","
                + "\"cardList\":{\"bogus\":1}}")).isPositive();
        assertThat(defProblems("{\"id\":\"a\",\"type\":\"cardList\","
                + "\"label\":\"C\",\"variable\":\"v\",\"cardList\":{},"
                + "\"smartInput\":{\"kind\":\"fax\"}}")).isPositive();
    }

    @Test
    void savedViewOperatorAllowlistAndUnknownViewId() throws Exception {
        String component = "{\"id\":\"a\",\"type\":\"savedView\","
                + "\"label\":\"S\",\"variable\":\"v\",\"savedView\":"
                + "{\"fields\":[{\"name\":\"status\",\"label\":\"T\","
                + "\"operators\":[\"eq\"]}],\"views\":[]}}";
        assertThat(subProblems(component,
                "{\"v\":{\"filters\":[{\"field\":\"status\","
                        + "\"operator\":\"contains\",\"value\":\"x\"}]}}"))
                .isPositive();
        assertThat(subProblems(component,
                "{\"v\":{\"viewId\":\"ghost\",\"filters\":[]}}"))
                .isPositive();
        assertThat(subProblems(component,
                "{\"v\":{\"viewId\":123,\"filters\":[]}}")).isPositive();
        assertThat(subProblems(component,
                "{\"v\":{\"filters\":[{\"field\":\"status\","
                        + "\"operator\":\"eq\",\"value\":\"open\"}]}}"))
                .isZero();
    }

    @Test
    void wrongTypedOptionalValueFieldsAreRejected() throws Exception {
        assertThat(subProblems(
                "{\"id\":\"a\",\"type\":\"approvalChecklist\",\"label\":\"A\","
                        + "\"variable\":\"v\",\"approvalChecklist\":{\"steps\":"
                        + "[{\"id\":\"s1\",\"label\":\"S\",\"required\":true}]}}",
                "{\"v\":[{\"stepId\":\"s1\",\"checked\":true,\"note\":123}]}"))
                .isPositive();
        assertThat(subProblems(
                "{\"id\":\"a\",\"type\":\"chatThread\",\"label\":\"C\","
                        + "\"variable\":\"v\",\"chatThread\":"
                        + "{\"allowMention\":false,\"participants\":"
                        + "[{\"id\":\"u1\",\"name\":\"An\"}]}}",
                "{\"v\":[{\"id\":\"m1\",\"authorId\":\"u1\",\"text\":\"hi\","
                        + "\"at\":\"2026-12-24T09:00:00Z\","
                        + "\"mentions\":[\"u1\"]}]}")).isPositive();
        assertThat(subProblems(
                "{\"id\":\"a\",\"type\":\"chatThread\",\"label\":\"C\","
                        + "\"variable\":\"v\",\"chatThread\":{}}",
                "{\"v\":[{\"id\":\"m1\",\"authorId\":\"u1\","
                        + "\"authorName\":123,\"text\":\"hi\","
                        + "\"at\":\"2026-12-24T09:00:00Z\"}]}")).isPositive();
    }
}
