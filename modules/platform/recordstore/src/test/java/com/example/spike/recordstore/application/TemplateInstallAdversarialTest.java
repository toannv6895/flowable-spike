package com.example.spike.recordstore.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.example.spike.expression.api.ExpressionParser;
import com.example.spike.recordmodel.api.CompatibilityReport;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordDefinitionService;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataAccessPolicy;
import com.example.spike.recordstore.api.DataActionDefinition;
import com.example.spike.recordstore.api.DataActionExecutor;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.FieldAccess;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.recordstore.api.TemplateErrorCodes;
import com.example.spike.recordstore.api.TemplateInstallPreview;
import com.example.spike.recordstore.api.TemplateInstallResult;
import com.example.spike.recordstore.api.TemplateScreenPublisher;

/**
 * QA đối kháng template GĐ6 (§8.4 + phần §8.1 thuộc bề mặt
 * template): cài hai lần, trùng mã không ghi đè, nhân bản mã, lỗi
 * giữa chừng chạy lại, tenant A không chạm tenant B, hợp nhất
 * chính sách không nuốt grant cũ, draft chính sách soạn dở chặn
 * hợp nhất, designer không cài được, claim đua cài. Bề mặt
 * Excel/báo cáo/in/builder thuộc đội A/B/C — ma trận đầy đủ chạy
 * khi tích hợp, ở đây chỉ khẳng định phần đội D sở hữu.
 */
class TemplateInstallAdversarialTest {

    private FakeDefinitions definitions;
    private FakeActionRepo actionRepo;
    private FakePolicyRepo policyRepo;
    private FakeStore store;
    private TemplateInstallExecutor executor;
    private TemplatePackage leave;
    private TemplatePackage mini;

    private final ActorContext admin = actor("tenant-a", "admin-1",
            "admin");
    private final ActorContext designer = actor("tenant-a", "des-1",
            "designer");
    private final ActorContext staff = actor("tenant-a", "staff-1",
            "staff");

    private static ActorContext actor(String tenant, String user,
                                      String... groups) {
        return new ActorContext(tenant, user, Set.of(groups),
                ActorContext.Source.API);
    }

    @BeforeEach
    void setup() throws Exception {
        definitions = new FakeDefinitions();
        actionRepo = new FakeActionRepo();
        policyRepo = new FakePolicyRepo();
        store = new FakeStore(definitions);
        DataActionDefinitionService actionService =
                new DataActionDefinitionService(actionRepo,
                        proxy(DataActionExecutor.class), store.proxy(),
                        provider(new com.example.spike.expression.application.DefaultExpressionEngine()));
        DataAccessPolicyService policyService =
                new DataAccessPolicyService(policyRepo,
                        (tenant, key) -> definitions
                                .published(tenant, key).orElse(null));
        executor = new TemplateInstallExecutor(definitions,
                actionService, provider(policyService), store.proxy());
        leave = loadPackage("leave-request");
        mini = loadPackage("mini-management");
    }

    private TemplatePackage loadPackage(String key) throws Exception {
        Map<String, String> files = new HashMap<>();
        for (String file : List.of(TemplatePackageLoader.MANIFEST,
                TemplatePackageLoader.TYPES,
                TemplatePackageLoader.ACTIONS,
                TemplatePackageLoader.GRANTS,
                TemplatePackageLoader.REPORTS,
                TemplatePackageLoader.PRINT_TEMPLATES,
                TemplatePackageLoader.SAMPLE)) {
            try (InputStream in = getClass().getResourceAsStream(
                    "/record-templates/" + key + "/" + file)) {
                if (in != null) {
                    files.put(file, new String(in.readAllBytes(),
                            StandardCharsets.UTF_8));
                }
            }
        }
        return new TemplatePackageLoader().load(files);
    }

    /** Gói kèm definitions.json (Biểu mẫu/Trang mẫu của gói). */
    private TemplatePackage loadPackageWithScreens(String key)
            throws Exception {
        Map<String, String> files = new HashMap<>();
        for (String file : List.of(TemplatePackageLoader.MANIFEST,
                TemplatePackageLoader.TYPES,
                TemplatePackageLoader.ACTIONS,
                TemplatePackageLoader.GRANTS,
                TemplatePackageLoader.REPORTS,
                TemplatePackageLoader.PRINT_TEMPLATES,
                TemplatePackageLoader.SAMPLE,
                TemplatePackageLoader.DEFINITIONS)) {
            try (InputStream in = getClass().getResourceAsStream(
                    "/record-templates/" + key + "/" + file)) {
                if (in != null) {
                    files.put(file, new String(in.readAllBytes(),
                            StandardCharsets.UTF_8));
                }
            }
        }
        return new TemplatePackageLoader().load(files);
    }

    private TemplateInstallExecutor executorWithScreens(
            TemplateScreenPublisher publisher) {
        DataActionDefinitionService actionService =
                new DataActionDefinitionService(actionRepo,
                        proxy(DataActionExecutor.class), store.proxy(),
                        provider(new com.example.spike.expression
                                .application
                                .DefaultExpressionEngine()));
        DataAccessPolicyService policyService =
                new DataAccessPolicyService(policyRepo,
                        (tenant, key) -> definitions
                                .published(tenant, key).orElse(null));
        return new TemplateInstallExecutor(definitions,
                actionService, provider(policyService),
                provider(publisher), store.proxy());
    }

    private TemplateInstallExecutor.InstallOptions options(
            String suffix) {
        return new TemplateInstallExecutor.InstallOptions(suffix, true);
    }

    @Test
    void loaderLoadsBothPackagesBusinessBlind() {
        assertEquals(2, leave.types().size());
        assertEquals(4, mini.types().size());
        // Loại đích tham chiếu/dòng con đứng trước loại trỏ tới.
        List<String> miniKeys = mini.types().stream()
                .map(RecordTypeDefinition::typeKey).toList();
        assertTrue(miniKeys.indexOf("catalog_item")
                < miniKeys.indexOf("document_line"));
        assertTrue(miniKeys.indexOf("document_line")
                < miniKeys.indexOf("document"));
        assertEquals(2, leave.actions().size());
        assertTrue(leave.types().get(0).safeFields().stream()
                .anyMatch(f -> f.movement() != null),
                "movement phai song qua loader: " + leave.types().get(0).safeFields());
        assertFalse(leave.grants().isEmpty());
    }

    @Test
    void installTwiceIsIdempotent() {
        TemplateInstallResult first = executor.install(admin, leave,
                options(""));
        assertEquals(TemplateInstallResult.Status.INSTALLED,
                first.status(), first.steps().toString());
        int publishes = definitions.publishCount;
        int actionPublishes = actionRepo.publishCount;
        int policyPublishes = policyRepo.publishCount;

        TemplateInstallResult second = executor.install(admin, leave,
                options(""));
        assertEquals(TemplateInstallResult.Status.ALREADY_INSTALLED,
                second.status(), second.steps().toString());
        assertEquals(publishes, definitions.publishCount);
        assertEquals(actionPublishes, actionRepo.publishCount);
        assertEquals(policyPublishes, policyRepo.publishCount);
        // Dữ liệu mẫu replay theo clientId, không nhân đôi.
        assertEquals(2, store.created.size());
    }

    @Test
    void previewDoesNotWriteAndShowsConflict() {
        definitions.seedPublished("tenant-a", new RecordTypeDefinition(
                "tenant-a", "employee", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                List.of(new FieldDef("code", "string", FieldKind.SCALAR,
                        true, false, false, false, false, null, null,
                        null, null, null, null, null, null, Map.of(),
                        null, true, false, null, null)),
                List.of(), "ACTIVE", "hash", Map.of(), List.of()));
        TemplateInstallPreview preview = executor.preview(admin, leave,
                options(""));
        assertFalse(preview.installable());
        assertTrue(preview.items().stream().anyMatch(i -> i.action()
                == TemplateInstallPreview.ItemAction.CONFLICT
                && i.key().equals("employee")));
        assertEquals(0, definitions.publishCount);
        assertTrue(store.created.isEmpty());
    }

    @Test
    void conflictBlocksWholeInstallWithoutOverwrite() {
        definitions.seedPublished("tenant-a", new RecordTypeDefinition(
                "tenant-a", "employee", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                List.of(), List.of(), "ACTIVE", "hash", Map.of(),
                List.of()));
        TemplateInstallResult result = executor.install(admin, leave,
                options(""));
        assertEquals(TemplateInstallResult.Status.BLOCKED,
                result.status());
        // Không ghi đè, cũng không cài dở phần còn lại.
        assertEquals(0, definitions.publishCount);
        assertTrue(definitions.published("tenant-a", "leave_request")
                .isEmpty());
        assertTrue(store.created.isEmpty());
    }

    @Test
    void cloneSuffixInstallsRenamedCopy() {
        executor.install(admin, leave, options(""));
        TemplateInstallResult cloned = executor.install(admin, leave,
                options("_v2"));
        assertEquals(TemplateInstallResult.Status.INSTALLED,
                cloned.status(), cloned.steps().toString());
        assertTrue(definitions.published("tenant-a", "employee_v2")
                .isPresent());
        assertTrue(definitions.published("tenant-a", "leave_request_v2")
                .isPresent());
        // Grant + hành động nhân bản trỏ đúng mã mới.
        assertTrue(policyRepo.publishedGrants.stream()
                .anyMatch(g -> g.typeKey().equals("employee_v2")));
        assertTrue(actionRepo.published.containsKey(
                "tenant-a|approve_leave_v2"));
    }

    @Test
    void screenDefinitionsPublishOnInstallAndReinstallIsNoop()
            throws Exception {
        TemplatePackage miniScreens =
                loadPackageWithScreens("mini-management");
        assertEquals(4, miniScreens.screens().size());
        assertEquals(4, miniScreens.summary().screenCount());
        FakeScreenPublisher publisher = new FakeScreenPublisher();
        TemplateInstallExecutor withScreens =
                executorWithScreens(publisher);
        TemplateInstallPreview preview = withScreens.preview(admin,
                miniScreens, options(""));
        assertEquals(2, preview.items().stream()
                .filter(i -> i.kind()
                        == TemplateInstallPreview.ItemKind.PAGE)
                .count());
        assertEquals(2, preview.items().stream()
                .filter(i -> i.kind()
                        == TemplateInstallPreview.ItemKind.FORM)
                .count());
        TemplateInstallResult result = withScreens.install(admin,
                miniScreens, options(""));
        assertEquals(TemplateInstallResult.Status.INSTALLED,
                result.status(), result.steps().toString());
        assertEquals(4, result.steps().stream()
                .filter(s -> s.kind().equals("FORM")
                        || s.kind().equals("PAGE"))
                .filter(s -> s.outcome()
                        == TemplateInstallResult.StepOutcome.CREATED)
                .count(), result.steps().toString());
        String page = publisher.screens
                .get("tenant-a|miniDocumentPage").schemaJson();
        // Bảng/nút duyệt/in/lịch sử thành element hiện có +
        // recordBinding, field giàu mang đủ: cột/tìm kiếm/chọn
        // dòng/trường chi tiết/limit/confirm/events, excelMode
        // trực tiếp trên bảng (không nút Excel riêng trong schema).
        assertTrue(page.contains("\"view\":\"list\""));
        assertTrue(page.contains("\"view\":\"action\""));
        assertTrue(page.contains(
                "\"actionKey\":\"approve_document\""));
        assertTrue(page.contains("\"view\":\"print\""));
        assertTrue(page.contains("\"view\":\"history\""));
        assertTrue(page.contains("\"excelMode\":\"both\""));
        assertFalse(page.contains("\"view\":\"excelExport\""));
        assertFalse(page.contains("\"view\":\"excelImport\""));
        assertFalse(page.contains("docTableExcelExport"));
        assertTrue(page.contains(
                "\"selectionVariable\":\"selectedDocumentId\""));
        assertTrue(page.contains("\"searchFields\""));
        assertTrue(page.contains("\"columns\""));
        assertTrue(page.contains("\"pageSize\":20"));
        assertTrue(page.contains("\"showTotal\":true"));
        assertTrue(page.contains("\"selectable\":\"single\""));
        assertTrue(page.contains("\"fields\""));
        assertTrue(page.contains("\"mode\":\"view\""));
        assertTrue(page.contains("\"limit\":50"));
        assertTrue(page.contains("\"confirm\""));
        assertTrue(page.contains("\"onRowSelect\""));
        assertTrue(page.contains("\"onActionDone\""));
        String form = publisher.screens
                .get("tenant-a|miniDocumentForm").schemaJson();
        assertTrue(form.contains("\"kind\":\"recordField\""));
        assertTrue(form.contains("^CT-[0-9]+$"));
        assertTrue(form.contains("\"refreshOn\""));
        assertTrue(form.contains("\"mode\":\"edit\""));
        String catalogForm = publisher.screens
                .get("tenant-a|miniCatalogItemForm").schemaJson();
        assertTrue(catalogForm.contains("\"inputs\""));
        assertTrue(catalogForm.contains("\"refreshOn\""));
        TemplateInstallResult again = withScreens.install(admin,
                miniScreens, options(""));
        assertEquals(
                TemplateInstallResult.Status.ALREADY_INSTALLED,
                again.status(), again.steps().toString());
    }

    @Test
    void screenConflictBlocksWholeInstall() throws Exception {
        TemplatePackage miniScreens =
                loadPackageWithScreens("mini-management");
        FakeScreenPublisher publisher = new FakeScreenPublisher();
        publisher.screens.put("tenant-a|miniDocumentPage",
                new TemplateScreenPublisher.Screen(
                        "miniDocumentPage", "page", Map.of(),
                        "{\"key\":\"miniDocumentPage\"}"));
        TemplateInstallResult result = executorWithScreens(publisher)
                .install(admin, miniScreens, options(""));
        assertEquals(TemplateInstallResult.Status.BLOCKED,
                result.status(), result.steps().toString());
        assertEquals(0, definitions.publishCount);
        assertTrue(store.created.isEmpty());
    }

    @Test
    void cloneSuffixRenamesScreensAndBindings() throws Exception {
        TemplatePackage miniScreens =
                loadPackageWithScreens("mini-management");
        FakeScreenPublisher publisher = new FakeScreenPublisher();
        TemplateInstallExecutor withScreens =
                executorWithScreens(publisher);
        withScreens.install(admin, miniScreens, options(""));
        TemplateInstallResult cloned = withScreens.install(admin,
                miniScreens, options("_v2"));
        assertEquals(TemplateInstallResult.Status.INSTALLED,
                cloned.status(), cloned.steps().toString());
        String page = publisher.screens
                .get("tenant-a|miniDocumentPage_v2").schemaJson();
        assertTrue(page.contains(
                "\"key\":\"miniDocumentPage_v2\""));
        assertTrue(page.contains("\"typeKey\":\"document_v2\""));
        assertTrue(page.contains(
                "\"actionKey\":\"approve_document_v2\""));
        // Báo cáo không nhân bản theo hành vi cũ: giữ mã gốc.
        String catalog = publisher.screens
                .get("tenant-a|miniCatalogPage_v2").schemaJson();
        assertTrue(catalog.contains(
                "\"reportKey\":\"document_total_by_region\""));
    }

    @Test
    void installTenantADoesNotTouchTenantB() {
        executor.install(admin, leave, options(""));
        ActorContext adminB = actor("tenant-b", "admin-1", "admin");
        TemplateInstallPreview previewB = executor.preview(adminB,
                leave, options(""));
        assertTrue(previewB.items().stream()
                .filter(i -> i.kind()
                        == TemplateInstallPreview.ItemKind.TYPE)
                .allMatch(i -> i.action()
                        == TemplateInstallPreview.ItemAction.CREATE));
        assertTrue(definitions.published("tenant-b", "employee")
                .isEmpty());
    }

    @Test
    void policyMergePreservesExistingGrants() {
        DataGrant existing = new DataGrant(DataGrant.SubjectKind.GROUP,
                "auditor", "employee", Set.of(Operation.READ), null,
                FieldAccess.READ, Map.of(), Set.of());
        // Loại employee phải tồn tại để validator chính sách qua;
        // cài trước rồi thêm grant ngoài, cài lại không được nuốt.
        executor.install(admin, leave, options(""));
        List<DataGrant> withExtra = new ArrayList<>(
                policyRepo.publishedGrants);
        withExtra.add(existing);
        policyRepo.seedPublished(withExtra);
        int publishes = policyRepo.publishCount;
        TemplateInstallResult again = executor.install(admin, leave,
                options(""));
        assertEquals(TemplateInstallResult.Status.ALREADY_INSTALLED,
                again.status(), again.steps().toString());
        assertEquals(publishes, policyRepo.publishCount);
        assertTrue(policyRepo.publishedGrants.contains(existing));
    }

    @Test
    void sampleFailureIsPartialAndRerunResumes() {
        store.failNextCreate.set(true);
        TemplateInstallResult first = executor.install(admin, leave,
                options(""));
        assertEquals(TemplateInstallResult.Status.PARTIAL,
                first.status(), first.steps().toString());
        TemplateInstallResult second = executor.install(admin, leave,
                options(""));
        assertEquals(TemplateInstallResult.Status.INSTALLED,
                second.status(), second.steps().toString());
        assertEquals(2, store.created.size());
    }

    @Test
    void serviceEnforcesRolesAndClaimRace() {
        RecordTemplateService service = new RecordTemplateService(
                new TemplatePackageRepository() {
                    @Override
                    public List<TemplatePackage> list() {
                        return List.of(leave);
                    }

                    @Override
                    public Optional<TemplatePackage> find(String key) {
                        return Optional.of(leave);
                    }
                }, executor, provider(new TemplateInstallRepository() {
                    @Override
                    public Optional<InstallRecord> find(String t,
                                                        String k,
                                                        int v,
                                                        String s) {
                        return Optional.empty();
                    }

                    @Override
                    public List<InstallRecord> list(String t) {
                        return List.of();
                    }

                    @Override
                    public boolean claim(String t, String k, int v,
                                         String s, String token,
                                         String actor, Instant now,
                                         Instant stale) {
                        return false;
                    }

                    @Override
                    public boolean finish(String t, String k, int v,
                                          String s, String token,
                                          TemplateInstallResult result,
                                          String steps, Instant now) {
                        return true;
                    }
                }));
        // Designer xem trước được, không cài được; staff không xem diff.
        service.preview(designer, "leave-request", options(""));
        RecordStoreException forbidden = assertThrows(
                RecordStoreException.class,
                () -> service.install(designer, "leave-request",
                        options("")));
        assertEquals(TemplateErrorCodes.FORBIDDEN,
                forbidden.errorCode());
        assertThrows(RecordStoreException.class,
                () -> service.preview(staff, "leave-request",
                        options("")));
        // Claim đang bị giữ: IN_PROGRESS, không ghi gì.
        TemplateInstallResult racing = service.install(admin,
                "leave-request", options(""));
        assertEquals(TemplateInstallResult.Status.IN_PROGRESS,
                racing.status());
        assertEquals(0, definitions.publishCount);
        // Hậu tố sai hình dạng bị chặn trước mọi ghi.
        assertThrows(RecordStoreException.class,
                () -> service.install(admin, "leave-request",
                        options("bad suffix!")));
    }

    // ---- Fakes ----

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

    private static ObjectProvider<ExpressionParser> emptyProvider() {
        return new ObjectProvider<>() {
            @Override
            public ExpressionParser getObject(Object... args) {
                return null;
            }

            @Override
            public ExpressionParser getIfAvailable() {
                return null;
            }

            @Override
            public ExpressionParser getIfUnique() {
                return null;
            }

            @Override
            public ExpressionParser getObject() {
                return null;
            }

            @Override
            public Iterator<ExpressionParser> iterator() {
                return List.<ExpressionParser>of().iterator();
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type) {
        return (T) java.lang.reflect.Proxy.newProxyInstance(
                TemplateInstallAdversarialTest.class.getClassLoader(),
                new Class<?>[] {type},
                (p, method, args) -> {
                    throw new UnsupportedOperationException(
                            method.getName());
                });
    }

    /** Cổng publish màn hình giả: cùng luật không ghi đè. */
    private static final class FakeScreenPublisher
            implements TemplateScreenPublisher {
        final Map<String, Screen> screens = new HashMap<>();

        @Override
        public State state(String tenantId, Screen screen) {
            Screen existing = screens.get(
                    tenantId + "|" + screen.key());
            if (existing == null) {
                return State.CREATE;
            }
            return existing.schemaJson().equals(screen.schemaJson())
                    ? State.ALREADY_INSTALLED : State.CONFLICT;
        }

        @Override
        public State publish(String tenantId, String actor,
                             Screen screen) {
            State current = state(tenantId, screen);
            if (current == State.CREATE) {
                screens.put(tenantId + "|" + screen.key(), screen);
            }
            return current;
        }
    }

    private static final class FakeDefinitions
            implements RecordDefinitionService {
        final Map<String, RecordTypeDefinition> drafts = new HashMap<>();
        final Map<String, RecordTypeDefinition> published =
                new HashMap<>();
        int publishCount;

        void seedPublished(String tenant,
                           RecordTypeDefinition definition) {
            published.put(tenant + "|" + definition.typeKey(),
                    definition);
        }

        @Override
        public RecordTypeDefinition saveDraft(String tenantId,
                                              String userId,
                                              RecordTypeDefinition draft) {
            drafts.put(tenantId + "|" + draft.typeKey(), draft);
            return draft;
        }

        @Override
        public Optional<RecordTypeDefinition> draft(String tenantId,
                                                    String typeKey) {
            return Optional.ofNullable(
                    drafts.get(tenantId + "|" + typeKey));
        }

        @Override
        public Optional<RecordTypeDefinition> published(String tenantId,
                                                        String typeKey) {
            return Optional.ofNullable(
                    published.get(tenantId + "|" + typeKey));
        }

        @Override
        public Optional<RecordTypeDefinition> publishedVersion(
                String tenantId, String typeKey, int version) {
            return published(tenantId, typeKey);
        }

        @Override
        public List<RecordTypeDefinition> versions(String tenantId,
                                                   String typeKey) {
            return published(tenantId, typeKey).map(List::of)
                    .orElse(List.of());
        }

        @Override
        public CompatibilityReport validate(String tenantId,
                                            String typeKey) {
            return null;
        }

        @Override
        public RecordTypeDefinition publish(String tenantId,
                                            String userId,
                                            String typeKey) {
            RecordTypeDefinition draft =
                    drafts.remove(tenantId + "|" + typeKey);
            if (draft == null) {
                throw new IllegalStateException("no draft " + typeKey);
            }
            publishCount++;
            RecordTypeDefinition done = new RecordTypeDefinition(
                    tenantId, typeKey, 1,
                    RecordTypeDefinition.DefinitionStatus.PUBLISHED,
                    draft.dictionaryKey(), draft.safeFields(),
                    draft.safeAllowedGroups(), draft.initialStatus(),
                    "hash-" + typeKey, draft.safeLabels(),
                    draft.safeTransitions());
            published.put(tenantId + "|" + typeKey, done);
            return done;
        }
    }

    private static final class FakeActionRepo
            implements DataActionDefinitionRepository {
        final Map<String, DataActionDefinition> drafts = new HashMap<>();
        final Map<String, DataActionDefinition> published =
                new HashMap<>();
        int publishCount;

        private static String key(String tenant, String action) {
            return tenant + "|" + action;
        }

        @Override
        public Optional<DataActionDefinition> findDraft(String tenantId,
                                                        String actionKey) {
            return Optional.ofNullable(
                    drafts.get(key(tenantId, actionKey)));
        }

        @Override
        public Optional<DataActionDefinition> findPublished(
                String tenantId, String actionKey) {
            return Optional.ofNullable(
                    published.get(key(tenantId, actionKey)));
        }

        @Override
        public Optional<DataActionDefinition> findVersion(
                String tenantId, String actionKey, int version) {
            return findPublished(tenantId, actionKey);
        }

        @Override
        public List<DataActionDefinition> findVersions(String tenantId,
                                                       String actionKey) {
            return findPublished(tenantId, actionKey).map(List::of)
                    .orElse(List.of());
        }

        @Override
        public List<String> findActionKeys(String tenantId) {
            return List.of();
        }

        @Override
        public int maxVersion(String tenantId, String actionKey) {
            return published.containsKey(key(tenantId, actionKey))
                    ? 1 : 0;
        }

        @Override
        public DataActionDefinition upsertDraft(
                DataActionDefinition draft, String userId, Instant now) {
            drafts.put(key(draft.tenantId(), draft.actionKey()), draft);
            return draft;
        }

        @Override
        public boolean markPublished(DataActionDefinition definition,
                                     String userId, Instant now) {
            if (drafts.remove(key(definition.tenantId(),
                    definition.actionKey())) == null) {
                return false;
            }
            publishCount++;
            published.put(key(definition.tenantId(),
                    definition.actionKey()), definition);
            return true;
        }

        @Override
        public boolean markRetired(String tenantId, String actionKey,
                                   String userId, Instant now) {
            return published.remove(key(tenantId, actionKey)) != null;
        }
    }

    private static final class FakePolicyRepo
            implements DataAccessPolicyRepository {
        DataAccessPolicy draft;
        List<DataGrant> publishedGrants = List.of();
        boolean hasPublished;
        int publishCount;

        void seedPublished(List<DataGrant> grants) {
            publishedGrants = List.copyOf(grants);
            hasPublished = true;
        }

        @Override
        public Optional<DataAccessPolicy> findDraft(String tenantId,
                                                    String policyKey) {
            return Optional.ofNullable(draft);
        }

        @Override
        public Optional<DataAccessPolicy> findPublished(String tenantId,
                                                        String policyKey) {
            return hasPublished
                    ? Optional.of(new DataAccessPolicy(tenantId,
                            policyKey, 1,
                            DataAccessPolicy.Status.PUBLISHED,
                            publishedGrants, "hash"))
                    : Optional.empty();
        }

        @Override
        public List<DataAccessPolicy> findVersions(String tenantId,
                                                   String policyKey) {
            return List.of();
        }

        @Override
        public int maxVersion(String tenantId, String policyKey) {
            return hasPublished ? 1 : 0;
        }

        @Override
        public DataAccessPolicy upsertDraft(DataAccessPolicy policy,
                                            String actorId, Instant now) {
            draft = policy;
            return policy;
        }

        @Override
        public boolean markPublished(DataAccessPolicy policy,
                                     String actorId, Instant now) {
            if (draft == null) {
                return false;
            }
            draft = null;
            publishCount++;
            seedPublished(policy.safeGrants());
            return true;
        }

        @Override
        public boolean markRetired(String tenantId, String policyKey,
                                   String actorId, Instant now) {
            hasPublished = false;
            publishedGrants = List.of();
            return true;
        }
    }

    private static final class FakeStore {
        final FakeDefinitions definitions;
        final Map<UUID, RecordView> created = new HashMap<>();

        FakeStore(FakeDefinitions definitions) {
            this.definitions = definitions;
        }
        final AtomicBoolean failNextCreate = new AtomicBoolean();

        RecordStore proxy() {
            return (RecordStore) java.lang.reflect.Proxy
                    .newProxyInstance(getClass().getClassLoader(),
                            new Class<?>[] {RecordStore.class},
                            (p, method, args) -> {
                                switch (method.getName()) {
                                    case "createOutcome" -> {
                                        if (failNextCreate
                                                .compareAndSet(true,
                                                        false)) {
                                            throw new RecordStoreException(
                                                    "RECORD_VALIDATION_FAILED",
                                                    "lỗi mẫu gieo sẵn");
                                        }
                                        var command =
                                                (RecordCommands
                                                        .CreateRecordCommand)
                                                        args[1];
                                        RecordView existing = created
                                                .get(command
                                                        .clientId());
                                        if (existing != null) {
                                            return new RecordCommands
                                                    .CreateOutcome(
                                                            existing,
                                                            true);
                                        }
                                        RecordView view = new RecordView(
                                                command.clientId(),
                                                "tenant-a",
                                                command.typeKey(), 1,
                                                command.parentId(), null,
                                                command.businessKey(),
                                                command.externalId(),
                                                "ACTIVE", command.data(),
                                                1, Instant.now(), "admin",
                                                Instant.now(), "admin",
                                                null);
                                        created.put(command.clientId(),
                                                view);
                                        return new RecordCommands
                                                .CreateOutcome(view,
                                                        false);
                                    }
                                    case "definition" -> {
                                        var actor = (ActorContext) args[0];
                                        return definitions.published(
                                                actor.tenantId(),
                                                (String) args[1]);
                                    }
                                    case "replaceRelations" -> {
                                        return null;
                                    }
                                    default -> throw new UnsupportedOperationException(
                                            method.getName());
                                }
                            });
        }
    }
}
