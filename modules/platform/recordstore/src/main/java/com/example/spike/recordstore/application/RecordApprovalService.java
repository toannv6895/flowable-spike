package com.example.spike.recordstore.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordApprovalActions;
import com.example.spike.recordstore.api.RecordApprovalBinding;
import com.example.spike.recordstore.api.RecordApprovalBindings;
import com.example.spike.recordstore.api.RecordApprovalPolicy;
import com.example.spike.recordstore.api.RecordApprovals;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.recordstore.domain.ApprovalSnapshotHasher;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Lõi duyệt generic (P0 snapshot/SoD): đóng băng nội dung + hash khi
 * mở yêu cầu, quorum trên seat đóng băng, SoD maker-checker/conflict,
 * uỷ quyền có thời hạn/phạm vi không chuyển tiếp, hết hạn/escalation,
 * idempotency + khoá hàng, audit hash-chain. Business-blind: mọi
 * khái niệm miền nằm ở khai báo {@link RecordApprovalBinding}.
 */
@Service
public class RecordApprovalService implements RecordApprovals,
        org.springframework.beans.factory.InitializingBean {

    private static final Logger LOG = LoggerFactory
            .getLogger(RecordApprovalService.class);
    static final String CORE_USER = "record-approval-core";
    private static final Duration MAX_DELEGATION = Duration.ofDays(90);

    private final JdbcTemplate jdbc;
    private final ObjectProvider<RecordStore> storeProvider;
    private final ObjectProvider<RecordApprovalActions> actionsProvider;
    private final RecordApprovalBindings bindings;
    private final ObjectMapper mapper = new ObjectMapper();
    private AuditTrail auditTrail;
    private Clock clock = Clock.systemUTC();

    public RecordApprovalService(JdbcTemplate jdbc,
            ObjectProvider<RecordStore> storeProvider,
            ObjectProvider<RecordApprovalActions> actionsProvider,
            RecordApprovalBindings bindings) {
        this.jdbc = jdbc;
        this.storeProvider = storeProvider;
        this.actionsProvider = actionsProvider;
        this.bindings = bindings;
    }

    /** Audit thống nhất (tuỳ chọn ở unit test, luôn có trong app). */
    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setAuditTrail(AuditTrail auditTrail) {
        this.auditTrail = auditTrail;
    }

    void setClock(Clock clock) {
        this.clock = clock;
    }

    @Override
    public void afterPropertiesSet() {
        try {
            jdbc.execute("CREATE TABLE IF NOT EXISTS "
                    + "record_approval_request ("
                    + "id text PRIMARY KEY, tenant_id text NOT NULL, "
                    + "binding_key text NOT NULL, "
                    + "record_id text NOT NULL, type_key text NOT NULL, "
                    + "snapshot_version integer NOT NULL, "
                    + "snapshot_hash text NOT NULL, "
                    + "snapshot_json text NOT NULL, "
                    + "record_row_version bigint NOT NULL, "
                    + "maker_id text, submitter_id text, "
                    + "approvers_json text NOT NULL, "
                    + "quorum_mode text NOT NULL, "
                    + "quorum_required integer NOT NULL, "
                    + "state text NOT NULL, outcome text, "
                    + "due_at timestamp, expires_at timestamp, "
                    + "escalated_at timestamp, open_key text, "
                    + "created_at timestamp NOT NULL, "
                    + "decided_at timestamp, decided_by text)");
            jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS "
                    + "uq_record_approval_request_open "
                    + "ON record_approval_request (open_key)");
            jdbc.execute("CREATE TABLE IF NOT EXISTS "
                    + "record_approval_vote ("
                    + "id text PRIMARY KEY, request_id text NOT NULL, "
                    + "tenant_id text NOT NULL, seat_user text NOT NULL, "
                    + "voter_user text NOT NULL, on_behalf_of text, "
                    + "decision text NOT NULL, note text, "
                    + "idempotency_key text, snapshot_hash text, "
                    + "created_at timestamp NOT NULL)");
            jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS "
                    + "uq_record_approval_vote_seat "
                    + "ON record_approval_vote (request_id, seat_user)");
            jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS "
                    + "uq_record_approval_vote_idem "
                    + "ON record_approval_vote "
                    + "(tenant_id, idempotency_key)");
            jdbc.execute("CREATE TABLE IF NOT EXISTS "
                    + "record_approval_delegation ("
                    + "id text PRIMARY KEY, tenant_id text NOT NULL, "
                    + "delegator text NOT NULL, delegate text NOT NULL, "
                    + "binding_key text, valid_from timestamp NOT NULL, "
                    + "valid_to timestamp NOT NULL, reason text, "
                    + "created_by text NOT NULL, revoked_at timestamp, "
                    + "created_at timestamp NOT NULL)");
        } catch (RuntimeException ignored) {
            // Flyway quản bảng ở postgres; lỗi tạo không chặn boot.
        }
    }

    // ---- mở yêu cầu / snapshot ----

    @Override
    @Transactional
    public View open(ActorContext systemActor,
                     RecordApprovalBinding binding, RecordView record,
                     List<String> approvers, Instant dueAt) {
        String tenant = systemActor.tenantId();
        Map<String, Object> existing = openRequest(tenant,
                binding.bindingKey(), record.id().toString(), false);
        if (existing != null) {
            return toView(systemActor, binding, existing);
        }
        Map<String, Object> fields = snapshotFields(binding, record);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("typeKey", record.typeKey());
        payload.put("businessKey", record.businessKey());
        payload.put("status", record.status());
        payload.put("fields", fields);
        String hash = ApprovalSnapshotHasher.hash(payload);
        List<String> seats = approvers == null ? List.of()
                : approvers.stream().filter(a -> a != null
                        && !a.isBlank()).distinct().toList();
        RecordApprovalPolicy policy = binding.policy();
        String quorumMode = seats.isEmpty()
                ? RecordApprovalPolicy.QUORUM_ANY : policy.quorumMode();
        int required = seats.isEmpty() ? 1
                : policy.requiredApprovals(seats.size());
        Instant now = Instant.now(clock);
        Instant expiresAt = policy.expireHours() == null
                || policy.expireHours() <= 0 ? null
                : now.plus(policy.expireHours(), ChronoUnit.HOURS);
        int version = nextVersion(tenant, binding.bindingKey(),
                record.id().toString());
        String id = UUID.randomUUID().toString();
        try {
            jdbc.update("INSERT INTO record_approval_request (id, "
                    + "tenant_id, binding_key, record_id, type_key, "
                    + "snapshot_version, snapshot_hash, snapshot_json, "
                    + "record_row_version, maker_id, submitter_id, "
                    + "approvers_json, quorum_mode, quorum_required, "
                    + "state, outcome, due_at, expires_at, "
                    + "escalated_at, open_key, created_at, decided_at, "
                    + "decided_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, "
                    + "?, ?, ?, ?, ?, 'OPEN', NULL, ?, ?, NULL, ?, ?, "
                    + "NULL, NULL)",
                    id, tenant, binding.bindingKey(),
                    record.id().toString(), record.typeKey(), version,
                    hash, writeJson(payload), record.rowVersion(),
                    record.createdBy(), record.updatedBy(),
                    writeJson(seats), quorumMode, required,
                    ts(dueAt), ts(expiresAt),
                    openKey(tenant, binding.bindingKey(),
                            record.id().toString()),
                    ts(now));
        } catch (DuplicateKeyException race) {
            Map<String, Object> winner = openRequest(tenant,
                    binding.bindingKey(), record.id().toString(),
                    false);
            if (winner != null) {
                return toView(systemActor, binding, winner);
            }
            throw race;
        }
        audit(tenant, "OPEN", systemActor.userId(), binding,
                record.id().toString(), "SUCCESS",
                "snapshot v" + version + " hash=" + hash
                        + " quorum=" + quorumMode + "/" + required
                        + " seats=" + seats.size());
        return toView(systemActor, binding,
                requestById(id));
    }

    static Map<String, Object> snapshotFields(
            RecordApprovalBinding binding, RecordView record) {
        List<String> names = binding.snapshotFields().isEmpty()
                ? record.data().keySet().stream().sorted().toList()
                : binding.snapshotFields();
        Map<String, Object> fields = new LinkedHashMap<>();
        for (String name : names) {
            if (record.data().containsKey(name)) {
                fields.put(name, ApprovalSnapshotHasher.normalize(
                        record.data().get(name)));
            }
        }
        return fields;
    }

    static String snapshotHash(RecordApprovalBinding binding,
                               RecordView record) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("typeKey", record.typeKey());
        payload.put("businessKey", record.businessKey());
        payload.put("status", record.status());
        payload.put("fields", snapshotFields(binding, record));
        return ApprovalSnapshotHasher.hash(payload);
    }

    // ---- view ----

    @Override
    public Optional<View> view(ActorContext actor, String bindingKey,
                               UUID recordId) {
        RecordApprovalBinding binding = bindings.find(actor.tenantId(),
                bindingKey).orElse(null);
        if (binding == null) {
            return Optional.empty();
        }
        Map<String, Object> request = latestRequest(actor.tenantId(),
                bindingKey, recordId.toString());
        if (request == null) {
            return Optional.empty();
        }
        if (!canSee(actor, binding, request)) {
            return Optional.empty();
        }
        return Optional.of(toView(actor, binding, request));
    }

    private boolean canSee(ActorContext actor,
                           RecordApprovalBinding binding,
                           Map<String, Object> request) {
        if (actor.groups().contains("admin")
                || actor.userId().equals(request.get("maker_id"))
                || actor.userId().equals(request.get("submitter_id"))
                || approversOf(request).contains(actor.userId())) {
            return true;
        }
        RecordStore store = storeProvider.getIfAvailable();
        if (store != null) {
            try {
                if (store.get(actor, binding.typeKey(), UUID.fromString(
                        (String) request.get("record_id")))
                        .isPresent()) {
                    return true;
                }
            } catch (RuntimeException ignored) {
                // fail-closed phía dưới
            }
        }
        return eligibility(actor, binding, request) != null;
    }

    private View toView(ActorContext actor,
                        RecordApprovalBinding binding,
                        Map<String, Object> request) {
        List<Vote> votes = votesOf((String) request.get("id"));
        int approvals = (int) votes.stream()
                .filter(v -> "approve".equals(v.decision())).count();
        Map<String, Object> snapshot = readMap(
                (String) request.get("snapshot_json"));
        @SuppressWarnings("unchecked")
        Map<String, Object> fields = snapshot.get("fields")
                instanceof Map<?, ?> map
                ? new LinkedHashMap<>((Map<String, Object>) map)
                : new LinkedHashMap<>();
        RecordView current = currentRecord(
                (String) request.get("tenant_id"), binding,
                (String) request.get("record_id"));
        boolean stale = current == null || !snapshotHash(binding,
                current).equals(request.get("snapshot_hash"));
        // Lọc trường theo quyền đọc của actor: trường ẩn vắng mặt
        // trong bản ghi actor đọc được thì cũng vắng trong snapshot.
        // Ngoại lệ: người duyệt đủ điều kiện thấy đúng tập trường
        // snapshot đã khai trong binding — không duyệt mù; trường
        // ngoài snapshot không bao giờ lộ qua đường này.
        RecordStore store = storeProvider.getIfAvailable();
        boolean eligibleApprover = eligibility(actor, binding,
                request) != null;
        if (store != null && !eligibleApprover
                && !actor.groups().contains("admin")
                && !CORE_USER.equals(actor.userId())) {
            try {
                Optional<RecordView> mine = store.get(actor,
                        binding.typeKey(), UUID.fromString(
                                (String) request.get("record_id")));
                if (mine.isPresent()) {
                    fields.keySet().retainAll(
                            mine.get().data().keySet());
                } else {
                    fields.clear();
                }
            } catch (RuntimeException e) {
                fields.clear();
            }
        }
        String blocker = decideBlocker(actor, binding, request,
                votes, stale);
        boolean open = "OPEN".equals(request.get("state"));
        return new View((String) request.get("id"),
                binding.bindingKey(), binding.typeKey(),
                (String) request.get("record_id"),
                (String) request.get("state"),
                (String) request.get("outcome"),
                ((Number) request.get("snapshot_version")).intValue(),
                (String) request.get("snapshot_hash"), stale && open,
                fields, (String) request.get("maker_id"),
                (String) request.get("submitter_id"),
                approversOf(request),
                (String) request.get("quorum_mode"),
                ((Number) request.get("quorum_required")).intValue(),
                approvals, votes, instant(request.get("due_at")),
                instant(request.get("expires_at")),
                instant(request.get("escalated_at")),
                instant(request.get("created_at")),
                open && blocker == null, blocker,
                open && canCancel(actor, binding, request));
    }

    /** Mã chặn quyết định của actor, null nếu quyết định được. */
    private String decideBlocker(ActorContext actor,
                                 RecordApprovalBinding binding,
                                 Map<String, Object> request,
                                 List<Vote> votes, boolean stale) {
        if (!"OPEN".equals(request.get("state"))) {
            return ErrorCodes.APPROVAL_CLOSED;
        }
        Instant expiresAt = instant(request.get("expires_at"));
        if (expiresAt != null && Instant.now(clock).isAfter(expiresAt)
                && RecordApprovalPolicy.ON_EXPIRE_EXPIRE.equals(
                        binding.policy().onExpire())) {
            return ErrorCodes.APPROVAL_EXPIRED;
        }
        if (stale) {
            return ErrorCodes.APPROVAL_SNAPSHOT_STALE;
        }
        String seat = eligibility(actor, binding, request);
        if (seat == null) {
            return ErrorCodes.APPROVAL_FORBIDDEN;
        }
        if (sodViolation(actor, seat, binding, request)) {
            return ErrorCodes.APPROVAL_SOD_VIOLATION;
        }
        if (votes.stream().anyMatch(v -> v.seatUser().equals(seat))) {
            return ErrorCodes.APPROVAL_ALREADY_VOTED;
        }
        return null;
    }

    private boolean canCancel(ActorContext actor,
                              RecordApprovalBinding binding,
                              Map<String, Object> request) {
        if (binding.cancelTransition() == null
                || binding.cancelTransition().isBlank()) {
            return false;
        }
        return actor.userId().equals(request.get("maker_id"))
                || eligibility(actor, binding, request) != null;
    }

    // ---- decide ----

    @Override
    @Transactional
    public DecideResult decide(ActorContext actor, String bindingKey,
                               UUID recordId, String decision,
                               String note, String idempotencyKey) {
        String tenant = actor.tenantId();
        RecordApprovalBinding binding = bindings.find(tenant,
                bindingKey).orElseThrow(() -> new RecordStoreException(
                        ErrorCodes.NOT_FOUND,
                        "Không tìm thấy khai báo duyệt"));
        if (decision == null || !Set.of("approve", "reject",
                "request-changes", "cancel").contains(decision)) {
            throw new RecordStoreException(
                    ErrorCodes.APPROVAL_DECISION_INVALID,
                    "Quyết định duyệt không hợp lệ");
        }
        Map<String, Object> request = openRequest(tenant, bindingKey,
                recordId.toString(), true);
        if (request == null) {
            DecideResult replay = replay(tenant, binding, recordId,
                    actor, decision, idempotencyKey);
            if (replay != null) {
                return replay;
            }
            throw deny(actor, binding, recordId,
                    ErrorCodes.APPROVAL_CLOSED,
                    "Yêu cầu duyệt đã đóng");
        }
        String requestId = (String) request.get("id");
        // Replay idempotent trong cùng yêu cầu đang mở.
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Map<String, Object> prior = voteByIdempotency(tenant,
                    idempotencyKey);
            if (prior != null) {
                if (requestId.equals(prior.get("request_id"))
                        && decision.equals(prior.get("decision"))
                        && actor.userId().equals(
                                prior.get("voter_user"))) {
                    return result(binding, request, decision, true,
                            currentStatus(tenant, binding, recordId));
                }
                throw deny(actor, binding, recordId,
                        ErrorCodes.APPROVAL_ALREADY_VOTED,
                        "Khoá idempotency đã dùng cho quyết định khác");
            }
        }
        RecordView current = currentRecord(tenant, binding,
                recordId.toString());
        if (current == null || !binding.pendingStatuses()
                .contains(current.status())) {
            closeRequest(request, outcomeOfClosed(binding, current),
                    actor.userId());
            throw deny(actor, binding, recordId,
                    ErrorCodes.APPROVAL_CLOSED,
                    "Bản ghi không còn chờ duyệt");
        }
        Instant now = Instant.now(clock);
        Instant expiresAt = instant(request.get("expires_at"));
        if (expiresAt != null && now.isAfter(expiresAt)
                && RecordApprovalPolicy.ON_EXPIRE_EXPIRE.equals(
                        binding.policy().onExpire())) {
            closeRequest(request, "EXPIRED", CORE_USER);
            audit(tenant, "EXPIRE", actor.userId(), binding,
                    recordId.toString(), "SUCCESS",
                    "hash=" + request.get("snapshot_hash"));
            throw deny(actor, binding, recordId,
                    ErrorCodes.APPROVAL_EXPIRED,
                    "Yêu cầu duyệt đã hết hạn");
        }
        if (!"cancel".equals(decision)
                && !snapshotHash(binding, current)
                        .equals(request.get("snapshot_hash"))) {
            throw deny(actor, binding, recordId,
                    ErrorCodes.APPROVAL_SNAPSHOT_STALE,
                    "Nội dung đã thay đổi sau khi gửi duyệt; "
                            + "cần gửi lại để đóng băng bản mới");
        }
        String seat;
        if ("cancel".equals(decision)) {
            if (!canCancel(actor, binding, request)) {
                throw deny(actor, binding, recordId,
                        ErrorCodes.APPROVAL_FORBIDDEN,
                        "Chỉ người tạo hoặc người duyệt huỷ được");
            }
            seat = actor.userId();
        } else {
            seat = eligibility(actor, binding, request);
            if (seat == null) {
                throw deny(actor, binding, recordId,
                        ErrorCodes.APPROVAL_FORBIDDEN,
                        "Không thuộc người duyệt của yêu cầu này");
            }
            if (sodViolation(actor, seat, binding, request)) {
                throw deny(actor, binding, recordId,
                        ErrorCodes.APPROVAL_SOD_VIOLATION,
                        "Người tạo/gửi hoặc người liên quan không "
                                + "tự duyệt được");
            }
        }
        if (binding.policy().requireNoteOnReject()
                && ("reject".equals(decision)
                        || "request-changes".equals(decision))
                && (note == null || note.isBlank())) {
            throw new RecordStoreException(
                    ErrorCodes.APPROVAL_DECISION_INVALID,
                    "Cần ghi lý do khi từ chối/yêu cầu sửa");
        }
        requireTransitionFor(binding, decision);
        List<Vote> votes = votesOf(requestId);
        Optional<Vote> seatVote = votes.stream()
                .filter(v -> v.seatUser().equals(seat)).findFirst();
        if (seatVote.isPresent()) {
            if (seatVote.get().decision().equals(decision)
                    && seatVote.get().voterUser()
                            .equals(actor.userId())) {
                return result(binding, request, decision, true,
                        current.status());
            }
            throw deny(actor, binding, recordId,
                    ErrorCodes.APPROVAL_ALREADY_VOTED,
                    "Người duyệt này đã quyết định");
        }
        try {
            jdbc.update("INSERT INTO record_approval_vote (id, "
                    + "request_id, tenant_id, seat_user, voter_user, "
                    + "on_behalf_of, decision, note, "
                    + "idempotency_key, snapshot_hash, created_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    UUID.randomUUID().toString(), requestId, tenant,
                    seat, actor.userId(),
                    seat.equals(actor.userId()) ? null : seat,
                    decision, note,
                    idempotencyKey == null || idempotencyKey.isBlank()
                            ? null : idempotencyKey,
                    request.get("snapshot_hash"), ts(now));
        } catch (DuplicateKeyException race) {
            throw deny(actor, binding, recordId,
                    ErrorCodes.APPROVAL_ALREADY_VOTED,
                    "Người duyệt này đã quyết định");
        }
        int approvals = (int) votes.stream()
                .filter(v -> "approve".equals(v.decision())).count()
                + ("approve".equals(decision) ? 1 : 0);
        int required = ((Number) request.get("quorum_required"))
                .intValue();
        String finalOutcome = switch (decision) {
            case "reject" -> "REJECTED";
            case "request-changes" -> "CHANGES_REQUESTED";
            case "cancel" -> "CANCELLED";
            default -> approvals >= required ? "APPROVED" : null;
        };
        audit(tenant, "VOTE", actor.userId(), binding,
                recordId.toString(), "SUCCESS",
                decision + " seat=" + seat + " approvals="
                        + approvals + "/" + required + " hash="
                        + request.get("snapshot_hash"));
        if (finalOutcome == null) {
            return new DecideResult(requestId, decision, "OPEN", null,
                    approvals, required, false, current.status());
        }
        applyEffect(actor, binding, current, decision, requestId);
        closeRequest(request, finalOutcome, actor.userId());
        audit(tenant, auditAction(finalOutcome), actor.userId(),
                binding, recordId.toString(), "SUCCESS",
                "hash=" + request.get("snapshot_hash")
                        + " approvals=" + approvals + "/" + required);
        return new DecideResult(requestId, decision, "CLOSED",
                finalOutcome, approvals, required, false,
                currentStatus(tenant, binding, recordId));
    }

    private void applyEffect(ActorContext actor,
                             RecordApprovalBinding binding,
                             RecordView current, String decision,
                             String requestId) {
        RecordStore store = storeProvider.getIfAvailable();
        switch (decision) {
            case "approve" -> {
                if (binding.approveActionKey() != null
                        && !binding.approveActionKey().isBlank()) {
                    RecordApprovalActions actions =
                            actionsProvider.getIfAvailable();
                    if (actions == null) {
                        throw new RecordStoreException(
                                ErrorCodes.REQUIRES_POSTGRES,
                                "Hành động duyệt chưa sẵn sàng");
                    }
                    actions.execute(actor,
                            binding.approveActionKey(), current.id(),
                            "record-approval:" + requestId + ":approve");
                } else {
                    transition(store, actor, current,
                            binding.approveTransition());
                }
            }
            case "reject" -> transition(store, actor, current,
                    binding.rejectTransition());
            case "request-changes" -> transition(store, actor, current,
                    binding.policy().requestChangesTransition());
            case "cancel" -> transition(store, actor, current,
                    binding.cancelTransition());
            default -> throw new RecordStoreException(
                    ErrorCodes.APPROVAL_DECISION_INVALID,
                    "Quyết định duyệt không hợp lệ");
        }
    }

    private void transition(RecordStore store, ActorContext actor,
                            RecordView current, String transition) {
        if (store == null) {
            throw new RecordStoreException(
                    ErrorCodes.REQUIRES_POSTGRES,
                    "Kho bản ghi chưa sẵn sàng");
        }
        store.transition(actor, new RecordCommands
                .TransitionRecordCommand(current.id(),
                        current.rowVersion(), transition));
    }

    private void requireTransitionFor(RecordApprovalBinding binding,
                                      String decision) {
        String transition = switch (decision) {
            case "reject" -> binding.rejectTransition();
            case "request-changes" ->
                    binding.policy().requestChangesTransition();
            case "cancel" -> binding.cancelTransition();
            default -> binding.approveTransition();
        };
        boolean hasAction = "approve".equals(decision)
                && binding.approveActionKey() != null
                && !binding.approveActionKey().isBlank();
        if (!hasAction && (transition == null
                || transition.isBlank())) {
            throw new RecordStoreException(
                    ErrorCodes.APPROVAL_DECISION_INVALID,
                    "Khai báo duyệt chưa có bước cho quyết định này");
        }
    }

    private DecideResult replay(String tenant,
                                RecordApprovalBinding binding,
                                UUID recordId, ActorContext actor,
                                String decision,
                                String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return null;
        }
        Map<String, Object> prior = voteByIdempotency(tenant,
                idempotencyKey);
        if (prior == null
                || !decision.equals(prior.get("decision"))
                || !actor.userId().equals(prior.get("voter_user"))) {
            return null;
        }
        Map<String, Object> request = requestById(
                (String) prior.get("request_id"));
        if (request == null || !binding.bindingKey()
                .equals(request.get("binding_key"))
                || !recordId.toString()
                        .equals(request.get("record_id"))) {
            return null;
        }
        return result(binding, request, decision, true,
                currentStatus(tenant, binding, recordId));
    }

    private DecideResult result(RecordApprovalBinding binding,
                                Map<String, Object> request,
                                String decision, boolean replayed,
                                String recordStatus) {
        List<Vote> votes = votesOf((String) request.get("id"));
        int approvals = (int) votes.stream()
                .filter(v -> "approve".equals(v.decision())).count();
        return new DecideResult((String) request.get("id"), decision,
                (String) request.get("state"),
                (String) request.get("outcome"), approvals,
                ((Number) request.get("quorum_required")).intValue(),
                replayed, recordStatus);
    }

    // ---- đóng ngoài / quét hết hạn ----

    @Override
    @Transactional
    public void closeExternal(String tenantId, String bindingKey,
                              UUID recordId, String outcome,
                              String actorId) {
        Map<String, Object> request = openRequest(tenantId,
                bindingKey, recordId.toString(), true);
        if (request == null) {
            return;
        }
        closeRequest(request,
                outcome == null ? "CLOSED" : outcome, actorId);
        bindings.find(tenantId, bindingKey).ifPresent(binding ->
                audit(tenantId, "CLOSE_EXTERNAL", actorId, binding,
                        recordId.toString(), "SUCCESS",
                        "outcome=" + outcome + " hash="
                                + request.get("snapshot_hash")));
    }

    @Override
    @Transactional
    public List<SweepEvent> sweep(String tenantId) {
        Instant now = Instant.now(clock);
        List<SweepEvent> events = new ArrayList<>();
        List<Map<String, Object>> open = jdbc.queryForList(
                "SELECT * FROM record_approval_request "
                        + "WHERE tenant_id = ? AND state = 'OPEN'",
                tenantId);
        for (Map<String, Object> request : open) {
            RecordApprovalBinding binding = bindings.find(tenantId,
                    (String) request.get("binding_key")).orElse(null);
            if (binding == null) {
                continue;
            }
            String recordId = (String) request.get("record_id");
            Instant expiresAt = instant(request.get("expires_at"));
            if (expiresAt != null && now.isAfter(expiresAt)
                    && RecordApprovalPolicy.ON_EXPIRE_EXPIRE.equals(
                            binding.policy().onExpire())) {
                if (expire(binding, request)) {
                    events.add(new SweepEvent("EXPIRED",
                            binding.bindingKey(), recordId,
                            (String) request.get("id"),
                            notifyUsers(request),
                            binding.policy().escalationGroups()));
                }
                continue;
            }
            Instant dueAt = instant(request.get("due_at"));
            if (dueAt != null && now.isAfter(dueAt)
                    && request.get("escalated_at") == null) {
                jdbc.update("UPDATE record_approval_request SET "
                        + "escalated_at = ? WHERE id = ? "
                        + "AND escalated_at IS NULL",
                        ts(now), request.get("id"));
                audit(tenantId, "ESCALATE", CORE_USER, binding,
                        recordId, "SUCCESS",
                        "dueAt=" + dueAt + " hash="
                                + request.get("snapshot_hash"));
                events.add(new SweepEvent("ESCALATED",
                        binding.bindingKey(), recordId,
                        (String) request.get("id"),
                        notifyUsers(request),
                        binding.policy().escalationGroups()));
            }
        }
        return events;
    }

    private boolean expire(RecordApprovalBinding binding,
                           Map<String, Object> request) {
        String tenant = (String) request.get("tenant_id");
        String recordId = (String) request.get("record_id");
        try {
            String transition = binding.policy().expireTransition();
            if (transition != null && !transition.isBlank()) {
                RecordView current = currentRecord(tenant, binding,
                        recordId);
                if (current != null && binding.pendingStatuses()
                        .contains(current.status())) {
                    transition(storeProvider.getIfAvailable(),
                            systemActor(tenant), current, transition);
                }
            }
        } catch (RuntimeException e) {
            LOG.warn("record-approval expire binding={} record={} "
                    + "failed: {}", binding.bindingKey(), recordId,
                    e.getMessage());
            return false;
        }
        closeRequest(request, "EXPIRED", CORE_USER);
        audit(tenant, "EXPIRE", CORE_USER, binding, recordId,
                "SUCCESS", "hash=" + request.get("snapshot_hash"));
        return true;
    }

    private List<String> notifyUsers(Map<String, Object> request) {
        List<String> users = new ArrayList<>(approversOf(request));
        Object maker = request.get("maker_id");
        if (maker != null && !users.contains(maker)) {
            users.add((String) maker);
        }
        return users;
    }

    // ---- uỷ quyền ----

    @Override
    public List<Delegation> delegations(ActorContext actor) {
        List<Map<String, Object>> rows = actor.groups()
                .contains("admin")
                ? jdbc.queryForList("SELECT * FROM "
                        + "record_approval_delegation "
                        + "WHERE tenant_id = ? ORDER BY created_at DESC",
                        actor.tenantId())
                : jdbc.queryForList("SELECT * FROM "
                        + "record_approval_delegation "
                        + "WHERE tenant_id = ? AND (delegator = ? "
                        + "OR delegate = ?) ORDER BY created_at DESC",
                        actor.tenantId(), actor.userId(),
                        actor.userId());
        return rows.stream().map(this::toDelegation).toList();
    }

    @Override
    @Transactional
    public Delegation createDelegation(ActorContext actor,
                                       String delegator,
                                       String delegate,
                                       String bindingKey,
                                       Instant validFrom,
                                       Instant validTo, String reason) {
        String from = delegator == null || delegator.isBlank()
                ? actor.userId() : delegator.trim();
        if (!from.equals(actor.userId())
                && !actor.groups().contains("admin")) {
            throw new RecordStoreException(
                    ErrorCodes.APPROVAL_FORBIDDEN,
                    "Chỉ uỷ quyền cho chính mình");
        }
        Instant now = Instant.now(clock);
        Instant start = validFrom == null ? now : validFrom;
        if (delegate == null || delegate.isBlank()
                || delegate.trim().equals(from) || validTo == null
                || !validTo.isAfter(start) || !validTo.isAfter(now)
                || Duration.between(start, validTo)
                        .compareTo(MAX_DELEGATION) > 0) {
            throw new RecordStoreException(
                    ErrorCodes.APPROVAL_DELEGATION_INVALID,
                    "Uỷ quyền cần người nhận khác người uỷ quyền và "
                            + "thời hạn hợp lệ tối đa 90 ngày");
        }
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO record_approval_delegation (id, "
                + "tenant_id, delegator, delegate, binding_key, "
                + "valid_from, valid_to, reason, created_by, "
                + "revoked_at, created_at) VALUES "
                + "(?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?)",
                id, actor.tenantId(), from, delegate.trim(),
                bindingKey == null || bindingKey.isBlank() ? null
                        : bindingKey.trim(),
                ts(start), ts(validTo), reason, actor.userId(),
                ts(now));
        auditDelegation(actor, "DELEGATE", from, delegate.trim(),
                bindingKey);
        return delegationById(actor.tenantId(), id);
    }

    @Override
    @Transactional
    public Delegation revokeDelegation(ActorContext actor,
                                       String delegationId) {
        Delegation current = delegationById(actor.tenantId(),
                delegationId);
        if (current == null) {
            throw new RecordStoreException(ErrorCodes.NOT_FOUND,
                    "Không tìm thấy uỷ quyền");
        }
        if (!current.delegator().equals(actor.userId())
                && !actor.groups().contains("admin")) {
            throw new RecordStoreException(
                    ErrorCodes.APPROVAL_FORBIDDEN,
                    "Chỉ người uỷ quyền thu hồi được");
        }
        jdbc.update("UPDATE record_approval_delegation SET "
                + "revoked_at = ? WHERE id = ? AND tenant_id = ? "
                + "AND revoked_at IS NULL",
                ts(Instant.now(clock)), delegationId,
                actor.tenantId());
        auditDelegation(actor, "DELEGATE_REVOKE", current.delegator(),
                current.delegate(), current.bindingKey());
        return delegationById(actor.tenantId(), delegationId);
    }

    private Delegation delegationById(String tenant, String id) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM record_approval_delegation "
                        + "WHERE tenant_id = ? AND id = ?", tenant, id);
        return rows.isEmpty() ? null : toDelegation(rows.get(0));
    }

    private Delegation toDelegation(Map<String, Object> row) {
        return new Delegation((String) row.get("id"),
                (String) row.get("delegator"),
                (String) row.get("delegate"),
                (String) row.get("binding_key"),
                instant(row.get("valid_from")),
                instant(row.get("valid_to")),
                (String) row.get("reason"),
                instant(row.get("revoked_at")),
                instant(row.get("created_at")));
    }

    // ---- eligibility / SoD ----

    /**
     * Seat actor quyết định thay: chính actor nếu thuộc seat đóng
     * băng; người uỷ quyền nếu có uỷ quyền còn hiệu lực đúng phạm vi
     * (không chuyển tiếp); actor nếu group-mode (không seat, không
     * scope) và thuộc nhóm duyệt. Null = không đủ điều kiện.
     */
    private String eligibility(ActorContext actor,
                               RecordApprovalBinding binding,
                               Map<String, Object> request) {
        List<String> seats = approversOf(request);
        if (seats.contains(actor.userId())) {
            return actor.userId();
        }
        if (!seats.isEmpty() && binding.policy().allowDelegation()) {
            Instant now = Instant.now(clock);
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT delegator FROM record_approval_delegation "
                            + "WHERE tenant_id = ? AND delegate = ? "
                            + "AND revoked_at IS NULL "
                            + "AND valid_from <= ? AND valid_to > ? "
                            + "AND (binding_key IS NULL "
                            + "OR binding_key = ?)",
                    actor.tenantId(), actor.userId(), ts(now), ts(now),
                    binding.bindingKey());
            for (Map<String, Object> row : rows) {
                String delegator = (String) row.get("delegator");
                if (seats.contains(delegator)) {
                    return delegator;
                }
            }
            return null;
        }
        if (seats.isEmpty()
                && (binding.scopeField() == null
                        || binding.scopeField().isBlank())
                && actor.groups().stream().anyMatch(
                        binding.approverGroups()::contains)) {
            return actor.userId();
        }
        return null;
    }

    private boolean sodViolation(ActorContext actor, String seat,
                                 RecordApprovalBinding binding,
                                 Map<String, Object> request) {
        if (binding.policy().makerChecker()
                && (actor.userId().equals(request.get("maker_id"))
                        || actor.userId()
                                .equals(request.get("submitter_id"))
                        || seat.equals(request.get("maker_id"))
                        || seat.equals(request.get("submitter_id")))) {
            return true;
        }
        if (binding.policy().conflictUserFields().isEmpty()) {
            return false;
        }
        Map<String, Object> snapshot = readMap(
                (String) request.get("snapshot_json"));
        Object fieldsObj = snapshot.get("fields");
        if (!(fieldsObj instanceof Map<?, ?> fields)) {
            return false;
        }
        for (String field : binding.policy().conflictUserFields()) {
            Object value = fields.get(field);
            if (value instanceof Iterable<?> iterable) {
                for (Object item : iterable) {
                    if (actor.userId().equals(String.valueOf(item))
                            || seat.equals(String.valueOf(item))) {
                        return true;
                    }
                }
            } else if (value != null
                    && (actor.userId().equals(String.valueOf(value))
                            || seat.equals(String.valueOf(value)))) {
                return true;
            }
        }
        return false;
    }

    // ---- helpers ----

    private ActorContext systemActor(String tenant) {
        return new ActorContext(tenant, CORE_USER, Set.of("admin"),
                ActorContext.Source.PROCESS);
    }

    private RecordView currentRecord(String tenant,
                                     RecordApprovalBinding binding,
                                     String recordId) {
        RecordStore store = storeProvider.getIfAvailable();
        if (store == null) {
            return null;
        }
        try {
            return store.get(systemActor(tenant), binding.typeKey(),
                    UUID.fromString(recordId)).orElse(null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String currentStatus(String tenant,
                                 RecordApprovalBinding binding,
                                 UUID recordId) {
        RecordView current = currentRecord(tenant, binding,
                recordId.toString());
        return current == null ? null : current.status();
    }

    private String outcomeOfClosed(RecordApprovalBinding binding,
                                   RecordView current) {
        if (current == null) {
            return "CLOSED";
        }
        String outcome = binding.outcomeOf(current.status());
        return outcome == null ? "CLOSED" : outcome;
    }

    private void closeRequest(Map<String, Object> request,
                              String outcome, String actorId) {
        jdbc.update("UPDATE record_approval_request SET "
                + "state = 'CLOSED', outcome = ?, open_key = NULL, "
                + "decided_at = ?, decided_by = ? WHERE id = ?",
                outcome, ts(Instant.now(clock)), actorId,
                request.get("id"));
        request.put("state", "CLOSED");
        request.put("outcome", outcome);
    }

    private Map<String, Object> openRequest(String tenant,
                                            String bindingKey,
                                            String recordId,
                                            boolean forUpdate) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM record_approval_request "
                        + "WHERE tenant_id = ? AND binding_key = ? "
                        + "AND record_id = ? AND state = 'OPEN'"
                        + (forUpdate ? " FOR UPDATE" : ""),
                tenant, bindingKey, recordId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private Map<String, Object> latestRequest(String tenant,
                                              String bindingKey,
                                              String recordId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM record_approval_request "
                        + "WHERE tenant_id = ? AND binding_key = ? "
                        + "AND record_id = ? "
                        + "ORDER BY snapshot_version DESC",
                tenant, bindingKey, recordId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private Map<String, Object> requestById(String id) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM record_approval_request WHERE id = ?",
                id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private int nextVersion(String tenant, String bindingKey,
                            String recordId) {
        Integer max = jdbc.queryForObject(
                "SELECT MAX(snapshot_version) FROM "
                        + "record_approval_request WHERE tenant_id = ? "
                        + "AND binding_key = ? AND record_id = ?",
                Integer.class, tenant, bindingKey, recordId);
        return max == null ? 1 : max + 1;
    }

    private List<Vote> votesOf(String requestId) {
        return jdbc.queryForList("SELECT * FROM record_approval_vote "
                + "WHERE request_id = ? ORDER BY created_at",
                requestId).stream().map(row -> new Vote(
                        (String) row.get("seat_user"),
                        (String) row.get("voter_user"),
                        (String) row.get("on_behalf_of"),
                        (String) row.get("decision"),
                        (String) row.get("note"),
                        instant(row.get("created_at")))).toList();
    }

    private Map<String, Object> voteByIdempotency(String tenant,
                                                  String key) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM record_approval_vote "
                        + "WHERE tenant_id = ? AND idempotency_key = ?",
                tenant, key);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private List<String> approversOf(Map<String, Object> request) {
        try {
            return mapper.readValue(
                    (String) request.get("approvers_json"),
                    new TypeReference<List<String>>() {
                    });
        } catch (Exception e) {
            return List.of();
        }
    }

    private Map<String, Object> readMap(String json) {
        try {
            return mapper.readValue(json,
                    new TypeReference<Map<String, Object>>() {
                    });
        } catch (Exception e) {
            return Map.of();
        }
    }

    private String writeJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Snapshot duyệt không ghi được", e);
        }
    }

    private static String openKey(String tenant, String bindingKey,
                                  String recordId) {
        return tenant + "|" + bindingKey + "|" + recordId;
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(Object value) {
        if (value instanceof Timestamp ts) {
            return ts.toInstant();
        }
        if (value instanceof java.time.OffsetDateTime odt) {
            return odt.toInstant();
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        return null;
    }

    private String auditAction(String outcome) {
        return switch (outcome) {
            case "APPROVED" -> "APPROVE";
            case "REJECTED" -> "REJECT";
            case "CHANGES_REQUESTED" -> "REQUEST_CHANGES";
            case "CANCELLED" -> "CANCEL";
            default -> "CLOSE";
        };
    }

    private RecordStoreException deny(ActorContext actor,
                                      RecordApprovalBinding binding,
                                      UUID recordId, String code,
                                      String message) {
        audit(actor.tenantId(), "DENY", actor.userId(), binding,
                recordId.toString(), "DENIED", code);
        return new RecordStoreException(code, message);
    }

    private void audit(String tenant, String action, String actorId,
                       RecordApprovalBinding binding, String recordId,
                       String outcome, String detail) {
        if (auditTrail == null) {
            return;
        }
        try {
            auditTrail.record(AuditTrail.AuditEvent.user(tenant,
                    "RECORD_APPROVAL", action, actorId,
                    "record:" + binding.typeKey(), recordId, outcome,
                    "binding=" + binding.bindingKey() + " " + detail)
                    .withContext(AuditTrail.Context.of("recordstore",
                            "approval")));
        } catch (RuntimeException e) {
            LOG.warn("record-approval audit failed: {}",
                    e.getMessage());
        }
    }

    private void auditDelegation(ActorContext actor, String action,
                                 String delegator, String delegate,
                                 String bindingKey) {
        if (auditTrail == null) {
            return;
        }
        try {
            auditTrail.record(AuditTrail.AuditEvent.user(
                    actor.tenantId(), "RECORD_APPROVAL", action,
                    actor.userId(), "approval-delegation", delegator,
                    "SUCCESS", "delegate=" + delegate + " binding="
                            + bindingKey)
                    .withContext(AuditTrail.Context.of("recordstore",
                            "approval")));
        } catch (RuntimeException e) {
            LOG.warn("record-approval audit failed: {}",
                    e.getMessage());
        }
    }
}
