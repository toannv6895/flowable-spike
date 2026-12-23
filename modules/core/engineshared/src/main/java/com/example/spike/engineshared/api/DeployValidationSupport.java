package com.example.spike.engineshared.api;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.JsonNode;

/**
 * Shared deploy-guard logic of the three standards (step 7d split
 * of the former core DeployValidationGuard): deploy runs the full
 * validator on the stored definition (the same problems the
 * Validate endpoint reports, assignment/authority configuration
 * included for BPMN/CMMN) and blocks on errors with 422. Each
 * standard's guard supplies its own validator (and, for DMN, the
 * content-to-XML compilation) through the problems function; the
 * stored-fill, cross-tenant fail-closed check, problem order and
 * error shape below are the former guard's verbatim. The reader
 * is field-injected because the per-standard guards are the only
 * subclasses and hand-built tests mock the guard itself.
 */
public abstract class DeployValidationSupport {

    /** Per-standard problem source supplied by each guard. */
    @FunctionalInterface
    protected interface ProblemsFunction {
        List<ValidationProblem> problems(String tenantId,
                EngineDefinition definition, JsonNode content,
                String xml);
    }

    private final ProblemsFunction problemsFunction;

    protected DeployValidationSupport(ProblemsFunction problemsFunction) {
        this.problemsFunction = problemsFunction;
    }

    @Autowired
    protected EngineDefinitionReader definitions;

    /** Appends assignment/authority problems after validator
     *  problems, converted verbatim (former guard order). */
    protected static List<ValidationProblem> withAssignmentProblems(
            List<ValidationProblem> problems,
            AssignmentValidationPort assignmentValidation,
            String tenantId, JsonNode content, String xml) {
        for (var problem : assignmentValidation.validate(
                tenantId, content, xml)) {
            problems.add(new ValidationProblem(problem.id(),
                    problem.severity(), problem.message()));
        }
        return problems;
    }

    /**
     * Deploy guard: any error problem blocks deploy with 422.
     * Returns warning messages for the deploy result.
     */
    public List<String> requireDeployable(
            String tenantId, EngineDefinition definition) {
        BiFunction<JsonNode, String, List<ValidationProblem>> problemsFn =
                (content, xml) -> problemsFunction.problems(
                        tenantId, definition, content, xml);
        List<ValidationProblem> problems = validate(tenantId,
                definition.type(), definition.key(),
                definition.content(), definition.xml(), problemsFn);
        List<String> errors = problems.stream()
                .filter(ValidationProblem::isError)
                .map(ValidationProblem::message)
                .toList();
        if (!errors.isEmpty()) {
            throw new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                    "Deploy blocked for '" + definition.key()
                            + "': the model has validation errors: "
                            + String.join("; ", errors));
        }
        return problems.stream()
                .filter(problem -> !problem.isError())
                .map(ValidationProblem::message)
                .toList();
    }

    private List<ValidationProblem> validate(
            String tenantId, String type, String key,
            JsonNode content, String xml,
            BiFunction<JsonNode, String, List<ValidationProblem>> problemsFn) {
        requireSupportedType(type);
        // Empty/absent payload validates the stored definition, like
        // deploy/start operate on the stored definition. A payload
        // carrying only one half (content xor xml) fills the missing
        // half from the stored definition, so the verdict depends on
        // the model, not on how the caller packaged the request.
        if (content == null || xml == null) {
            var stored = definitions.findLatest(tenantId, type, key);
            if (stored.isPresent()) {
                if (content == null) {
                    content = stored.get().content();
                }
                if (xml == null) {
                    xml = stored.get().xml();
                }
            } else if (content == null && xml == null) {
                // Nothing stored and nothing sent: 404 like get/deploy.
                definitions.getRequired(tenantId, type, key);
            }
        }
        if (!definitions.exists(tenantId, type, key)
                && definitions.existsInAnotherTenant(tenantId, type, key)) {
            // Fail-closed like get/deploy/start/lock: validating
            // another tenant's key must not return warnings that
            // reference that tenant's forms/SLAs. A brand-new key
            // that exists nowhere still validates statelessly.
            throw notFound(type, key);
        }
        return new ArrayList<>(problemsFn.apply(content, xml));
    }

    // Same exception shape as EngineDefinitionWriter's
    // requireSupportedType/notFound (the guard holds the reader
    // only; a pin test keeps the two from drifting).
    private static void requireSupportedType(String type) {
        if (!EngineModelTypes.isSupported(type)) {
            throw new EngineException(ErrorCodes.TYPE_UNSUPPORTED, 400,
                    "type must be one of " + EngineModelTypes.ALL);
        }
    }

    private static EngineException notFound(String type, String key) {
        return new EngineException(ErrorCodes.DEFINITION_NOT_FOUND, 404,
                "No " + type + " definition '" + key + "' in this tenant");
    }
}
