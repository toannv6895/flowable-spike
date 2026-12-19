package com.example.spike.modeltypes3.application;

import java.time.Instant;

import com.example.spike.design.application.ModelReferenceScanner;
import com.example.spike.design.domain.ModelTypes;
import com.example.spike.modeltypes3.domain.ModelTypes3Constants;
import com.example.spike.modeltypes3.domain.ModelTypes3Exception;
import com.example.spike.modeltypes3.infrastructure.persistence.TestModelDefinitionEntity;
import com.example.spike.modeltypes3.infrastructure.persistence.TestModelDefinitionRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;

/**
 * Test model authoring [own-decision type; concepts from public
 * docs: test set with tests, steps/actions, assertions with
 * operators, skip flag, passed/failed/skipped outcomes]. Content:
 * {@code {targetType:bpmn|cmmn|dmn|form, targetKey,
 * tests:[{key,name,skip?,variables?,steps?:[{activityId?,
 * actions:[{type,...}]}], assertions?:[{variable|output|state|
 * task,operator,expected}]}]}}.
 */
@Service
public class TestModelDefinitionService
        extends AbstractModelDefinitionService<
                TestModelDefinitionEntity> {

    public TestModelDefinitionService(
            TestModelDefinitionRepository repository,
            ModelReferenceScanner references) {
        super(repository, references, args ->
                new TestModelDefinitionEntity((String) args[0],
                        (String) args[1], (String) args[2],
                        (String) args[3], (Integer) args[4],
                        (String) args[5], (Instant) args[6]));
    }

    @Override
    protected String modelType() {
        return ModelTypes.TEST;
    }

    @Override
    protected String label() {
        return "Test model";
    }

    @Override
    protected String seedKey() {
        return ModelTypes3Constants.TEST_SEED_KEY;
    }

    @Override
    protected void validate(ObjectNode content) {
        String targetType = text(content, "targetType");
        if (targetType == null
                || !ModelTypes3Constants.TEST_TARGET_TYPES
                        .contains(targetType)) {
            throw ModelTypes3Exception.invalid(
                    "targetType must be bpmn|cmmn|dmn|form");
        }
        if (text(content, "targetKey") == null) {
            throw ModelTypes3Exception.invalid(
                    "targetKey is required");
        }
        requireArray(content, "tests", label());
        JsonNode tests = content.get("tests");
        if (tests == null || !tests.isArray() || tests.isEmpty()) {
            throw ModelTypes3Exception.invalid(
                    "tests must contain at least one test");
        }
        for (JsonNode test : tests) {
            validateTest(test);
        }
    }

    private void validateTest(JsonNode test) {
        if (text(test, "key") == null) {
            throw ModelTypes3Exception.invalid(
                    "Each test needs a key");
        }
        JsonNode steps = test.get("steps");
        if (steps != null && steps.isArray()) {
            for (JsonNode step : steps) {
                JsonNode actions = step.get("actions");
                if (actions != null && actions.isArray()) {
                    for (JsonNode action : actions) {
                        validateAction(action);
                    }
                }
            }
        }
        JsonNode assertions = test.get("assertions");
        if (assertions != null && assertions.isArray()) {
            for (JsonNode assertion : assertions) {
                validateAssertion(assertion);
            }
        }
    }

    private void validateAction(JsonNode action) {
        String type = text(action, "type");
        if (type == null || !ModelTypes3Constants.TEST_ACTION_TYPES
                .contains(type)) {
            throw ModelTypes3Exception.invalid(
                    "Unknown test action type '" + type + "'");
        }
        if (type.startsWith("assert")) {
            validateAssertion(action);
        }
    }

    private void validateAssertion(JsonNode assertion) {
        String operator = text(assertion, "operator");
        if (operator != null
                && !ModelTypes3Constants.ASSERTION_OPERATORS
                        .contains(operator)) {
            throw ModelTypes3Exception.invalid(
                    "Unknown assertion operator '" + operator + "'");
        }
    }

    @Override
    protected ObjectNode seedContent() {
        ObjectNode content = objectMapper.createObjectNode();
        content.put("key", seedKey());
        content.put("name", ModelTypes3Constants.TEST_SEED_NAME);
        content.put("targetType", "dmn");
        content.put("targetKey", "loanDecision");
        ArrayNode tests = content.putArray("tests");
        ObjectNode approve = tests.addObject();
        approve.put("key", "approveHighSalary");
        approve.put("name", "Approve high salary");
        ObjectNode variables = approve.putObject("variables");
        variables.put("salary", 2000);
        variables.put("riskTier", "LOW");
        ArrayNode assertions = approve.putArray("assertions");
        ObjectNode decision = assertions.addObject();
        decision.put("output", "decision");
        decision.put("operator", "equals");
        decision.put("expected", "APPROVE");
        ObjectNode manual = tests.addObject();
        manual.put("key", "manualReviewLowSalary");
        manual.put("name", "Manual review low salary");
        ObjectNode manualVariables = manual.putObject("variables");
        manualVariables.put("salary", 500);
        manualVariables.put("riskTier", "LOW");
        ArrayNode manualAssertions = manual.putArray("assertions");
        ObjectNode manualDecision = manualAssertions.addObject();
        manualDecision.put("output", "decision");
        manualDecision.put("operator", "equals");
        manualDecision.put("expected", "MANUAL_REVIEW");
        return content;
    }
}
