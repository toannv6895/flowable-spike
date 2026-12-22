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
        // Empty/absent payload validates the stored definition, like
        // deploy/start operate on the stored definition. A payload
        // carrying only one half (content xor xml) fills the missing
        // half from the stored definition, so the verdict depends on
        // the model, not on how the caller packaged the request.
        if (content == null || xml == null) {
            var stored = definitionService.findLatest(tenantId, type, key);
            if (stored.isPresent()) {
                if (content == null) {
                    content = stored.get().content();
                }
                if (xml == null) {
                    xml = stored.get().xml();
                }
            } else if (content == null && xml == null) {
                // Nothing stored and nothing sent: 404 like get/deploy.
                definitionService.getRequired(tenantId, type, key);
            }
        }
        // DMN content alone validates against the XML the server
        // compiles from it on save, so validate ⇔ deployable also
        // holds before the first save (dmn-qa-runtime-1).
        if (ModelingTypes.DMN.equals(type)
                && (xml == null || xml.isBlank()) && content != null) {
            xml = DmnContentXmlCompiler.compile(key, key, content)
                    .orElse(xml);
        }
        if (!definitionService.exists(tenantId, type, key)
                && definitionService.existsInAnotherTenant(tenantId, type, key)) {
            // Fail-closed like get/deploy/start/lock (§7.4): validating
            // another tenant's key must not return 200 with warnings
            // that reference that tenant's forms/SLAs. A brand-new key
            // that exists nowhere still validates statelessly (the
            // editor validates before the first save).
            throw definitionService.notFound(type, key);
        }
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

    /**
     * Deploy guard: the full validator runs on the stored definition
     * (same problems the Validate endpoint reports) and any error
     * blocks deploy with 422. Returns warning messages for the
     * deploy result.
     */
    public List<String> requireDeployable(String tenantId,
                                          ModelingDefinition definition) {
        ValidationResult result = validate(tenantId, definition.type(),
                definition.key(), definition.content(), definition.xml());
        List<String> errors = result.problems().stream()
                .filter(ValidationProblem::isError)
                .map(ValidationProblem::message)
                .toList();
        if (!errors.isEmpty()) {
            throw new ModelingException(ErrorCodes.DEPLOY_FAILED, 422,
                    "Deploy blocked for '" + definition.key()
                            + "': the model has validation errors: "
                            + String.join("; ", errors));
        }
        return result.problems().stream()
                .filter(problem -> !problem.isError())
                .map(ValidationProblem::message)
                .toList();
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
