package com.example.spike.cmmn.application;

import java.util.ArrayList;

import com.example.spike.engineshared.api.AssignmentValidationPort;
import com.example.spike.engineshared.api.DeployValidationSupport;

import org.springframework.stereotype.Service;

/**
 * CMMN deploy guard (step 7d split of the former core guard):
 * full CMMN validator plus assignment/authority problems, in
 * that order, through the shared support logic.
 */
@Service
public class CmmnDeployValidationGuard extends DeployValidationSupport {

    public CmmnDeployValidationGuard(CmmnValidator validator,
            AssignmentValidationPort assignmentValidation) {
        super((tenantId, definition, content, xml) ->
                withAssignmentProblems(
                        new ArrayList<>(validator.validateProblems(
                                tenantId, definition.key(), content,
                                xml)),
                        assignmentValidation, tenantId, content, xml));
    }
}
