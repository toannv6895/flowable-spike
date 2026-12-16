package com.example.spike.modeling.api;

import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;

/**
 * Stateless simulation step body. The client carries the simulation
 * state between calls (echo the previous response fields back) and
 * sends one action per call; see {@code SimulationService} for the
 * full contract. All fields optional: an empty body initialises the
 * simulation at the start events / case plan model.
 *
 * @param content       unsaved editor graph override (same shape as a
 *                      definition content); absent = stored definition
 * @param variables     current simulation variables
 * @param setVariables  variables merged in before the action runs
 * @param tokens        BPMN token node ids (empty + stepCount 0 = init)
 * @param status        CMMN plan item states by node id
 * @param visitedNodes  cumulative visited node ids (echoed/extended)
 * @param visitedEdges  cumulative visited edge ids
 * @param joinArrivals  BPMN parallel-join arrival counts by node id
 * @param tokenSince    elapsed-seconds when each BPMN token arrived
 * @param statusSince   elapsed-seconds when each CMMN item last changed
 * @param elapsedSeconds simulated clock, seconds since simulation start
 * @param stepCount     steps already taken
 * @param action        the action to apply this call
 */
public record SimulationRequest(
        JsonNode content,
        Map<String, Object> variables,
        Map<String, Object> setVariables,
        List<String> tokens,
        Map<String, String> status,
        List<String> visitedNodes,
        List<String> visitedEdges,
        Map<String, Integer> joinArrivals,
        Map<String, Long> tokenSince,
        Map<String, Long> statusSince,
        Long elapsedSeconds,
        Integer stepCount,
        Action action) {

    /**
     * One simulation action. {@code kind}: {@code step} (default),
     * {@code reset}, {@code complete} (nodeId: finish a waiting
     * user/human task), {@code choose} (edgeId: exclusive-gateway
     * path), {@code trigger} (nodeId: CMMN user/generic event occur or
     * plan a discretionary item), {@code fireBoundary} (nodeId:
     * boundary event), {@code advanceTime} (advanceSeconds: move the
     * simulated clock, firing due timers/boundaries).
     */
    public record Action(String kind, String nodeId, String edgeId,
                         Long advanceSeconds) {
    }
}
