package com.example.spike.sla.phase1.api;

import java.time.Instant;
import java.util.List;

import com.example.spike.serviceregistry.api.ApiHeaders;
import com.example.spike.sla.application.SlaAccessControl;
import com.example.spike.sla.domain.ErrorCodes;
import com.example.spike.sla.domain.SlaDefinition;
import com.example.spike.sla.domain.SlaException;
import com.example.spike.sla.phase1.application.SlaOverviewService;
import com.example.spike.sla.phase1.domain.Phase1Constants;
import com.example.spike.sla.phase1.domain.RepeatingEscalationTemplate;
import com.example.spike.sla.phase1.events.SlaPhase1Events;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * SLA phase-1 public contract (additive; core endpoints unchanged):
 *
 * <ul>
 *   <li>{@code POST /api/sla/escalation-templates/expand} — expand a
 *       repeating post-deadline template into core escalation steps
 *       (empty body = sample template). Pure preview; deploy stays
 *       with the existing definition API.</li>
 *   <li>{@code GET /api/sla/urgency/inbox} — open instances ordered by
 *       cumulative urgency with per-point breakdown.</li>
 *   <li>{@code GET /api/sla/dashboard/overview} — KPIs/at-risk
 *       (existing dashboard), urgency inbox, duration percentiles and
 *       recent audit events from the Quickwit projection / PostgreSQL
 *       fallback.</li>
 * </ul>
 *
 * Same identity/permission contract as the core SLA API: an identity
 * without {@code access-slas} gets 403 and the tenant comes from the
 * identity. A request with no identity headers at all follows the
 * shared dev-header/system semantics of the core (default tenant);
 * in OIDC mode the security filter rejects it before this controller.
 * Conflicting X-Tenant/X-Tenant-Id headers are rejected 400 by
 * TenantHeaderFilter. The expand response carries {@code deployable}
 * plus per-step {@code missingFields} (review M1).
 */
@RestController
@RequestMapping(Phase1Constants.API_BASE)
public class SlaPhase1Controller {

    private final SlaAccessControl accessControl;
    private final SlaOverviewService overviewService;
    private final ApplicationEventPublisher eventPublisher;

    public SlaPhase1Controller(SlaAccessControl accessControl,
                               SlaOverviewService overviewService,
                               ApplicationEventPublisher eventPublisher) {
        this.accessControl = accessControl;
        this.overviewService = overviewService;
        this.eventPublisher = eventPublisher;
    }

    @PostMapping(Phase1Constants.PATH_EXPAND_TEMPLATE)
    public SlaPhase1Views.ExpandedTemplate expandTemplate(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        RepeatingEscalationTemplate template = template(body);
        RepeatingEscalationTemplate effective = template == null
                ? RepeatingEscalationTemplate.sample() : template;
        List<SlaDefinition.EscalationStep> steps = effective.expand();
        String templateKey = effective.effectiveTemplateKey();
        var missingFields =
                RepeatingEscalationTemplate.missingFields(steps);
        eventPublisher.publishEvent(
                new SlaPhase1Events.EscalationTemplateExpanded(
                        identity.effectiveTenant(), templateKey,
                        steps.stream()
                                .map(SlaDefinition.EscalationStep::stepId)
                                .toList(),
                        identity.userId(), Instant.now()));
        return new SlaPhase1Views.ExpandedTemplate(templateKey,
                steps.isEmpty() ? null : steps.get(0).escalationType(),
                steps.size(), missingFields.isEmpty(), missingFields,
                steps);
    }

    // Strict body typing (QA2-07): fractional numbers, numeric
    // strings and wrong JSON types are 422, never truncated/coerced.
    private static RepeatingEscalationTemplate template(JsonNode body) {
        if (body == null || body.isNull()) {
            return null;
        }
        if (!body.isObject()) {
            throw invalid("request body must be a JSON object");
        }
        return new RepeatingEscalationTemplate(
                text(body, "templateKey"), text(body, "dueKind"),
                integral(body, "intervalValue"),
                text(body, "intervalUnit"),
                integral(body, "maxRepeats"),
                integral(body, "basePriority"),
                integral(body, "urgencyIncrement"),
                textList(body, "actionLadder"),
                textList(body, "existingStepIds"));
    }

    private static String text(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            throw invalid(field + " must be a string");
        }
        return value.asString();
    }

    private static Integer integral(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw invalid(field + " must be an integer");
        }
        return value.asInt();
    }

    private static List<String> textList(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isArray()) {
            throw invalid(field + " must be an array of strings");
        }
        java.util.List<String> out = new java.util.ArrayList<>();
        for (JsonNode item : value) {
            if (!item.isString()) {
                throw invalid(field + " must be an array of strings");
            }
            out.add(item.asString());
        }
        return out;
    }

    private static SlaException invalid(String message) {
        return new SlaException(ErrorCodes.DEFINITION_INVALID, 422,
                message);
    }

    @GetMapping(Phase1Constants.PATH_URGENCY_INBOX)
    public SlaPhase1Views.UrgencyInbox urgencyInbox(
            @RequestParam(required = false) Integer atRiskWithinHours,
            @RequestParam(required = false) Integer limit,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return overviewService.urgencyInbox(identity.effectiveTenant(),
                atRiskWithinHours, limit);
    }

    @GetMapping(Phase1Constants.PATH_OVERVIEW)
    public SlaPhase1Views.Overview overview(
            @RequestParam(required = false) Integer atRiskWithinHours,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return overviewService.overview(identity.effectiveTenant(),
                atRiskWithinHours);
    }

    /**
     * Explicit at-risk/breach detection pass: publishes deduped
     * application events + unified-audit/outbox rows and reports
     * detected/published/deduped counts. Same detection the overview
     * runs; safe to call repeatedly (dedupe window).
     */
    @PostMapping(Phase1Constants.PATH_RISK_SCAN)
    public SlaPhase1Views.RiskScan riskScan(
            @RequestParam(required = false) Integer atRiskWithinHours,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return overviewService.riskScan(identity.effectiveTenant(),
                atRiskWithinHours);
    }
}
