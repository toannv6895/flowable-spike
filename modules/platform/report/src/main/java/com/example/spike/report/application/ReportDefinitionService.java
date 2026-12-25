package com.example.spike.report.application;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.example.spike.report.api.ReportAclEntry;
import com.example.spike.report.api.ReportDefinitionPort;
import com.example.spike.report.domain.ReportAclPolicy;
import com.example.spike.report.domain.ReportContentHash;
import com.example.spike.report.domain.ReportDefinitionValidator;

/**
 * Draft/published lifecycle and per-report ACL administration for
 * designer reports. The definition content is validated and
 * hashed on the server; the stored {@code version}/{@code status}/
 * {@code contentHash} members are server-written, never trusted
 * from the client payload. Editing a published report means a new
 * draft version; published versions are immutable.
 *
 * <p>Authorisation here is group-based (admin/designer/
 * access-modeling-write for design and publish, admin only for
 * ACL replacement) on top of the flat RBAC route gate; HTTP
 * wiring for these operations lands with its RBAC route in a
 * later slice, so this service is the contract that slice calls.
 */
@Service
public class ReportDefinitionService implements ReportDefinitionPort {

    static final Set<String> DESIGNER_GROUPS = Set.of(
            "admin", "designer", "access-modeling-write");

    /** Refused with a user-facing reason. */
    public static final class DefinitionRefused
            extends RuntimeException {
        private final boolean denied;

        public DefinitionRefused(String message, boolean denied) {
            super(message);
            this.denied = denied;
        }

        public boolean denied() {
            return denied;
        }
    }

    private final ObjectProvider<ReportPolicyStore> stores;
    private final ReportPolicyStore direct;

    @Autowired
    public ReportDefinitionService(
            ObjectProvider<ReportPolicyStore> stores) {
        this.stores = stores;
        this.direct = null;
    }

    /** Test constructor with a direct store (may be null). */
    public ReportDefinitionService(ReportPolicyStore store) {
        this.stores = null;
        this.direct = store;
    }

    public ReportPolicyStore.StoredDefinition saveDraft(
            String tenant, String user, Set<String> groups,
            Map<String, Object> definition) {
        requireDesigner(groups);
        ReportPolicyStore store = requireStore();
        String key = requireKey(definition);
        validate(definition);
        int version = store.findDraft(tenant, key)
                .map(ReportPolicyStore.StoredDefinition::version)
                .orElseGet(() -> store.maxVersion(tenant, key) + 1);
        Map<String, Object> stamped = stamp(definition, version,
                "draft");
        return store.upsertDraft(
                new ReportPolicyStore.StoredDefinition(
                        tenant, key, version, "draft", stamped,
                        ReportContentHash.of(stamped)),
                user, Instant.now());
    }

    public ReportPolicyStore.StoredDefinition publish(
            String tenant, String user, Set<String> groups,
            String reportKey) {
        requireDesigner(groups);
        ReportPolicyStore store = requireStore();
        ReportPolicyStore.StoredDefinition draft = store
                .findDraft(tenant, reportKey)
                .orElseThrow(() -> new DefinitionRefused(
                        "Không tìm thấy bản nháp báo cáo", false));
        validate(draft.definition());
        Map<String, Object> stamped = stamp(draft.definition(),
                draft.version(), "published");
        ReportPolicyStore.StoredDefinition published =
                new ReportPolicyStore.StoredDefinition(
                        tenant, reportKey, draft.version(),
                        "published", stamped,
                        ReportContentHash.of(stamped));
        if (!store.markPublished(published, user, Instant.now())) {
            throw new DefinitionRefused(
                    "Bản nháp vừa thay đổi, nạp lại trước khi "
                            + "phát hành", false);
        }
        return published;
    }

    public List<ReportPolicyStore.StoredDefinition> findVersions(
            String tenant, String user, Set<String> groups,
            String reportKey) {
        requireDesigner(groups);
        return requireStore().findVersions(tenant, reportKey);
    }

    /** ACL replacement is admin-only: it grants data exfiltration. */
    public void replaceAcl(String tenant, String user,
                           Set<String> groups, String reportKey,
                           List<ReportAclPolicy.Entry> entries) {
        if (groups == null || !groups.contains("admin")) {
            throw new DefinitionRefused(
                    "Chỉ quản trị tenant mới sửa phân quyền "
                            + "báo cáo", true);
        }
        if (reportKey == null || reportKey.isBlank()) {
            throw new DefinitionRefused(
                    "Thiếu khoá báo cáo", false);
        }
        List<ReportAclPolicy.Entry> safe = entries == null
                ? List.of() : entries;
        safe.forEach(ReportAclPolicy::requireValid);
        requireStore().replaceAcl(tenant, reportKey, safe, user,
                Instant.now());
    }

    /** Thay ACL từ biên API (deploy báo cáo đóng gói). */
    @Override
    public void replaceAclEntries(String tenant, String user,
                                  Set<String> groups,
                                  String reportKey,
                                  List<ReportAclEntry> entries) {
        replaceAcl(tenant, user, groups, reportKey,
                entries == null ? List.of() : entries.stream()
                        .map(entry -> new ReportAclPolicy.Entry(
                                entry.subjectType(), entry.subjectId(),
                                entry.action(), entry.effect()))
                        .toList());
    }

    @Override
    public int saveDraftVersion(String tenant, String user,
                                Set<String> groups,
                                Map<String, Object> definition) {
        return saveDraft(tenant, user, groups, definition).version();
    }

    @Override
    public int publishVersion(String tenant, String user,
                              Set<String> groups, String reportKey) {
        return publish(tenant, user, groups, reportKey).version();
    }

    @Override
    public List<Version> versions(String tenant, String user,
                                  Set<String> groups,
                                  String reportKey) {
        return findVersions(tenant, user, groups, reportKey).stream()
                .map(v -> new Version(v.version(), v.status(),
                        v.definition()))
                .toList();
    }

    private ReportPolicyStore requireStore() {
        ReportPolicyStore store = direct != null ? direct
                : stores.getIfAvailable();
        if (store == null) {
            throw new DefinitionRefused(
                    "Lưu trữ định nghĩa báo cáo chưa sẵn sàng",
                    false);
        }
        return store;
    }

    private static void requireDesigner(Set<String> groups) {
        if (groups == null || groups.stream()
                .noneMatch(DESIGNER_GROUPS::contains)) {
            throw new DefinitionRefused(
                    "Không có quyền thiết kế báo cáo", true);
        }
    }

    private static String requireKey(
            Map<String, Object> definition) {
        Object key = definition == null ? null
                : definition.get("key");
        if (!(key instanceof String text)
                || !text.matches("[a-z][a-z0-9_-]{1,63}")) {
            throw new DefinitionRefused(
                    "Định nghĩa báo cáo thiếu khoá hợp lệ", false);
        }
        return text;
    }

    private static void validate(Map<String, Object> definition) {
        var errors = new ReportDefinitionValidator()
                .validate(definition);
        if (!errors.isEmpty()) {
            throw new DefinitionRefused(
                    "Định nghĩa báo cáo không hợp lệ: " + errors,
                    false);
        }
    }

    /** Server-stamped copy: version/status/hash are not client data. */
    private static Map<String, Object> stamp(
            Map<String, Object> definition, int version,
            String status) {
        Map<String, Object> stamped =
                new LinkedHashMap<>(definition);
        stamped.put("version", version);
        stamped.put("status", status);
        stamped.remove("contentHash");
        stamped.put("contentHash", ReportContentHash.of(stamped));
        return stamped;
    }
}
