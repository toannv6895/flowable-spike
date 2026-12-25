package com.example.spike.recordstore.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordTemplateSummary;
import com.example.spike.recordstore.api.TemplateErrorCodes;
import com.example.spike.recordstore.api.TemplateInstallPreview;
import com.example.spike.recordstore.api.TemplateInstallResult;
import tools.jackson.databind.ObjectMapper;

/**
 * Cửa công khai marketplace template: catalog theo tenant, xem trước
 * diff (gồm dependency), cài/nâng cấp một thao tác, rollback định
 * nghĩa, lịch sử cài.
 *
 * <p>Quyền fail-closed: catalog cho actor đã xác thực (siêu dữ liệu
 * gói + version đã cài của chính tenant); xem trước chỉ
 * admin/designer; cài/nâng cấp/rollback chỉ admin tenant. Dependency
 * cài trước theo thứ tự topo và luôn hiện trong preview, không cài
 * ngầm. Cài giữ claim theo (tenant, gói, version, hậu tố) chống đua.
 */
@Service
public class RecordTemplateService {

    private static final Logger LOG =
            LoggerFactory.getLogger(RecordTemplateService.class);
    private static final String ADMIN_GROUP = "admin";
    private static final String DESIGNER_GROUP = "designer";
    private static final Pattern CLONE_SUFFIX =
            Pattern.compile("^_[a-zA-Z][a-zA-Z0-9_]*$");

    private final TemplatePackageRepository packages;
    private final TemplateInstallExecutor executor;
    private final ObjectProvider<TemplateInstallRepository> installs;
    private final ObjectMapper mapper = new ObjectMapper();

    public RecordTemplateService(TemplatePackageRepository packages,
                                 TemplateInstallExecutor executor,
                                 ObjectProvider<TemplateInstallRepository>
                                         installs) {
        this.packages = packages;
        this.executor = executor;
        this.installs = installs;
    }

    /** Catalog marketplace kèm version đã cài của tenant hiện tại. */
    public List<RecordTemplateSummary> list(ActorContext actor) {
        Map<String, Integer> installed = installedVersions(actor);
        return packages.list().stream()
                .map(pkg -> pkg.summary().withInstalledVersion(
                        installed.get(pkg.templateKey())))
                .toList();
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
            if ("INSTALLED".equals(record.status())
                    || "ALREADY_INSTALLED".equals(record.status())
                    || "ROLLED_BACK".equals(record.status())) {
                out.merge(record.templateKey(), record.version(),
                        Math::max);
            }
        }
        return out;
    }

    public TemplateInstallPreview preview(
            ActorContext actor, String templateKey,
            TemplateInstallExecutor.InstallOptions options) {
        requireDesigner(actor);
        validateOptions(options);
        TemplatePackage pkg = requirePackage(templateKey);
        TemplateInstallPreview base = executor.preview(actor, pkg,
                options);
        List<TemplateInstallPreview.Item> items = new ArrayList<>();
        List<String> warnings = new ArrayList<>(base.warnings());
        boolean dependencyBlocked = false;
        if (!pkg.dependsOn().isEmpty()
                && !options.suffix().isEmpty()) {
            // Tham chiếu loại của gói phụ thuộc chưa đổi tên theo
            // hậu tố nhân bản: chặn thay vì cài nửa vời.
            dependencyBlocked = true;
            items.add(new TemplateInstallPreview.Item(
                    TemplateInstallPreview.ItemKind.DEPENDENCY,
                    pkg.templateKey(),
                    TemplateInstallPreview.ItemAction.CONFLICT,
                    "Gói có phụ thuộc chưa hỗ trợ nhân bản "
                            + "cloneSuffix"));
        }
        if (options.includeDependencies()) {
            try {
                for (TemplatePackage dependency
                        : dependencyOrder(pkg)) {
                    Integer installed = installedVersions(actor)
                            .get(dependency.templateKey());
                    int minVersion = pkg.dependsOn().stream()
                            .filter(dep -> dep.templateKey().equals(
                                    dependency.templateKey()))
                            .mapToInt(TemplatePackage.Dependency
                                    ::minVersion)
                            .findFirst().orElse(1);
                    boolean satisfied = installed != null
                            && installed >= minVersion;
                    items.add(new TemplateInstallPreview.Item(
                            TemplateInstallPreview.ItemKind.DEPENDENCY,
                            dependency.templateKey(),
                            satisfied
                                    ? TemplateInstallPreview
                                            .ItemAction
                                            .ALREADY_INSTALLED
                                    : TemplateInstallPreview
                                            .ItemAction.CREATE,
                            satisfied
                                    ? "Đã cài v" + installed
                                    : "Sẽ cài trước v"
                                            + dependency.version()
                                            + " (tối thiểu v"
                                            + minVersion + ")"));
                    if (!satisfied
                            && dependency.version() < minVersion) {
                        dependencyBlocked = true;
                        warnings.add("Gói phụ thuộc "
                                + dependency.templateKey()
                                + " trong catalog v"
                                + dependency.version()
                                + " thấp hơn tối thiểu v"
                                + minVersion);
                    }
                }
            } catch (RecordStoreException e) {
                dependencyBlocked = true;
                warnings.add(e.getMessage());
                items.add(new TemplateInstallPreview.Item(
                        TemplateInstallPreview.ItemKind.DEPENDENCY,
                        templateKey,
                        TemplateInstallPreview.ItemAction.CONFLICT,
                        e.getMessage()));
            }
        } else if (!pkg.dependsOn().isEmpty()) {
            warnings.add("Không cài dependency theo lựa chọn; gói có "
                    + "thể thiếu định nghĩa phụ thuộc");
        }
        items.addAll(base.items());
        boolean installable = base.installable()
                && !dependencyBlocked;
        return new TemplateInstallPreview(base.templateKey(),
                base.version(), base.cloneSuffix(), installable, items,
                base.sampleRowCount(), warnings);
    }

    public TemplateInstallResult install(
            ActorContext actor, String templateKey,
            TemplateInstallExecutor.InstallOptions options) {
        requireAdmin(actor);
        validateOptions(options);
        TemplatePackage pkg = requirePackage(templateKey);
        if (!pkg.dependsOn().isEmpty()
                && !options.suffix().isEmpty()) {
            return new TemplateInstallResult(pkg.templateKey(),
                    pkg.version(), options.suffix(),
                    TemplateInstallResult.Status.BLOCKED,
                    List.of(new TemplateInstallResult.Step(
                            "DEPENDENCY", pkg.templateKey(),
                            TemplateInstallResult.StepOutcome.CONFLICT,
                            "Gói có phụ thuộc chưa hỗ trợ nhân bản "
                                    + "cloneSuffix")),
                    actor.userId(), Instant.now());
        }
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
                    return new TemplateInstallResult(pkg.templateKey(),
                            pkg.version(), options.suffix(),
                            depResult.status(), dependencySteps,
                            actor.userId(), Instant.now());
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
        requireAdmin(actor);
        validateOptions(options);
        TemplatePackage pkg = requirePackage(templateKey);
        TemplateInstallRepository repository = requireRepository();
        String claimToken = UUID.randomUUID().toString();
        Instant now = Instant.now();
        boolean claimed = repository.claim(actor.tenantId(),
                pkg.templateKey(), pkg.version(), options.suffix(),
                claimToken, actor.userId(), now,
                now.minusSeconds(
                        TemplateLimits.INSTALL_CLAIM_STALE_SECONDS));
        if (!claimed) {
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
        repository.finish(actor.tenantId(), pkg.templateKey(),
                pkg.version(), options.suffix(), claimToken, result,
                mapper.writeValueAsString(result.steps()),
                Instant.now());
        LOG.info("audit record-template rollback tenant={} actor={} "
                        + "template={} version={} suffix={} status={}",
                actor.tenantId(), actor.userId(), pkg.templateKey(),
                pkg.version(), options.suffix(), result.status());
        return result;
    }

    private TemplateInstallResult failedResult(
            TemplatePackage pkg,
            TemplateInstallExecutor.InstallOptions options,
            ActorContext actor, RuntimeException failure) {
        LOG.warn("record-template install failed tenant={} "
                + "template={}", actor.tenantId(), pkg.templateKey(),
                failure);
        String detail = failure.getMessage() == null
                ? failure.getClass().getSimpleName()
                : failure.getMessage();
        return new TemplateInstallResult(pkg.templateKey(),
                pkg.version(), options.suffix(),
                TemplateInstallResult.Status.PARTIAL,
                List.of(new TemplateInstallResult.Step("INSTALL",
                        pkg.templateKey(),
                        TemplateInstallResult.StepOutcome.FAILED,
                        detail)),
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
        repository.finish(actor.tenantId(), pkg.templateKey(),
                pkg.version(), options.suffix(), claimToken, result,
                mapper.writeValueAsString(result.steps()),
                Instant.now());
        LOG.info("audit record-template install tenant={} actor={} "
                        + "template={} version={} suffix={} status={}",
                actor.tenantId(), actor.userId(), pkg.templateKey(),
                pkg.version(), options.suffix(), result.status());
        return result;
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
                    "Vòng phụ thuộc gói tại " + templateKey);
        }
        TemplatePackage dependency = packages.find(templateKey)
                .orElseThrow(() -> new RecordStoreException(
                        TemplateErrorCodes.NOT_FOUND,
                        "Thiếu gói phụ thuộc " + templateKey
                                + " trong catalog"));
        for (TemplatePackage.Dependency dep
                : dependency.dependsOn()) {
            visitDependency(dep.templateKey(), done, visiting, out);
        }
        visiting.remove(templateKey);
        done.add(templateKey);
        out.add(dependency);
    }

    public List<TemplateInstallResult> installs(ActorContext actor) {
        requireDesigner(actor);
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
                    "Cài template cần kho PostgreSQL");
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
                        "Không tìm thấy gói template"));
    }

    private static void validateOptions(
            TemplateInstallExecutor.InstallOptions options) {
        String suffix = options.suffix();
        if (!suffix.isEmpty()
                && (suffix.length()
                        > TemplateLimits.MAX_CLONE_SUFFIX_LENGTH
                        || !CLONE_SUFFIX.matcher(suffix).matches())) {
            throw new RecordStoreException(TemplateErrorCodes.INVALID,
                    "Hậu tố nhân bản phải dạng _ten và tối đa "
                            + TemplateLimits.MAX_CLONE_SUFFIX_LENGTH
                            + " ký tự");
        }
    }

    private static void requireAdmin(ActorContext actor) {
        if (!actor.groups().contains(ADMIN_GROUP)) {
            LOG.warn("audit record-template deny tenant={} actor={} "
                            + "reason=not-admin",
                    actor.tenantId(), actor.userId());
            throw new RecordStoreException(TemplateErrorCodes.FORBIDDEN,
                    "Chỉ admin tenant cài được template");
        }
    }

    private static void requireDesigner(ActorContext actor) {
        if (!actor.groups().contains(ADMIN_GROUP)
                && !actor.groups().contains(DESIGNER_GROUP)) {
            LOG.warn("audit record-template deny tenant={} actor={} "
                            + "reason=not-designer",
                    actor.tenantId(), actor.userId());
            throw new RecordStoreException(TemplateErrorCodes.FORBIDDEN,
                    "Chỉ admin/designer xem được diff cài template");
        }
    }
}
