package com.example.spike.recordstore.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import org.springframework.stereotype.Service;

import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataAccessErrorCodes;
import com.example.spike.recordstore.api.DataAccessPolicy;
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
public class DataAccessPolicyService {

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
