package com.example.spike.decisionservice.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.decisionservice.application.DecisionServiceDefinitionService.Entry;
import com.example.spike.decisionservice.application.DecisionServiceDefinitionService.Mapping;
import com.example.spike.decisionservice.api.DecisionServiceConstants;
import com.example.spike.decisionservice.api.DecisionServiceException;
import com.example.spike.history.api.DecisionAudit;
import com.example.spike.history.api.HistoryConstants;
import com.example.spike.dmn.api.DmnDeployment;
import com.example.spike.dmn.api.DmnEvaluation;
import org.springframework.stereotype.Service;

/**
 * Decision service orchestration: encapsulated decisions run before
 * output decisions, refined by mapping dependencies (an input mapping
 * whose source is another entry's output variable, or
 * {@code decisionKey.field}). A dependency cycle is a 422. Each entry
 * evaluates through the real DMN engine
 * ({@link DmnEvaluation#evaluateDecision}); output mappings write
 * result fields back to variables, unmapped single-row results merge,
 * multi-row (COLLECT) results land in {@code <decisionKey>Results}.
 * Returns the output decisions' outputs plus per-step detail.
 */
@Service
public class DecisionServiceExecutionService {

    /** One executed decision step. */
    public record Step(String decisionKey, String decisionId,
                       boolean output, Map<String, Object> inputs,
                       List<Map<String, Object>> results,
                       Map<String, Object> outputs,
                       List<String> warnings) {
    }

    public record Result(String key, int version,
                         Map<String, Object> outputs, List<Step> steps,
                         List<String> warnings) {
    }

    private final DecisionServiceDefinitionService definitions;
    private final DmnDeployment dmnDeployment;
    private final DmnEvaluation dmnEvaluation;
    private final DecisionAudit decisionAudit;

    public DecisionServiceExecutionService(
            DecisionServiceDefinitionService definitions,
            DmnDeployment dmnDeployment,
            DmnEvaluation dmnEvaluation,
            DecisionAudit decisionAudit) {
        this.definitions = definitions;
        this.dmnDeployment = dmnDeployment;
        this.dmnEvaluation = dmnEvaluation;
        this.decisionAudit = decisionAudit;
    }

    public Result evaluate(String tenant, String key,
                           Map<String, Object> variables) {
        return evaluate(tenant, key, variables,
                DecisionAudit.Scope.NONE);
    }

    /**
     * Ensures every DMN model this service packages is deployed in
     * the engine under the caller's tenant, deploying it first when
     * it only exists as a model (the seed service on a fresh stack,
     * whose seed row is saved without a DMN deploy). This mirrors
     * what service deploy and evaluate already do; a caller about to
     * run the service inside another engine's command (CMMN case
     * deploy/start) must call this <em>before</em> that command,
     * because a DMN deployment made inside the enclosing command is
     * not visible to the delegate's evaluate in the same command —
     * the first case start then failed despite a clean validate
     * (wave1b cmmn-regression-adversarial-3 reopen).
     *
     * <p>Fail-closed and all-or-nothing on validation: the service
     * and every packaged DMN model/decision must exist in the
     * caller's tenant (another tenant's DMN is never deployed across
     * tenants), checked for all entries before anything is
     * deployed, so a missing packaged decision leaves no partial
     * deployment behind. Idempotent: already-deployed DMN models
     * publish no new version.
     */
    public void ensurePackagedDeployed(String tenant, String key) {
        ensurePackagedDeployedTracked(tenant, key);
    }

    /**
     * As {@link #ensurePackagedDeployed}, returning the DMN
     * deployment ids this call created
     * (INT-REV-RUNTIME-2): the packaged-DMN promotion runs
     * inside a CMMN deploy/start, so a later failure there
     * must roll back exactly these promotions (§7.2) instead
     * of leaving a draft promoted behind an error response.
     * A failure mid-ensure rolls back its own creations
     * before rethrowing.
     */
    public List<String> ensurePackagedDeployedTracked(
            String tenant, String key) {
        var model = definitions.getModel(tenant, key);
        List<Entry> entries = DecisionServiceDefinitionService.entries(
                model.content());
        if (entries.isEmpty()) {
            throw new DecisionServiceException(
                    DecisionServiceConstants.ERR_NO_DECISION_SERVICE, 400,
                    "noDecisionService: " + key + " has no decisions");
        }
        for (Entry entry : entries) {
            if (entry.decisionKey() == null
                    || entry.decisionKey().isBlank()) {
                throw new DecisionServiceException(
                        DecisionServiceConstants
                                .ERR_DECISION_WITHOUT_TABLE, 400,
                        "decisionWithoutDecisionTable: every decision "
                                + "must reference a DMN decision table");
            }
            String decisionId = entry.decisionId() == null
                    || entry.decisionId().isBlank()
                    ? entry.decisionKey() : entry.decisionId().trim();
            List<String> declared;
            try {
                declared = dmnDeployment.decisionIds(tenant,
                        entry.decisionKey());
            } catch (RuntimeException e) {
                throw DecisionServiceException.unprocessable(
                        DecisionServiceConstants.ERR_DMN_NOT_FOUND,
                        "DMN model '" + entry.decisionKey()
                                + "' not found in this tenant");
            }
            if (!declared.contains(decisionId)) {
                throw DecisionServiceException.unprocessable(
                        DecisionServiceConstants.ERR_DMN_NOT_FOUND,
                        "DMN model '" + entry.decisionKey()
                                + "' has no decision '" + decisionId
                                + "'");
            }
        }
        List<String> created = new ArrayList<>();
        try {
            for (String dmnKey : entries.stream()
                    .map(Entry::decisionKey).distinct().toList()) {
                created.addAll(
                        dmnDeployment.ensureDeployed(tenant, dmnKey));
            }
        } catch (RuntimeException e) {
            dmnDeployment.deleteDeployments(created);
            throw e;
        }
        return List.copyOf(created);
    }

    /**
     * Evaluate with the caller's scope (case/process/task) so each
     * step lands in the historic decision audit (decision_audit)
     * scoped to the instance that ran it.
     */
    public Result evaluate(String tenant, String key,
                           Map<String, Object> variables,
                           DecisionAudit.Scope auditScope) {
        return evaluate(tenant, key, variables, auditScope, true);
    }

    /**
     * Runtime evaluate from a process/case delegate: deployed
     * DMN governs, a newer draft is never promoted or blocking
     * (IDREF25). Direct evaluate above refreshes the draft.
     */
    public Result evaluateDeployed(String tenant, String key,
                           Map<String, Object> variables,
                           DecisionAudit.Scope auditScope) {
        return evaluate(tenant, key, variables, auditScope, false);
    }

    private Result evaluate(String tenant, String key,
                           Map<String, Object> variables,
                           DecisionAudit.Scope auditScope,
                           boolean refreshDraft) {
        var model = definitions.getModel(tenant, key);
        List<Entry> entries = DecisionServiceDefinitionService.entries(
                model.content());
        if (entries.isEmpty()) {
            throw new DecisionServiceException(
                    DecisionServiceConstants.ERR_NO_DECISION_SERVICE, 400,
                    "noDecisionService: " + key + " has no decisions");
        }
        Map<String, Object> scope = new LinkedHashMap<>(
                variables == null ? Map.of() : variables);
        // Global input mappings rename caller variables into scope.
        for (Mapping mapping : DecisionServiceDefinitionService
                .mappings(model.content().get("inputMappings"))) {
            Object value = resolve(mapping.source(), scope, Map.of());
            if (value != null) {
                scope.put(mapping.target(), value);
            }
        }
        List<Entry> ordered = order(entries);
        Map<String, Map<String, Object>> outputsByDecision =
                new LinkedHashMap<>();
        Map<String, Object> finalOutputs = new LinkedHashMap<>();
        List<Step> steps = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (Entry entry : ordered) {
            Map<String, Object> inputs = new LinkedHashMap<>(scope);
            for (Mapping mapping : entry.inputMappings()) {
                Object value = resolve(mapping.source(), scope,
                        outputsByDecision);
                if (value != null) {
                    inputs.put(mapping.target(), value);
                }
            }
            long startedAt = System.nanoTime();
            DmnEvaluation.EvaluateResult evaluated;
            try {
                evaluated = refreshDraft
                        ? dmnEvaluation.evaluateDecision(tenant,
                                entry.decisionKey(),
                                entry.decisionId(), inputs)
                        : dmnEvaluation.evaluateDeployedDecision(
                                tenant, entry.decisionKey(),
                                entry.decisionId(), inputs);
            } catch (RuntimeException e) {
                // 404 = the entry decision does not exist in this
                // tenant: a blocked probe leaves no history row
                // (dmn-qa-adversarial-5).
                boolean notFound = e instanceof
                        com.example.spike.engineshared.api.EngineException me
                        && me.getStatus() == 404;
                if (!notFound) {
                    decisionAudit.record(tenant,
                            HistoryConstants.SOURCE_DECISION_SERVICE,
                            key, entry.decisionKey(),
                            entry.decisionId(), auditScope, inputs,
                            null, null, true, e.getMessage(),
                            (System.nanoTime() - startedAt)
                                    / 1_000_000);
                }
                throw e;
            }
            Map<String, Object> outputs = new LinkedHashMap<>();
            List<Map<String, Object>> results = evaluated.results();
            if (!entry.outputMappings().isEmpty()) {
                Map<String, Object> row = results.isEmpty()
                        ? Map.of() : results.get(0);
                for (Mapping mapping : entry.outputMappings()) {
                    Object value = resolve(mapping.source(), row,
                            outputsByDecision);
                    if (value != null) {
                        outputs.put(mapping.target(), value);
                    }
                }
            } else if (results.size() == 1) {
                outputs.putAll(results.get(0));
            } else if (results.size() > 1) {
                outputs.put(entry.decisionKey() + "Results", results);
            }
            scope.putAll(outputs);
            outputsByDecision.put(entry.decisionKey(), outputs);
            if (entry.decisionId() != null) {
                outputsByDecision.put(entry.decisionId(), outputs);
            }
            if (entry.output()) {
                finalOutputs.putAll(outputs);
                // Empty outputs must never be silent (2026-12-19 bug):
                // a DMN with no matching rule or an output mapping
                // whose source is absent is reported, not hidden.
                if (results.isEmpty()) {
                    warnings.add("noResult:" + entry.decisionKey());
                } else if (outputs.isEmpty()) {
                    warnings.add("noOutputMapped:" + entry.decisionKey());
                }
            }
            decisionAudit.record(tenant,
                    HistoryConstants.SOURCE_DECISION_SERVICE, key,
                    entry.decisionKey(), entry.decisionId(), auditScope,
                    inputs, outputs, results, false, null,
                    (System.nanoTime() - startedAt) / 1_000_000);
            for (String warning : evaluated.warnings()) {
                if (!warnings.contains(warning)) {
                    warnings.add(warning);
                }
            }
            steps.add(new Step(entry.decisionKey(), entry.decisionId(),
                    entry.output(), inputs, results, outputs,
                    evaluated.warnings()));
        }
        // Global output mappings pick/rename final outputs.
        List<Mapping> globalOutputs = DecisionServiceDefinitionService
                .mappings(model.content().get("outputMappings"));
        if (!globalOutputs.isEmpty()) {
            Map<String, Object> mapped = new LinkedHashMap<>();
            for (Mapping mapping : globalOutputs) {
                Object value = resolve(mapping.source(), scope,
                        outputsByDecision);
                if (value != null) {
                    mapped.put(mapping.target(), value);
                }
            }
            finalOutputs = mapped;
            if (mapped.isEmpty() && warnings.isEmpty()) {
                warnings.add("noOutputMapped:" + key);
            }
        }
        return new Result(key, model.version(), finalOutputs, steps,
                List.copyOf(warnings));
    }

    /**
     * Topological order: encapsulated before output as the base, with
     * mapping dependencies respected; cycle -> 422.
     */
    /** Shared with deploy-time validation (cycle/duplicate gate). */
    static List<Entry> order(List<Entry> entries) {
        Set<String> seen = new LinkedHashSet<>();
        for (Entry entry : entries) {
            if (!seen.add(entry.id())) {
                throw DecisionServiceException.unprocessable(
                        DecisionServiceConstants.ERR_DUPLICATE_ENTRY,
                        "Decision '" + entry.decisionKey()
                                + "' appears more than once in the "
                                + "decision service; keep one entry per "
                                + "decision");
            }
        }
        Map<String, Set<String>> dependencies = new LinkedHashMap<>();
        // Output variable -> producing entry id (declared mappings;
        // unmapped outputs are unknown until runtime, so the
        // encapsulated-before-output base order covers those).
        Map<String, String> producer = new LinkedHashMap<>();
        for (Entry entry : entries) {
            for (Mapping mapping : entry.outputMappings()) {
                producer.put(mapping.target(), entry.id());
            }
        }
        for (Entry entry : entries) {
            Set<String> deps = new LinkedHashSet<>();
            for (Mapping mapping : entry.inputMappings()) {
                String source = mapping.source();
                String head = source.contains(".")
                        ? source.substring(0, source.indexOf('.'))
                        : source;
                for (Entry other : entries) {
                    if (other.id().equals(entry.id())) {
                        continue;
                    }
                    if (head.equals(other.decisionKey())
                            || head.equals(other.decisionId())) {
                        deps.add(other.id());
                    }
                }
                String producedBy = producer.get(source);
                if (producedBy != null
                        && !producedBy.equals(entry.id())) {
                    deps.add(producedBy);
                }
            }
            dependencies.put(entry.id(), deps);
        }
        List<Entry> ordered = new ArrayList<>();
        Set<String> done = new LinkedHashSet<>();
        // Stable passes in base order (encapsulated, then output).
        boolean progressed = true;
        while (ordered.size() < entries.size() && progressed) {
            progressed = false;
            for (Entry entry : entries) {
                if (done.contains(entry.id())) {
                    continue;
                }
                if (done.containsAll(dependencies.get(entry.id()))) {
                    ordered.add(entry);
                    done.add(entry.id());
                    progressed = true;
                }
            }
        }
        if (ordered.size() < entries.size()) {
            List<String> cyclic = entries.stream()
                    .filter(e -> !done.contains(e.id()))
                    .map(Entry::id).toList();
            throw DecisionServiceException.unprocessable(
                    DecisionServiceConstants.ERR_CYCLE,
                    "Decision service dependency cycle among " + cyclic
                            + "; break the input/output mapping loop");
        }
        return ordered;
    }

    /** Dotted-path lookup in scope, then per-decision outputs. */
    private Object resolve(String source, Map<String, Object> scope,
                           Map<String, Map<String, Object>> byDecision) {
        if (source == null) {
            return null;
        }
        String[] parts = source.split("\\.");
        Object current = scope.get(parts[0]);
        int index = 1;
        if (current == null && byDecision.containsKey(parts[0])) {
            Map<String, Object> outputs = byDecision.get(parts[0]);
            if (parts.length == 1) {
                return outputs;
            }
            current = outputs.get(parts[1]);
            index = 2;
        }
        for (int i = index; i < parts.length && current != null; i++) {
            current = current instanceof Map<?, ?> map
                    ? map.get(parts[i]) : null;
        }
        return current;
    }
}
