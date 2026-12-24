package com.example.spike.sla.shadow;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.example.spike.sla.application.BusinessCalendarEngine;
import com.example.spike.sla.domain.CalendarTypes;
import com.example.spike.sla.domain.WorkingSchedule;
import org.springframework.stereotype.Component;

/**
 * Replays {@link ShadowCorpus} through both clock cores and
 * aggregates divergence metrics. Pure computation over the shared
 * {@link BusinessCalendarEngine}: no database writes, no state, so
 * it is safe to run in tests and behind the gated endpoint.
 */
@Component
public class ShadowCorpusRunner {

    private final BusinessCalendarEngine engine;
    private final ShadowDifferentialService differential;

    public ShadowCorpusRunner(BusinessCalendarEngine engine,
                              ShadowDifferentialService differential) {
        this.engine = engine;
        this.differential = differential;
    }

    /** Per-scenario outcome; delta is final ML due minus classic due. */
    public record ScenarioResult(String persona, String name,
                                 String category, long deltaSeconds,
                                 Instant classicDue, Instant mlDue,
                                 Instant regulatorDue,
                                 boolean mlPastRegulator) {
    }

    /** Aggregate divergence metrics over the whole corpus. */
    public record Report(int scenarios, int matched, int diverged,
                         long maxAbsDeltaSeconds,
                         double meanAbsDeltaSeconds,
                         Map<String, Long> byCategory,
                         List<ScenarioResult> results) {
    }

    public Report run() {
        List<ScenarioResult> results = new ArrayList<>();
        Map<String, Long> byCategory = new TreeMap<>();
        long maxAbs = 0;
        long sumAbs = 0;
        int matched = 0;
        for (ShadowCorpus.Scenario scenario : ShadowCorpus.scenarios()) {
            ScenarioResult result = runOne(scenario);
            results.add(result);
            byCategory.merge(result.category(), 1L, Long::sum);
            long abs = Math.abs(result.deltaSeconds());
            maxAbs = Math.max(maxAbs, abs);
            sumAbs += abs;
            if (result.deltaSeconds() == 0) {
                matched++;
            }
        }
        int total = results.size();
        return new Report(total, matched, total - matched, maxAbs,
                total == 0 ? 0.0 : (double) sumAbs / total, byCategory,
                List.copyOf(results));
    }

    private ScenarioResult runOne(ShadowCorpus.Scenario scenario) {
        ZoneId zone = ZoneId.of(scenario.timezone());
        WorkingSchedule schedule = CalendarTypes.ALWAYS.equals(scenario.preset())
                ? WorkingSchedule.always()
                : WorkingSchedule.preset(scenario.preset());
        Instant classicDue = engine.addWorkingTime(scenario.startAt(),
                Duration.ofMinutes(scenario.deadlineMinutes()), zone,
                schedule, scenario.holidays());
        Instant mlDue = classicDue;
        Instant regulatorDue = scenario.regulatorMinutes() == null ? null
                : engine.addWorkingTime(scenario.startAt(),
                        Duration.ofMinutes(scenario.regulatorMinutes()), zone,
                        schedule, scenario.holidays());
        String category = ShadowConstants.CAT_MATCH;
        for (ShadowCorpus.Pause pause : scenario.pauses()) {
            boolean breached = !classicDue.isAfter(pause.start());
            var classicStep = differential.compare(pause.start(), pause.end(),
                    classicDue, breached, zone, schedule,
                    scenario.holidays());
            var mlStep = differential.compare(pause.start(), pause.end(),
                    mlDue, !mlDue.isAfter(pause.start()), zone, schedule,
                    scenario.holidays());
            classicDue = classicStep.classicDue();
            mlDue = mlStep.mlDue();
            if (!ShadowConstants.CAT_MATCH.equals(classicStep.category())) {
                category = classicStep.category();
            }
        }
        long delta = Duration.between(classicDue, mlDue).getSeconds();
        if (delta == 0) {
            category = ShadowConstants.CAT_MATCH;
        } else if (ShadowConstants.CAT_MATCH.equals(category)) {
            category = ShadowConstants.CAT_OTHER;
        }
        boolean mlPastRegulator = regulatorDue != null
                && mlDue.isAfter(regulatorDue);
        return new ScenarioResult(scenario.persona(), scenario.name(),
                category, delta, classicDue, mlDue, regulatorDue,
                mlPastRegulator);
    }
}
