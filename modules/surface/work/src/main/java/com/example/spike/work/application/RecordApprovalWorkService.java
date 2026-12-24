package com.example.spike.work.application;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.spike.identity.api.GroupMembers;
import com.example.spike.notification.api.InAppNotifications;
import com.example.spike.org.api.OrgDirectory;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.RecordApprovalActions;
import com.example.spike.recordstore.api.RecordApprovalBinding;
import com.example.spike.recordstore.api.RecordApprovalBindings;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.work.api.WorkException;
import com.example.spike.work.domain.WorkDefaults;

/**
 * Nối bản ghi chờ duyệt vào Work theo khai báo generic
 * ({@link RecordApprovalBinding}): bản ghi ở trạng thái chờ sinh
 * một việc Flowable độc lập trong hộp thư người duyệt (ứng viên là
 * người duyệt của đúng đơn vị phạm vi khi resolve được, không thì
 * nhóm duyệt), hạn duyệt là dueDate của việc; duyệt/từ chối/huỷ từ
 * Work chạy đúng hành động/chuyển trạng thái đã khai (hiệu ứng số
 * dư nguyên tử ở executor bản ghi) rồi đóng việc. Bản ghi đổi trạng
 * thái ngoài Work cũng được vòng đồng bộ đóng việc + thông báo
 * nội bộ cho người tạo/người duyệt — một cơ chế cho mọi miền khai
 * báo (đơn phép, ứng lương, chứng từ…), không code miền trong core.
 */
@Service
public class RecordApprovalWorkService implements InitializingBean {

    private static final Logger LOG = LoggerFactory
            .getLogger(RecordApprovalWorkService.class);
    static final String SYNC_USER = "record-approval-sync";

    private final TaskService taskService;
    private final JdbcTemplate jdbc;
    private final RecordStore store;
    private final RecordApprovalBindings bindings;
    private final RecordApprovalActions actions;
    private final InAppNotifications inbox;
    private final OrgDirectory org;
    private final GroupMembers groupMembers;

    public RecordApprovalWorkService(TaskService taskService,
            JdbcTemplate jdbc, RecordStore store,
            RecordApprovalBindings bindings,
            RecordApprovalActions actions,
            InAppNotifications inbox, OrgDirectory org,
            GroupMembers groupMembers) {
        this.taskService = taskService;
        this.jdbc = jdbc;
        this.store = store;
        this.bindings = bindings;
        this.actions = actions;
        this.inbox = inbox;
        this.org = org;
        this.groupMembers = groupMembers;
    }

    @Override
    public void afterPropertiesSet() {
        try {
            jdbc.execute("CREATE TABLE IF NOT EXISTS "
                    + "record_approval_task ("
                    + "tenant_id text NOT NULL, "
                    + "binding_key text NOT NULL, "
                    + "record_id text NOT NULL, "
                    + "task_id text NOT NULL, "
                    + "state text NOT NULL, "
                    + "last_record_status text, "
                    + "creator_id text, "
                    + "approver_users text, "
                    + "due_at timestamp, "
                    + "created_at timestamp NOT NULL, "
                    + "updated_at timestamp NOT NULL, "
                    + "PRIMARY KEY (tenant_id, binding_key, "
                    + "record_id))");
            jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS "
                    + "uq_record_approval_task_task "
                    + "ON record_approval_task (task_id)");
        } catch (RuntimeException ignored) {
            // Flyway quản bảng ở postgres; lỗi tạo không chặn boot.
        }
    }

    /** Vòng nền: tenant nào có khai báo duyệt thì đồng bộ tenant đó. */
    @Scheduled(fixedDelayString =
            "${spike.record-approval.poll-ms:15000}",
            initialDelayString =
            "${spike.record-approval.initial-delay-ms:20000}")
    public void poll() {
        for (String tenant : bindings.tenants()) {
            try {
                syncTenant(tenant);
            } catch (RuntimeException e) {
                LOG.warn("record-approval sync tenant={} failed: {}",
                        tenant, e.getMessage());
            }
        }
    }

    /**
     * Đồng bộ một tenant: tạo việc cho bản ghi chờ chưa có việc,
     * đóng việc + thông báo khi bản ghi đã rời trạng thái chờ.
     * Idempotent theo (binding, record) và dedupKey thông báo.
     */
    private final java.util.concurrent.ConcurrentHashMap<String, Long>
            lastSync = new java.util.concurrent.ConcurrentHashMap<>();

    @Transactional
    public Map<String, Object> syncTenant(String tenantId) {
        return syncTenant(tenantId, false);
    }

    @Transactional
    public Map<String, Object> syncTenant(String tenantId,
                                          boolean force) {
        String tenant = effectiveTenant(tenantId);
        long nowMs = System.currentTimeMillis();
        if (!force && nowMs - lastSync.getOrDefault(tenant, 0L)
                < 3000) {
            return Map.of("tenantId", tenant, "created", 0,
                    "closed", 0, "throttled", true);
        }
        lastSync.put(tenant, nowMs);
        int created = 0;
        int closed = 0;
        for (RecordApprovalBinding binding : bindings.list(tenant)) {
            ActorContext system = systemActor(tenant);
            List<RecordView> pending;
            try {
                // RecordQuery chi loc truong du lieu; status la cot
                // he thong nen loc trang thai sau khi truy van.
                pending = store.query(system, binding.typeKey(),
                        new RecordQuery(null, List.of(), null, 500, 0))
                        .items().stream()
                        .filter(r -> binding.pendingStatuses()
                                .contains(r.status()))
                        .toList();
            } catch (RecordStoreException e) {
                LOG.warn("record-approval query binding={} "
                        + "tenant={} failed: {}",
                        binding.bindingKey(), tenant, e.getMessage());
                continue;
            }
            Set<String> pendingIds = new LinkedHashSet<>();
            for (RecordView record : pending) {
                pendingIds.add(record.id().toString());
                if (link(tenant, binding.bindingKey(),
                        record.id().toString()) == null) {
                    createTask(tenant, binding, record);
                    created++;
                }
            }
            for (Map<String, Object> open : openLinks(tenant,
                    binding.bindingKey())) {
                String recordId = (String) open.get("record_id");
                if (pendingIds.contains(recordId)) {
                    continue;
                }
                RecordView record = store.get(system,
                        binding.typeKey(),
                        UUID.fromString(recordId)).orElse(null);
                String status = record == null ? null
                        : record.status();
                String outcome = record == null ? "CLOSED"
                        : binding.outcomeOf(status);
                if (outcome == null) {
                    continue;
                }
                closeLink(tenant, binding, open, record, outcome,
                        record == null ? null : record.updatedBy());
                closed++;
            }
            // Huy sau khi da duyet (viec da dong) van phai bao
            // nguoi tao + nguoi duyet mot lan.
            for (Map<String, Object> done : closedApprovedLinks(
                    tenant, binding)) {
                RecordView record = store.get(system,
                        binding.typeKey(), UUID.fromString(
                                (String) done.get("record_id")))
                        .orElse(null);
                if (record == null || !binding.cancelledStatuses()
                        .contains(record.status())) {
                    continue;
                }
                updateLink(tenant, binding.bindingKey(),
                        record.id().toString(), "CLOSED",
                        record.status());
                notifyOutcome(tenant, binding, done, record,
                        "CANCELLED", record.updatedBy());
            }
        }
        return Map.of("tenantId", tenant, "created", created,
                "closed", closed);
    }

    public boolean isApprovalTask(String taskId) {
        return linkByTask(taskId) != null;
    }

    /** Chi tiết duyệt gắn với một việc Work (null nếu không phải). */
    public Map<String, Object> approvalView(String tenantId,
            String userId, Set<String> groups, String taskId) {
        Map<String, Object> link = linkByTask(taskId);
        if (link == null) {
            return null;
        }
        String tenant = effectiveTenant(tenantId);
        if (!tenant.equals(link.get("tenant_id"))) {
            return null;
        }
        RecordApprovalBinding binding = bindings.find(tenant,
                (String) link.get("binding_key")).orElse(null);
        if (binding == null) {
            return null;
        }
        ActorContext actor = actor(tenant, userId, groups);
        RecordView record = store.get(actor, binding.typeKey(),
                UUID.fromString((String) link.get("record_id")))
                .orElse(null);
        Instant dueAt = timestamp(link.get("due_at"));
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("bindingKey", binding.bindingKey());
        view.put("label", binding.label("vi"));
        view.put("typeKey", binding.typeKey());
        view.put("recordId", link.get("record_id"));
        view.put("state", link.get("state"));
        view.put("dueAt", dueAt == null ? null : dueAt.toString());
        view.put("slaState", slaState(binding, dueAt,
                "OPEN".equals(link.get("state"))));
        view.put("record", record == null ? null : recordView(
                binding, record));
        view.put("canApprove", record != null
                && binding.pendingStatuses()
                        .contains(record.status()));
        view.put("canReject", record != null
                && binding.rejectTransition() != null
                && binding.pendingStatuses()
                        .contains(record.status()));
        view.put("canCancel", record != null
                && binding.cancelTransition() != null
                && !binding.cancelledStatuses()
                        .contains(record.status()));
        return view;
    }

    /**
     * Duyệt/từ chối/huỷ từ Work: chạy hành động/chuyển trạng thái
     * đã khai bằng danh tính người gọi (cổng phân quyền + SoD +
     * hiệu ứng số dư ở phía bản ghi), thành công mới đóng việc và
     * thông báo người tạo. Lỗi nghiệp vụ giữ việc mở.
     */
    @Transactional
    public Map<String, Object> decide(String tenantId, String userId,
            Set<String> groups, String taskId, String decision) {
        String tenant = effectiveTenant(tenantId);
        Map<String, Object> link = linkByTask(taskId);
        if (link == null || !tenant.equals(link.get("tenant_id"))) {
            throw new WorkException("TASK_NOT_FOUND", 404,
                    "Không tìm thấy việc duyệt");
        }
        RecordApprovalBinding binding = bindings.find(tenant,
                (String) link.get("binding_key")).orElseThrow(() ->
                        new WorkException("TASK_NOT_FOUND", 404,
                                "Khai báo duyệt không còn tồn tại"));
        UUID recordId = UUID.fromString(
                (String) link.get("record_id"));
        ActorContext actor = actor(tenant, userId, groups);
        RecordView record = store.get(actor, binding.typeKey(),
                recordId).orElseThrow(() -> new WorkException(
                        "TASK_NOT_FOUND", 404,
                        "Không tìm thấy bản ghi cần duyệt"));
        String outcome;
        try {
            switch (decision == null ? "" : decision) {
                case "approve" -> {
                    if (binding.approveActionKey() != null
                            && !binding.approveActionKey()
                                    .isBlank()) {
                        actions.execute(actor,
                                binding.approveActionKey(), recordId,
                                "work-approval:" + taskId
                                        + ":approve");
                    } else {
                        store.transition(actor,
                                new RecordCommands
                                        .TransitionRecordCommand(
                                                recordId,
                                                record.rowVersion(),
                                                binding
                                                        .approveTransition()));
                    }
                    outcome = "APPROVED";
                }
                case "reject" -> {
                    requireTransition(binding.rejectTransition(),
                            "từ chối");
                    store.transition(actor, new RecordCommands
                            .TransitionRecordCommand(recordId,
                                    record.rowVersion(),
                                    binding.rejectTransition()));
                    outcome = "REJECTED";
                }
                case "cancel" -> {
                    requireTransition(binding.cancelTransition(),
                            "huỷ");
                    store.transition(actor, new RecordCommands
                            .TransitionRecordCommand(recordId,
                                    record.rowVersion(),
                                    binding.cancelTransition()));
                    outcome = "CANCELLED";
                }
                default -> throw new WorkException("TASK_INVALID",
                        400, "Quyết định duyệt không hợp lệ");
            }
        } catch (RecordStoreException e) {
            throw new WorkException(e.errorCode(), 422, e.getMessage());
        }
        RecordView after = store.get(systemActor(tenant),
                binding.typeKey(), recordId).orElse(record);
        completeTask(taskId, userId);
        updateLink(tenant, binding.bindingKey(),
                recordId.toString(), "CLOSED", after.status());
        notifyOutcome(tenant, binding, link, after, outcome, userId);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("taskId", taskId);
        view.put("decision", decision);
        view.put("outcome", outcome);
        view.put("recordStatus", after.status());
        view.put("completed", true);
        return view;
    }

    // ---- tạo/đóng việc ----

    private void createTask(String tenant,
            RecordApprovalBinding binding, RecordView record) {
        List<String> approvers = resolveApprovers(tenant, binding,
                record);
        Instant dueAt = record.createdAt()
                .plus(binding.dueHours(), ChronoUnit.HOURS);
        Task task = taskService.newTask();
        task.setName(taskName(binding, record));
        task.setDescription(description(binding, record));
        task.setOwner(record.createdBy());
        task.setDueDate(Date.from(dueAt));
        task.setPriority(50);
        if (!WorkDefaults.DEFAULT_TENANT.equals(tenant)) {
            task.setTenantId(tenant);
        }
        taskService.saveTask(task);
        if (!approvers.isEmpty()) {
            for (String approver : approvers) {
                taskService.addUserIdentityLink(task.getId(),
                        approver, "candidate");
            }
        } else if (binding.scopeField() == null
                || binding.scopeField().isBlank()) {
            for (String group : binding.approverGroups()) {
                taskService.addGroupIdentityLink(task.getId(),
                        group, "candidate");
            }
        }
        // Co scopeField ma khong resolve duoc nguoi duyet dung don
        // vi: fail-closed, khong giao theo nhom (manager don vi
        // khac se thay viec).
        taskService.setVariablesLocal(task.getId(), Map.of(
                "recordApprovalBinding", binding.bindingKey(),
                "recordTypeKey", binding.typeKey(),
                "recordId", record.id().toString()));
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO record_approval_task (tenant_id, "
                + "binding_key, record_id, task_id, state, "
                + "last_record_status, creator_id, approver_users, "
                + "due_at, created_at, updated_at) VALUES "
                + "(?, ?, ?, ?, 'OPEN', ?, ?, ?, ?, ?, ?)",
                tenant, binding.bindingKey(),
                record.id().toString(), task.getId(),
                record.status(), record.createdBy(),
                String.join(",", approvers),
                Timestamp.from(dueAt), now, now);
        String title = titleOf(binding, record);
        for (String approver : notifyTargets(tenant, binding,
                approvers)) {
            inbox.notify(tenant, approver, "RECORD_APPROVAL_REQUEST",
                    "Chờ duyệt: " + title,
                    binding.label("vi") + " " + title
                            + " đang chờ duyệt, hạn "
                            + dueAt + ".",
                    "work-task", task.getId(),
                    "approval-request:" + binding.bindingKey() + ":"
                            + record.id() + ":" + approver);
        }
        inbox.notify(tenant, record.createdBy(),
                "RECORD_APPROVAL_SUBMITTED",
                "Đã gửi duyệt: " + title,
                binding.label("vi") + " " + title
                        + " đã vào hàng đợi duyệt.",
                "work-task", task.getId(),
                "approval-submitted:" + binding.bindingKey() + ":"
                        + record.id());
    }

    private void closeLink(String tenant,
            RecordApprovalBinding binding, Map<String, Object> link,
            RecordView record, String outcome, String actorId) {
        completeTask((String) link.get("task_id"), actorId);
        updateLink(tenant, binding.bindingKey(),
                (String) link.get("record_id"), "CLOSED",
                record == null ? null : record.status());
        if (record != null) {
            notifyOutcome(tenant, binding, link, record, outcome,
                    actorId);
        }
    }

    private void completeTask(String taskId, String userId) {
        Task task = taskService.createTaskQuery().taskId(taskId)
                .singleResult();
        if (task == null) {
            return;
        }
        if (task.getAssignee() == null && userId != null
                && !userId.isBlank()) {
            try {
                taskService.claim(taskId, userId);
            } catch (RuntimeException ignored) {
                // Đóng việc không phụ thuộc claim khi bản ghi đã
                // quyết định xong; complete vẫn chạy phía dưới.
            }
        }
        taskService.complete(taskId);
    }

    private void notifyOutcome(String tenant,
            RecordApprovalBinding binding, Map<String, Object> link,
            RecordView record, String outcome, String actorId) {
        String title = titleOf(binding, record);
        String verb = switch (outcome) {
            case "APPROVED" -> "đã được duyệt";
            case "REJECTED" -> "đã bị từ chối";
            case "CANCELLED" -> "đã bị huỷ";
            default -> "đã đóng";
        };
        String creator = (String) link.get("creator_id");
        if (creator == null) {
            creator = record.createdBy();
        }
        inbox.notify(tenant, creator, "RECORD_APPROVAL_" + outcome,
                binding.label("vi") + " " + title + " " + verb,
                "Trạng thái hiện tại: " + record.status() + ".",
                "work-task", (String) link.get("task_id"),
                "approval-outcome:" + binding.bindingKey() + ":"
                        + record.id() + ":" + outcome + ":creator");
        List<String> approvers = splitUsers(
                (String) link.get("approver_users"));
        for (String approver : notifyTargets(tenant, binding,
                approvers)) {
            if (!approver.equals(actorId)
                    && !approver.equals(creator)) {
                inbox.notify(tenant, approver,
                        "RECORD_APPROVAL_" + outcome,
                        binding.label("vi") + " " + title + " " + verb,
                        "Việc duyệt tương ứng đã đóng.",
                        "work-task",
                        (String) link.get("task_id"),
                        "approval-outcome:"
                                + binding.bindingKey() + ":"
                                + record.id()
                                + ":" + outcome + ":" + approver);
            }
        }
    }

    // ---- resolve người duyệt ----

    /**
     * Người duyệt tường minh trên bản ghi thắng; không thì thành
     * viên nhóm duyệt thuộc đúng đơn vị phạm vi của bản ghi; không
     * resolve được người cụ thể thì để trống để giao theo nhóm.
     */
    List<String> resolveApprovers(String tenant,
            RecordApprovalBinding binding, RecordView record) {
        if (binding.approverUserField() != null
                && !binding.approverUserField().isBlank()) {
            Object value = record.data()
                    .get(binding.approverUserField());
            if (value != null && !String.valueOf(value).isBlank()) {
                return List.of(String.valueOf(value).trim());
            }
        }
        Set<String> members = new LinkedHashSet<>();
        for (String group : binding.approverGroups()) {
            members.addAll(groupMembers.members(tenant,
                    GroupMembers.KIND_GROUP, group));
            members.addAll(groupMembers.members(tenant,
                    GroupMembers.KIND_ROLE, group));
        }
        members.remove(record.createdBy());
        if (binding.scopeField() == null
                || binding.scopeField().isBlank()) {
            return List.copyOf(members);
        }
        Object scope = record.data().get(binding.scopeField());
        if (scope == null || String.valueOf(scope).isBlank()) {
            return List.copyOf(members);
        }
        try {
            var unit = org.unitByCode(tenant,
                    String.valueOf(scope).trim());
            if (unit == null) {
                return orgFallback(tenant, record, null);
            }
            var profiles = org.profilesByUnit(tenant, unit.id());
            Set<String> inUnit = new LinkedHashSet<>();
            profiles.forEach(p -> inUnit.add(p.userId()));
            List<String> scoped = members.stream()
                    .filter(inUnit::contains).toList();
            if (!scoped.isEmpty()) {
                return scoped;
            }
            // Thanh vien nhom duyet chua duoc dong bo (vd org overlay
            // chua co canonical membership): suy nguoi duyet tu quan
            // he quan ly trong dung don vi, khong mo rong ra nhom.
            return orgFallback(tenant, record, profiles);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private List<String> orgFallback(String tenant,
            RecordView record,
            List<com.example.spike.org.api.OrgProfileSync.ProfileData>
                    unitProfiles) {
        Set<String> out = new LinkedHashSet<>();
        try {
            var creator = org.profileByUserId(tenant,
                    record.createdBy());
            if (creator != null && creator.managerUserId() != null
                    && !creator.managerUserId().isBlank()
                    && !creator.managerUserId()
                            .equals(record.createdBy())) {
                out.add(creator.managerUserId());
            }
        } catch (RuntimeException ignored) {
        }
        if (unitProfiles != null) {
            Set<String> inUnit = new LinkedHashSet<>();
            unitProfiles.forEach(p -> inUnit.add(p.userId()));
            out.removeIf(u -> !inUnit.contains(u));
            if (out.isEmpty()) {
                unitProfiles.forEach(p -> {
                    if (p.managerUserId() != null
                            && inUnit.contains(p.managerUserId())
                            && !p.managerUserId()
                                    .equals(record.createdBy())) {
                        out.add(p.managerUserId());
                    }
                });
            }
        }
        out.remove(record.createdBy());
        return List.copyOf(out);
    }

    private List<String> notifyTargets(String tenant,
            RecordApprovalBinding binding, List<String> approvers) {
        if (!approvers.isEmpty()) {
            return approvers;
        }
        Set<String> members = new LinkedHashSet<>();
        for (String group : binding.approverGroups()) {
            members.addAll(groupMembers.members(tenant,
                    GroupMembers.KIND_GROUP, group));
            members.addAll(groupMembers.members(tenant,
                    GroupMembers.KIND_ROLE, group));
        }
        return List.copyOf(members);
    }

    // ---- view/helpers ----

    static String slaState(RecordApprovalBinding binding,
                           Instant dueAt, boolean open) {
        if (!open || dueAt == null) {
            return "completed";
        }
        Instant now = Instant.now();
        if (now.isAfter(dueAt)) {
            return "breached";
        }
        if (now.plus(binding.atRiskHours(), ChronoUnit.HOURS)
                .isAfter(dueAt)) {
            return "atRisk";
        }
        return "onTrack";
    }

    private Map<String, Object> recordView(
            RecordApprovalBinding binding, RecordView record) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", record.id().toString());
        view.put("typeKey", record.typeKey());
        view.put("businessKey", record.businessKey());
        view.put("status", record.status());
        view.put("createdBy", record.createdBy());
        view.put("createdAt", record.createdAt().toString());
        Map<String, Object> fields = new LinkedHashMap<>();
        List<String> names = binding.detailFields().isEmpty()
                ? new ArrayList<>(record.data().keySet())
                : binding.detailFields();
        for (String name : names) {
            if (record.data().containsKey(name)) {
                fields.put(name, record.data().get(name));
            }
        }
        view.put("fields", fields);
        return view;
    }

    private String taskName(RecordApprovalBinding binding,
                            RecordView record) {
        String name = binding.label("vi") + ": "
                + titleOf(binding, record);
        return name.length() > 255 ? name.substring(0, 255) : name;
    }

    private String titleOf(RecordApprovalBinding binding,
                           RecordView record) {
        if (binding.titleField() != null) {
            Object value = record.data().get(binding.titleField());
            if (value != null && !String.valueOf(value).isBlank()) {
                return String.valueOf(value);
            }
        }
        return record.businessKey() != null
                ? record.businessKey() : binding.typeKey();
    }

    private String description(RecordApprovalBinding binding,
                               RecordView record) {
        StringBuilder text = new StringBuilder();
        for (String name : binding.detailFields()) {
            Object value = record.data().get(name);
            if (value != null) {
                if (!text.isEmpty()) {
                    text.append(" · ");
                }
                text.append(name).append(": ").append(value);
            }
        }
        return text.toString();
    }

    private ActorContext systemActor(String tenant) {
        return new ActorContext(tenant, SYNC_USER, Set.of("admin"),
                ActorContext.Source.PROCESS);
    }

    private ActorContext actor(String tenant, String userId,
                               Set<String> groups) {
        return new ActorContext(tenant, userId,
                groups == null ? Set.of() : groups,
                ActorContext.Source.UI);
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? WorkDefaults.DEFAULT_TENANT : tenantId;
    }

    private void requireTransition(String transition, String verb) {
        if (transition == null || transition.isBlank()) {
            throw new WorkException("TASK_INVALID", 400,
                    "Khai báo duyệt chưa có bước " + verb);
        }
    }

    private Map<String, Object> link(String tenant, String bindingKey,
                                     String recordId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM record_approval_task WHERE "
                        + "tenant_id = ? AND binding_key = ? "
                        + "AND record_id = ?",
                tenant, bindingKey, recordId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private Map<String, Object> linkByTask(String taskId) {
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT * FROM record_approval_task "
                            + "WHERE task_id = ?", taskId);
            return rows.isEmpty() ? null : rows.get(0);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private List<Map<String, Object>> openLinks(String tenant,
                                                String bindingKey) {
        return jdbc.queryForList("SELECT * FROM "
                + "record_approval_task WHERE tenant_id = ? "
                + "AND binding_key = ? AND state = 'OPEN'",
                tenant, bindingKey);
    }

    private List<Map<String, Object>> closedApprovedLinks(
            String tenant, RecordApprovalBinding binding) {
        if (binding.approvedStatuses().isEmpty()) {
            return List.of();
        }
        String marks = String.join(", ", binding.approvedStatuses()
                .stream().map(v -> "?").toList());
        List<Object> args = new ArrayList<>();
        args.add(tenant);
        args.add(binding.bindingKey());
        args.addAll(binding.approvedStatuses());
        return jdbc.queryForList("SELECT * FROM "
                + "record_approval_task WHERE tenant_id = ? "
                + "AND binding_key = ? AND state = 'CLOSED' "
                + "AND last_record_status IN (" + marks + ")",
                args.toArray());
    }

    private void updateLink(String tenant, String bindingKey,
            String recordId, String state, String recordStatus) {
        jdbc.update("UPDATE record_approval_task SET state = ?, "
                + "last_record_status = ?, updated_at = ? WHERE "
                + "tenant_id = ? AND binding_key = ? "
                + "AND record_id = ?",
                state, recordStatus, Timestamp.from(Instant.now()),
                tenant, bindingKey, recordId);
    }

    private static List<String> splitUsers(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return List.of(value.split(","));
    }

    private static Instant timestamp(Object value) {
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
}
