package com.example.spike.allocation.http;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.spike.allocation.api.AllocationApi.AmountCommand;
import com.example.spike.allocation.api.AllocationApi.ConsumeWithMovementCommand;
import com.example.spike.allocation.api.AllocationApi.CreateMatchDocument;
import com.example.spike.allocation.api.AllocationApi.CreateMatchLink;
import com.example.spike.allocation.api.AllocationApi.CreatePool;
import com.example.spike.allocation.api.AllocationApi.EventView;
import com.example.spike.allocation.api.AllocationApi.MatchDocumentView;
import com.example.spike.allocation.api.AllocationApi.MatchGroupView;
import com.example.spike.allocation.api.AllocationApi.MatchLinkView;
import com.example.spike.allocation.api.AllocationApi.PoolView;
import com.example.spike.allocation.api.AllocationApi.ReservationView;
import com.example.spike.allocation.api.AllocationApi.ReserveAcrossCommand;
import com.example.spike.allocation.api.AllocationApi.ReserveAcrossResult;
import com.example.spike.allocation.api.AllocationApi.ReserveCommand;
import com.example.spike.allocation.api.AllocationApi.SweepResult;
import com.example.spike.allocation.api.AllocationException;
import com.example.spike.allocation.api.AllocationService;
import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.recordstore.api.ActorContext;

/**
 * Bề mặt HTTP allocation. Danh tính: principal đã xác thực nếu có,
 * ngược lại header dev/bridge; lệch hai nguồn hoặc thiếu user/tenant
 * là 403 fail-closed (cùng luật ActorFactory của recordstore, không
 * kế thừa system-bypass).
 */
@RestController
@RequestMapping("/api/allocation")
class AllocationController {

    public record CapacityRequest(BigDecimal capacity,
                                  Long expectedVersion) {
    }

    public record ReasonRequest(String reason) {
    }

    private final AllocationService service;
    private final CurrentUserContext userContext;

    AllocationController(AllocationService service,
                         CurrentUserContext userContext) {
        this.service = service;
        this.userContext = userContext;
    }

    @PostMapping("/pools")
    PoolView createPool(@RequestBody CreatePool command,
                        @RequestHeader(value = ApiHeaders.USER,
                                required = false) String user,
                        @RequestHeader(value = ApiHeaders.TENANT,
                                required = false) String tenant,
                        @RequestHeader(value = ApiHeaders.GROUPS,
                                required = false) String groups) {
        return service.createPool(actor(user, tenant, groups), command);
    }

    @GetMapping("/pools")
    List<PoolView> pools(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.pools(actor(user, tenant, groups));
    }

    @GetMapping("/pools/{poolKey}")
    PoolView pool(@PathVariable String poolKey,
                  @RequestHeader(value = ApiHeaders.USER,
                          required = false) String user,
                  @RequestHeader(value = ApiHeaders.TENANT,
                          required = false) String tenant,
                  @RequestHeader(value = ApiHeaders.GROUPS,
                          required = false) String groups) {
        return service.pool(actor(user, tenant, groups), poolKey);
    }

    @PostMapping("/pools/{poolKey}/capacity")
    PoolView capacity(@PathVariable String poolKey,
                      @RequestBody CapacityRequest request,
                      @RequestHeader(value = ApiHeaders.USER,
                              required = false) String user,
                      @RequestHeader(value = ApiHeaders.TENANT,
                              required = false) String tenant,
                      @RequestHeader(value = ApiHeaders.GROUPS,
                              required = false) String groups) {
        return service.setCapacity(actor(user, tenant, groups), poolKey,
                request.capacity(), request.expectedVersion());
    }

    @PostMapping("/reservations")
    ReservationView reserve(
            @RequestBody ReserveCommand command,
            @RequestHeader(value = "Idempotency-Key", required = false)
            String idempotencyKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.reserve(actor(user, tenant, groups), command,
                idempotencyKey);
    }

    @PostMapping("/reservations/across")
    ReserveAcrossResult reserveAcross(
            @RequestBody ReserveAcrossCommand command,
            @RequestHeader(value = "Idempotency-Key", required = false)
            String idempotencyKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.reserveAcross(actor(user, tenant, groups), command,
                idempotencyKey);
    }

    @GetMapping("/reservations")
    List<ReservationView> reservations(
            @RequestParam(required = false) String poolKey,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "100") int limit,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.reservations(actor(user, tenant, groups), poolKey,
                status, limit);
    }

    @GetMapping("/reservations/{id}")
    ReservationView reservation(
            @PathVariable UUID id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.reservation(actor(user, tenant, groups), id);
    }

    @PostMapping("/reservations/{id}/consume")
    ReservationView consume(
            @PathVariable UUID id, @RequestBody AmountCommand command,
            @RequestHeader(value = "Idempotency-Key", required = false)
            String idempotencyKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.consume(actor(user, tenant, groups), id, command,
                idempotencyKey);
    }

    @PostMapping("/reservations/{id}/consume-movement")
    ReservationView consumeWithMovement(
            @PathVariable UUID id,
            @RequestBody ConsumeWithMovementCommand command,
            @RequestHeader(value = "Idempotency-Key", required = false)
            String idempotencyKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.consumeWithMovement(actor(user, tenant, groups),
                id, command, idempotencyKey);
    }

    @PostMapping("/reservations/{id}/release")
    ReservationView release(
            @PathVariable UUID id, @RequestBody AmountCommand command,
            @RequestHeader(value = "Idempotency-Key", required = false)
            String idempotencyKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.release(actor(user, tenant, groups), id, command,
                idempotencyKey);
    }

    @PostMapping("/expire-sweep")
    SweepResult expireSweep(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.expireSweep(actor(user, tenant, groups));
    }

    @PostMapping("/match-documents")
    MatchDocumentView createMatchDocument(
            @RequestBody CreateMatchDocument command,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.createMatchDocument(actor(user, tenant, groups),
                command);
    }

    @GetMapping("/match-documents")
    List<MatchDocumentView> matchDocuments(
            @RequestParam(required = false) String groupKey,
            @RequestParam(defaultValue = "100") int limit,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.matchDocuments(actor(user, tenant, groups),
                groupKey, limit);
    }

    @PostMapping("/match-links")
    MatchLinkView createMatchLink(
            @RequestBody CreateMatchLink command,
            @RequestHeader(value = "Idempotency-Key", required = false)
            String idempotencyKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.createMatchLink(actor(user, tenant, groups),
                command, idempotencyKey);
    }

    @PostMapping("/match-links/{id}/reverse")
    MatchLinkView reverseMatchLink(
            @PathVariable UUID id, @RequestBody ReasonRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false)
            String idempotencyKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.reverseMatchLink(actor(user, tenant, groups), id,
                request == null ? null : request.reason(),
                idempotencyKey);
    }

    @GetMapping("/match-groups/{groupKey}")
    MatchGroupView matchGroup(
            @PathVariable String groupKey,
            @RequestParam(required = false) BigDecimal tolerance,
            @RequestParam(required = false) BigDecimal toleranceQty,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.matchGroup(actor(user, tenant, groups), groupKey,
                tolerance, toleranceQty);
    }

    @GetMapping("/events")
    List<EventView> events(
            @RequestParam(required = false) String entityId,
            @RequestParam(defaultValue = "100") int limit,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.events(actor(user, tenant, groups), entityId, limit);
    }

    private ActorContext actor(String userHeader, String tenantHeader,
                               String groupsHeader) {
        CurrentUserContext.Principal principal = userContext.get();
        String user = blankToNull(userHeader);
        String tenant = blankToNull(tenantHeader);
        Set<String> groups = parseGroups(groupsHeader);
        if (principal != null) {
            String principalUser = blankToNull(principal.userId());
            String principalTenant = blankToNull(principal.tenantId());
            if (principalUser != null && user != null
                    && !principalUser.equals(user)) {
                throw AllocationException.forbidden();
            }
            if (principalTenant != null && tenant != null
                    && !principalTenant.equals(tenant)) {
                throw AllocationException.forbidden();
            }
            user = principalUser != null ? principalUser : user;
            tenant = principalTenant != null ? principalTenant : tenant;
            groups = principal.groups() == null ? Set.of()
                    : principal.groups();
        }
        if (user == null || tenant == null) {
            throw AllocationException.forbidden();
        }
        return new ActorContext(tenant, user, groups,
                ActorContext.Source.API);
    }

    private static Set<String> parseGroups(String header) {
        if (header == null || header.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(header.split(",")).map(String::trim)
                .filter(g -> !g.isEmpty()).collect(Collectors.toSet());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
