package com.example.spike.governance.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.design.api.AppPackages;
import com.example.spike.design.api.DesignException;
import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.governance.infrastructure.persistence.GovAppEnvironmentEntity;
import com.example.spike.governance.infrastructure.persistence.GovAppEnvironmentRepository;
import com.example.spike.governance.infrastructure.persistence.GovApprovalCommentRepository;
import com.example.spike.governance.infrastructure.persistence.GovApprovalEntity;
import com.example.spike.governance.infrastructure.persistence.GovApprovalRepository;
import com.example.spike.governance.infrastructure.persistence.GovAssignmentRepository;
import com.example.spike.governance.infrastructure.persistence.GovDesignerSeedRepository;
import com.example.spike.governance.infrastructure.persistence.GovPolicyEntity;
import com.example.spike.governance.infrastructure.persistence.GovPolicyRepository;
import com.example.spike.governance.infrastructure.persistence.GovPromotionEntity;
import com.example.spike.governance.infrastructure.persistence.GovPromotionInboundEntity;
import com.example.spike.governance.infrastructure.persistence.GovPromotionInboundRepository;
import com.example.spike.governance.infrastructure.persistence.GovPromotionRepository;
import com.example.spike.governance.infrastructure.persistence.GovRevisionRepository;
import com.example.spike.governance.infrastructure.persistence.GovRoleRepository;
import com.example.spike.secrets.api.BoundSecretPort;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.HttpTransport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Lát D pins: direct cross-instance promotion end to end
 * in-process (sender wired to receiver through a fake pinned
 * transport), package/model/snapshot hashes, Bearer + HMAC
 * five-minute window, idempotency on both sides, production
 * approval gates on both sides, tenant not trusted from the
 * package, SSRF/allowlist before secret resolution, secret
 * never in audit/response, pre-state rollback with explicit
 * partial compensation for package-created models.
 */
class CrossInstancePromotionTest {

    private static final EngineAccess.Identity ALICE =
            new EngineAccess.Identity("alice", "tenant-a",
                    Set.of("admin"));
    private static final EngineAccess.Identity BOB =
            new EngineAccess.Identity("bob", "tenant-a",
                    Set.of("admin"));
    private static final String PROMO_VALUE = "fixture-promotion-secret";
    private static final String TARGET =
            "https://target.example.com:8443";

    @TempDir
    Path tmp;

    private final ObjectMapper mapper = new ObjectMapper();
    private FakePackages sourcePackages;
    private FakePackages targetPackages;
    private FakeAudit audit;
    private Map<String, GovAppEnvironmentEntity> envRows;
    private List<GovPromotionEntity> promotionRows;
    private List<GovPromotionInboundEntity> inboundRows;
    private List<GovApprovalEntity> approvalRows;
    private FakeSecrets secrets;
    private GovernanceService governance;
    private GitTargetResolver targets;
    private PromotionSenderService sender;
    private PromotionInboundService inbound;
    private LoopbackTransport transport;
    private AtomicLong ids;

    @BeforeEach
    void setUp() {
        sourcePackages = new FakePackages();
        targetPackages = new FakePackages();
        audit = new FakeAudit();
        envRows = new HashMap<>();
        promotionRows = new ArrayList<>();
        inboundRows = new ArrayList<>();
        approvalRows = new ArrayList<>();
        secrets = new FakeSecrets();
        ids = new AtomicLong(1);
        GovPolicyEntity policy = new GovPolicyEntity();
        policy.setTenantId("tenant-a");
        policy.setWorkspaceKey("ws");
        policy.setAppKey("appOne");
        governance = new GovernanceService(sourcePackages,
                new StructuralDiff(),
                repo(GovRevisionRepository.class, Map.of()),
                repo(GovPolicyRepository.class, Map.of(
                        "findFirstByTenantIdAndWorkspaceKeyAndAppKey",
                        args -> Optional.of(policy))),
                approvalRepo(),
                repo(GovApprovalCommentRepository.class, Map.of(
                        "countByTenantIdAndApprovalId",
                        args -> 0L)),
                repo(GovRoleRepository.class, Map.of()),
                repo(GovAssignmentRepository.class, Map.of()),
                repo(GovDesignerSeedRepository.class, Map.of()),
                audit, tmp.toString(), null);
        targets = new GitTargetResolver(governance, envRepo());
        PromotionTargetPolicy policy2 = new PromotionTargetPolicy(
                "target.example.com:8443", false);
        transport = new LoopbackTransport();
        sender = new PromotionSenderService(governance, targets,
                sourcePackages, approvalRepo(), promotionRepo(),
                secrets, policy2, egressGuard(), transport, audit);
        inbound = new PromotionInboundService(governance, targets,
                targetPackages, envRepo(), inboundRepo(), secrets,
                new GitOperationClaim(), audit);
        transport.inbound = inbound;
    }

    private GovAppEnvironmentEntity env(String envKey,
                                        boolean production,
                                        boolean inboundEnabled) {
        GovAppEnvironmentEntity row = new GovAppEnvironmentEntity();
        row.setTenantId("tenant-a");
        row.setWorkspaceKey("ws");
        row.setAppKey("appOne");
        row.setEnvKey(envKey);
        row.setProduction(production);
        row.setApprovalRequired(production);
        row.setTargetBaseUrl(TARGET);
        row.setTargetSecretRef("secret://tenant/promo-out");
        row.setInboundEnabled(inboundEnabled);
        row.setInboundSecretRef("secret://tenant/promo-in");
        row.setVersion(1);
        row.setUpdatedAt(Instant.now());
        envRows.put("tenant-a|ws|appOne|" + envKey, row);
        return row;
    }

    private ObjectNode body(String idempotencyKey) {
        ObjectNode body = mapper.createObjectNode();
        body.put("reason", "release");
        if (idempotencyKey != null) {
            body.put("idempotencyKey", idempotencyKey);
        }
        return body;
    }

    @Test
    void directPromotionAppliesAtTargetAndAuditsBothSides() {
        env("staging", false, true);
        sourcePackages.put("sequence", "caseSeq", 7);
        targetPackages.put("sequence", "caseSeq", 1);

        Map<String, Object> view = sender.promoteDirect(ALICE,
                "ws", "appOne", "staging", body(null));

        assertThat(view.get("status")).isEqualTo("SUCCESS");
        assertThat(view.get("channel")).isEqualTo("DIRECT");
        assertThat(view.get("remoteStatus")).isEqualTo("APPLIED");
        assertThat(targetPackages.startOf("sequence/caseSeq"))
                .isEqualTo(7);
        assertThat(inboundRows).hasSize(1);
        assertThat(inboundRows.get(0).getStatus())
                .isEqualTo("APPLIED");
        assertThat(audit.actions).contains(
                "environment.promote.direct.sent",
                "environment.promote.inbound.received",
                "environment.promote.inbound.applied");
        // Secret resolved bound: outbound with exact destination,
        // inbound with no destination; never in audit/response.
        assertThat(secrets.contexts).anySatisfy(c -> {
            assertThat(c.purpose()).isEqualTo(
                    SecretContext.Purpose.GOVERNANCE_PROMOTION);
            assertThat(c.destination().toString())
                    .isEqualTo("https://target.example.com:8443");
        });
        assertThat(secrets.contexts).anySatisfy(c -> {
            assertThat(c.purpose()).isEqualTo(SecretContext.Purpose
                    .GOVERNANCE_PROMOTION_INBOUND);
            assertThat(c.destination()).isNull();
        });
        assertThat(String.join(" ", audit.details))
                .doesNotContain(PROMO_VALUE);
        assertThat(String.valueOf(view)).doesNotContain(PROMO_VALUE);
    }

    @Test
    void retrySameIdempotencyKeyDoesNotReapply() {
        env("staging", false, true);
        sourcePackages.put("sequence", "caseSeq", 7);
        String key = UUID.randomUUID().toString();
        sender.promoteDirect(ALICE, "ws", "appOne", "staging",
                body(key));
        int deploys = targetPackages.deployCount;

        Map<String, Object> again = sender.promoteDirect(ALICE,
                "ws", "appOne", "staging", body(key));

        assertThat(again.get("status")).isEqualTo("SUCCESS");
        assertThat(targetPackages.deployCount).isEqualTo(deploys);
        assertThat(inboundRows).hasSize(1);
        assertThat(promotionRows).hasSize(1);
        // Same package resent byte-identically.
        assertThat(transport.bodies).hasSize(2);
        assertThat(transport.bodies.get(1))
                .isEqualTo(transport.bodies.get(0));
    }

    @Test
    void productionNeedsSourceApprovalThenTargetApproval() {
        env("prod", true, true);
        sourcePackages.put("sequence", "caseSeq", 7);
        targetPackages.put("sequence", "caseSeq", 1);

        assertThatThrownBy(() -> sender.promoteDirect(ALICE, "ws",
                "appOne", "prod", body(null)))
                .isInstanceOf(DesignException.class)
                .satisfies(e -> assertThat(
                        ((DesignException) e).getStatus())
                        .isEqualTo(409));
        assertThat(transport.bodies).isEmpty();

        approveCurrentContent();
        Map<String, Object> view = sender.promoteDirect(ALICE,
                "ws", "appOne", "prod", body(null));
        assertThat(view.get("status"))
                .isEqualTo("PENDING_APPROVAL");
        // Not applied at target yet.
        assertThat(targetPackages.startOf("sequence/caseSeq"))
                .isEqualTo(1);
        Long id = inboundRows.get(0).getId();

        // Source actor cannot approve own package at target.
        assertThatThrownBy(() -> inbound.approve(ALICE, "ws",
                "appOne", "prod", id, null))
                .isInstanceOf(DesignException.class)
                .satisfies(e -> assertThat(
                        ((DesignException) e).getStatus())
                        .isEqualTo(403));

        Map<String, Object> approved = inbound.approve(BOB, "ws",
                "appOne", "prod", id, null);
        assertThat(approved.get("status")).isEqualTo("APPLIED");
        assertThat(targetPackages.startOf("sequence/caseSeq"))
                .isEqualTo(7);
    }

    @Test
    void contentChangedAfterApprovalIsRefusedAtSource() {
        env("prod", true, true);
        sourcePackages.put("sequence", "caseSeq", 7);
        approveCurrentContent();
        sourcePackages.put("sequence", "caseSeq", 8);

        assertThatThrownBy(() -> sender.promoteDirect(ALICE, "ws",
                "appOne", "prod", body(null)))
                .isInstanceOf(DesignException.class)
                .satisfies(e -> assertThat(
                        ((DesignException) e).getErrorCode())
                        .isEqualTo("GOVERNANCE_APPROVAL_REQUIRED"));
        assertThat(transport.bodies).isEmpty();
    }

    @Test
    void tamperReplayWrongSecretAndTenantMismatchRejected() {
        env("staging", false, true);
        sourcePackages.put("sequence", "caseSeq", 7);
        sender.promoteDirect(ALICE, "ws", "appOne", "staging",
                body(null));
        String pkg = transport.bodies.get(0);
        Map<String, String> headers = transport.headers.get(0);
        String ts = headers.get("X-Promotion-Timestamp");
        String sig = headers.get("X-Promotion-Signature");
        String key = headers.get("Idempotency-Key");

        // Tamper one byte of content: hash no longer recomputes.
        String tampered = pkg.replace("\"start\":7", "\"start\":9");
        assertRejected(() -> inbound.receive(
                "Bearer " + PROMO_VALUE, ts, sig,
                UUID.randomUUID().toString(), tampered));
        // Wrong bearer.
        assertRejected(() -> inbound.receive("Bearer wrong", ts,
                sig, UUID.randomUUID().toString(), pkg));
        // Replay outside the five-minute window (valid HMAC for
        // that old timestamp still rejected).
        String oldTs = String.valueOf(
                Instant.now().getEpochSecond() - 3600);
        String hash = mapper.readTree(pkg).path("packageHash")
                .asText();
        String oldKey = UUID.randomUUID().toString();
        String oldSig = PromotionPackageCodec.signature(PROMO_VALUE,
                oldTs, oldKey, hash);
        assertRejected(() -> inbound.receive("Bearer " + PROMO_VALUE,
                oldTs, oldSig, oldKey, pkg));
        // Tenant in package not trusted: no env row for tenant-b
        // even with a correctly signed package for that tenant.
        ObjectNode other = (ObjectNode) mapper.readTree(pkg);
        other.put("tenantId", "tenant-b");
        other.put("packageHash",
                PromotionPackageCodec.packageHash(other));
        String otherKey = UUID.randomUUID().toString();
        String now = String.valueOf(
                Instant.now().getEpochSecond());
        String otherSig = PromotionPackageCodec.signature(PROMO_VALUE,
                now, otherKey,
                other.path("packageHash").asText());
        assertRejected(() -> inbound.receive("Bearer " + PROMO_VALUE,
                now, otherSig, otherKey,
                PromotionPackageCodec.writeJson(other)));
        // Same idempotency key, different package hash: 409.
        ObjectNode changed = (ObjectNode) mapper.readTree(pkg);
        changed.put("reason", "different");
        changed.put("packageHash",
                PromotionPackageCodec.packageHash(changed));
        String changedSig = PromotionPackageCodec.signature(
                PROMO_VALUE, now, key,
                changed.path("packageHash").asText());
        assertThatThrownBy(() -> inbound.receive(
                "Bearer " + PROMO_VALUE, now, changedSig, key,
                PromotionPackageCodec.writeJson(changed)))
                .isInstanceOf(DesignException.class)
                .satisfies(e -> assertThat(
                        ((DesignException) e).getStatus())
                        .isEqualTo(409));
        assertThat(audit.actions).contains(
                "environment.promote.inbound.denied");
        assertThat(String.join(" ", audit.details))
                .doesNotContain(PROMO_VALUE);
    }

    @Test
    void inboundDisabledRejectsEverything() {
        env("staging", false, false);
        sourcePackages.put("sequence", "caseSeq", 7);
        assertThatThrownBy(() -> sender.promoteDirect(ALICE, "ws",
                "appOne", "staging", body(null)))
                .isInstanceOf(DesignException.class)
                .satisfies(e -> assertThat(
                        ((DesignException) e).getStatus())
                        .isEqualTo(502));
        assertThat(inboundRows).isEmpty();
    }

    @Test
    void allowlistAndHttpGateRunBeforeSecretResolution() {
        GovAppEnvironmentEntity row = env("staging", false, true);
        row.setTargetBaseUrl("https://evil.example.com:8443");
        sourcePackages.put("sequence", "caseSeq", 7);
        int secretCalls = secrets.calls;
        assertThatThrownBy(() -> sender.promoteDirect(ALICE, "ws",
                "appOne", "staging", body(null)))
                .isInstanceOf(DesignException.class)
                .satisfies(e -> assertThat(
                        ((DesignException) e).getStatus())
                        .isEqualTo(400));
        assertThat(secrets.calls).isEqualTo(secretCalls);
        assertThat(transport.bodies).isEmpty();

        // http target refused while the operator flag is off.
        PromotionTargetPolicy httpsOnly =
                new PromotionTargetPolicy("127.0.0.1:18091", false);
        assertThatThrownBy(() -> httpsOnly.validateBaseUrl(
                "http://127.0.0.1:18091"))
                .isInstanceOf(DesignException.class);
        PromotionTargetPolicy httpOk =
                new PromotionTargetPolicy("127.0.0.1:18091", true);
        assertThat(httpOk.validateBaseUrl(
                "http://127.0.0.1:18091/").endpointUrl())
                .endsWith("/api/design/governance/inbound"
                        + "/promotions");
        // Userinfo/query credential carriers refused.
        assertThatThrownBy(() -> httpOk.validateBaseUrl(
                "http://user:pass@127.0.0.1:18091"))
                .isInstanceOf(DesignException.class);
    }

    @Test
    void rollbackRestoresPreStateAndReportsCreatedPartial() {
        env("staging", false, true);
        sourcePackages.put("sequence", "caseSeq", 7);
        sourcePackages.put("sequence", "newSeq", 3);
        targetPackages.put("sequence", "caseSeq", 1);
        sender.promoteDirect(ALICE, "ws", "appOne", "staging",
                body(null));
        assertThat(targetPackages.startOf("sequence/caseSeq"))
                .isEqualTo(7);
        assertThat(targetPackages.startOf("sequence/newSeq"))
                .isEqualTo(3);
        Long id = inboundRows.get(0).getId();

        ObjectNode reason = mapper.createObjectNode();
        reason.put("reason", "bad release");
        Map<String, Object> rolled = inbound.rollback(BOB, "ws",
                "appOne", "staging", id, reason);

        // Existing model restored; package-created model named
        // as not removable instead of a false clean rollback.
        assertThat(rolled.get("status"))
                .isEqualTo("ROLLBACK_PARTIAL");
        assertThat(targetPackages.startOf("sequence/caseSeq"))
                .isEqualTo(1);
        assertThat(String.valueOf(rolled.get("rollbackResult")))
                .contains("newSeq");
        // Idempotent: second rollback returns stored outcome.
        Map<String, Object> again = inbound.rollback(BOB, "ws",
                "appOne", "staging", id, reason);
        assertThat(again.get("status"))
                .isEqualTo("ROLLBACK_PARTIAL");
        assertThat(audit.actions).contains(
                "environment.promote.inbound.rolled-back");
    }

    @Test
    void packageHashBindsIdentityFields() {
        env("staging", false, true);
        sourcePackages.put("sequence", "caseSeq", 7);
        sender.promoteDirect(ALICE, "ws", "appOne", "staging",
                body(null));
        ObjectNode manifest = (ObjectNode) mapper.readTree(
                transport.bodies.get(0));
        String hash = manifest.path("packageHash").asText();
        assertThat(PromotionPackageCodec.packageHash(manifest))
                .isEqualTo(hash);
        manifest.put("actor", "mallory");
        assertThat(PromotionPackageCodec.packageHash(manifest))
                .isNotEqualTo(hash);
    }

    private void approveCurrentContent() {
        List<PromotionPackageCodec.Model> models = new ArrayList<>();
        for (AppPackages.ModelRef ref : sourcePackages
                .appModelRefs("tenant-a", "appOne", "ws")) {
            JsonNode snapshot = sourcePackages.snapshotModel(
                    "tenant-a", ref.type(), ref.refKey());
            models.add(new PromotionPackageCodec.Model(ref.type(),
                    ref.key(), ref.refKey(), snapshot,
                    governance.snapshotHash(snapshot)));
        }
        // Approval snapshot JSON in the approval-submit shape.
        ObjectNode snapshot = mapper.createObjectNode();
        for (PromotionPackageCodec.Model model : models) {
            ObjectNode entry = snapshot.putObject(
                    model.type() + "/" + model.key());
            entry.put("type", model.type());
            entry.put("key", model.key());
            entry.put("refKey", model.refKey());
            entry.set("snapshot", model.snapshot());
        }
        GovApprovalEntity approval = new GovApprovalEntity();
        setId(approval, ids.getAndIncrement());
        approval.setTenantId("tenant-a");
        approval.setWorkspaceKey("ws");
        approval.setAppKey("appOne");
        approval.setRequester("alice");
        approval.setStatus("DEPLOYED");
        approval.setSnapshotJson(
                PromotionPackageCodec.writeJson(snapshot));
        approval.setCreatedAt(Instant.now());
        approvalRows.add(0, approval);
    }

    private void assertRejected(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOf(DesignException.class)
                .satisfies(e -> {
                    assertThat(((DesignException) e).getStatus())
                            .isEqualTo(401);
                    assertThat(((DesignException) e).getMessage())
                            .isEqualTo("Promotion package was"
                                    + " rejected");
                });
    }

    private static EgressGuard egressGuard() {
        return new EgressGuard(
                host -> List.of(InetAddress.getByName(
                        "93.184.216.34")),
                List.of(), List.of(), true);
    }

    private GovAppEnvironmentRepository envRepo() {
        return repo(GovAppEnvironmentRepository.class, Map.of(
                "findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndEnvKey",
                args -> Optional.ofNullable(envRows.get(
                        args[0] + "|" + args[1] + "|" + args[2]
                                + "|" + args[3])),
                "findByTenantIdAndWorkspaceKeyAndAppKeyOrderByEnvKeyAsc",
                args -> new ArrayList<>(envRows.values()),
                "save", args -> args[0]));
    }

    private GovPromotionRepository promotionRepo() {
        return repo(GovPromotionRepository.class, Map.of(
                "findFirstByTenantIdAndIdempotencyKey",
                args -> promotionRows.stream()
                        .filter(r -> r.getTenantId().equals(args[0])
                                && args[1].equals(
                                        r.getIdempotencyKey()))
                        .findFirst(),
                "save", args -> {
                    GovPromotionEntity row =
                            (GovPromotionEntity) args[0];
                    if (row.getId() == null) {
                        setId(row, ids.getAndIncrement());
                        promotionRows.add(0, row);
                    }
                    return row;
                }));
    }

    private GovPromotionInboundRepository inboundRepo() {
        return repo(GovPromotionInboundRepository.class, Map.of(
                "findFirstByTenantIdAndIdempotencyKey",
                args -> inboundRows.stream()
                        .filter(r -> r.getTenantId().equals(args[0])
                                && args[1].equals(
                                        r.getIdempotencyKey()))
                        .findFirst(),
                "findByTenantIdAndWorkspaceKeyAndAppKeyAndEnvKeyOrderByIdDesc",
                args -> new ArrayList<>(inboundRows),
                "findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndEnvKeyAndId",
                args -> inboundRows.stream()
                        .filter(r -> r.getId().equals(args[4]))
                        .findFirst(),
                "save", args -> {
                    GovPromotionInboundEntity row =
                            (GovPromotionInboundEntity) args[0];
                    if (row.getId() == null) {
                        setId(row, ids.getAndIncrement());
                        inboundRows.add(0, row);
                    }
                    return row;
                }));
    }

    private GovApprovalRepository approvalRepo() {
        return repo(GovApprovalRepository.class, Map.of(
                "findByTenantIdAndWorkspaceKeyAndAppKeyOrderByIdDesc",
                args -> new ArrayList<>(approvalRows),
                "save", args -> args[0]));
    }

    private static void setId(Object entity, long id) {
        try {
            Field field = entity.getClass()
                    .getDeclaredField("id");
            field.setAccessible(true);
            field.set(entity, id);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static <T> T repo(Class<T> type,
                              Map<String, Function<Object[], Object>> handlers) {
        return (T) Proxy.newProxyInstance(
                CrossInstancePromotionTest.class.getClassLoader(),
                new Class<?>[] {type},
                (proxy, method, args) -> {
                    Function<Object[], Object> handler =
                            handlers.get(method.getName());
                    if (handler != null) {
                        return handler.apply(args == null
                                ? new Object[0] : args);
                    }
                    Class<?> result = method.getReturnType();
                    if (result == Optional.class) {
                        return Optional.empty();
                    }
                    if (List.class.isAssignableFrom(result)) {
                        return List.of();
                    }
                    if (result == long.class) {
                        return 0L;
                    }
                    if (result == boolean.class) {
                        return false;
                    }
                    return null;
                });
    }

    private final class FakePackages implements AppPackages {
        private final Map<String, ObjectNode> store =
                new LinkedHashMap<>();
        private int deployCount;

        void put(String type, String key, int start) {
            store.put(type + "/" + key, mapper.createObjectNode()
                    .put("key", key).put("name", key)
                    .put("start", start).put("version", 1));
        }

        int startOf(String typeKey) {
            return store.get(typeKey).path("start").asInt();
        }

        @Override
        public Map<String, Object> deploy(String tenantId,
                                          String appKey,
                                          String workspaceKey,
                                          String actor) {
            return Map.of("version", 1);
        }

        @Override
        public List<ModelRef> appModelRefs(String tenantId,
                                           String appKey,
                                           String workspaceKey) {
            List<ModelRef> refs = new ArrayList<>();
            store.keySet().forEach(typeKey -> {
                String[] parts = typeKey.split("/", 2);
                refs.add(new ModelRef(parts[0], parts[1],
                        parts[1], parts[1], 1, "ws", "appOne"));
            });
            return refs;
        }

        @Override
        public String appWorkspace(String tenantId, String appKey,
                                   String workspaceKey) {
            return "ws";
        }

        @Override
        public JsonNode snapshotModel(String tenantId, String type,
                                      String refKey) {
            ObjectNode node = store.get(type + "/" + refKey);
            if (node == null) {
                throw new DesignException("NOT_FOUND", 404,
                        "Model not found");
            }
            return node.deepCopy();
        }

        @Override
        public Integer deployModelSnapshot(String tenantId,
                                           String type,
                                           String refKey,
                                           JsonNode snapshot,
                                           String actor) {
            deployCount++;
            store.put(type + "/" + refKey,
                    (ObjectNode) snapshot.deepCopy());
            return 2;
        }

        @Override
        public Map<String, JsonNode> deployedSnapshots(
                String tenantId, String appKey,
                String workspaceKey) {
            return Map.of();
        }

        @Override
        public List<AppRef> listAppRefs() {
            return List.of(new AppRef("tenant-a", "ws", "appOne"));
        }
    }

    private static final class FakeSecrets
            implements BoundSecretPort {
        private int calls;
        private final List<SecretContext> contexts =
                new ArrayList<>();

        @Override
        public ResolvedSecret resolveBound(SecretContext context,
                                           String secretRef) {
            calls++;
            contexts.add(context);
            if (secretRef != null
                    && secretRef.startsWith("secret://tenant/")) {
                return new ResolvedSecret(PROMO_VALUE, "tenant:1");
            }
            throw new SecretNotFoundException();
        }
    }

    /** Pinned send delegates here; wired straight to receiver. */
    private final class LoopbackTransport
            implements HttpTransport {
        private PromotionInboundService inbound;
        private final List<String> bodies = new ArrayList<>();
        private final List<Map<String, String>> headers =
                new ArrayList<>();

        @Override
        public Response send(String method, String url,
                             Map<String, String> requestHeaders,
                             String body) {
            bodies.add(body);
            headers.add(requestHeaders);
            try {
                var result = inbound.receive(
                        requestHeaders.get("Authorization"),
                        requestHeaders.get("X-Promotion-Timestamp"),
                        requestHeaders.get("X-Promotion-Signature"),
                        requestHeaders.get("Idempotency-Key"),
                        body);
                return new Response(result.httpStatus(),
                        mapper.writeValueAsString(result.view()));
            } catch (DesignException e) {
                return new Response(e.getStatus(),
                        "{\"errorCode\":\"" + e.getErrorCode()
                                + "\"}");
            }
        }
    }

    private static final class FakeAudit implements AuditTrail {
        private final List<String> actions = new ArrayList<>();
        private final List<String> details = new ArrayList<>();

        @Override
        public Long record(AuditEvent event) {
            actions.add(event.action());
            details.add(String.valueOf(event.detail()));
            return 1L;
        }

        @Override
        public Long record(String tenant, String category,
                           String action, String actor,
                           String resourceType, String resourceId,
                           String outcome, String detail) {
            actions.add(action);
            details.add(String.valueOf(detail));
            return 1L;
        }

        @Override
        public Long recordScoped(ScopedAudit audit) {
            return 1L;
        }

        @Override
        public Long recordScoped(ScopedAuditBuilder builder) {
            return 1L;
        }

        @Override
        public Long recordAgent(String tenantId, String scopeType,
                                String scopeId, String subScopeId,
                                String subType, String content,
                                String creatorId,
                                Map<String, Object> payload,
                                String correlationId) {
            return 1L;
        }

        @Override
        public Set<Long> mirroredSourceIds(String tenantId,
                                           String source) {
            return Set.of();
        }
    }
}
