package com.example.spike.recordstore.http;

import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.MovementApi;
import com.example.spike.recordstore.api.RecordStore;

/**
 * Bề mặt đọc/vận hành GĐ3: lịch sử biến động, số dư đối chiếu,
 * giải thích rollup, đối soát + sửa lệch (chỉ admin tenant ở
 * store). Ghi biến động đi qua hành động khai báo
 * (appendMovement/reverseMovementsOf), không có endpoint ghi trực
 * tiếp số dư.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class MovementController {

    private final RecordStore store;
    private final ActorFactory actors;

    public MovementController(RecordStore store, ActorFactory actors) {
        this.store = store;
        this.actors = actors;
    }

    public record ReconcileRequest(String scopeKind, String typeKey,
                                   String fieldKey) {
    }

    public record RepairRequest(String resolution, String reason) {
    }

    @GetMapping(ApiPaths.MOVEMENTS)
    public List<MovementApi.MovementEntry> movements(
            @PathVariable String typeKey, @PathVariable UUID id,
            @RequestParam(required = false) String field,
            @RequestParam(required = false) Long beforeSeq,
            @RequestParam(required = false, defaultValue = "50") int limit,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        ActorContext actor = actors.actor(user, tenant, groups);
        return store.movements(actor, typeKey, id, field, beforeSeq, limit);
    }

    @GetMapping(ApiPaths.BALANCES)
    public List<MovementApi.BalanceView> balances(
            @PathVariable String typeKey, @PathVariable UUID id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return store.balances(actors.actor(user, tenant, groups), typeKey, id);
    }

    @GetMapping(ApiPaths.ROLLUP_SOURCES)
    public MovementApi.RollupExplanation rollupSources(
            @PathVariable String typeKey, @PathVariable UUID id,
            @PathVariable String field,
            @RequestParam(required = false, defaultValue = "200")
            int limit,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return store.rollupSources(actors.actor(user, tenant, groups), typeKey, id, field,
                limit);
    }

    @PostMapping(ApiPaths.RECONCILIATION_RUNS)
    public MovementApi.ReconciliationRun reconcile(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody ReconcileRequest request) {
        MovementApi.ScopeKind scope = "rollup".equalsIgnoreCase(
                request.scopeKind()) ? MovementApi.ScopeKind.ROLLUP
                        : MovementApi.ScopeKind.MOVEMENT;
        return store.reconcile(actors.actor(user, tenant, groups), scope, request.typeKey(),
                request.fieldKey());
    }

    @PostMapping(ApiPaths.RECONCILIATION_REPAIR)
    public MovementApi.Finding repair(
            @PathVariable UUID findingId,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody RepairRequest request) {
        MovementApi.RepairResolution resolution =
                "trustBalance".equals(request.resolution())
                        || "TRUST_BALANCE".equals(request.resolution())
                        ? MovementApi.RepairResolution.TRUST_BALANCE
                        : MovementApi.RepairResolution.TRUST_MOVEMENTS;
        return store.repairFinding(actors.actor(user, tenant, groups), findingId, resolution,
                request.reason());
    }
}
