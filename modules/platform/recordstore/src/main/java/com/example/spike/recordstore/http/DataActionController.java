package com.example.spike.recordstore.http;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataActionDefinition;
import com.example.spike.recordstore.api.DataActionExecutor;
import com.example.spike.recordstore.api.DataActionResult;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.application.DataActionDefinitionService;

/**
 * API hành động khai báo {@code /api/record-actions/**} (GĐ2-A):
 * định nghĩa draft/publish từ DB, execute có
 * {@code Idempotency-Key} bắt buộc, dry-run không ghi/không cần
 * khoá. Mọi endpoint dựng {@link ActorContext} trước: principal
 * rỗng = 403, ngoài quyền gọi = 404 thống nhất. Bước thi hành
 * không bao giờ nhận từ thân yêu cầu — chỉ từ định nghĩa đã
 * publish.
 */
@RestController
@RequestMapping(DataActionApiPaths.BASE)
public class DataActionController {

    private final DataActionDefinitionService service;
    private final DataActionExecutor executor;
    private final ActorFactory actors;

    public DataActionController(DataActionDefinitionService service,
                                DataActionExecutor executor,
                                ActorFactory actors) {
        this.service = service;
        this.executor = executor;
        this.actors = actors;
    }

    /** Thân execute/dry-run: đích + đầu vào, không mang bước. */
    public record ExecuteRequest(UUID targetId, Long expectedRowVersion,
                                 Map<String, Object> input,
                                 Integer version) {
        DataActionDefinitionService.ExecuteRequest toService() {
            return new DataActionDefinitionService.ExecuteRequest(
                    targetId, expectedRowVersion, input, version);
        }
    }

    @GetMapping(DataActionApiPaths.DEFINITIONS)
    public List<DataActionDefinition> list(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.listCurrent(actor(user, tenant, groups));
    }

    @PostMapping(DataActionApiPaths.DEFINITIONS)
    public ResponseEntity<DataActionDefinition> createDraft(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody DataActionDefinition definition) {
        return ResponseEntity.status(HttpStatus.CREATED).body(
                service.saveDraft(actor(user, tenant, groups), definition));
    }

    @PutMapping(DataActionApiPaths.DEFINITION)
    public DataActionDefinition updateDraft(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody DataActionDefinition definition) {
        if (definition == null || !key.equals(definition.actionKey())) {
            throw new RecordStoreException(
                    ErrorCodes.ACTION_DEFINITION_INVALID,
                    "actionKey trong nội dung phải khớp đường dẫn");
        }
        return service.saveDraft(actor(user, tenant, groups), definition);
    }

    /** Draft nếu có (admin), không thì bản published theo quyền gọi. */
    @GetMapping(DataActionApiPaths.DEFINITION)
    public DataActionDefinition get(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.current(actor(user, tenant, groups), key);
    }

    @PostMapping(DataActionApiPaths.VALIDATE)
    public DataActionDefinitionService.ValidationReport validate(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.validate(actor(user, tenant, groups), key);
    }

    @PostMapping(DataActionApiPaths.PUBLISH)
    public DataActionDefinition publish(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.publish(actor(user, tenant, groups), key);
    }

    @PostMapping(DataActionApiPaths.RETIRE)
    public ResponseEntity<Void> retire(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        service.retire(actor(user, tenant, groups), key);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(DataActionApiPaths.VERSIONS)
    public List<DataActionDefinition> versions(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.versions(actor(user, tenant, groups), key);
    }

    @PostMapping(DataActionApiPaths.EXECUTE)
    public DataActionResult execute(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestHeader(value = "Idempotency-Key", required = false)
            String idempotencyKey,
            @RequestBody(required = false) ExecuteRequest request) {
        return service.execute(actor(user, tenant, groups), key,
                request == null ? null : request.toService(),
                idempotencyKey);
    }

    @PostMapping(DataActionApiPaths.DRY_RUN)
    public DataActionResult dryRun(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) ExecuteRequest request) {
        return service.dryRun(actor(user, tenant, groups), key,
                request == null ? null : request.toService());
    }

    @GetMapping(DataActionApiPaths.EXECUTION)
    public DataActionResult execution(
            @PathVariable UUID executionId,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return executor.execution(actor(user, tenant, groups), executionId)
                .orElseThrow(() -> new RecordStoreException(
                        ErrorCodes.ACTION_NOT_FOUND,
                        "Không tìm thấy execution"));
    }

    /** Hành động khả dụng cho loại đích (nút hành động frontend). */
    @GetMapping(DataActionApiPaths.AVAILABLE)
    public List<DataActionDefinition> available(
            @RequestParam String targetTypeKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.available(actor(user, tenant, groups),
                targetTypeKey);
    }

    private ActorContext actor(String user, String tenant, String groups) {
        return actors.actor(user, tenant, groups);
    }
}
