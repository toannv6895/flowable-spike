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
import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.ReportAclPolicy;
import com.example.spike.report.domain.ReportContentHash;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportFlowLayout;
import com.example.spike.report.domain.ReportLegacyNormalizer;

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
 * ACL replacement) on top of the flat RBAC route gate
 * (report:report:update for every /definitions/ path); HTTP
 * wiring is ReportDefinitionController.
 */
@Service
public class ReportDefinitionService implements ReportDefinitionPort {

    static final Set<String> DESIGNER_GROUPS = Set.of(
            "admin", "designer", "access-modeling-write");

    /** Refused with a user-facing reason. */
    public static final class DefinitionRefused
            extends RuntimeException {
        private final boolean denied;
        private final boolean conflict;
        private final boolean badRequest;

        public DefinitionRefused(String message, boolean denied) {
            this(message, denied, false);
        }

        public DefinitionRefused(String message, boolean denied,
                boolean conflict) {
            this(message, denied, conflict, false);
        }

        public DefinitionRefused(String message, boolean denied,
                boolean conflict, boolean badRequest) {
            super(message);
            this.denied = denied;
            this.conflict = conflict;
            this.badRequest = badRequest;
        }

        public boolean denied() {
            return denied;
        }

        /** L59 stale-draft precondition failure (HTTP 409). */
        public boolean conflict() {
            return conflict;
        }

        /** Malformed request field (HTTP 400). */
        public boolean badRequest() {
            return badRequest;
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
        enforceAcl(store, tenant, user, groups, key, "design");
        // version/status/contentHash are server-owned: strip the
        // client echo (stale hash after an edit, or a spoofed
        // "published") before validation, then stamp fresh ones.
        Map<String, Object> content = new LinkedHashMap<>(
                definition);
        // L59: explicit draft precondition. When the caller sends
        // expectedContentHash (the hash of the draft it based its
        // edit on) and the stored draft has moved on, refuse with
        // a conflict instead of silently overwriting the other
        // designer's work. Absent = legacy last-write-wins.
        Object expectedHash = content.remove("expectedContentHash");
        // L59 FIX-QA: a non-string expected hash (number, object,
        // boolean) used to fall through to silent last-write-wins,
        // bypassing the precondition the client meant to send.
        // Malformed is 400; absent/null/blank stays legacy LWW.
        if (expectedHash != null
                && !(expectedHash instanceof String)) {
            throw new DefinitionRefused(
                    "expectedContentHash phải là chuỗi",
                    false, false, true);
        }
        content.remove("version");
        content.remove("status");
        content.remove("contentHash");
        if (expectedHash instanceof String expected
                && !expected.isBlank()) {
            var current = store.findDraft(tenant, key);
            if (current.isPresent()
                    && !expected.equals(current.get().contentHash())) {
                throw new DefinitionRefused(
                        "Bản nháp đã được người khác lưu trước; "
                        + "tải lại để xem bản mới nhất rồi lưu lại",
                        false, true);
            }
        }
        // Stored definitions are flow-layout definitions: migrate
        // legacy absolute-band authoring on save so canvas,
        // Pageless and PDF share one geometry.
        content = ReportFlowLayout.migrate(content);
        validateDraft(content);
        var existingDraft = store.findDraft(tenant, key);
        int version = existingDraft
                .map(ReportPolicyStore.StoredDefinition::version)
                .orElseGet(() -> store.maxVersion(tenant, key) + 1);
        Map<String, Object> stamped = stamp(content, version,
                "draft");
        var stored = new ReportPolicyStore.StoredDefinition(
                tenant, key, version, "draft", stamped,
                ReportContentHash.of(stamped));
        // L59: precondition check above is only the friendly early
        // error; the CAS in the store is the atomic guard against
        // two writers racing on the same expected hash.
        String expected = expectedHash instanceof String hash
                && !hash.isBlank() ? hash : null;
        // L59 FIX-QA first-save race: when no draft existed when
        // this save started, the write must be insert-only. Two
        // designers creating the same report concurrently with no
        // expected hash both used to get 200, the second silently
        // overwriting the first; now the loser gets the same 409
        // as a stale-hash save. Legacy LWW still applies when a
        // draft already exists and no hash is sent.
        boolean saved = expected == null && existingDraft.isEmpty()
                ? store.insertDraftIfAbsent(stored, user,
                        Instant.now())
                : store.upsertDraftIfHash(stored, user,
                        Instant.now(), expected);
        if (!saved) {
            throw new DefinitionRefused(
                    "Bản nháp đã được người khác lưu trước; "
                    + "tải lại để xem bản mới nhất rồi lưu lại",
                    false, true);
        }
        return stored;
    }

    public ReportPolicyStore.StoredDefinition publish(
            String tenant, String user, Set<String> groups,
            String reportKey) {
        requireDesigner(groups);
        ReportPolicyStore store = requireStore();
        enforceAcl(store, tenant, user, groups, reportKey,
                "publish");
        ReportPolicyStore.StoredDefinition draft = store
                .findDraft(tenant, reportKey)
                .orElseThrow(() -> new DefinitionRefused(
                        "Không tìm thấy bản nháp báo cáo", false));
        Map<String, Object> flowDefinition =
                ReportFlowLayout.migrate(draft.definition());
        validate(flowDefinition);
        Map<String, Object> stamped = stamp(flowDefinition,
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
        ReportPolicyStore store = requireStore();
        enforceAcl(store, tenant, user, groups, reportKey,
                "design");
        return store.findVersions(tenant, reportKey);
    }

    /**
     * Per-report ACL also guards design/publish, not only render:
     * without it any designer could overwrite and publish a
     * report whose ACL denies them, replacing the definition
     * every authorised reader then exports (QA security
     * 2026-12-25). No ACL entries stays neutral, as in render.
     */
    private static void enforceAcl(ReportPolicyStore store,
                                   String tenant, String user,
                                   Set<String> groups,
                                   String reportKey, String action) {
        if (ReportAclPolicy.evaluate(
                store.aclEntries(tenant, reportKey), user, groups,
                action) == ReportAclPolicy.Decision.DENIED) {
            throw new DefinitionRefused(
                    "Không có quyền với báo cáo này", true);
        }
    }

    /** ACL read for designers/admins (same surface as versions). */
    public List<ReportAclPolicy.Entry> aclEntries(
            String tenant, String user, Set<String> groups,
            String reportKey) {
        requireDesigner(groups);
        if (reportKey == null || reportKey.isBlank()) {
            throw new DefinitionRefused(
                    "Thiếu khoá báo cáo", false);
        }
        return requireStore().aclEntries(tenant, reportKey);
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
        // Trần ACL (QA đội E 2026-12-26): body 2MB chứa ~20k mục,
        // evaluate chạy mỗi render; 500 mục là quá đủ cho một
        // báo cáo (5 action x 100 chủ thể).
        if (safe.size() > 500) {
            throw new DefinitionRefused(
                    "Phân quyền báo cáo tối đa 500 mục", false);
        }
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
        // Load boundary: a stored legacy definition reaches
        // the designer in canonical spelling (children /
        // headerMode / style align / checkbox label / sizing)
        // without rewriting the stored version.
        return findVersions(tenant, user, groups, reportKey).stream()
                .map(v -> new Version(v.version(), v.status(),
                        ReportLegacyNormalizer.normalize(
                                v.definition()),
                        v.contentHash()))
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
                || !text.matches("[A-Za-z][A-Za-z0-9_-]{1,63}")) {
            throw new DefinitionRefused(
                    "Định nghĩa báo cáo thiếu khoá hợp lệ", false);
        }
        return text;
    }

    /** Non-blocking S12 findings (mixed/deprecated table
     *  engine) for the save/publish response: computed on the
     *  definition as authored for save — migration may re-stamp
     *  an authored NATIVE outside the gate, which must not make
     *  the override silent — and on the stored definition for
     *  publish. Warnings never block the lifecycle. */
    public List<ReportValidationError> warnings(
            Map<String, Object> definition) {
        return new ReportDefinitionValidator()
                .warnings(definition);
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

    /** R7 BLIND-01/09: a draft may be saved before a source
     *  exists and while a wide table still overflows; publish,
     *  render and export keep the strict validate() above, so
     *  nháp != phát hành/xuất. Shape/security/AST/masking errors
     *  still refuse the draft. */
    private static final Set<String> DRAFT_TOLERATED_CODES = Set.of(
            "REPORT_DATASET_SOURCE_KEY",
            "REPORT_DATASET_FIELDS",
            "REPORT_TABLE_LAYOUT",
            "REPORT_TABLE_SPLIT_UNSUPPORTED",
            // RETEST2-F mirror of FE DRAFT_ONLY_ISSUE_CODES:
            // overlap / past-printable geometry saves as draft,
            // publish/render/export stay strict.
            "REPORT_ELEMENT_OVERLAP",
            "REPORT_ELEMENT_OVERFLOW",
            "REPORT_ELEMENT_COLUMN_OVERFLOW",
            "REPORT_ELEMENT_BAND_OVERFLOW",
            "REPORT_ELEMENT_FONT_HEIGHT");

    private static void validateDraft(
            Map<String, Object> definition) {
        var errors = new ReportDefinitionValidator()
                .validate(definition).stream()
                .filter(error -> !DRAFT_TOLERATED_CODES
                        .contains(error.code()))
                .toList();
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
