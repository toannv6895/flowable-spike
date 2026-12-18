package com.example.spike.modeling.application;

import java.util.ArrayList;
import java.util.List;

import com.example.spike.assignment.application.AssignmentModelScanner;
import com.example.spike.assignment.application.AssignmentTargetService;
import com.example.spike.modeling.domain.ErrorCodes;
import com.example.spike.modeling.domain.ModelingDefinition;
import com.example.spike.modeling.domain.ModelingException;
import com.example.spike.modeling.domain.ModelingTypes;
import com.example.spike.modeling.domain.ProblemIds;
import com.example.spike.modeling.domain.ValidationProblem;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

/**
 * Dispatches editor-content validation to the per-type validator, then
 * checks assignment/authority configuration (assignmentTarget in node
 * props or sr:reference XML, authorityEnforce config) against the tenant
 * directory: unknown keys/malformed targets are errors, known-but-empty
 * queues are warnings. Deploy reuses the same check and blocks on errors.
 */
@Service
public class ModelingValidationService {

    public record ValidationResult(boolean valid, List<ValidationProblem> problems) {
    }

    private final ModelingDefinitionService definitionService;
    private final BpmnValidator bpmnValidator;
    private final DmnValidator dmnValidator;
    private final CmmnValidator cmmnValidator;
    private final AssignmentModelScanner assignmentScanner;
    private final AssignmentTargetService assignmentTargets;

    public ModelingValidationService(ModelingDefinitionService definitionService,
                                     BpmnValidator bpmnValidator,
                                     DmnValidator dmnValidator,
                                     CmmnValidator cmmnValidator,
                                     AssignmentModelScanner assignmentScanner,
                                     AssignmentTargetService assignmentTargets) {
        this.definitionService = definitionService;
        this.bpmnValidator = bpmnValidator;
        this.dmnValidator = dmnValidator;
        this.cmmnValidator = cmmnValidator;
        this.assignmentScanner = assignmentScanner;
        this.assignmentTargets = assignmentTargets;
    }

    public ValidationResult validate(String tenantId, String type, String key,
                                     JsonNode content, String xml) {
        definitionService.requireSupportedType(type);
        List<ValidationProblem> problems = new ArrayList<>(switch (type) {
            case ModelingTypes.BPMN -> bpmnValidator.validate(tenantId, key, content, xml);
            case ModelingTypes.CMMN -> cmmnValidator.validate(tenantId, key, content, xml);
            default -> dmnValidator.validate(key, content, xml);
        });
        if (ModelingTypes.BPMN.equals(type) || ModelingTypes.CMMN.equals(type)) {
            problems.addAll(assignmentProblems(tenantId, content, xml));
        }
        boolean valid = problems.stream().noneMatch(ValidationProblem::isError);
        return new ValidationResult(valid, problems);
    }

    /** Assignment/authority problems of one definition's content + XML. */
    public List<ValidationProblem> assignmentProblems(String tenantId, JsonNode content,
                                                      String xml) {
        var scan = assignmentScanner.scan(content, xml);
        List<ValidationProblem> problems = new ArrayList<>();
        for (var problem : assignmentTargets.validate(tenantId, scan.targets())
                .problems()) {
            problems.add("error".equals(problem.severity())
                    ? ValidationProblem.error(ProblemIds.ASSIGNMENT_TARGET_INVALID,
                            problem.message())
                    : ValidationProblem.warning(ProblemIds.ASSIGNMENT_TARGET_EMPTY,
                            problem.message()));
        }
        for (String warning : scan.warnings()) {
            problems.add(ValidationProblem.warning(
                    ProblemIds.AUTHORITY_CONFIG_INCOMPLETE, warning));
        }
        return problems;
    }

    /** Deploy guard: assignment target errors block deploy with 422. */
    public void requireAssignmentDeployable(String tenantId,
                                            ModelingDefinition definition) {
        List<String> errors = assignmentProblems(tenantId, definition.content(),
                definition.xml()).stream()
                .filter(ValidationProblem::isError)
                .map(ValidationProblem::message)
                .toList();
        if (!errors.isEmpty()) {
            throw new ModelingException(ErrorCodes.DEPLOY_FAILED, 422,
                    "Deploy blocked for '" + definition.key()
                            + "': invalid assignment target(s): "
                            + String.join("; ", errors));
        }
    }
}
