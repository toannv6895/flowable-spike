package com.example.spike.eventregistry.http;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.eventregistry.application.EventAccessControl;
import com.example.spike.eventregistry.relay.EventDeliveryOpsService;
import com.example.spike.eventregistry.relay.EventDeliveryRepository;
import com.example.spike.kernel.http.ApiHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Q5 ops surface for the event relay: DLQ list, replay, skip
 * (pause/resume/status in the same controller). Tenant-scoped:
 * the caller only ever sees its own tenant's deliveries, a
 * cross-tenant id is 404, and access-events is required (403
 * otherwise, Q1 fail-closed — no default tenant).
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class EventOpsController {

    /** Ops request body; reason is required for skip, audited always. */
    public record OpsRequest(String reason) {
    }

    private final EventAccessControl accessControl;
    private final EventDeliveryOpsService opsService;

    public EventOpsController(EventAccessControl accessControl,
                              EventDeliveryOpsService opsService) {
        this.accessControl = accessControl;
        this.opsService = opsService;
    }

    private EventAccessControl.Identity requireOps(String user,
                                                   String tenant,
                                                   String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessEvents(identity);
        return identity;
    }

    /** DLQ list: FAILED deliveries of the caller's tenant by default. */
    @GetMapping(ApiPaths.OPS_DELIVERIES)
    public List<Map<String, Object>> deliveries(
            @RequestParam(required = false, defaultValue = "FAILED")
            String status,
            @RequestParam(required = false, defaultValue = "100")
            int limit,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireOps(user, tenant, groups);
        return opsService.listDeliveries(identity.effectiveTenant(),
                        status, limit).stream()
                .map(EventOpsController::deliveryView)
                .toList();
    }

    @PostMapping(ApiPaths.OPS_DELIVERY_REPLAY)
    public Map<String, Object> replay(
            @PathVariable UUID id,
            @RequestBody(required = false) OpsRequest request,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireOps(user, tenant, groups);
        var result = opsService.replay(identity.effectiveTenant(), id,
                identity.userId(),
                request == null ? null : request.reason());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("deliveryId", result.deliveryId().toString());
        body.put("consumerKind", result.consumerKind());
        body.put("status", "PENDING");
        body.put("mayBeDedupedByInbox", result.mayBeDedupedByInbox());
        return body;
    }

    @PostMapping(ApiPaths.OPS_DELIVERY_SKIP)
    public Map<String, Object> skip(
            @PathVariable UUID id,
            @RequestBody(required = false) OpsRequest request,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireOps(user, tenant, groups);
        opsService.skip(identity.effectiveTenant(), id,
                identity.userId(),
                request == null ? null : request.reason());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("deliveryId", id.toString());
        body.put("status", "SKIPPED");
        return body;
    }

    @PostMapping(ApiPaths.OPS_RELAY_PAUSE)
    public Map<String, Object> pause(
            @RequestBody(required = false) OpsRequest request,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireOps(user, tenant, groups);
        opsService.pause(identity.effectiveTenant(), identity.userId(),
                request == null ? null : request.reason());
        return opsService.status(identity.effectiveTenant());
    }

    @PostMapping(ApiPaths.OPS_RELAY_RESUME)
    public Map<String, Object> resume(
            @RequestBody(required = false) OpsRequest request,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireOps(user, tenant, groups);
        opsService.resume(identity.effectiveTenant(), identity.userId(),
                request == null ? null : request.reason());
        return opsService.status(identity.effectiveTenant());
    }

    @GetMapping(ApiPaths.OPS_RELAY_STATUS)
    public Map<String, Object> status(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireOps(user, tenant, groups);
        return opsService.status(identity.effectiveTenant());
    }

    static Map<String, Object> deliveryView(
            EventDeliveryRepository.DeliveryRow row) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", row.id().toString());
        view.put("eventId", row.eventId().toString());
        view.put("tenantId", row.tenantId());
        view.put("consumerKey", row.consumerKey());
        view.put("consumerKind", row.consumerKind());
        view.put("status", row.status());
        view.put("attempts", row.attempts());
        view.put("lastError", row.lastError());
        return view;
    }
}
