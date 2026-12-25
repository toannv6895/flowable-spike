package com.example.spike.recordstore.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import org.springframework.stereotype.Service;

import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataAccessErrorCodes;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordstore.api.DataAccessPolicy;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.ManagedDataGrantSync;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.domain.CanonicalDataPolicy;
import com.example.spike.recordstore.domain.DataPolicyValidator;
import com.example.spike.recordstore.domain.LegacyDataPolicy;

/**
 * Vòng đời chính sách phân quyền: draft → validate → publish đóng
 * băng hash → retire. Chỉ admin tenant sửa/publish/retire (quyền
 * thiết kế tách quyền dữ liệu, F-G5-03/gd5-design.md §6); đọc bản
 * published cũng chỉ admin — grant của người khác là dữ liệu quản
 * trị, bề mặt mô phỏng của lát F tự giới hạn theo actor mẫu.
 *
 * <p>Validator cần định nghĩa loại published trong tenant: caller
 * (integrator) cấp {@code definitions} tra theo typeKey; không tra
 * được thì publish bị chặn, không publish mù.
 */
@Service
@org.springframework.context.annotation.Profile("postgres")
public class DataAccessPolicyService implements ManagedDataGrantSync {

    /** Định nghĩa loại published theo (tenant, typeKey), null nếu không có. */
    @FunctionalInterface
    public interface DefinitionLookup {
        RecordTypeDefinition published(String tenantId, String typeKey);
    }

    public record ValidationReport(boolean publishable,
                                   List<String> issues) {
    }

    private final DataAccessPolicyRepository repository;
    private final DefinitionLookup definitions;
    private AuditTrail auditTrail;

    /** Audit thống nhất (tuỳ chọn ở unit test, luôn có trong app). */
    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setAuditTrail(AuditTrail auditTrail) {
        this.auditTrail = auditTrail;
    }

    public DataAccessPolicyService(DataAccessPolicyRepository repository,
                                   DefinitionLookup definitions) {
        this.repository = repository;
        this.definitions = definitions;
    }

    public DataAccessPolicy saveDraft(ActorContext actor,
                                      DataAccessPolicy draft) {
        requireAdmin(actor);
        if (draft == null || draft.policyKey() == null
                || draft.policyKey().isBlank()) {
            throw invalid("Draft chính sách phải có policyKey");
        }
        int version = repository
                .findDraft(actor.tenantId(), draft.policyKey())
                .map(DataAccessPolicy::version)
                .orElseGet(() -> repository.maxVersion(actor.tenantId(),
                        draft.policyKey()) + 1);
        DataAccessPolicy normalized = new DataAccessPolicy(
                actor.tenantId(), draft.policyKey().trim(), version,
                DataAccessPolicy.Status.DRAFT, draft.safeGrants(), null);
        return repository.upsertDraft(normalized, actor.userId(),
                Instant.now());
    }

    public Optional<DataAccessPolicy> draft(ActorContext actor,
                                            String policyKey) {
        requireAdmin(actor);
        return repository.findDraft(actor.tenantId(), policyKey);
    }

    public Optional<DataAccessPolicy> published(ActorContext actor,
                                                String policyKey) {
        requireAdmin(actor);
        return repository.findPublished(actor.tenantId(), policyKey);
    }

    public List<DataAccessPolicy> versions(ActorContext actor,
                                           String policyKey) {
        requireAdmin(actor);
        return repository.findVersions(actor.tenantId(), policyKey);
    }

    public ValidationReport validate(ActorContext actor,
                                     String policyKey) {
        requireAdmin(actor);
        DataAccessPolicy draft = requireDraft(actor, policyKey);
        List<String> issues = issues(actor, draft);
        return new ValidationReport(issues.isEmpty(), issues);
    }

    public DataAccessPolicy publish(ActorContext actor, String policyKey) {
        requireAdmin(actor);
        DataAccessPolicy draft = requireDraft(actor, policyKey);
        List<String> issues = issues(actor, draft);
        if (!issues.isEmpty()) {
            throw invalid("Chính sách chưa publish được: "
                    + String.join("; ", issues));
        }
        DataAccessPolicy published = new DataAccessPolicy(
                draft.tenantId(), draft.policyKey(), draft.version(),
                DataAccessPolicy.Status.PUBLISHED, draft.safeGrants(),
                CanonicalDataPolicy.contentHash(draft));
        if (!repository.markPublished(published, actor.userId(),
                Instant.now())) {
            throw invalid("Draft vừa bị publish bởi thao tác khác, "
                    + "nạp lại");
        }
        return published;
    }

    /** Retire bản published: cổng quay về legacy allowedGroups. */
    public void retire(ActorContext actor, String policyKey) {
        requireAdmin(actor);
        if (!repository.markRetired(actor.tenantId(), policyKey,
                actor.userId(), Instant.now())) {
            throw new RecordStoreException(
                    DataAccessErrorCodes.DATA_POLICY_NOT_FOUND,
                    "Không có chính sách published " + policyKey);
        }
    }

    /**
     * Đồng bộ grant managed (rowAccess Workspace App) vào bản
     * published: thay grant cùng nguồn, giữ grant khác, publish
     * version mới khi đổi thật. Chưa có bản published mà có grant
     * managed mong muốn thì từ chối rõ: tự publish bản đầu tiên chỉ
     * gồm grant managed sẽ tắt fallback legacy của mọi loại khác.
     * Draft đang soạn dở khác nội dung hợp nhất cũng từ chối, không
     * đè draft của admin.
     */
    @Override
    public Result syncManagedGrants(ActorContext actor,
                                    Map<String, List<DataGrant>> desiredBySource) {
        requireAdmin(actor);
        if (desiredBySource == null || desiredBySource.isEmpty()) {
            DataAccessPolicy current = repository.findPublished(
                    actor.tenantId(), DataAccessPolicy.DEFAULT_POLICY_KEY)
                    .orElse(null);
            return new Result(current == null ? 0 : current.version(),
                    false, current == null ? null
                            : current.contentHash());
        }
        for (var entry : desiredBySource.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank()
                    || entry.getValue() == null
                    || entry.getValue().stream().anyMatch(grant -> grant == null
                            || !entry.getKey().equals(grant.source()))) {
                throw invalid("Grant managed phải mang đúng nguồn "
                        + entry.getKey());
            }
        }
        String key = DataAccessPolicy.DEFAULT_POLICY_KEY;
        DataAccessPolicy published = repository.findPublished(
                actor.tenantId(), key).orElse(null);
        boolean wantsGrants = desiredBySource.values().stream()
                .anyMatch(grants -> !grants.isEmpty());
        if (published == null) {
            if (!wantsGrants) {
                return new Result(0, false, null);
            }
            throw invalid("Chưa có chính sách dữ liệu published để "
                    + "đồng bộ phạm vi hàng; quản trị dữ liệu publish "
                    + "chính sách '" + key + "' trước rồi lưu lại");
        }
        List<DataGrant> merged = new ArrayList<>();
        for (DataGrant grant : published.safeGrants()) {
            if (grant.source() == null
                    || !desiredBySource.containsKey(grant.source())) {
                merged.add(grant);
            }
        }
        desiredBySource.values().forEach(merged::addAll);
        if (merged.size() == published.safeGrants().size()
                && new java.util.HashSet<>(merged).equals(
                        new java.util.HashSet<>(published.safeGrants()))) {
            return new Result(published.version(), false,
                    published.contentHash());
        }
        var draft = repository.findDraft(actor.tenantId(), key);
        if (draft.isPresent()
                && !(draft.get().safeGrants().size() == merged.size()
                        && new java.util.HashSet<>(
                                draft.get().safeGrants()).equals(
                                        new java.util.HashSet<>(merged)))) {
            throw invalid("Đang có draft chính sách soạn dở khác nội "
                    + "dung đồng bộ; publish hoặc bỏ draft đó trước");
        }
        if (draft.isEmpty()) {
            saveDraft(actor, new DataAccessPolicy(actor.tenantId(), key,
                    0, DataAccessPolicy.Status.DRAFT, merged, null));
        }
        DataAccessPolicy next = publish(actor, key);
        auditSync(actor, desiredBySource, next);
        return new Result(next.version(), true, next.contentHash());
    }

    private void auditSync(ActorContext actor,
                           Map<String, List<DataGrant>> desiredBySource,
                           DataAccessPolicy published) {
        if (auditTrail == null) {
            return;
        }
        try {
            auditTrail.recordInCallerTransaction(
                    AuditTrail.AuditEvent.user(actor.tenantId(),
                            AuditDefaults.AUTHORITY,
                            "data-policy.managed-sync", actor.userId(),
                            "dataAccessPolicy",
                            DataAccessPolicy.DEFAULT_POLICY_KEY,
                            AuditDefaults.SUCCESS,
                            "sources=" + desiredBySource.keySet()
                                    + " version=" + published.version()
                                    + " hash=" + published.contentHash())
                            .withContext(AuditTrail.Context.of(
                                    "recordstore", "data-policy")
                                    .withSensitive(true)));
        } catch (RuntimeException ignored) {
            // Audit không phá đường đồng bộ đã publish.
        }
    }

    private List<String> issues(ActorContext actor,
                                DataAccessPolicy draft) {
        Function<String, RecordTypeDefinition> lookup = typeKey ->
                definitions == null ? null
                        : definitions.published(actor.tenantId(), typeKey);
        List<String> issues = new java.util.ArrayList<>(
                DataPolicyValidator.validate(draft, lookup));
        if (!DataAccessPolicy.DEFAULT_POLICY_KEY
                .equals(draft.policyKey())) {
            // Bẫy cấu hình CRM 2026-12-24: publish policyKey tự
            // đặt từng thành công nhưng cổng chỉ đọc khoá mặc
            // định nên không enforce, dữ liệu vẫn lộ. Chặn
            // publish thay vì để người cấu hình tưởng đã áp.
            issues.add(0, "Chính sách '" + draft.policyKey()
                    + "' không được áp vào dữ liệu: chỉ policyKey '"
                    + DataAccessPolicy.DEFAULT_POLICY_KEY
                    + "' mới có hiệu lực, lưu draft dưới khoá đó"
                    + " rồi publish");
        }
        return issues;
    }

    private DataAccessPolicy requireDraft(ActorContext actor,
                                          String policyKey) {
        return repository.findDraft(actor.tenantId(), policyKey)
                .orElseThrow(() -> new RecordStoreException(
                        DataAccessErrorCodes.DATA_POLICY_NOT_FOUND,
                        "Không có draft chính sách " + policyKey));
    }

    private void requireAdmin(ActorContext actor) {
        if (actor == null
                || !actor.groups().contains(LegacyDataPolicy.ADMIN_GROUP)) {
            throw new RecordStoreException(
                    DataAccessErrorCodes.DATA_ACCESS_DENIED,
                    "Chỉ admin tenant quản trị chính sách phân quyền");
        }
    }

    private RecordStoreException invalid(String message) {
        return new RecordStoreException(
                DataAccessErrorCodes.DATA_POLICY_INVALID, message);
    }
}
