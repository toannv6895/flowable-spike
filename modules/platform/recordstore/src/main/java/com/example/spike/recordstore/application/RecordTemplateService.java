package com.example.spike.recordstore.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordTemplateSummary;
import com.example.spike.recordstore.api.TemplateErrorCodes;
import com.example.spike.recordstore.api.TemplateInstallPreview;
import com.example.spike.recordstore.api.TemplateInstallResult;
import com.example.spike.security.api.RbacAccess;
import com.example.spike.security.api.RbacModels;
import tools.jackson.databind.ObjectMapper;

/**
 * Cửa công khai marketplace template: catalog theo tenant, xem trước
 * diff (gồm dependency), cài/nâng cấp một thao tác, rollback định
 * nghĩa, lịch sử cài.
 *
 * <p>Quyền fail-closed theo permission RBAC
 * ({@link MarketplacePermissions}): xem catalog, xem trước và cài là
 * ba quyền riêng; deny tường minh của RBAC thắng cầu nối group legacy
 * (admin/designer/access-design) giữ cho tenant đã seed trước khi có
 * permission marketplace. Cài bắt buộc kèm preview token của đúng bản
 * xem trước đã duyệt (gói, version, tuỳ chọn, diff) — trạng thái đổi
 * giữa preview và install thì chặn, phải xem trước lại. Dependency
 * chưa thoả và hạ cấp version đều chặn fail-closed. Mọi lần
 * preview/install/rollback/deny ghi audit hash-chain dùng chung.
 * Claim theo (tenant, gói, hậu tố) — không theo version — để cài v2
 * và rollback về v1 không chạy song song.
 */
@Service
public class RecordTemplateService {

    private static final Logger LOG =
            LoggerFactory.getLogger(RecordTemplateService.class);
    // Group literal "designer" không canonical trong directory
    // (claim bị bỏ qua khi decide) nên không nằm ở cầu nối legacy;
    // designer thật là access-modeling-write.
    private static final Set<String> VIEW_LEGACY_GROUPS = Set.of(
            "admin", "access-design", "access-modeling",
            "access-modeling-write");
    private static final Set<String> PREVIEW_LEGACY_GROUPS = Set.of(
            "admin", "access-modeling-write");
    private static final Set<String> INSTALL_LEGACY_GROUPS =
            Set.of("admin");
    private static final Pattern CLONE_SUFFIX =
            Pattern.compile("^_[a-zA-Z][a-zA-Z0-9_]*$");

    private final TemplatePackageRepository packages;
    private final TemplateInstallExecutor executor;
    private final ObjectProvider<TemplateInstallRepository> installs;
    private final ObjectMapper mapper = new ObjectMapper();
    private RbacAccess rbac;
    private AuditTrail auditTrail;
    private TemplateItemLedgerRepository ledger;

    public RecordTemplateService(TemplatePackageRepository packages,
                                 TemplateInstallExecutor executor,
                                 ObjectProvider<TemplateInstallRepository>
                                         installs) {
        this.packages = packages;
        this.executor = executor;
        this.installs = installs;
    }

    /** RBAC dùng chung (tuỳ chọn ở unit test, luôn có trong app). */
    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setRbacAccess(RbacAccess rbac) {
        this.rbac = rbac;
    }

    /** Audit hash-chain dùng chung (tuỳ chọn ở unit test). */
    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setAuditTrail(AuditTrail auditTrail) {
        this.auditTrail = auditTrail;
    }

    /** Sổ hạng mục để biết rollback có revision trước thật không. */
    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setLedger(TemplateItemLedgerRepository ledger) {
        this.ledger = ledger;
    }

    /** Catalog marketplace kèm trạng thái cài thật của tenant. */
    public List<RecordTemplateSummary> list(ActorContext actor) {
        require(actor, MarketplacePermissions.VIEW,
                VIEW_LEGACY_GROUPS,
                "Bạn không có quyền xem mẫu có sẵn");
        Map<String, Integer> installed = installedVersions(actor);
        Map<String, List<String>> clones = installedClones(actor);
        return packages.list().stream()
                .map(pkg -> {
                    RollbackState rollback =
                            rollbackState(actor, pkg.templateKey(), "");
                    Integer installedVersion =
                            installed.get(pkg.templateKey());
                    // Revision trước mới hơn bản đang chạy là
                    // roll-forward (toggle sau một lần rollback):
                    // không hiện như hoàn tác; muốn lên bản mới thì
                    // dùng nâng cấp có xem trước.
                    boolean forward = rollback.version() != null
                            && installedVersion != null
                            && rollback.version() > installedVersion;
                    return pkg.summary().withTenantState(
                            installedVersion,
                            clones.getOrDefault(pkg.templateKey(),
                                    List.of()),
                            rollback.available() && !forward,
                            forward ? null : rollback.version());
                })
                .toList();
    }

    private record RollbackState(boolean available, Integer version) {
    }

    private RollbackState rollbackState(ActorContext actor,
                                        String templateKey,
                                        String suffix) {
        if (ledger == null) {
            return new RollbackState(false, null);
        }
        Integer target = null;
        for (TemplateItemLedgerRepository.ItemRecord item
                : ledger.list(actor.tenantId(), templateKey, suffix)) {
            if (item.previousJson() != null
                    && item.previousVersion() != null) {
                // Hạng mục lệch revision nhau: version đích công bố
                // là bản thấp nhất sẽ quay về, không hứa cao hơn
                // thực tế từng hạng mục (xem trước liệt kê riêng).
                target = target == null ? item.previousVersion()
                        : Math.min(target, item.previousVersion());
            }
        }
        return new RollbackState(target != null, target);
    }

    private Map<String, Integer> installedVersions(
            ActorContext actor) {
        TemplateInstallRepository repository = installs.getIfAvailable();
        Map<String, Integer> out = new HashMap<>();
        if (repository == null) {
            return out;
        }
        for (TemplateInstallRepository.InstallRecord record
                : repository.list(actor.tenantId())) {
            if (!record.cloneSuffix().isEmpty()) {
                continue;
            }
            if (isInstalledStatus(record.status())) {
                out.merge(record.templateKey(), record.version(),
                        Math::max);
            }
        }
        return out;
    }

    private Map<String, List<String>> installedClones(
            ActorContext actor) {
        TemplateInstallRepository repository = installs.getIfAvailable();
        Map<String, List<String>> out = new HashMap<>();
        if (repository == null) {
            return out;
        }
        for (TemplateInstallRepository.InstallRecord record
                : repository.list(actor.tenantId())) {
            if (!record.cloneSuffix().isEmpty()
                    && isInstalledStatus(record.status())) {
                out.computeIfAbsent(record.templateKey(),
                        key -> new ArrayList<>())
                        .add(record.cloneSuffix());
            }
        }
        return out;
    }

    private static boolean isInstalledStatus(String status) {
        return "INSTALLED".equals(status)
                || "ALREADY_INSTALLED".equals(status)
                || "ROLLED_BACK".equals(status);
    }

    public TemplateInstallPreview preview(
            ActorContext actor, String templateKey,
            TemplateInstallExecutor.InstallOptions options) {
        require(actor, MarketplacePermissions.PREVIEW,
                PREVIEW_LEGACY_GROUPS,
                "Chỉ người thiết kế hoặc quản trị xem trước được "
                        + "mẫu có sẵn");
        validateOptions(options);
        TemplatePackage pkg = requirePackage(templateKey);
        TemplateInstallPreview preview =
                previewInternal(actor, pkg, options);
        auditOrThrow(actor, "template.preview", pkg.templateKey(),
                preview.installable() ? "SUCCESS" : "BLOCKED",
                "version=" + pkg.version() + " suffix="
                        + options.suffix() + " sample="
                        + options.includeSample() + " dependencies="
                        + options.includeDependencies());
        return preview;
    }

    private TemplateInstallPreview previewInternal(
            ActorContext actor, TemplatePackage pkg,
            TemplateInstallExecutor.InstallOptions options) {
        TemplateInstallPreview base = executor.preview(actor, pkg,
                options);
        List<TemplateInstallPreview.Item> items = new ArrayList<>();
        List<String> warnings = new ArrayList<>(base.warnings());
        boolean blocked = false;
        if (!pkg.dependsOn().isEmpty()
                && !options.suffix().isEmpty()) {
            // Tham chiếu loại của gói phụ thuộc chưa đổi tên theo
            // hậu tố nhân bản: chặn thay vì cài nửa vời.
            blocked = true;
            items.add(new TemplateInstallPreview.Item(
                    TemplateInstallPreview.ItemKind.DEPENDENCY,
                    pkg.templateKey(),
                    TemplateInstallPreview.ItemAction.CONFLICT,
                    "Gói có phụ thuộc chưa hỗ trợ cài bản sao",
                    pkg.labels()));
        }
        Map<String, Integer> requiredMin = new HashMap<>();
        List<TemplatePackage> dependencies = List.of();
        try {
            dependencies = dependencyOrder(pkg);
            collectRequiredMin(pkg, requiredMin, new HashSet<>());
        } catch (RecordStoreException e) {
            blocked = true;
            warnings.add("DEPENDENCY_MISSING_OR_CYCLE");
            items.add(new TemplateInstallPreview.Item(
                    TemplateInstallPreview.ItemKind.DEPENDENCY,
                    pkg.templateKey(),
                    TemplateInstallPreview.ItemAction.CONFLICT,
                    "Thiếu gói phụ thuộc hoặc vòng phụ thuộc",
                    pkg.labels()));
        }
        Map<String, Integer> installed = installedVersions(actor);
        for (TemplatePackage dependency : dependencies) {
            int minVersion = requiredMin.getOrDefault(
                    dependency.templateKey(), 1);
            Integer installedVersion =
                    installed.get(dependency.templateKey());
            boolean satisfied = installedVersion != null
                    && installedVersion >= minVersion;
            if (satisfied) {
                items.add(new TemplateInstallPreview.Item(
                        TemplateInstallPreview.ItemKind.DEPENDENCY,
                        dependency.templateKey(),
                        TemplateInstallPreview.ItemAction
                                .ALREADY_INSTALLED,
                        "Đã cài v" + installedVersion,
                        dependency.labels()));
            } else if (options.includeDependencies()) {
                items.add(new TemplateInstallPreview.Item(
                        TemplateInstallPreview.ItemKind.DEPENDENCY,
                        dependency.templateKey(),
                        TemplateInstallPreview.ItemAction.CREATE,
                        (installedVersion == null
                                ? "Sẽ cài trước v"
                                : "Sẽ nâng cấp trước lên v")
                                + dependency.version()
                                + " (tối thiểu v" + minVersion
                                + ")",
                        dependency.labels()));
                if (dependency.version() < minVersion) {
                    blocked = true;
                    warnings.add("DEPENDENCY_BELOW_MIN");
                }
            } else {
                // Tắt cài kèm không phải đường vòng: thiếu phụ thuộc
                // thì chặn, gói không mở ra hỏng.
                blocked = true;
                items.add(new TemplateInstallPreview.Item(
                        TemplateInstallPreview.ItemKind.DEPENDENCY,
                        dependency.templateKey(),
                        TemplateInstallPreview.ItemAction.CONFLICT,
                        "Chưa cài gói phụ thuộc (cần tối thiểu v"
                                + minVersion + ")",
                        dependency.labels()));
            }
        }
        Integer current = installed.get(pkg.templateKey());
        if (options.suffix().isEmpty() && current != null
                && current > pkg.version()) {
            blocked = true;
            warnings.add("DOWNGRADE_BLOCKED");
        }
        items.addAll(base.items());
        boolean installable = base.installable() && !blocked;
        TemplateInstallPreview preview = new TemplateInstallPreview(
                base.templateKey(), base.version(), base.cloneSuffix(),
                installable, items, base.sampleRowCount(), warnings,
                "");
        return new TemplateInstallPreview(preview.templateKey(),
                preview.version(), preview.cloneSuffix(),
                preview.installable(), preview.items(),
                preview.sampleRowCount(), preview.warnings(),
                previewToken(actor, pkg, options, preview, current));
    }

    /** Min version bắc cầu: cạnh sâu nhất cũng phải thoả. */
    private void collectRequiredMin(TemplatePackage pkg,
                                    Map<String, Integer> requiredMin,
                                    Set<String> visiting) {
        if (!visiting.add(pkg.templateKey())) {
            return;
        }
        for (TemplatePackage.Dependency dep : pkg.dependsOn()) {
            requiredMin.merge(dep.templateKey(), dep.minVersion(),
                    Math::max);
            packages.find(dep.templateKey()).ifPresent(next ->
                    collectRequiredMin(next, requiredMin, visiting));
        }
        visiting.remove(pkg.templateKey());
    }

    /**
     * Token của đúng bản xem trước đã duyệt: gói, version, tuỳ chọn,
     * trạng thái đã cài và toàn bộ diff. Install tính lại và so —
     * diff đổi giữa chừng là token lệch, chặn.
     */
    private String previewToken(
            ActorContext actor, TemplatePackage pkg,
            TemplateInstallExecutor.InstallOptions options,
            TemplateInstallPreview preview, Integer installedVersion) {
        StringBuilder canonical = new StringBuilder();
        canonical.append(actor.tenantId()).append('|')
                .append(actor.userId()).append('|')
                .append(pkg.templateKey()).append('|')
                .append(pkg.version()).append('|')
                .append(options.suffix()).append('|')
                .append(options.includeSample()).append('|')
                .append(options.includeDependencies()).append('|')
                .append(installedVersion).append('|')
                .append(preview.installable()).append('|')
                .append(preview.sampleRowCount());
        for (TemplateInstallPreview.Item item : preview.items()) {
            canonical.append('|').append(item.kind()).append(':')
                    .append(item.key()).append(':')
                    .append(item.action()).append(':')
                    .append(item.detail());
        }
        for (String warning : preview.warnings()) {
            canonical.append("|w:").append(warning);
        }
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256")
                    .digest(canonical.toString()
                            .getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public TemplateInstallResult install(
            ActorContext actor, String templateKey,
            TemplateInstallExecutor.InstallOptions options,
            String previewToken) {
        require(actor, MarketplacePermissions.INSTALL,
                INSTALL_LEGACY_GROUPS,
                "Chỉ quản trị không gian làm việc cài được mẫu");
        validateOptions(options);
        TemplatePackage pkg = requirePackage(templateKey);
        TemplateInstallPreview current =
                previewInternal(actor, pkg, options);
        if (previewToken == null || previewToken.isBlank()
                || !previewToken.equals(current.previewToken())) {
            audit(actor, "template.install", pkg.templateKey(),
                    "DENIED", "preview-token-mismatch version="
                            + pkg.version());
            throw new RecordStoreException(TemplateErrorCodes.CONFLICT,
                    "Bản xem trước đã cũ hoặc chưa xem trước. "
                            + "Hãy xem trước lại trước khi cài.");
        }
        if (!current.installable()) {
            TemplateInstallResult blocked = new TemplateInstallResult(
                    pkg.templateKey(), pkg.version(), options.suffix(),
                    TemplateInstallResult.Status.BLOCKED,
                    current.items().stream()
                            .filter(item -> item.action()
                                    == TemplateInstallPreview
                                            .ItemAction.CONFLICT)
                            .map(item -> new TemplateInstallResult.Step(
                                    item.kind().name(), item.key(),
                                    TemplateInstallResult.StepOutcome
                                            .CONFLICT,
                                    item.detail()))
                            .toList(),
                    actor.userId(), Instant.now());
            audit(actor, "template.install", pkg.templateKey(),
                    "BLOCKED", "version=" + pkg.version());
            return blocked;
        }
        // Audit fail-closed: không ghi được audit thì không bắt đầu
        // cài (effect không được chạy ngoài sổ).
        auditOrThrow(actor, "template.install", pkg.templateKey(),
                "STARTED", "version=" + pkg.version() + " suffix="
                        + options.suffix());
        List<TemplateInstallResult.Step> dependencySteps =
                new ArrayList<>();
        if (options.includeDependencies()) {
            for (TemplatePackage dependency : dependencyOrder(pkg)) {
                TemplateInstallResult depResult = installOne(actor,
                        dependency,
                        new TemplateInstallExecutor.InstallOptions(
                                null, options.includeSample(), false));
                depResult.steps().forEach(step -> dependencySteps
                        .add(new TemplateInstallResult.Step(
                                "DEPENDENCY:" + step.kind(),
                                dependency.templateKey() + "/"
                                        + step.key(),
                                step.outcome(), step.detail())));
                if (depResult.status()
                        == TemplateInstallResult.Status.BLOCKED
                        || depResult.status()
                                == TemplateInstallResult.Status
                                        .PARTIAL
                        || depResult.status()
                                == TemplateInstallResult.Status
                                        .IN_PROGRESS) {
                    TemplateInstallResult stopped =
                            new TemplateInstallResult(
                                    pkg.templateKey(), pkg.version(),
                                    options.suffix(),
                                    depResult.status(),
                                    dependencySteps, actor.userId(),
                                    Instant.now());
                    audit(actor, "template.install",
                            pkg.templateKey(),
                            depResult.status().name(),
                            "dependency=" + dependency.templateKey());
                    return stopped;
                }
            }
        }
        TemplateInstallResult result = installOne(actor, pkg, options);
        if (dependencySteps.isEmpty()) {
            return result;
        }
        List<TemplateInstallResult.Step> steps =
                new ArrayList<>(dependencySteps);
        steps.addAll(result.steps());
        return new TemplateInstallResult(result.templateKey(),
                result.version(), result.cloneSuffix(), result.status(),
                steps, result.installedBy(), result.installedAt());
    }

    /** Rollback định nghĩa về revision trước trong sổ hạng mục. */
    public TemplateInstallResult rollback(
            ActorContext actor, String templateKey,
            TemplateInstallExecutor.InstallOptions options) {
        require(actor, MarketplacePermissions.INSTALL,
                INSTALL_LEGACY_GROUPS,
                "Chỉ quản trị không gian làm việc hoàn tác được mẫu");
        validateOptions(options);
        TemplatePackage pkg = requirePackage(templateKey);
        RollbackState state = rollbackState(actor, pkg.templateKey(),
                options.suffix());
        Integer installedVersion = options.suffix().isEmpty()
                ? installedVersions(actor).get(pkg.templateKey())
                : null;
        boolean forward = state.version() != null
                && installedVersion != null
                && state.version() > installedVersion;
        if (forward) {
            TemplateInstallResult blocked = new TemplateInstallResult(
                    pkg.templateKey(), pkg.version(), options.suffix(),
                    TemplateInstallResult.Status.BLOCKED,
                    List.of(new TemplateInstallResult.Step("ROLLBACK",
                            pkg.templateKey(),
                            TemplateInstallResult.StepOutcome.SKIPPED,
                            "Revision trước là bản mới hơn; dùng "
                                    + "nâng cấp có xem trước thay vì "
                                    + "hoàn tác")),
                    actor.userId(), Instant.now());
            audit(actor, "template.rollback", pkg.templateKey(),
                    "BLOCKED", "roll-forward-blocked");
            return blocked;
        }
        if (ledger == null || !state.available()) {
            TemplateInstallResult blocked = new TemplateInstallResult(
                    pkg.templateKey(), pkg.version(), options.suffix(),
                    TemplateInstallResult.Status.BLOCKED,
                    List.of(new TemplateInstallResult.Step("ROLLBACK",
                            pkg.templateKey(),
                            TemplateInstallResult.StepOutcome.SKIPPED,
                            "Chưa có bản trước để hoàn tác")),
                    actor.userId(), Instant.now());
            audit(actor, "template.rollback", pkg.templateKey(),
                    "BLOCKED", "no-previous-revision");
            return blocked;
        }
        auditOrThrow(actor, "template.rollback", pkg.templateKey(),
                "STARTED", "targetVersion=" + state.version()
                        + " suffix=" + options.suffix());
        TemplateInstallRepository repository = requireRepository();
        String claimToken = UUID.randomUUID().toString();
        Instant now = Instant.now();
        boolean claimed = repository.claim(actor.tenantId(),
                pkg.templateKey(), pkg.version(), options.suffix(),
                claimToken, actor.userId(), now,
                now.minusSeconds(
                        TemplateLimits.INSTALL_CLAIM_STALE_SECONDS));
        if (!claimed) {
            audit(actor, "template.rollback", pkg.templateKey(),
                    "IN_PROGRESS", "suffix=" + options.suffix());
            return new TemplateInstallResult(pkg.templateKey(),
                    pkg.version(), options.suffix(),
                    TemplateInstallResult.Status.IN_PROGRESS, List.of(),
                    actor.userId(), now);
        }
        TemplateInstallResult result;
        try {
            result = executor.rollback(actor, pkg, options);
        } catch (RuntimeException failure) {
            result = failedResult(pkg, options, actor, failure);
        }
        if (result.status()
                == TemplateInstallResult.Status.ROLLED_BACK
                && state.version() != null) {
            // Version đang chạy sau hoàn tác là bản đích, không phải
            // bản danh mục — catalog đọc đúng trạng thái này.
            result = new TemplateInstallResult(result.templateKey(),
                    state.version(), result.cloneSuffix(),
                    result.status(), result.steps(),
                    result.installedBy(), result.installedAt());
        }
        result = finishClaim(repository, actor, pkg, options,
                claimToken, result);
        if (!audit(actor, "template.rollback", pkg.templateKey(),
                result.status().name(),
                "version=" + result.version() + " suffix="
                        + options.suffix())) {
            result = auditFailedResult(pkg, result);
        }
        return result;
    }

    /**
     * Xem trước hoàn tác (diff từng hạng mục + version đích) trước
     * khi xác nhận; cùng quyền cài vì là quyết định quản trị.
     */
    public TemplateInstallPreview rollbackPreview(
            ActorContext actor, String templateKey,
            TemplateInstallExecutor.InstallOptions options) {
        require(actor, MarketplacePermissions.INSTALL,
                INSTALL_LEGACY_GROUPS,
                "Chỉ quản trị không gian làm việc hoàn tác được mẫu");
        validateOptions(options);
        TemplatePackage pkg = requirePackage(templateKey);
        RollbackState state = rollbackState(actor, pkg.templateKey(),
                options.suffix());
        TemplateInstallPreview preview =
                executor.previewRollback(actor, pkg, options);
        auditOrThrow(actor, "template.rollback.preview",
                pkg.templateKey(),
                preview.installable() ? "SUCCESS" : "BLOCKED",
                "targetVersion=" + state.version() + " suffix="
                        + options.suffix());
        return new TemplateInstallPreview(preview.templateKey(),
                state.version() != null ? state.version()
                        : preview.version(),
                preview.cloneSuffix(), preview.installable(),
                preview.items(), preview.sampleRowCount(),
                preview.warnings(), "");
    }

    private TemplateInstallResult failedResult(
            TemplatePackage pkg,
            TemplateInstallExecutor.InstallOptions options,
            ActorContext actor, RuntimeException failure) {
        LOG.warn("record-template install failed tenant={} "
                        + "template={}", actor.tenantId(),
                pkg.templateKey(), failure);
        return new TemplateInstallResult(pkg.templateKey(),
                pkg.version(), options.suffix(),
                TemplateInstallResult.Status.PARTIAL,
                List.of(new TemplateInstallResult.Step("INSTALL",
                        pkg.templateKey(),
                        TemplateInstallResult.StepOutcome.FAILED,
                        "Chưa trọn; chạy lại để tiếp tục")),
                actor.userId(), Instant.now());
    }

    private TemplateInstallResult installOne(
            ActorContext actor, TemplatePackage pkg,
            TemplateInstallExecutor.InstallOptions options) {
        TemplateInstallRepository repository = requireRepository();
        String claimToken = UUID.randomUUID().toString();
        Instant now = Instant.now();
        boolean claimed = repository.claim(actor.tenantId(),
                pkg.templateKey(), pkg.version(), options.suffix(),
                claimToken, actor.userId(), now,
                now.minusSeconds(
                        TemplateLimits.INSTALL_CLAIM_STALE_SECONDS));
        if (!claimed) {
            audit(actor, "template.install", pkg.templateKey(),
                    "IN_PROGRESS", "suffix=" + options.suffix());
            return new TemplateInstallResult(pkg.templateKey(),
                    pkg.version(), options.suffix(),
                    TemplateInstallResult.Status.IN_PROGRESS, List.of(),
                    actor.userId(), now);
        }
        TemplateInstallResult result;
        try {
            result = executor.install(actor, pkg, options);
        } catch (RuntimeException failure) {
            // Không để claim kẹt IN_PROGRESS tới hết stale window:
            // đóng claim PARTIAL kèm bước FAILED rồi trả kết quả.
            result = failedResult(pkg, options, actor, failure);
        }
        result = finishClaim(repository, actor, pkg, options,
                claimToken, result);
        if (!audit(actor, "template.install", pkg.templateKey(),
                result.status().name(),
                "version=" + result.version() + " suffix="
                        + options.suffix())) {
            result = auditFailedResult(pkg, result);
        }
        return result;
    }

    /**
     * Chốt claim: finish=false nghĩa claim đã bị lần chạy khác chiếm
     * (stale takeover) — không báo thành công cho kết quả sổ không
     * ghi nhận.
     */
    private TemplateInstallResult finishClaim(
            TemplateInstallRepository repository, ActorContext actor,
            TemplatePackage pkg,
            TemplateInstallExecutor.InstallOptions options,
            String claimToken, TemplateInstallResult result) {
        boolean finished = repository.finish(actor.tenantId(),
                pkg.templateKey(), pkg.version(), options.suffix(),
                claimToken, result,
                mapper.writeValueAsString(result.steps()),
                Instant.now());
        if (finished) {
            return result;
        }
        List<TemplateInstallResult.Step> steps =
                new ArrayList<>(result.steps());
        steps.add(new TemplateInstallResult.Step("INSTALL",
                pkg.templateKey(),
                TemplateInstallResult.StepOutcome.FAILED,
                "Một lần cài khác đã tiếp quản; kiểm tra lại trạng "
                        + "thái trước khi chạy tiếp"));
        return new TemplateInstallResult(result.templateKey(),
                result.version(), result.cloneSuffix(),
                TemplateInstallResult.Status.PARTIAL, steps,
                result.installedBy(), result.installedAt());
    }

    /**
     * Thứ tự cài dependency (topo, dependency của dependency trước).
     * Gói thiếu hoặc vòng phụ thuộc là lỗi fail-closed.
     */
    List<TemplatePackage> dependencyOrder(TemplatePackage pkg) {
        List<TemplatePackage> out = new ArrayList<>();
        Set<String> done = new HashSet<>();
        Set<String> visiting = new HashSet<>();
        for (TemplatePackage.Dependency dep : pkg.dependsOn()) {
            visitDependency(dep.templateKey(), done, visiting, out);
        }
        return out;
    }

    private void visitDependency(String templateKey, Set<String> done,
                                 Set<String> visiting,
                                 List<TemplatePackage> out) {
        if (done.contains(templateKey)) {
            return;
        }
        if (!visiting.add(templateKey)) {
            throw new RecordStoreException(TemplateErrorCodes.CONFLICT,
                    "Vòng phụ thuộc gói");
        }
        TemplatePackage dependency = packages.find(templateKey)
                .orElseThrow(() -> new RecordStoreException(
                        TemplateErrorCodes.NOT_FOUND,
                        "Thiếu gói phụ thuộc trong danh mục"));
        for (TemplatePackage.Dependency dep
                : dependency.dependsOn()) {
            visitDependency(dep.templateKey(), done, visiting, out);
        }
        visiting.remove(templateKey);
        done.add(templateKey);
        out.add(dependency);
    }

    public List<TemplateInstallResult> installs(ActorContext actor) {
        require(actor, MarketplacePermissions.PREVIEW,
                PREVIEW_LEGACY_GROUPS,
                "Chỉ người thiết kế hoặc quản trị xem được lịch sử "
                        + "cài mẫu");
        TemplateInstallRepository repository = installs.getIfAvailable();
        if (repository == null) {
            return List.of();
        }
        return repository.list(actor.tenantId()).stream()
                .map(record -> new TemplateInstallResult(
                        record.templateKey(), record.version(),
                        record.cloneSuffix(),
                        parseStatus(record.status()),
                        parseSteps(record.stepsJson()),
                        record.installedBy(), record.updatedAt()))
                .toList();
    }

    private TemplateInstallRepository requireRepository() {
        TemplateInstallRepository repository = installs.getIfAvailable();
        if (repository == null) {
            throw new RecordStoreException(
                    TemplateErrorCodes.UNAVAILABLE,
                    "Cài mẫu cần kho dữ liệu");
        }
        return repository;
    }

    private List<TemplateInstallResult.Step> parseSteps(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return mapper.readValue(json,
                    mapper.getTypeFactory().constructCollectionType(
                            List.class, TemplateInstallResult.Step.class));
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static TemplateInstallResult.Status parseStatus(
            String status) {
        try {
            return TemplateInstallResult.Status.valueOf(status);
        } catch (RuntimeException e) {
            return TemplateInstallResult.Status.PARTIAL;
        }
    }

    private TemplatePackage requirePackage(String templateKey) {
        return packages.find(templateKey).orElseThrow(() ->
                new RecordStoreException(TemplateErrorCodes.NOT_FOUND,
                        "Không tìm thấy mẫu"));
    }

    private static void validateOptions(
            TemplateInstallExecutor.InstallOptions options) {
        String suffix = options.suffix();
        if (!suffix.isEmpty()
                && (suffix.length()
                        > TemplateLimits.MAX_CLONE_SUFFIX_LENGTH
                        || !CLONE_SUFFIX.matcher(suffix).matches())) {
            throw new RecordStoreException(TemplateErrorCodes.INVALID,
                    "Mã bản sao phải dạng _ten và tối đa "
                            + TemplateLimits.MAX_CLONE_SUFFIX_LENGTH
                            + " ký tự");
        }
    }

    private void require(ActorContext actor, String permission,
                         Set<String> legacyGroups, String message) {
        if (allowed(actor, permission, legacyGroups)) {
            return;
        }
        audit(actor, "template.access", permission, "DENIED",
                "permission=" + permission);
        throw new RecordStoreException(TemplateErrorCodes.FORBIDDEN,
                message);
    }

    /**
     * RBAC decide trước; deny tường minh thắng cả cầu nối legacy.
     * RBAC lỗi thì fail-closed toàn bộ (không legacy). Cầu nối
     * group cũ chỉ áp khi RBAC không có grant/deny nào cho actor
     * (tenant seed trước permission marketplace).
     */
    private boolean allowed(ActorContext actor, String permission,
                            Set<String> legacyGroups) {
        if (rbac != null) {
            try {
                rbac.ensureSeeded(actor.tenantId());
                RbacModels.Decision decision = rbac.decide(
                        actor.tenantId(), actor.userId(),
                        actor.groups(), permission, List.of());
                if (decision != null && decision.allowed()) {
                    return true;
                }
                if (decision != null && RbacModels.EFFECT_DENY
                        .equals(decision.matchedEffect())) {
                    return false;
                }
            } catch (RuntimeException e) {
                // RBAC lỗi là fail-closed: deny tường minh có thể
                // đang tồn tại mà decide không đọc được; không rơi
                // xuống cầu nối legacy cho bất kỳ verb nào.
                LOG.warn("marketplace rbac decide failed tenant={}",
                        actor.tenantId(), e);
                return false;
            }
        }
        return actor.groups().stream().anyMatch(legacyGroups::contains);
    }

    /**
     * Ghi audit hash-chain. Trả false khi audit trail có mặt nhưng
     * ghi lỗi — caller ở đường mutation phải fail-closed (chặn
     * trước effect hoặc hạ kết quả xuống PARTIAL), không success
     * im lặng ngoài sổ. Audit trail vắng mặt chỉ ở unit test.
     */
    private boolean audit(ActorContext actor, String action,
                          String resourceId, String outcome,
                          String detail) {
        if (auditTrail == null) {
            return true;
        }
        // Audit dùng chung chỉ nhận outcome chuẩn
        // (SUCCESS/FAILURE/DENIED/ALLOW/INVALID/ERROR); trạng thái
        // marketplace gốc giữ ở đầu detail để không mất ngữ nghĩa
        // (IN_PROGRESS/STARTED không bị ghi thành SUCCESS).
        String normalized = switch (outcome) {
            case "SUCCESS", "INSTALLED", "ROLLED_BACK",
                    "ALREADY_INSTALLED" -> "SUCCESS";
            case "DENIED" -> "DENIED";
            case "STARTED" -> "ALLOW";
            default -> "FAILURE";
        };
        String fullDetail = normalized.equals(outcome)
                ? detail : outcome + " " + detail;
        try {
            auditTrail.record(AuditTrail.AuditEvent.user(
                    actor.tenantId(), AuditDefaults.CONFIG, action,
                    actor.userId(), "recordTemplate", resourceId,
                    normalized, fullDetail)
                    .withContext(AuditTrail.Context.of(
                            "marketplace", "templates")
                            .withSensitive(true)));
            return true;
        } catch (RuntimeException e) {
            LOG.warn("marketplace audit failed tenant={} action={}",
                    actor.tenantId(), action, e);
            return false;
        }
    }

    /** Audit bắt buộc ghi được mới đi tiếp (preview/mutation). */
    private void auditOrThrow(ActorContext actor, String action,
                              String resourceId, String outcome,
                              String detail) {
        if (!audit(actor, action, resourceId, outcome, detail)) {
            throw new RecordStoreException(
                    TemplateErrorCodes.UNAVAILABLE,
                    "Nhật ký kiểm tra chưa sẵn sàng; thao tác chưa "
                            + "thực hiện. Thử lại sau.");
        }
    }

    /** Effect đã chạy nhưng audit chốt lỗi: không báo success. */
    private TemplateInstallResult auditFailedResult(
            TemplatePackage pkg, TemplateInstallResult result) {
        if (result.status() != TemplateInstallResult.Status.INSTALLED
                && result.status()
                        != TemplateInstallResult.Status.ROLLED_BACK
                && result.status() != TemplateInstallResult.Status
                        .ALREADY_INSTALLED) {
            return result;
        }
        List<TemplateInstallResult.Step> steps =
                new ArrayList<>(result.steps());
        steps.add(new TemplateInstallResult.Step("AUDIT",
                pkg.templateKey(),
                TemplateInstallResult.StepOutcome.FAILED,
                "Nhật ký kiểm tra ghi lỗi; kiểm tra lại trạng thái"));
        return new TemplateInstallResult(result.templateKey(),
                result.version(), result.cloneSuffix(),
                TemplateInstallResult.Status.PARTIAL, steps,
                result.installedBy(), result.installedAt());
    }
}
