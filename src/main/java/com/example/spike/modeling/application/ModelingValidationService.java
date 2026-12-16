package com.example.spike.modeling.application;

import java.util.List;

import com.example.spike.modeling.domain.ModelingTypes;
import com.example.spike.modeling.domain.ValidationProblem;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

/** Dispatches editor-content validation to the per-type validator. */
@Service
public class ModelingValidationService {

    public record ValidationResult(boolean valid, List<ValidationProblem> problems) {
    }

    private final ModelingDefinitionService definitionService;
    private final BpmnValidator bpmnValidator;
    private final DmnValidator dmnValidator;
    private final CmmnValidator cmmnValidator;

    public ModelingValidationService(ModelingDefinitionService definitionService,
                                     BpmnValidator bpmnValidator,
                                     DmnValidator dmnValidator,
                                     CmmnValidator cmmnValidator) {
        this.definitionService = definitionService;
        this.bpmnValidator = bpmnValidator;
        this.dmnValidator = dmnValidator;
        this.cmmnValidator = cmmnValidator;
    }

    public ValidationResult validate(String tenantId, String type, String key,
                                     JsonNode content, String xml) {
        definitionService.requireSupportedType(type);
        List<ValidationProblem> problems = switch (type) {
            case ModelingTypes.BPMN -> bpmnValidator.validate(key, content, xml);
            case ModelingTypes.CMMN -> cmmnValidator.validate(tenantId, key, content, xml);
            default -> dmnValidator.validate(key, content, xml);
        };
        boolean valid = problems.stream().noneMatch(ValidationProblem::isError);
        return new ValidationResult(valid, problems);
    }
}
