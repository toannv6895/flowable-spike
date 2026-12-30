package com.example.spike.form.application;

import java.util.ArrayList;
import java.util.List;

import com.example.spike.form.api.ComponentStyling;
import com.example.spike.form.api.FormValidationService;
import com.example.spike.form.api.ValidationProblem;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

/**
 * {@link FormValidationService} over the form validators, constructed
 * exactly as the page validator constructed them before step 4 so
 * problem order and wording are unchanged.
 */
@Service
public class FormValidationServiceImpl implements FormValidationService {

    private final FormDefinitionValidator formValidator =
            new FormDefinitionValidator();
    private final ComponentContractValidator contractValidator =
            new ComponentContractValidator(new SafeExpressionEvaluator(),
                    condition -> formValidator.validateConditionNode(condition)
                            .stream()
                            .map(problem ->
                                    new ComponentContractValidator.ContractProblem(
                                            problem.problemId(),
                                            problem.description()))
                            .toList());

    @Override
    public boolean localizedTextTooLong(JsonNode value, int max) {
        return FormDefinitionValidator.localizedTextTooLong(value, max);
    }

    @Override
    public List<ValidationProblem> validateConditionGraph(JsonNode content,
                                                          JsonNode components) {
        List<ValidationProblem> problems = new ArrayList<>();
        formValidator.validateConditionGraph(content, components, problems);
        return problems;
    }

    @Override
    public List<String> bindingProblems(JsonNode value, String field) {
        return formValidator.bindingProblems(value, field);
    }

    @Override
    public List<String> bindingProblems(JsonNode value, String field,
                                        int semanticsVersion) {
        return formValidator.bindingProblems(value, field, semanticsVersion);
    }

    @Override
    public List<ValidationProblem> contractProblems(JsonNode component) {
        return contractValidator.validateComponent(component).stream()
                .map(problem -> ValidationProblem.of(problem.problemId(),
                        problem.description()))
                .toList();
    }

    @Override
    public List<ValidationProblem> contractProblems(JsonNode component,
                                                    int semanticsVersion) {
        return contractValidator.withSemanticsVersion(semanticsVersion)
                .validateComponent(component).stream()
                .map(problem -> ValidationProblem.of(problem.problemId(),
                        problem.description()))
                .toList();
    }

    @Override
    public List<ValidationProblem> attachmentProblems(JsonNode component,
                                                      String type) {
        return AttachmentSchemaValidator.problems(component, type);
    }

    @Override
    public List<String> stylingProblems(JsonNode component, String type) {
        return ComponentStyling.problems(component, type);
    }

    @Override
    public List<ValidationProblem> p0GridProblems(JsonNode component,
                                                  String type) {
        List<ValidationProblem> problems = new java.util.ArrayList<>();
        if (FormP0GridValidator.isP0GridType(type)) {
            FormP0GridValidator.validateDefinition(component, type, problems);
        }
        return problems;
    }

    @Override
    public List<ValidationProblem> securityProblems(JsonNode component,
                                                    String type) {
        return formValidator.securityProblems(component, type);
    }

    @Override
    public List<ValidationProblem> sharedComponentProblems(
            JsonNode component, String type, int semanticsVersion) {
        return formValidator.sharedComponentProblems(component, type,
                semanticsVersion);
    }

    @Override
    public List<ValidationProblem> layoutProblems(JsonNode component) {
        return formValidator.layoutProblems(component);
    }

    @Override
    public List<ValidationProblem> sharedDefinitionProblems(JsonNode content) {
        return formValidator.sharedDefinitionProblems(content);
    }
}
