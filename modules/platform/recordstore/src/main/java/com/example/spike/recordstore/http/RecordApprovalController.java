package com.example.spike.recordstore.http;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordApprovalBinding;
import com.example.spike.recordstore.api.RecordApprovalBindings;
import com.example.spike.recordstore.api.RecordStoreException;

/**
 * Khai báo hàng đợi duyệt generic: đọc cho người dùng tenant đã
 * khai danh tính, ghi chỉ admin/designer (kiểm ở service).
 */
@RestController
public class RecordApprovalController {

    private final RecordApprovalBindings bindings;
    private final ActorFactory actors;

    public RecordApprovalController(RecordApprovalBindings bindings,
                                    ActorFactory actors) {
        this.bindings = bindings;
        this.actors = actors;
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
}
