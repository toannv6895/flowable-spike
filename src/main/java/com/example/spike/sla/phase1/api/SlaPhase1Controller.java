package com.example.spike.sla.phase1.api;

import java.time.Instant;
import java.util.List;

import com.example.spike.serviceregistry.api.ApiHeaders;
import com.example.spike.sla.application.SlaAccessControl;
import com.example.spike.sla.domain.SlaDefinition;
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
            @RequestBody(required = false)
            RepeatingEscalationTemplate template) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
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
}
