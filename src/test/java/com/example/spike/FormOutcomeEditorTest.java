package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.spike.form.application.ConditionEvaluator;
import com.example.spike.form.application.FlwExpressionEvaluator;
import com.example.spike.form.application.FormDefinitionValidator;
import com.example.spike.form.application.FormSubmissionValidator;
import com.example.spike.form.application.RichTextSanitizer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** Outcome editor đầy đủ: visible/enabled/ignorePayload + validator. */
class FormOutcomeEditorTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final FlwExpressionEvaluator flw = new FlwExpressionEvaluator();
    private final FormDefinitionValidator definitionValidator =
            new FormDefinitionValidator();
    private final FormSubmissionValidator submissionValidator =
            new FormSubmissionValidator(new ConditionEvaluator(flw),
                    new RichTextSanitizer());

    private JsonNode definition(String outcomes) throws Exception {
        return mapper.readTree("""
                {"key":"outcomeForm","name":{"vi":"F","en":"F"},
                 "components":[{"id":"amount","type":"number","variable":"amount",
                                "label":{"vi":"Số tiền","en":"Amount"}}],
                 "outcomes":%s}
                """.formatted(outcomes));
    }

    @Test
    void fullOutcomeValidatesAndOldOutcomeStillValid() throws Exception {
        var full = definition("""
                [{"value":"approve","label":{"vi":"Duyệt","en":"Approve"},
                  "primary":true,"ignoreValidation":false,"ignorePayload":true,
                  "visibleWhen":{"op":"gt","variable":"amount","value":0},
                  "enabledWhen":{"op":"notEmpty","variable":"amount"},
                  "optionalOutcomeFormKey":"approveExtra",
                  "navigationUrl":"/work","styleClass":"btn-approve"}]""");
        assertThat(definitionValidator.validate(full)).isEmpty();
        var old = definition("""
                [{"value":"submit","label":{"vi":"Gửi","en":"Submit"},"primary":true}]""");
        assertThat(definitionValidator.validate(old)).isEmpty();
    }

    @Test
    void invalidOutcomeFieldsRejected() throws Exception {
        var bad = definition("""
                [{"value":"x","label":"X","ignorePayload":"yes",
                  "optionalOutcomeFormKey":"9bad key",
                  "navigationUrl":"javascript:alert(1)",
                  "styleClass":"a;b"}]""");
        assertThat(definitionValidator.validate(bad))
                .extracting(p -> p.problemId())
                .containsOnly("invalidOutcome");
    }

    @Test
    void ignorePayloadDropsVariablesAndUnavailableOutcomeRejected()
            throws Exception {
        var def = definition("""
                [{"value":"approve","label":"Duyệt","ignorePayload":true,
                  "visibleWhen":{"op":"gt","variable":"amount","value":100}}]""");
        var ok = submissionValidator.validate(def, "approve",
                mapper.readTree("{\"amount\":200}"));
        assertThat(ok.problems()).isEmpty();
        assertThat(ok.variables().isEmpty()).isTrue();

        var hidden = submissionValidator.validate(def, "approve",
                mapper.readTree("{\"amount\":50}"));
        assertThat(hidden.problems())
                .extracting(p -> p.problemId())
                .contains("outcomeNotAvailable");
    }
}
