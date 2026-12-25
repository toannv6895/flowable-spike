package com.example.spike.recordstore.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordTemplateSummary;
import com.example.spike.recordstore.api.TemplateErrorCodes;
import com.example.spike.recordstore.api.TemplateInstallPreview;
import com.example.spike.recordstore.api.TemplateInstallResult;
import com.example.spike.security.api.RbacAccess;
import com.example.spike.security.api.RbacModels;

/**
 * Regression Senior QA marketplace: preview token chống TOCTOU,
 * dependency tắt/bắc cầu, downgrade, RBAC permission + deny thắng
 * cầu nối legacy, audit, finish=false, rollback chỉ khi có bản
 * trước và version đích đúng, bản sao không giả danh bản chính.
 */
class RecordTemplateServiceTest {

    private final ActorContext admin = actor("admin-1", "admin");
    private final ActorContext staff = actor("staff-1", "staff");

    private static ActorContext actor(String user, String... groups) {
        return new ActorContext("tenant-a", user, Set.of(groups),
                ActorContext.Source.API);
    }

    private static TemplatePackage pkg(String key, int version,
                                       TemplatePackage.Dependency...
                                               deps) {
        return new TemplatePackage(key, version,
                Map.of("vi", key), Map.of(), Map.of(), null,
                List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(),
                List.of(), "application", List.of(deps), Map.of(),
                List.of(), List.of());
    }

    private static TemplateInstallExecutor.InstallOptions options(
            boolean includeDependencies) {
        return new TemplateInstallExecutor.InstallOptions(null, true,
                includeDependencies);
    }

    @Test
    void installRequiresCurrentPreviewToken() {
        Fixture f = new Fixture(List.of(pkg("sales", 1)));
        RecordStoreException noToken = assertThrows(
                RecordStoreException.class,
                () -> f.service.install(admin, "sales", options(true),
                        null));
        assertEquals(TemplateErrorCodes.CONFLICT,
                noToken.errorCode());
        assertEquals(0, f.executor.installs);

        TemplateInstallPreview preview =
                f.service.preview(admin, "sales", options(true));
        assertTrue(preview.installable());
        assertFalse(preview.previewToken().isBlank());
        TemplateInstallResult result = f.service.install(admin,
                "sales", options(true), preview.previewToken());
        assertEquals(TemplateInstallResult.Status.INSTALLED,
                result.status());
        // Trạng thái đã đổi (đã cài v1): token cũ không dùng lại.
        assertThrows(RecordStoreException.class,
                () -> f.service.install(admin, "sales", options(true),
                        preview.previewToken()));
        assertTrue(f.auditActions.contains("template.preview"));
        assertTrue(f.auditActions.contains("template.install"));
    }

    @Test
    void missingDependencyBlocksEvenWhenOptedOut() {
        Fixture f = new Fixture(List.of(
                pkg("sales", 1,
                        new TemplatePackage.Dependency("erp", 1)),
                pkg("erp", 1)));
        TemplateInstallPreview preview =
                f.service.preview(admin, "sales", options(false));
        assertFalse(preview.installable());
        TemplateInstallResult result = f.service.install(admin,
                "sales", options(false), preview.previewToken());
        assertEquals(TemplateInstallResult.Status.BLOCKED,
                result.status());
        assertEquals(0, f.executor.installs);
    }

    @Test
    void transitiveMinVersionBlocks() {
        // sales -> erp>=1, erp -> core>=3 nhưng catalog core v2.
        Fixture f = new Fixture(List.of(
                pkg("sales", 1,
                        new TemplatePackage.Dependency("erp", 1)),
                pkg("erp", 1,
                        new TemplatePackage.Dependency("core", 3)),
                pkg("core", 2)));
        TemplateInstallPreview preview =
                f.service.preview(admin, "sales", options(true));
        assertFalse(preview.installable());
        assertTrue(preview.items().stream().anyMatch(item ->
                item.key().equals("core")
                        && item.detail().contains("tối thiểu v3")));
    }

    @Test
    void downgradeIsBlocked() {
        Fixture f = new Fixture(List.of(pkg("sales", 2)));
        f.repo.seed("sales", 5, "", "INSTALLED");
        TemplateInstallPreview preview =
                f.service.preview(admin, "sales", options(true));
        assertFalse(preview.installable());
        assertTrue(preview.warnings().stream()
                .anyMatch(w -> w.equals("DOWNGRADE_BLOCKED")));
    }

    @Test
    void rbacPermissionAllowsAndExplicitDenyBeatsLegacy() {
        Fixture f = new Fixture(List.of(pkg("sales", 1)));
        ActorContext permissionOnly = actor("perm-1");
        f.rbacAllow.add(MarketplacePermissions.VIEW);
        f.rbacAllow.add(MarketplacePermissions.PREVIEW);
        f.rbacAllow.add(MarketplacePermissions.INSTALL);
        assertEquals(1, f.service.list(permissionOnly).size());
        TemplateInstallPreview preview = f.service.preview(
                permissionOnly, "sales", options(true));
        assertEquals(TemplateInstallResult.Status.INSTALLED,
                f.service.install(permissionOnly, "sales",
                        options(true), preview.previewToken())
                        .status());

        // Deny tường minh thắng cả group admin legacy + audit deny.
        f.rbacDeny.add(MarketplacePermissions.INSTALL);
        RecordStoreException denied = assertThrows(
                RecordStoreException.class,
                () -> f.service.install(admin, "sales", options(true),
                        preview.previewToken()));
        assertEquals(TemplateErrorCodes.FORBIDDEN,
                denied.errorCode());
        assertTrue(f.auditOutcomes.contains("DENIED"));

        // Staff không quyền: catalog fail-closed.
        f.rbacAllow.clear();
        assertThrows(RecordStoreException.class,
                () -> f.service.list(staff));
    }

    @Test
    void finishFalseIsPartialNotSuccess() {
        Fixture f = new Fixture(List.of(pkg("sales", 1)));
        f.repo.finishResult = false;
        TemplateInstallPreview preview =
                f.service.preview(admin, "sales", options(true));
        TemplateInstallResult result = f.service.install(admin,
                "sales", options(true), preview.previewToken());
        assertEquals(TemplateInstallResult.Status.PARTIAL,
                result.status());
    }

    @Test
    void rollbackOnlyWithPreviousAndReportsTargetVersion() {
        Fixture f = new Fixture(List.of(pkg("sales", 2)));
        f.repo.seed("sales", 2, "", "INSTALLED");
        TemplateInstallResult blocked =
                f.service.rollback(admin, "sales", options(true));
        assertEquals(TemplateInstallResult.Status.BLOCKED,
                blocked.status());
        assertFalse(f.service.list(admin).get(0)
                .rollbackAvailable());

        f.ledgerItems.add(new TemplateItemLedgerRepository.ItemRecord(
                "tenant-a", "sales", "", "MODEL", "m1", 2, "h2",
                "{}", "h1", "{}", 1, Instant.now()));
        RecordTemplateSummary summary = f.service.list(admin).get(0);
        assertTrue(summary.rollbackAvailable());
        assertEquals(1, summary.rollbackVersion());

        TemplateInstallResult rolled =
                f.service.rollback(admin, "sales", options(true));
        assertEquals(TemplateInstallResult.Status.ROLLED_BACK,
                rolled.status());
        assertEquals(1, rolled.version());
        assertEquals(1, f.service.list(admin).get(0)
                .installedVersion());
    }

    @Test
    void rbacErrorFailsClosedEvenForLegacyAdmin() {
        Fixture f = new Fixture(List.of(pkg("sales", 1)));
        f.rbacFails = true;
        // Admin legacy không cứu được khi RBAC decide lỗi: deny
        // tường minh có thể đang tồn tại mà không đọc được.
        assertThrows(RecordStoreException.class,
                () -> f.service.list(admin));
        assertThrows(RecordStoreException.class,
                () -> f.service.preview(admin, "sales",
                        options(true)));
    }

    @Test
    void auditFailureBlocksPreviewAndInstallBeforeEffect() {
        Fixture f = new Fixture(List.of(pkg("sales", 1)));
        f.auditFails = true;
        assertThrows(RecordStoreException.class,
                () -> f.service.preview(admin, "sales",
                        options(true)));
        f.auditFails = false;
        TemplateInstallPreview preview =
                f.service.preview(admin, "sales", options(true));
        f.auditFails = true;
        assertThrows(RecordStoreException.class,
                () -> f.service.install(admin, "sales",
                        options(true), preview.previewToken()));
        assertEquals(0, f.executor.installs);
    }

    @Test
    void inProgressClaimIsAudited() {
        Fixture f = new Fixture(List.of(pkg("sales", 1)));
        TemplateInstallPreview preview =
                f.service.preview(admin, "sales", options(true));
        f.repo.seed("sales", 1, "", "IN_PROGRESS");
        TemplateInstallResult result = f.service.install(admin,
                "sales", options(true), preview.previewToken());
        assertEquals(TemplateInstallResult.Status.IN_PROGRESS,
                result.status());
        assertTrue(f.auditOutcomes.contains("FAILURE"));
    }

    @Test
    void rollForwardIsHiddenAndBlocked() {
        Fixture f = new Fixture(List.of(pkg("sales", 2)));
        f.repo.seed("sales", 1, "", "INSTALLED");
        f.ledgerItems.add(new TemplateItemLedgerRepository.ItemRecord(
                "tenant-a", "sales", "", "MODEL", "m1", 1, "h1",
                "{}", "h2", "{}", 2, Instant.now()));
        assertFalse(f.service.list(admin).get(0)
                .rollbackAvailable());
        TemplateInstallResult result =
                f.service.rollback(admin, "sales", options(true));
        assertEquals(TemplateInstallResult.Status.BLOCKED,
                result.status());
    }

    @Test
    void rollbackPreviewReportsTargetVersion() {
        Fixture f = new Fixture(List.of(pkg("sales", 2)));
        f.repo.seed("sales", 2, "", "INSTALLED");
        f.ledgerItems.add(new TemplateItemLedgerRepository.ItemRecord(
                "tenant-a", "sales", "", "MODEL", "m1", 2, "h2",
                "{}", "h1", "{}", 1, Instant.now()));
        TemplateInstallPreview preview = f.service.rollbackPreview(
                admin, "sales", options(true));
        assertTrue(preview.installable());
        assertEquals(1, preview.version());
        assertTrue(f.auditActions.contains(
                "template.rollback.preview"));
    }

    @Test
    void cloneInstallDoesNotPretendBaseInstalled() {
        Fixture f = new Fixture(List.of(pkg("sales", 1)));
        f.repo.seed("sales", 1, "_v2", "INSTALLED");
        RecordTemplateSummary summary = f.service.list(admin).get(0);
        assertEquals(null, summary.installedVersion());
        assertEquals(List.of("_v2"),
                summary.installedCloneSuffixes());
    }

    // ---- Fixture ----

    private final class Fixture {
        final FakeExecutor executor = new FakeExecutor();
        final FakeRepo repo = new FakeRepo();
        final List<TemplateItemLedgerRepository.ItemRecord>
                ledgerItems = new ArrayList<>();
        final List<String> auditActions = new ArrayList<>();
        final List<String> auditOutcomes = new ArrayList<>();
        final Set<String> rbacAllow = new java.util.HashSet<>();
        final Set<String> rbacDeny = new java.util.HashSet<>();
        boolean rbacFails;
        boolean auditFails;
        final RecordTemplateService service;

        Fixture(List<TemplatePackage> packages) {
            service = new RecordTemplateService(
                    new TemplatePackageRepository() {
                        @Override
                        public List<TemplatePackage> list() {
                            return packages;
                        }

                        @Override
                        public Optional<TemplatePackage> find(
                                String key) {
                            return packages.stream()
                                    .filter(p -> p.templateKey()
                                            .equals(key))
                                    .findFirst();
                        }
                    }, executor, provider(repo));
            service.setLedger(new TemplateItemLedgerRepository() {
                @Override
                public Optional<ItemRecord> find(String t, String k,
                                                 String s,
                                                 String kind,
                                                 String item) {
                    return Optional.empty();
                }

                @Override
                public List<ItemRecord> list(String t, String k,
                                             String s) {
                    return ledgerItems.stream()
                            .filter(i -> i.templateKey().equals(k)
                                    && i.cloneSuffix().equals(s))
                            .toList();
                }

                @Override
                public void record(String t, String k, String s,
                                   String kind, String item,
                                   int version, String hash,
                                   String json, Instant now) {
                }
            });
            service.setAuditTrail((AuditTrail) Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[] {AuditTrail.class},
                    (proxy, method, args) -> {
                        if (method.getName().equals("record")
                                && args != null && args.length == 1
                                && args[0] instanceof
                                        AuditTrail.AuditEvent event) {
                            if (auditFails) {
                                throw new IllegalStateException(
                                        "audit down");
                            }
                            auditActions.add(event.action());
                            auditOutcomes.add(event.outcome());
                            return 1L;
                        }
                        return null;
                    }));
            service.setRbacAccess(new RbacAccess() {
                @Override
                public List<RbacModels.PermissionDef> permissions() {
                    return List.of();
                }

                @Override
                public RbacModels.Decision decide(String tenant,
                                                  String user,
                                                  Set<String> groups,
                                                  String permission,
                                                  List<RbacModels.Scope>
                                                          scope) {
                    if (rbacFails) {
                        throw new IllegalStateException("rbac down");
                    }
                    if (rbacDeny.contains(permission)) {
                        return new RbacModels.Decision(false,
                                permission, "deny", null, permission,
                                RbacModels.EFFECT_DENY, null, 0,
                                List.of());
                    }
                    boolean allowed = rbacAllow.contains(permission);
                    return new RbacModels.Decision(allowed, permission,
                            allowed ? "allow" : "no-grant", null,
                            allowed ? permission : null,
                            allowed ? RbacModels.EFFECT_ALLOW : null,
                            null, 0, List.of());
                }

                @Override
                public RbacModels.ShadowResult shadowCompare(
                        String tenant, String user,
                        Set<String> groups, String permission,
                        List<RbacModels.Scope> scope,
                        boolean legacyAllowed) {
                    return null;
                }

                @Override
                public void recordDecision(String tenant, String user,
                                           String permission,
                                           boolean legacyAllowed,
                                           boolean rbacAllowed,
                                           String reason) {
                }
            });
        }
    }

    private static final class FakeExecutor
            extends TemplateInstallExecutor {
        int installs;

        FakeExecutor() {
            super(null, null, null, null);
        }

        @Override
        public TemplateInstallPreview preview(ActorContext actor,
                                              TemplatePackage pkg,
                                              InstallOptions options) {
            return new TemplateInstallPreview(pkg.templateKey(),
                    pkg.version(), options.suffix(), true,
                    List.of(new TemplateInstallPreview.Item(
                            TemplateInstallPreview.ItemKind.TYPE,
                            "thing",
                            TemplateInstallPreview.ItemAction.CREATE,
                            "")),
                    0, List.of());
        }

        @Override
        public TemplateInstallResult install(ActorContext actor,
                                             TemplatePackage pkg,
                                             InstallOptions options) {
            installs++;
            return new TemplateInstallResult(pkg.templateKey(),
                    pkg.version(), options.suffix(),
                    TemplateInstallResult.Status.INSTALLED, List.of(),
                    actor.userId(), Instant.now());
        }

        @Override
        public TemplateInstallPreview previewRollback(
                ActorContext actor, TemplatePackage pkg,
                InstallOptions options) {
            return new TemplateInstallPreview(pkg.templateKey(),
                    pkg.version(), options.suffix(), true,
                    List.of(new TemplateInstallPreview.Item(
                            TemplateInstallPreview.ItemKind.MODEL,
                            "m1",
                            TemplateInstallPreview.ItemAction.UPGRADE,
                            "Quay về bản gói v1")),
                    0, List.of());
        }

        @Override
        public TemplateInstallResult rollback(ActorContext actor,
                                              TemplatePackage pkg,
                                              InstallOptions options) {
            return new TemplateInstallResult(pkg.templateKey(),
                    pkg.version(), options.suffix(),
                    TemplateInstallResult.Status.ROLLED_BACK,
                    List.of(), actor.userId(), Instant.now());
        }
    }

    private static final class FakeRepo
            implements TemplateInstallRepository {
        final Map<String, InstallRecord> rows = new HashMap<>();
        boolean finishResult = true;

        void seed(String key, int version, String suffix,
                  String status) {
            rows.put(key + "|" + suffix, new InstallRecord(
                    "tenant-a", key, version, suffix, status, null,
                    "admin-1", Instant.now(), "[]"));
        }

        @Override
        public Optional<InstallRecord> find(String tenant, String key,
                                            int version,
                                            String suffix) {
            return Optional.ofNullable(rows.get(key + "|" + suffix));
        }

        @Override
        public List<InstallRecord> list(String tenant) {
            return new ArrayList<>(rows.values());
        }

        @Override
        public boolean claim(String tenant, String key, int version,
                             String suffix, String token,
                             String actor, Instant now,
                             Instant staleBefore) {
            InstallRecord current = rows.get(key + "|" + suffix);
            if (current != null
                    && "IN_PROGRESS".equals(current.status())
                    && current.updatedAt().isAfter(staleBefore)) {
                return false;
            }
            rows.put(key + "|" + suffix, new InstallRecord(tenant,
                    key, current == null ? version : current.version(),
                    suffix, "IN_PROGRESS", token, actor, now, "[]"));
            return true;
        }

        @Override
        public boolean finish(String tenant, String key, int version,
                              String suffix, String token,
                              TemplateInstallResult result,
                              String steps, Instant now) {
            if (!finishResult) {
                return false;
            }
            InstallRecord current = rows.get(key + "|" + suffix);
            if (current == null
                    || !token.equals(current.claimToken())) {
                return false;
            }
            rows.put(key + "|" + suffix, new InstallRecord(tenant,
                    key, result.version(), suffix,
                    result.status().name(), token,
                    result.installedBy(), now, steps));
            return true;
        }
    }

    private static <T> ObjectProvider<T> provider(T bean) {
        return new ObjectProvider<>() {
            @Override
            public T getObject(Object... args) {
                return bean;
            }

            @Override
            public T getIfAvailable() {
                return bean;
            }

            @Override
            public T getIfUnique() {
                return bean;
            }

            @Override
            public T getObject() {
                return bean;
            }

            @Override
            public Iterator<T> iterator() {
                return List.of(bean).iterator();
            }
        };
    }
}
