package com.example.spike.recordstore.http;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordApprovalBinding;
import com.example.spike.recordstore.api.RecordApprovalBindings;
import com.example.spike.recordstore.api.RecordApprovals;
import com.example.spike.recordstore.api.RecordStoreException;

/**
 * Khai báo hàng đợi duyệt generic: đọc cho người dùng tenant đã
 * khai danh tính, ghi chỉ admin/designer (kiểm ở service).
 */
@RestController
public class RecordApprovalController {

    private final RecordApprovalBindings bindings;
    private final RecordApprovals approvals;
    private final ActorFactory actors;

    public RecordApprovalController(RecordApprovalBindings bindings,
                                    RecordApprovals approvals,
                                    ActorFactory actors) {
        this.bindings = bindings;
        this.approvals = approvals;
        this.actors = actors;
    }

    /** Thân quyết định duyệt từ panel/element. */
    public record DecideRequest(String bindingKey, String recordId,
                                String decision, String note,
                                String idempotencyKey) {
    }

    /** Thân tạo uỷ quyền duyệt. */
    public record DelegationRequest(String delegator, String delegate,
                                    String bindingKey,
                                    Instant validFrom, Instant validTo,
                                    String reason) {
    }

    @GetMapping("/api/record-approvals/bindings")
    public List<RecordApprovalBinding> list(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        ActorContext actor = actors.actor(user, tenant, groups);
        return bindings.list(actor.tenantId());
    }

    @PutMapping("/api/record-approvals/bindings/{key}")
    public RecordApprovalBinding upsert(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String key,
            @RequestBody RecordApprovalBinding binding) {
        ActorContext actor = actors.actor(user, tenant, groups);
        if (binding == null || !key.equals(binding.bindingKey())) {
            throw new RecordStoreException(
                    ErrorCodes.VALIDATION_FAILED,
                    "Mã khai báo duyệt phải khớp đường dẫn");
        }
        return bindings.upsert(actor, binding);
    }

    /** Snapshot/quorum/phiếu của một bản ghi (element/panel bind). */
    @GetMapping("/api/record-approvals/by-record")
    public RecordApprovals.View byRecord(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestParam String bindingKey,
            @RequestParam String recordId) {
        ActorContext actor = actors.actor(user, tenant, groups);
        return approvals.view(actor, bindingKey,
                parseRecordId(recordId)).orElseThrow(() ->
                        new RecordStoreException(ErrorCodes.NOT_FOUND,
                                "Không tìm thấy yêu cầu duyệt"));
    }

    @PostMapping("/api/record-approvals/decide")
    public RecordApprovals.DecideResult decide(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody DecideRequest request) {
        ActorContext actor = actors.actor(user, tenant, groups);
        if (request == null || request.bindingKey() == null) {
            throw new RecordStoreException(
                    ErrorCodes.APPROVAL_DECISION_INVALID,
                    "Thiếu khai báo duyệt");
        }
        return approvals.decide(actor, request.bindingKey(),
                parseRecordId(request.recordId()), request.decision(),
                request.note(), request.idempotencyKey());
    }

    @GetMapping("/api/record-approvals/delegations")
    public List<RecordApprovals.Delegation> delegations(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return approvals.delegations(actors.actor(user, tenant,
                groups));
    }

    @PostMapping("/api/record-approvals/delegations")
    public RecordApprovals.Delegation createDelegation(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody DelegationRequest request) {
        ActorContext actor = actors.actor(user, tenant, groups);
        if (request == null) {
            throw new RecordStoreException(
                    ErrorCodes.APPROVAL_DELEGATION_INVALID,
                    "Thiếu nội dung uỷ quyền");
        }
        return approvals.createDelegation(actor, request.delegator(),
                request.delegate(), request.bindingKey(),
                request.validFrom(), request.validTo(),
                request.reason());
    }

    @DeleteMapping("/api/record-approvals/delegations/{id}")
    public RecordApprovals.Delegation revokeDelegation(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String id) {
        return approvals.revokeDelegation(
                actors.actor(user, tenant, groups), id);
    }

    private UUID parseRecordId(String recordId) {
        try {
            return UUID.fromString(recordId);
        } catch (RuntimeException e) {
            throw new RecordStoreException(ErrorCodes.NOT_FOUND,
                    "Không tìm thấy yêu cầu duyệt");
        }
    }
}
