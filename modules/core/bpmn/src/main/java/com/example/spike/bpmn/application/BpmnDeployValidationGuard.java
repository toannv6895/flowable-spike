package com.example.spike.bpmn.application;

import java.util.ArrayList;

import com.example.spike.engineshared.api.AssignmentValidationPort;
import com.example.spike.engineshared.api.DeployValidationSupport;

import org.springframework.stereotype.Service;

/**
 * BPMN deploy guard (step 7d split of the former core guard):
 * full BPMN validator plus assignment/authority problems, in
 * that order, through the shared support logic.
 */
@Service
public class BpmnDeployValidationGuard extends DeployValidationSupport {

    public BpmnDeployValidationGuard(BpmnValidator validator,
            AssignmentValidationPort assignmentValidation) {
        super((tenantId, definition, content, xml) ->
                withAssignmentProblems(
                        new ArrayList<>(validator.validateProblems(
                                tenantId, definition.key(), content,
                                xml)),
                        assignmentValidation, tenantId, content, xml));
    }
}
