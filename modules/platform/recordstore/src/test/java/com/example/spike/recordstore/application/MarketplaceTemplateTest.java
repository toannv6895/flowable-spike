package com.example.spike.recordstore.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.example.spike.recordstore.api.TemplateContentHash;
import com.example.spike.recordmodel.api.RecordDefinitionService;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.TemplateAppPublisher;
import com.example.spike.recordstore.api.TemplateInstallPreview;
import com.example.spike.recordstore.api.TemplateInstallResult;
import com.example.spike.recordstore.api.TemplateModelPublisher;

/**
 * Marketplace/application template: hợp đồng gói mẫu, reject
 * secret/menu lạ, nâng cấp hạng mục chưa tuỳ biến, giữ nguyên
 * phần đã tuỳ biến, rollback và cloneSuffix.
 */
class MarketplaceTemplateTest {

    private final ActorContext admin = new ActorContext("tenant-a",
            "admin-1", Set.of("admin"), ActorContext.Source.API);

    private Map<String, String> packageFiles(String key)
            throws Exception {
        Map<String, String> files = new HashMap<>();
        for (String file : List.of(TemplatePackageLoader.MANIFEST,
                TemplatePackageLoader.TYPES,
                TemplatePackageLoader.ACTIONS,
                TemplatePackageLoader.GRANTS,
                TemplatePackageLoader.SURFACE_ACCESS,
                TemplatePackageLoader.APPROVALS,
                TemplatePackageLoader.DEFINITIONS,
                TemplatePackageLoader.REPORTS,
                TemplatePackageLoader.PRINT_TEMPLATES,
                TemplatePackageLoader.SAMPLE,
                TemplatePackageLoader.APP,
                TemplatePackageLoader.PERSONAS,
                TemplatePackageLoader.MODELS)) {
            try (InputStream in = getClass().getResourceAsStream(
                    "/record-templates/" + key + "/" + file)) {
                if (in != null) {
                    files.put(file, new String(in.readAllBytes(),
                            StandardCharsets.UTF_8));
                }
            }
        }
        return files;
    }

    @Test
    void salesReceivablesPackageLoadsAsApplication() throws Exception {
        TemplatePackage pkg = new TemplatePackageLoader()
                .load(packageFiles("sales-receivables"));
        assertTrue(pkg.isApplication());
        assertEquals(List.of(new TemplatePackage.Dependency("erp", 1)),
                pkg.dependsOn());
        assertEquals(13, pkg.models().size());
        assertEquals(4, pkg.personas().size());
        assertFalse(pkg.appShell().isEmpty());
        assertEquals("salesReceivablesApp",
                pkg.workspaceApp().appKey());
        var summary = pkg.summary();
        assertEquals("application", summary.kind());
        assertEquals(13, summary.modelCount());
        assertEquals(4, summary.personaCount());
        assertTrue(summary.menuCount() >= 3);
    }

    @Test
    void loaderRejectsSecretMenuTargetAndUnknownModel()
            throws Exception {
        Map<String, String> files = packageFiles("sales-receivables");
        String models = files.get(TemplatePackageLoader.MODELS);
        files.put(TemplatePackageLoader.MODELS, models.replace(
                "\"secretRef\": \"\"", "\"apiKey\": \"raw-value\""));
        assertLoadFails(files);

        files = packageFiles("sales-receivables");
        files.put(TemplatePackageLoader.APP, files
                .get(TemplatePackageLoader.APP)
                .replace("\"pageKey\": \"arOverviewPage\"",
                        "\"targetKind\": \"report\", "
                                + "\"targetKey\": \"x\""));
        assertLoadFails(files);

        files = packageFiles("sales-receivables");
        files.put(TemplatePackageLoader.MODELS, files
                .get(TemplatePackageLoader.MODELS)
                .replace("\"modelType\": \"sla\"",
                        "\"modelType\": \"unknownKind\""));
        assertLoadFails(files);
    }

    private void assertLoadFails(Map<String, String> files) {
        Map<String, String> copy = new HashMap<>(files);
        assertThrows(RuntimeException.class,
                () -> new TemplatePackageLoader().load(copy));
    }

    @Test
    void loaderRejectsBadSystemValueSource() throws Exception {
        Map<String, String> files = packageFiles("sales-receivables");
        files.put(TemplatePackageLoader.DEFINITIONS, files
                .get(TemplatePackageLoader.DEFINITIONS)
                .replace("\"source\": \"currentUser\"",
                        "\"source\": \"database\""));
        assertLoadFails(files);
    }

    // --- executor upgrade/conflict/rollback với cổng giả ---

    static final class FakeModels implements TemplateModelPublisher {
        final Map<String, String> store = new HashMap<>();

        @Override
        public State state(String tenantId, Model model) {
            String current = store.get(model.key());
            if (current == null) return State.CREATE;
            return current.equals(model.definitionJson())
                    ? State.ALREADY_INSTALLED : State.CONFLICT;
        }

        @Override
        public String currentHash(String tenantId, Model model) {
            String current = store.get(model.key());
            return current == null ? null
                    : TemplateContentHash.of(current);
        }

        @Override
        public String hashOf(String definitionJson) {
            return TemplateContentHash.of(definitionJson);
        }

        @Override
        public State publish(String tenantId, String actor, Model model,
                             boolean upgrade) {
            State state = state(tenantId, model);
            if (state == State.CONFLICT && !upgrade) return state;
            store.put(model.key(), model.definitionJson());
            return state == State.ALREADY_INSTALLED ? state
                    : State.CREATE;
        }
    }

    static final class FakeApps implements TemplateAppPublisher {
        String current;

        @Override
        public State state(String tenantId, AppShell app) {
            if (current == null) return State.CREATE;
            return current.equals(content(app))
                    ? State.ALREADY_INSTALLED : State.CONFLICT;
        }

        @Override
        public String currentHash(String tenantId, AppShell shell) {
            return current == null ? null
                    : TemplateContentHash.of(current);
        }

        @Override
        public String hashOf(String contentJson) {
            return TemplateContentHash.of(contentJson);
        }

        @Override
        public State publish(String tenantId, String actor, AppShell app,
                             boolean upgrade) {
            State state = state(tenantId, app);
            if (state == State.CONFLICT && !upgrade) return state;
            current = content(app);
            return state == State.ALREADY_INSTALLED ? state
                    : State.CREATE;
        }

        static String content(AppShell app) {
            return content(app.appShellJson(), app.personasJson());
        }

        static String content(String appShellJson,
                              String personasJson) {
            return "{\"appShell\":" + appShellJson
                    + ",\"personas\":" + personasJson + "}";
        }
    }

    static final class MemoryLedger
            implements TemplateItemLedgerRepository {
        final Map<String, ItemRecord> rows = new HashMap<>();

        private String id(String t, String k, String s, String kind,
                          String item) {
            return String.join("|", t, k, s, kind, item);
        }

        @Override
        public Optional<ItemRecord> find(String tenantId,
                                         String templateKey,
                                         String cloneSuffix,
                                         String kind, String itemKey) {
            return Optional.ofNullable(rows.get(id(tenantId,
                    templateKey, cloneSuffix, kind, itemKey)));
        }

        @Override
        public List<ItemRecord> list(String tenantId,
                                     String templateKey,
                                     String cloneSuffix) {
            return rows.values().stream()
                    .filter(r -> r.tenantId().equals(tenantId)
                            && r.templateKey().equals(templateKey)
                            && r.cloneSuffix().equals(cloneSuffix))
                    .toList();
        }

        @Override
        public void record(String tenantId, String templateKey,
                           String cloneSuffix, String kind,
                           String itemKey, int packageVersion,
                           String contentHash, String contentJson,
                           Instant now) {
            String id = id(tenantId, templateKey, cloneSuffix, kind,
                    itemKey);
            ItemRecord old = rows.get(id);
            boolean changed = old != null
                    && !old.contentHash().equals(contentHash);
            String previousHash = changed ? old.contentHash()
                    : old == null ? null : old.previousHash();
            String previousJson = changed ? old.contentJson()
                    : old == null ? null : old.previousJson();
            Integer previousVersion = changed
                    ? Integer.valueOf(old.packageVersion())
                    : old == null ? null : old.previousVersion();
            rows.put(id, new ItemRecord(tenantId, templateKey,
                    cloneSuffix, kind, itemKey, packageVersion,
                    contentHash, contentJson, previousHash,
                    previousJson, previousVersion, now));
        }
    }

    private static <T> ObjectProvider<T> provider(T value) {
        return new ObjectProvider<>() {
            @Override
            public T getObject(Object... args) {
                return value;
            }

            @Override
            public T getIfAvailable() {
                return value;
            }

            @Override
            public T getIfUnique() {
                return value;
            }

            @Override
            public T getObject() {
                return value;
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type) {
        return (T) Proxy.newProxyInstance(
                MarketplaceTemplateTest.class.getClassLoader(),
                new Class<?>[] {type}, (p, method, args) -> {
                    if (method.getReturnType() == Optional.class) {
                        return Optional.empty();
                    }
                    if (method.getReturnType() == boolean.class) {
                        return false;
                    }
                    if (method.getReturnType() == List.class) {
                        return List.of();
                    }
                    return null;
                });
    }

    private TemplatePackage appPackage(int version, String modelName,
                                       String menuLabel) {
        Map<String, Object> appShell = Map.of(
                "landingPageKey", "homePage",
                "access", Map.of("mode", "restricted",
                        "groups", List.of("sales"),
                        "personas", List.of("salesRep")),
                "placeholders", List.of(Map.of(
                        "key", "detail",
                        "labels", Map.of("vi", "Chi tiết", "en",
                                "Detail"),
                        "fallbackPageKey", "homePage",
                        "bindings", List.of(Map.of(
                                "personas", List.of("salesRep"),
                                "groups", List.of(),
                                "pageKey", "homePage")))),
                "menu", List.of(Map.of(
                        "id", "home", "type", "menu",
                        "labels", Map.of("vi", menuLabel, "en",
                                "Home"),
                        "children", List.of(Map.of(
                                "id", "homeItem", "type", "item",
                                "labels", Map.of("vi", menuLabel,
                                        "en", "Home"),
                                "pageKey", "homePage")))));
        return new TemplatePackage("demo-app", version,
                Map.of("vi", "Demo", "en", "Demo"),
                Map.of("vi", "", "en", ""),
                Map.of("vi", "Demo", "en", "Demo"),
                new TemplatePackage.WorkspaceApp("demoWs",
                        Map.of("vi", "Demo", "en", "Demo"), "demoApp",
                        Map.of("vi", "Demo", "en", "Demo")),
                List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(),
                List.of(new TemplatePackage.ScreenDefinition(
                        "homePage", "page",
                        Map.of("vi", "Trang chủ", "en", "Home"),
                        Map.of("key", "homePage", "modelType", "page",
                                "components", List.of()))),
                List.of(), List.of(),
                TemplatePackage.KIND_APPLICATION, List.of(), appShell,
                List.of(new TemplatePackage.Persona("salesRep",
                        Map.of("vi", "Bán hàng", "en", "Sales"),
                        List.of("sales"), List.of())),
                List.of(new TemplatePackage.ModelDefinition("sla",
                        "demoSla", Map.of("vi", "SLA", "en", "SLA"),
                        Map.of("key", "demoSla", "name", modelName))));
    }

    private TemplateInstallExecutor executor(FakeModels models,
                                             FakeApps apps,
                                             MemoryLedger ledger) {
        return new TemplateInstallExecutor(
                proxy(RecordDefinitionService.class), null, null, null,
                null, null, null, null, provider(models),
                provider(apps), provider(ledger),
                proxy(RecordStore.class));
    }

    @Test
    void upgradeUncustomisedThenRollback() {
        FakeModels models = new FakeModels();
        FakeApps apps = new FakeApps();
        MemoryLedger ledger = new MemoryLedger();
        TemplateInstallExecutor executor = executor(models, apps,
                ledger);
        var options = new TemplateInstallExecutor.InstallOptions("",
                false);
        var v1 = executor.install(admin, appPackage(1, "SLA v1",
                "Trang chủ"), options);
        assertEquals(TemplateInstallResult.Status.INSTALLED,
                v1.status(), () -> "steps=" + v1.steps());
        // Cài lại đúng bản: idempotent.
        var again = executor.install(admin, appPackage(1, "SLA v1",
                "Trang chủ"), options);
        assertEquals(TemplateInstallResult.Status.ALREADY_INSTALLED,
                again.status());
        // Nâng cấp chưa tuỳ biến: model + app UPGRADE.
        var preview = executor.preview(admin,
                appPackage(2, "SLA v2", "Tổng quan"), options);
        assertTrue(preview.installable());
        assertTrue(preview.items().stream().anyMatch(i -> i.action()
                == TemplateInstallPreview.ItemAction.UPGRADE));
        var v2 = executor.install(admin, appPackage(2, "SLA v2",
                "Tổng quan"), options);
        assertEquals(TemplateInstallResult.Status.INSTALLED,
                v2.status());
        assertTrue(models.store.get("demoSla").contains("SLA v2"));
        // Rollback về v1.
        var rolled = executor.rollback(admin,
                appPackage(2, "SLA v2", "Tổng quan"), options);
        assertEquals(TemplateInstallResult.Status.ROLLED_BACK,
                rolled.status());
        assertTrue(models.store.get("demoSla").contains("SLA v1"));
        assertTrue(apps.current.contains("Trang chủ"));
    }

    @Test
    void customisedItemBlocksUpgradeAndIsPreserved() {
        FakeModels models = new FakeModels();
        FakeApps apps = new FakeApps();
        MemoryLedger ledger = new MemoryLedger();
        TemplateInstallExecutor executor = executor(models, apps,
                ledger);
        var options = new TemplateInstallExecutor.InstallOptions("",
                false);
        executor.install(admin, appPackage(1, "SLA v1", "Trang chủ"),
                options);
        // Tuỳ biến nhỏ sau cài.
        models.store.put("demoSla",
                "{\"key\":\"demoSla\",\"name\":\"SLA tuỳ biến\"}");
        var preview = executor.preview(admin,
                appPackage(2, "SLA v2", "Tổng quan"), options);
        assertFalse(preview.installable());
        var result = executor.install(admin,
                appPackage(2, "SLA v2", "Tổng quan"), options);
        assertEquals(TemplateInstallResult.Status.BLOCKED,
                result.status());
        assertTrue(models.store.get("demoSla").contains("tuỳ biến"));
    }

    @Test
    void cloneSuffixRenamesModelAndApp() {
        FakeModels models = new FakeModels();
        FakeApps apps = new FakeApps();
        MemoryLedger ledger = new MemoryLedger();
        TemplateInstallExecutor executor = executor(models, apps,
                ledger);
        var result = executor.install(admin,
                appPackage(1, "SLA v1", "Trang chủ"),
                new TemplateInstallExecutor.InstallOptions("_v2",
                        false));
        assertEquals(TemplateInstallResult.Status.INSTALLED,
                result.status());
        assertTrue(models.store.containsKey("demoSla_v2"));
        assertTrue(apps.current.contains("homePage_v2"));
        assertTrue(apps.current.contains("salesRep_v2"));
    }
}
