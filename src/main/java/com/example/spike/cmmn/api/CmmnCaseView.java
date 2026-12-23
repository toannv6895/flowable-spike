package com.example.spike.cmmn.api;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * CMMN case runtime snapshot (step 7c2, contract freeze). Temporary
 * home is {@code cmmn.api} since the step 7d physical split. The measured consumer at this
 * checkpoint is design (the engine-model controller); work/inspect
 * read cases through their own surfaces today and are not granted
 * this contract speculatively.
 *
 * <p>Semantics delegate verbatim to the CMMN runtime: another
 * tenant's case reads as 404, the case security policy and declared
 * case roles gate the snapshot for an identified caller, user
 * events/discretionary items the caller may not use are hidden, and
 * an ended case returns its historic snapshot.
 */
public interface CmmnCaseView {

    /** One plan item instance; stage fields name its parent stage. */
    record PlanItemView(String id, String elementId,
                        String definitionId, String name, String type,
                        String state, String stageInstanceId,
                        String stageDefinitionId, String stageName,
                        boolean discretionary,
                        String lifecycleTransition,
                        String lifecyclePreset, Integer order,
                        boolean alternate, boolean entered) {
    }

    /** Case runtime snapshot returned by the view and the actions. */
    record CaseView(String caseInstanceId, String caseDefinitionId,
                    String caseDefinitionKey,
                    String caseDefinitionName,
                    Integer caseDefinitionVersion, String name,
                    String state, String businessKey,
                    String businessStatus, String tenantId,
                    String startTime, String startedBy,
                    boolean completable,
                    Map<String, Object> variables,
                    List<PlanItemView> planItems,
                    List<PlanItemView> userEvents,
                    List<PlanItemView> discretionaryItems,
                    List<PlanItemView> startableItems,
                    List<String> warnings) {
    }

    CaseView caseView(String tenantId, String caseInstanceId,
                      Set<String> callerGroups, String callerUserId);
}
