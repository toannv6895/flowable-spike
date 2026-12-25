package com.example.spike.recordstore.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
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
 * Cửa công khai bề mặt template (GĐ6 §3.5): danh sách gói, xem
 * trước diff, cài một thao tác, lịch sử cài.
 *
 * <p>Quyền: danh sách cho mọi actor đã xác thực (siêu dữ liệu gói
 * đóng sẵn); xem trước chỉ admin/designer (diff chạm trạng thái
 * tenant); cài chỉ admin tenant vì cài publish định nghĩa + hành
 * động + chính sách — designer không phải admin dữ liệu không cài
 * được (F-G5-03). Cài giữ claim theo (tenant, gói, version, hậu
 * tố) chống đua; lần cài song song nhận IN_PROGRESS.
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

    public List<RecordTemplateSummary> list(ActorContext actor) {
        return packages.list().stream()
                .map(TemplatePackage::summary).toList();
    }

    public TemplateInstallPreview preview(
            ActorContext actor, String templateKey,
            TemplateInstallExecutor.InstallOptions options) {
        requireDesigner(actor);
        validateOptions(options);
        TemplatePackage pkg = requirePackage(templateKey);
        TemplateInstallPreview preview =
                executor.preview(actor, pkg, options);
        List<TemplateInstallPreview.Item> depItems =
                dependencyItems(actor, pkg, options);
        if (depItems.isEmpty()) {
            return preview;
        }
        List<TemplateInstallPreview.Item> items =
                new ArrayList<>(depItems);
        items.addAll(preview.items());
        boolean depsOk = depItems.stream().allMatch(item ->
                item.action() == TemplateInstallPreview.ItemAction
                        .ALREADY_INSTALLED);
        return new TemplateInstallPreview(preview.templateKey(),
                preview.version(), preview.cloneSuffix(),
                preview.installable() && depsOk, items,
                preview.sampleRowCount(), preview.warnings());
    }

    public TemplateInstallResult install(
            ActorContext actor, String templateKey,
            TemplateInstallExecutor.InstallOptions options) {
        requireAdmin(actor);
        validateOptions(options);
        TemplatePackage pkg = requirePackage(templateKey);
        TemplateInstallRepository repository = installs.getIfAvailable();
        if (repository == null) {
            throw new RecordStoreException(
                    TemplateErrorCodes.UNAVAILABLE,
                    "Cài template cần kho PostgreSQL");
        }
        List<TemplateInstallPreview.Item> depItems =
                dependencyItems(actor, pkg, options);
        boolean depsOk = depItems.stream().allMatch(item ->
                item.action() == TemplateInstallPreview.ItemAction
                        .ALREADY_INSTALLED);
        if (!depsOk) {
            return new TemplateInstallResult(pkg.templateKey(),
                    pkg.version(), options.suffix(),
                    TemplateInstallResult.Status.BLOCKED,
                    depItems.stream().map(item ->
                            new TemplateInstallResult.Step(
                                    item.kind().name(), item.key(),
                                    TemplateInstallResult.StepOutcome
                                            .CONFLICT,
                                    item.detail())).toList(),
                    actor.userId(), Instant.now());
        }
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
        TemplateInstallResult result =
                executor.install(actor, pkg, options);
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

    /**
     * Cổng phụ thuộc gói: mỗi {@code dependsOn} phải đã cài trong
     * cùng tenant (cùng hậu tố nhân bản) ở trạng thái hoàn tất với
     * version >= tối thiểu. Nhân bản gói có phụ thuộc bị chặn vì
     * tham chiếu loại của gói phụ thuộc chưa đổi tên theo hậu tố.
     * Thiếu kho lịch sử cài = chưa chứng minh được phụ thuộc, chặn
     * fail-closed thay vì cài nửa vời.
     */
    private List<TemplateInstallPreview.Item> dependencyItems(
            ActorContext actor, TemplatePackage pkg,
            TemplateInstallExecutor.InstallOptions options) {
        if (pkg.dependsOn().isEmpty()) {
            return List.of();
        }
        if (!options.suffix().isEmpty()) {
            return List.of(new TemplateInstallPreview.Item(
                    TemplateInstallPreview.ItemKind.DEPENDENCY,
                    pkg.templateKey(),
                    TemplateInstallPreview.ItemAction.CONFLICT,
                    "Gói có phụ thuộc chưa hỗ trợ nhân bản "
                            + "cloneSuffix"));
        }
        TemplateInstallRepository repository =
                installs.getIfAvailable();
        List<TemplateInstallRepository.InstallRecord> records =
                repository == null ? List.of()
                        : repository.list(actor.tenantId());
        List<TemplateInstallPreview.Item> out = new ArrayList<>();
        for (TemplatePackage.Dependency dep : pkg.dependsOn()) {
            boolean satisfied = records.stream().anyMatch(record ->
                    record.templateKey().equals(dep.templateKey())
                            && record.version() >= dep.minVersion()
                            && options.suffix().equals(
                                    record.cloneSuffix())
                            && (TemplateInstallResult.Status.INSTALLED
                                    .name().equals(record.status())
                                    || TemplateInstallResult.Status
                                            .ALREADY_INSTALLED.name()
                                            .equals(record.status())));
            out.add(new TemplateInstallPreview.Item(
                    TemplateInstallPreview.ItemKind.DEPENDENCY,
                    dep.templateKey(),
                    satisfied
                            ? TemplateInstallPreview.ItemAction
                                    .ALREADY_INSTALLED
                            : TemplateInstallPreview.ItemAction
                                    .CONFLICT,
                    satisfied
                            ? "Gói phụ thuộc đã cài"
                            : "Cài gói " + dep.templateKey()
                                    + " (version >= "
                                    + dep.minVersion()
                                    + ") trước khi cài gói này"));
        }
        return out;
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
            throw new RecordStoreException(TemplateErrorCodes.FORBIDDEN,
                    "Chỉ admin tenant cài được template");
        }
    }

    private static void requireDesigner(ActorContext actor) {
        if (!actor.groups().contains(ADMIN_GROUP)
                && !actor.groups().contains(DESIGNER_GROUP)) {
            throw new RecordStoreException(TemplateErrorCodes.FORBIDDEN,
                    "Chỉ admin/designer xem được diff cài template");
        }
    }
}
