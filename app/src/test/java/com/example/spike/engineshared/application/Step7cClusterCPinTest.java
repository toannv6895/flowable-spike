package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.SrReferenceKeySyntax;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.engineshared.api.AssignmentValidationPort;
import com.example.spike.engineshared.api.AuditPort;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.SrReferenceKeys;
import org.junit.jupiter.api.Test;

/**
 * Step 7c cluster C constant pins (DL7-11): the one
 * sr:reference constant core reads, the audit scope string and
 * the assignment problem ids are core-owned copies now, so
 * their values are pinned equal to the owning vocabularies.
 */
class Step7cClusterCPinTest {

    @Test
    void copiedConstantsKeepTheirFrozenValues() {
        assertThat(SrReferenceKeySyntax.DECISION_SERVICE_KEY)
                .isEqualTo(SrReferenceKeys.DECISION_SERVICE_KEY);
        assertThat(AuditPort.SCOPE_CMMN)
                .isEqualTo(AuditDefaults.SCOPE_CMMN);
        assertThat(AssignmentValidationPort.ASSIGNMENT_TARGET_INVALID)
                .isEqualTo(ProblemIds.ASSIGNMENT_TARGET_INVALID);
        assertThat(AssignmentValidationPort.ASSIGNMENT_TARGET_EMPTY)
                .isEqualTo(ProblemIds.ASSIGNMENT_TARGET_EMPTY);
        assertThat(AssignmentValidationPort.AUTHORITY_CONFIG_INCOMPLETE)
                .isEqualTo(ProblemIds.AUTHORITY_CONFIG_INCOMPLETE);
    }
}
