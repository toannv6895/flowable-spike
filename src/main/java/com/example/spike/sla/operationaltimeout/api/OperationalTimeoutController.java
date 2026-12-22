package com.example.spike.sla.operationaltimeout.api;

import java.time.Instant;

import com.example.spike.serviceregistry.api.ApiHeaders;
import com.example.spike.sla.domain.SlaException;
import com.example.spike.sla.application.SlaAccessControl;
import com.example.spike.sla.operationaltimeout.application.OperationalTimeoutService;
import com.example.spike.sla.operationaltimeout.domain.OperationalTimeoutConstants;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * Operational timeout API (machine/service tasks; not human SLA):
 *
 * <ul>
 *   <li>{@code POST /api/sla/operational-timeouts} register a job
 *       (idempotent per tenant+jobKey)</li>
 *   <li>{@code POST /{id}/heartbeat} start signal from SCHEDULED,
 *       heartbeat extension from RUNNING</li>
 *   <li>{@code POST /{id}/complete}, {@code POST /{id}/fail}</li>
 *   <li>{@code POST /scan} detect schedule-to-start / start-to-close
 *       / heartbeat breaches, promote due retries, dead-letter
 *       exhausted jobs</li>
 *   <li>{@code GET /{id}}, {@code GET /?state=&limit=} read back</li>
 * </ul>
 *
 * Same identity/permission contract as the core SLA API
 * ({@code access-slas} group; tenant from identity, other tenants'
 * ids are 404). A worker service account therefore needs the
 * {@code access-slas} group, or calls internally as system.
 * Service Registry / Channel integration is by reference
 * (serviceKey/operationKey/scope) plus the published application
 * events — this module never touches their internals.
 */
@RestController
@RequestMapping(OperationalTimeoutConstants.API_BASE)
public class OperationalTimeoutController {

    private final SlaAccessControl accessControl;
    private final OperationalTimeoutService service;

    public OperationalTimeoutController(SlaAccessControl accessControl,
                                        OperationalTimeoutService service) {
        this.accessControl = accessControl;
        this.service = service;
    }

    @PostMapping
    public OperationalTimeoutViews.TimeoutView register(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = require(user, tenant, groups);
        return service.register(identity.effectiveTenant(),
                identity.userId(), registerRequest(body), Instant.now());
    }

    @PostMapping(OperationalTimeoutConstants.PATH_SCAN)
    public OperationalTimeoutViews.ScanResult scan(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = require(user, tenant, groups);
        return service.scan(identity.effectiveTenant(),
                identity.userId(), Instant.now());
    }

    @PostMapping(OperationalTimeoutConstants.PATH_HEARTBEAT)
    public OperationalTimeoutViews.TimeoutView heartbeat(
            @PathVariable long id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = require(user, tenant, groups);
        return service.heartbeat(identity.effectiveTenant(),
                identity.userId(), id,
                new OperationalTimeoutViews.HeartbeatRequest(
                        text(body, "workerId"),
                        integral(body, "expectedVersion")),
                Instant.now());
    }

    @PostMapping(OperationalTimeoutConstants.PATH_COMPLETE)
    public OperationalTimeoutViews.TimeoutView complete(
            @PathVariable long id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = require(user, tenant, groups);
        return service.complete(identity.effectiveTenant(),
                identity.userId(), id,
                new OperationalTimeoutViews.CompleteRequest(
                        text(body, "workerId"),
                        integral(body, "expectedVersion")),
                Instant.now());
    }

    @PostMapping(OperationalTimeoutConstants.PATH_FAIL)
    public OperationalTimeoutViews.TimeoutView fail(
            @PathVariable long id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = require(user, tenant, groups);
        return service.fail(identity.effectiveTenant(),
                identity.userId(), id,
                new OperationalTimeoutViews.FailRequest(
                        text(body, "workerId"),
                        bool(body, "retryable"), text(body, "error"),
                        integral(body, "expectedVersion")),
                Instant.now());
    }

    @GetMapping(OperationalTimeoutConstants.PATH_BY_ID)
    public OperationalTimeoutViews.TimeoutView get(
            @PathVariable long id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = require(user, tenant, groups);
        return service.get(identity.effectiveTenant(), id);
    }

    @GetMapping
    public OperationalTimeoutViews.TimeoutList list(
            @RequestParam(required = false) String state,
            @RequestParam(required = false) Integer limit,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = require(user, tenant, groups);
        return service.list(identity.effectiveTenant(), state, limit);
    }

    // Strict body typing (QA2-07): fractional numbers, numeric
    // strings and wrong JSON types are 422, never silently
    // truncated/coerced by the JSON binder.
    private static OperationalTimeoutViews.RegisterRequest
            registerRequest(JsonNode body) {
        if (body == null || body.isNull()) {
            return null;
        }
        requireObject(body);
        Long maxAttempts = integral(body, "maxAttempts");
        return new OperationalTimeoutViews.RegisterRequest(
                text(body, "jobKey"), text(body, "serviceKey"),
                text(body, "operationKey"), text(body, "scopeType"),
                text(body, "scopeId"),
                integral(body, "scheduleToStartSeconds"),
                integral(body, "startToCloseSeconds"),
                integral(body, "heartbeatTimeoutSeconds"),
                maxAttempts == null ? null
                        : maxAttempts > Integer.MAX_VALUE
                                || maxAttempts < Integer.MIN_VALUE
                                ? throwInvalidMaxAttempts()
                                : maxAttempts.intValue(),
                integral(body, "retryBackoffSeconds"));
    }

    private static void requireObject(JsonNode body) {
        if (!body.isObject()) {
            throw invalid("request body must be a JSON object");
        }
    }

    private static String text(JsonNode body, String field) {
        if (body == null || body.isNull()) {
            return null;
        }
        requireObject(body);
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            throw invalid(field + " must be a string");
        }
        return value.asString();
    }

    private static Long integral(JsonNode body, String field) {
        if (body == null || body.isNull()) {
            return null;
        }
        requireObject(body);
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToLong()) {
            throw invalid(field + " must be an integer");
        }
        return value.asLong();
    }

    private static Boolean bool(JsonNode body, String field) {
        if (body == null || body.isNull()) {
            return null;
        }
        requireObject(body);
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isBoolean()) {
            throw invalid(field + " must be a boolean");
        }
        return value.asBoolean();
    }

    private static int throwInvalidMaxAttempts() {
        throw invalid("maxAttempts must be an integer");
    }

    private static SlaException invalid(String message) {
        return new SlaException(
                OperationalTimeoutConstants.ERR_INVALID, 422, message);
    }

    private SlaAccessControl.Identity require(String user, String tenant,
                                              String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessSlas(identity);
        return identity;
    }
}
