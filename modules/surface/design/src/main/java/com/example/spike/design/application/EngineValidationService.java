package com.example.spike.design.application;

import java.util.ArrayList;
import java.util.List;

import com.example.spike.engineshared.api.AssignmentValidationPort;
import com.example.spike.bpmn.api.BpmnValidation;
import com.example.spike.cmmn.api.CmmnValidation;
import com.example.spike.dmn.api.DmnValidation;
import com.example.spike.engineshared.api.EngineDefinitionReader;
import com.example.spike.engineshared.api.EngineDefinitionWriter;
import com.example.spike.engineshared.api.EngineModelTypes;
import com.example.spike.engineshared.api.ValidationProblem;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

/**
 * Validation dispatch for the engine-model editors (step 7c2: moved
 * from modeling to design; the core deploy guard stays in modeling
 * as DeployValidationGuard with the same semantics). Dispatches
 * editor-content validation to the per-standard validation
 * contract, then checks assignment/authority configuration
 * (assignmentTarget in node props or sr:reference XML,
 * authorityEnforce config) against the tenant directory: unknown
 * keys/malformed targets are errors, known-but-empty queues are
 * warnings. Problem order is behaviour: validator problems first,
 * assignment problems after, exactly as before the move.
 */
@Service
public class EngineValidationService {

    private final EngineDefinitionReader definitionReader;
    private final EngineDefinitionWriter definitionWriter;
    private final BpmnValidation bpmnValidation;
    private final DmnValidation dmnValidation;
    private final CmmnValidation cmmnValidation;
    private final AssignmentValidationPort assignmentValidation;

    public EngineValidationService(
            EngineDefinitionReader definitionReader,
            EngineDefinitionWriter definitionWriter,
            BpmnValidation bpmnValidation,
            DmnValidation dmnValidation,
            CmmnValidation cmmnValidation,
            AssignmentValidationPort assignmentValidation) {
        this.definitionReader = definitionReader;
        this.definitionWriter = definitionWriter;
        this.bpmnValidation = bpmnValidation;
        this.dmnValidation = dmnValidation;
        this.cmmnValidation = cmmnValidation;
        this.assignmentValidation = assignmentValidation;
    }

    public ValidationProblem.ValidationResult validate(
            String tenantId, String type, String key,
            JsonNode content, String xml) {
        definitionWriter.requireSupportedType(type);
        // Empty/absent payload validates the stored definition, like
        // deploy/start operate on the stored definition. A payload
        // carrying only one half (content xor xml) fills the missing
        // half from the stored definition, so the verdict depends on
        // the model, not on how the caller packaged the request.
        if (content == null || xml == null) {
            var stored = definitionReader.findLatest(tenantId, type,
                    key);
            if (stored.isPresent()) {
                if (content == null) {
                    content = stored.get().content();
                }
                if (xml == null) {
                    xml = stored.get().xml();
                }
            } else if (content == null && xml == null) {
                // Nothing stored and nothing sent: 404 like get/deploy.
                definitionReader.getRequired(tenantId, type, key);
            }
        }
        // DMN content alone validates against the XML the server
        // compiles from it on save (compiled inside the DMN
        // validation contract), so validate and deployable also
        // hold before the first save (dmn-qa-runtime-1).
        if (!definitionReader.exists(tenantId, type, key)
                && definitionReader.existsInAnotherTenant(tenantId,
                        type, key)) {
            // Fail-closed like get/deploy/start/lock: validating
            // another tenant's key must not return 200 with warnings
            // that reference that tenant's forms/SLAs. A brand-new
            // key that exists nowhere still validates statelessly
            // (the editor validates before the first save).
            throw definitionWriter.notFound(type, key);
        }
        List<ValidationProblem> problems = new ArrayList<>(
                switch (type) {
                    case EngineModelTypes.BPMN -> bpmnValidation
                            .validate(tenantId, key, content, xml)
                            .problems();
                    case EngineModelTypes.CMMN -> cmmnValidation
                            .validate(tenantId, key, content, xml)
                            .problems();
                    default -> dmnValidation
                            .validate(key, content, xml).problems();
                });
        if (EngineModelTypes.BPMN.equals(type)
                || EngineModelTypes.CMMN.equals(type)) {
            problems.addAll(assignmentProblems(tenantId, content,
                    xml));
        }
        boolean valid = problems.stream()
                .noneMatch(ValidationProblem::isError);
        return new ValidationProblem.ValidationResult(valid,
                problems);
    }

    /** Assignment/authority problems of one definition's content + XML. */
    public List<ValidationProblem> assignmentProblems(
            String tenantId, JsonNode content, String xml) {
        // Order is behaviour: target problems, then scan warnings
        // (AssignmentValidationPort contract, step 7c).
        List<ValidationProblem> problems = new ArrayList<>();
        for (var problem : assignmentValidation.validate(tenantId,
                content, xml)) {
            problems.add(new ValidationProblem(problem.id(),
                    problem.severity(), problem.message()));
        }
        return problems;
    }
}
