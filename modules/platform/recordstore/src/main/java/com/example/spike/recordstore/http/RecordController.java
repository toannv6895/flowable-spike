package com.example.spike.recordstore.http;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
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
import com.example.spike.recordstore.api.AggregateQuery;
import com.example.spike.recordstore.api.ChangeLogEntry;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import tools.jackson.databind.JsonNode;

/**
 * API bản ghi {@code /api/records/**} (gd1-design §5.1). Mọi endpoint
 * dựng {@link ActorContext} trước: principal rỗng = 403. Decimal/
 * integer trong {@code data} là chuỗi JSON; number JSON cho trường
 * số bị từ chối ở tầng chuẩn hoá.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class RecordController {

    private final RecordStore store;
    private final ActorFactory actors;

    public RecordController(RecordStore store, ActorFactory actors) {
        this.store = store;
        this.actors = actors;
    }

    public record CreateRequest(UUID clientId, UUID parentId,
                                String businessKey, String externalId,
                                Map<String, Object> data) {
    }

    public record UpdateRequest(Long rowVersion, Map<String, Object> data) {
    }

    public record DeleteRequest(Long rowVersion) {
    }

    public record SortRequest(String field, Boolean ascending) {
    }

    public record QueryRequest(JsonNode filter, List<SortRequest> sort,
                               String cursor, Integer limit, Integer offset) {
    }

    public record MeasureRequest(String function, String field) {
    }

    public record AggregateRequest(String groupByField,
                                   List<MeasureRequest> measures,
                                   JsonNode filter) {
    }

    public record RelationsRequest(List<UUID> toIds) {
    }

    public record TransitionRequest(Long rowVersion) {
    }

    public record MyAccessView(String typeKey,
                               java.util.List<String> operations) {
    }

    @GetMapping(ApiPaths.MY_ACCESS)
    public MyAccessView myAccess(
            @PathVariable String typeKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        ActorContext actor = actors.actor(user, tenant, groups);
        return new MyAccessView(typeKey,
                store.myOperations(actor, typeKey));
    }

    @PostMapping(ApiPaths.INSTANCES)
    public ResponseEntity<RecordView> create(
            @PathVariable String typeKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody CreateRequest request) {
        ActorContext actor = actors.actor(user, tenant, groups);
        // Cờ replay từ store trong cùng giao dịch tạo: không
        // check-then-act (race trùng clientId cho 201xN/409 unique).
        RecordCommands.CreateOutcome outcome = store.createOutcome(actor,
                new RecordCommands.CreateRecordCommand(typeKey,
                        request.clientId(), request.parentId(),
                        request.businessKey(), request.externalId(),
                        request.data()));
        return ResponseEntity
                .status(outcome.replayed() ? HttpStatus.OK
                        : HttpStatus.CREATED)
                .body(outcome.view());
    }

    @GetMapping(ApiPaths.INSTANCES)
    public RecordPage list(
            @PathVariable String typeKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Integer offset,
            @RequestParam(required = false) String cursor) {
        ActorContext actor = actors.actor(user, tenant, groups);
        return store.query(actor, typeKey, new RecordQuery(null, List.of(),
                cursor, limit == null ? 0 : limit, offset));
    }

    @GetMapping(ApiPaths.INSTANCE)
    public RecordView get(
            @PathVariable String typeKey, @PathVariable UUID id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        ActorContext actor = actors.actor(user, tenant, groups);
        return store.get(actor, typeKey, id).orElseThrow(() ->
                new RecordStoreException(ErrorCodes.NOT_FOUND,
                        "Không tìm thấy bản ghi"));
    }

    @PutMapping(ApiPaths.INSTANCE)
    public RecordView update(
            @PathVariable String typeKey, @PathVariable UUID id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody UpdateRequest request) {
        ActorContext actor = actors.actor(user, tenant, groups);
        if (request.rowVersion() == null) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Thiếu rowVersion: nạp lại bản ghi rồi gửi kèm phiên bản");
        }
        requireTypeMatches(actor, typeKey, id);
        return store.update(actor, new RecordCommands.UpdateRecordCommand(
                id, request.rowVersion(), request.data()));
    }

    @DeleteMapping(ApiPaths.INSTANCE)
    public RecordView delete(
            @PathVariable String typeKey, @PathVariable UUID id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) DeleteRequest request) {
        ActorContext actor = actors.actor(user, tenant, groups);
        requireTypeMatches(actor, typeKey, id);
        long rowVersion = request == null || request.rowVersion() == null
                ? 0 : request.rowVersion();
        return store.delete(actor,
                new RecordCommands.DeleteRecordCommand(id, rowVersion));
    }

    @PostMapping(ApiPaths.RESTORE)
    public RecordView restore(
            @PathVariable String typeKey, @PathVariable UUID id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        ActorContext actor = actors.actor(user, tenant, groups);
        List<ChangeLogEntry> entries = store.history(actor, id, 1);
        if (entries.isEmpty() || !entries.get(0).typeKey().equals(typeKey)) {
            throw new RecordStoreException(ErrorCodes.NOT_FOUND,
                    "Không tìm thấy bản ghi");
        }
        return store.restore(actor,
                new RecordCommands.RestoreRecordCommand(id));
    }

    @PostMapping(ApiPaths.TRANSITION)
    public RecordView transition(
            @PathVariable String typeKey, @PathVariable UUID id,
            @PathVariable String name,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) TransitionRequest request) {
        ActorContext actor = actors.actor(user, tenant, groups);
        requireTypeMatches(actor, typeKey, id);
        long rowVersion = request == null || request.rowVersion() == null
                ? 0 : request.rowVersion();
        return store.transitionDirect(actor,
                new RecordCommands.TransitionRecordCommand(
                        id, rowVersion, name));
    }

    @GetMapping(ApiPaths.HISTORY)
    public List<ChangeLogEntry> history(
            @PathVariable String typeKey, @PathVariable UUID id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestParam(required = false) Integer limit) {
        ActorContext actor = actors.actor(user, tenant, groups);
        List<ChangeLogEntry> entries =
                store.history(actor, id, limit == null ? 0 : limit);
        if (!entries.isEmpty()
                && !entries.get(0).typeKey().equals(typeKey)) {
            throw new RecordStoreException(ErrorCodes.NOT_FOUND,
                    "Không tìm thấy bản ghi");
        }
        return entries;
    }

    @GetMapping(ApiPaths.CHILDREN)
    public RecordPage children(
            @PathVariable String typeKey, @PathVariable UUID id,
            @PathVariable String childField,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Integer offset,
            @RequestParam(required = false) String cursor) {
        ActorContext actor = actors.actor(user, tenant, groups);
        requireTypeMatches(actor, typeKey, id);
        return store.children(actor, id, childField,
                new RecordQuery(null, List.of(), cursor,
                        limit == null ? 0 : limit, offset));
    }

    @GetMapping(ApiPaths.RELATIONS)
    public List<UUID> relations(
            @PathVariable String typeKey, @PathVariable UUID id,
            @PathVariable String relationKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        ActorContext actor = actors.actor(user, tenant, groups);
        requireTypeMatches(actor, typeKey, id);
        return store.relations(actor, id, relationKey);
    }

    @PutMapping(ApiPaths.RELATIONS)
    public List<UUID> replaceRelations(
            @PathVariable String typeKey, @PathVariable UUID id,
            @PathVariable String relationKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody RelationsRequest request) {
        ActorContext actor = actors.actor(user, tenant, groups);
        requireTypeMatches(actor, typeKey, id);
        store.replaceRelations(actor, id, relationKey, request.toIds());
        return store.relations(actor, id, relationKey);
    }

    @PostMapping(ApiPaths.QUERY)
    public RecordPage query(
            @PathVariable String typeKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) QueryRequest request) {
        ActorContext actor = actors.actor(user, tenant, groups);
        return store.query(actor, typeKey, toRecordQuery(request));
    }

    @PostMapping(ApiPaths.AGGREGATE)
    public AggregateQuery.AggregateResult aggregate(
            @PathVariable String typeKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody AggregateRequest request) {
        ActorContext actor = actors.actor(user, tenant, groups);
        List<AggregateQuery.Measure> measures = request.measures() == null
                ? List.of()
                : request.measures().stream().map(m -> {
                            if (m.function() == null) {
                                throw new RecordStoreException(
                                        ErrorCodes.VALIDATION_FAILED,
                                        "Measure thiếu function");
                            }
                            try {
                                return new AggregateQuery.Measure(
                                        AggregateQuery.AggregateFunction
                                                .valueOf(m.function().trim()
                                                        .toUpperCase()),
                                        m.field());
                            } catch (IllegalArgumentException e) {
                                throw new RecordStoreException(
                                        ErrorCodes.VALIDATION_FAILED,
                                        "Function aggregate không hỗ trợ: "
                                                + m.function());
                            }
                        }).toList();
        return store.aggregate(actor, typeKey, new AggregateQuery(
                request.groupByField(), measures,
                FilterJsonParser.parse(request.filter())));
    }

    private RecordQuery toRecordQuery(QueryRequest request) {
        if (request == null) {
            return new RecordQuery(null, List.of(), null, 0, null);
        }
        List<RecordQuery.SortKey> sort = request.sort() == null ? List.of()
                : request.sort().stream().map(s -> new RecordQuery.SortKey(
                        s.field(), s.ascending() == null || s.ascending()))
                        .toList();
        return new RecordQuery(FilterJsonParser.parse(request.filter()),
                sort, request.cursor(),
                request.limit() == null ? 0 : request.limit(),
                request.offset());
    }

    /** typeKey trên đường dẫn phải khớp loại thật của bản ghi. */
    private void requireTypeMatches(ActorContext actor, String typeKey,
                                    UUID id) {
        store.get(actor, typeKey, id).orElseThrow(() ->
                new RecordStoreException(ErrorCodes.NOT_FOUND,
                        "Không tìm thấy bản ghi"));
    }
}
