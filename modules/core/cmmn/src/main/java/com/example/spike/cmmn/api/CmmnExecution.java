package com.example.spike.cmmn.api;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * CMMN execution capability (step 7b inbound closure, contract
 * freeze; plan-item/user-event/discretionary and the identified
 * terminate added at 7c2 when their measured consumer, the design
 * engine-model controller, migrated). Home is
 * {@code cmmn.api} since the step 7d physical split. The case snapshot itself is the
 * separate {@link CmmnCaseView} contract.
 *
 * <p>Start/terminate/action semantics — security-policy, case-role
 * and sequence enforcement, business-key uniqueness, tenant
 * scoping, idempotent terminate of an already-ended case, audit of
 * case actions, exception shape — are exactly the runtime's,
 * delegated verbatim.
 */
public interface CmmnExecution {

    record StartResult(String caseInstanceId, String caseDefinitionKey,
                       List<String> warnings, String sequenceValue,
                       String businessKey) {
    }

    StartResult start(String tenantId, String key,
                      Map<String, Object> variables,
                      Set<String> callerGroups, String callerUserId);

    /** Internal/system terminate (already authorised upstream). */
    Map<String, Object> terminateCase(String tenantId,
                                      String caseInstanceId);

    /** Terminate for an identified caller (policy/roles apply). */
    Map<String, Object> terminateCase(String tenantId,
                                      String caseInstanceId,
                                      Set<String> callerGroups,
                                      String callerUserId);

    CmmnCaseView.CaseView startPlanItem(String tenantId,
                                        String caseInstanceId,
                                        String planItemDefinitionId,
                                        Set<String> callerGroups,
                                        String callerUserId);

    CmmnCaseView.CaseView triggerUserEvent(String tenantId,
                                           String caseInstanceId,
                                           String planItemDefinitionId,
                                           Set<String> callerGroups,
                                           String callerUserId);

    CmmnCaseView.CaseView planDiscretionary(String tenantId,
                                            String caseInstanceId,
                                            String planItemDefinitionId,
                                            Set<String> callerGroups,
                                            String callerUserId);
}
