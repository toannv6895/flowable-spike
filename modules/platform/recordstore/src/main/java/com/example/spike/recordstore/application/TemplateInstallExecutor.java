package com.example.spike.recordstore.application;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.example.spike.expression.api.ExpressionSource;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.RecordDefinitionService;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataAccessPolicy;
import com.example.spike.recordstore.api.DataActionCommand;
import com.example.spike.recordstore.api.DataActionDefinition;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.PrintTemplateDefinition;
import com.example.spike.recordstore.api.RecordApprovalBinding;
import com.example.spike.recordstore.api.RecordApprovalBindings;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.ReportDefinition;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.recordstore.api.TemplateInstallPreview;
import com.example.spike.recordstore.api.TemplateInstallResult;
import com.example.spike.recordstore.api.TemplateAppPublisher;
import com.example.spike.recordstore.api.TemplateModelPublisher;
import com.example.spike.recordstore.api.TemplateScreenPublisher;
import com.example.spike.security.api.TemplateSurfaceAccessPort;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Thi hành cài một gói template (GĐ6 §3.5): thứ tự loại → hành
 * động → chính sách → báo cáo/mẫu in → dữ liệu mẫu, mỗi bước qua
 * đúng validator + publish + cổng như API thường. Không ghi thẳng
 * bảng định nghĩa/chính sách/bản ghi ở bất kỳ bước nào.
 *
 * <p>Trùng mã khác nội dung = chặn toàn bộ trước khi ghi (không
 * ghi đè, D6-2); nhân bản mã chỉ khi người cài khai hậu tố tường
 * minh. Cài lại đúng nội dung là no-op từng bước. Lỗi giữa chừng
 * dừng các bước phụ thuộc, trả PARTIAL kèm bước lỗi; chạy lại tiếp
 * tục phần còn thiếu nhờ kiểm tra trạng thái từng thành phần +
 * clientId dữ liệu mẫu xác định.
 *
 * <p>Báo cáo/mẫu in cài qua {@link RecordReportService}/
 * {@link RecordPrintService} của đội B (draft → publish đúng
 * validator) với cùng luật trùng mã/idempotent/nhân bản hậu tố
 * như loại/hành động/màn hình; service vắng (profile không có
 * kho báo cáo) thì bước báo DEFERRED tường minh thay vì ghi vòng.
 */
@Component
public class TemplateInstallExecutor {

    private final RecordDefinitionService definitions;
    private final DataActionDefinitionService actions;
    private final ObjectProvider<DataAccessPolicyService> policies;
    private final ObjectProvider<RecordReportService> reports;
    private final ObjectProvider<RecordPrintService> prints;
    private final ObjectProvider<TemplateScreenPublisher> screens;
    private final ObjectProvider<TemplateSurfaceAccessPort>
            surfaceAccess;
    private final ObjectProvider<RecordApprovalBindings> approvals;
    private final ObjectProvider<TemplateModelPublisher> models;
    private final ObjectProvider<TemplateAppPublisher> apps;
    private final ObjectProvider<TemplateItemLedgerRepository> ledger;
    private final RecordStore store;
    private final ObjectMapper mapper = new ObjectMapper();

    @org.springframework.beans.factory.annotation.Autowired
    public TemplateInstallExecutor(RecordDefinitionService definitions,
                                   DataActionDefinitionService actions,
                                   ObjectProvider<DataAccessPolicyService>
                                           policies,
                                   ObjectProvider<RecordReportService>
                                           reports,
                                   ObjectProvider<RecordPrintService>
                                           prints,
                                   ObjectProvider<TemplateScreenPublisher>
                                           screens,
                                   ObjectProvider<
                                           TemplateSurfaceAccessPort>
                                           surfaceAccess,
                                   ObjectProvider<RecordApprovalBindings>
                                           approvals,
                                   ObjectProvider<TemplateModelPublisher>
                                           models,
                                   ObjectProvider<TemplateAppPublisher>
                                           apps,
                                   ObjectProvider<
                                           TemplateItemLedgerRepository>
                                           ledger,
                                   RecordStore store) {
        this.definitions = definitions;
        this.actions = actions;
        this.policies = policies;
        this.reports = reports;
        this.prints = prints;
        this.screens = screens;
        this.surfaceAccess = surfaceAccess;
        this.approvals = approvals;
        this.models = models;
        this.apps = apps;
        this.ledger = ledger;
        this.store = store;
    }

    /** Constructor tương thích trước marketplace. */
    public TemplateInstallExecutor(RecordDefinitionService definitions,
                                   DataActionDefinitionService actions,
                                   ObjectProvider<DataAccessPolicyService>
                                           policies,
                                   ObjectProvider<RecordReportService>
                                           reports,
                                   ObjectProvider<RecordPrintService>
                                           prints,
                                   ObjectProvider<TemplateScreenPublisher>
                                           screens,
                                   ObjectProvider<
                                           TemplateSurfaceAccessPort>
                                           surfaceAccess,
                                   ObjectProvider<RecordApprovalBindings>
                                           approvals,
                                   RecordStore store) {
        this(definitions, actions, policies, reports, prints, screens,
                surfaceAccess, approvals, null, null, null, store);
    }

    /** Constructor tương thích: chưa cổng bề mặt/khai báo duyệt. */
    public TemplateInstallExecutor(RecordDefinitionService definitions,
                                   DataActionDefinitionService actions,
                                   ObjectProvider<DataAccessPolicyService>
                                           policies,
                                   ObjectProvider<RecordReportService>
                                           reports,
                                   ObjectProvider<RecordPrintService>
                                           prints,
                                   ObjectProvider<TemplateScreenPublisher>
                                           screens,
                                   RecordStore store) {
        this(definitions, actions, policies, reports, prints, screens,
                null, null, null, null, null, store);
    }

    /** Constructor test/cũ: không có bề mặt báo cáo/in/màn hình. */
    public TemplateInstallExecutor(RecordDefinitionService definitions,
                                   DataActionDefinitionService actions,
                                   ObjectProvider<DataAccessPolicyService>
                                           policies,
                                   RecordStore store) {
        this(definitions, actions, policies, null, null, null, null,
                null, null, null, null, store);
    }

    /** Constructor test: có cổng publish màn hình của gói. */
    public TemplateInstallExecutor(RecordDefinitionService definitions,
                                   DataActionDefinitionService actions,
                                   ObjectProvider<DataAccessPolicyService>
                                           policies,
                                   ObjectProvider<TemplateScreenPublisher>
                                           screens,
                                   RecordStore store) {
        this(definitions, actions, policies, null, null, screens,
                null, null, null, null, null, store);
    }

    public record InstallOptions(String cloneSuffix,
                                 boolean includeSample,
                                 boolean includeDependencies) {
        public InstallOptions(String cloneSuffix,
                              boolean includeSample) {
            this(cloneSuffix, includeSample, true);
        }

        public String suffix() {
            return cloneSuffix == null ? "" : cloneSuffix.trim();
        }
    }

    // ---- Xem trước (không ghi) ----

    public TemplateInstallPreview preview(ActorContext actor,
                                          TemplatePackage pkg,
                                          InstallOptions options) {
        TemplatePackage effective = renamed(pkg, options.suffix());
        List<TemplateInstallPreview.Item> items = plan(actor, effective, options.suffix());
        List<String> warnings = new ArrayList<>();
        if ((!effective.reports().isEmpty() && reportService() == null)
                || (!effective.printTemplates().isEmpty()
                        && printService() == null)) {
            // Mã cảnh báo ổn định; UI dịch VI/EN, không hiện câu
            // tiếng Việt cứng ở locale EN.
            warnings.add("REPORT_PRINT_PENDING");
        }
        if (!effective.models().isEmpty() && modelPublisher() == null) {
            warnings.add("MODEL_PENDING");
        }
        if (!effective.appShell().isEmpty() && appPublisher() == null) {
            warnings.add("APP_SHELL_PENDING");
        }
        if (!effective.screens().isEmpty()
                && screenPublisher() == null) {
            warnings.add("SCREEN_PENDING");
        }
        boolean installable = items.stream().noneMatch(i -> i.action()
                == TemplateInstallPreview.ItemAction.CONFLICT);
        return new TemplateInstallPreview(pkg.templateKey(),
                pkg.version(), options.suffix(), installable, items,
                options.includeSample()
                        ? effective.sampleRows().size() : 0,
                warnings);
    }

    private List<TemplateInstallPreview.Item> plan(ActorContext actor,
                                                   TemplatePackage pkg) {
        return plan(actor, pkg, "");
    }

    private List<TemplateInstallPreview.Item> plan(ActorContext actor,
                                                   TemplatePackage pkg,
                                                   String suffix) {
        List<TemplateInstallPreview.Item> items = new ArrayList<>();
        for (RecordTypeDefinition type : pkg.types()) {
            items.add(typeItem(actor, type));
        }
        for (DataActionDefinition action : pkg.actions()) {
            items.add(actionItem(actor, action));
        }
        if (!pkg.grants().isEmpty()) {
            items.add(policyItem(actor, pkg));
        }
        for (TemplatePackage.SurfaceAccess access
                : pkg.surfaceAccess()) {
            items.add(surfaceAccessItem(actor, pkg, access));
        }
        for (TemplatePackage.NamedDefinition report : pkg.reports()) {
            items.add(reportItem(actor, report));
        }
        for (TemplatePackage.NamedDefinition print
                : pkg.printTemplates()) {
            items.add(printItem(actor, print));
        }
        for (TemplatePackage.ScreenDefinition screen : pkg.screens()) {
            items.add(screenItem(actor, pkg, screen, suffix));
        }
        for (RecordApprovalBinding approval : pkg.approvals()) {
            items.add(approvalItem(actor, approval));
        }
        for (TemplatePackage.ModelDefinition model
                : sortedModels(pkg)) {
            items.add(modelItem(actor, pkg, model, suffix));
        }
        if (!pkg.appShell().isEmpty()) {
            items.add(appItem(actor, pkg, suffix));
            for (TemplatePackage.Persona persona : pkg.personas()) {
                items.add(personaItem(actor, pkg, persona, suffix));
            }
        }
        if (!pkg.sampleRows().isEmpty()) {
            items.add(new TemplateInstallPreview.Item(
                    TemplateInstallPreview.ItemKind.SAMPLE,
                    pkg.templateKey(),
                    TemplateInstallPreview.ItemAction.CREATE,
                    pkg.sampleRows().size() + " dòng mẫu"));
        }
        return items.stream()
                .map(item -> withDisplay(pkg, item))
                .toList();
    }

    /**
     * Gắn tên hiển thị VI/EN từ định nghĩa trong gói và làm sạch
     * detail cho màn xem trước: không mã định nghĩa thô, không câu
     * lặp lại badge hành động ("Tạo mới và phát hành" cạnh chip
     * Tạo mới).
     */
    private TemplateInstallPreview.Item withDisplay(
            TemplatePackage pkg, TemplateInstallPreview.Item item) {
        java.util.Map<String, String> labels = switch (item.kind()) {
            case TYPE -> pkg.types().stream()
                    .filter(t -> t.typeKey().equals(item.key()))
                    .findFirst()
                    .map(RecordTypeDefinition::labels)
                    .orElse(java.util.Map.of());
            case ACTION -> pkg.actions().stream()
                    .filter(a -> a.actionKey().equals(item.key()))
                    .findFirst()
                    .map(DataActionDefinition::labels)
                    .orElse(java.util.Map.of());
            case REPORT -> pkg.reports().stream()
                    .filter(r -> r.key().equals(item.key()))
                    .findFirst()
                    .map(TemplatePackage.NamedDefinition::labels)
                    .orElse(java.util.Map.of());
            case PRINT_TEMPLATE -> pkg.printTemplates().stream()
                    .filter(r -> r.key().equals(item.key()))
                    .findFirst()
                    .map(TemplatePackage.NamedDefinition::labels)
                    .orElse(java.util.Map.of());
            case FORM, PAGE -> pkg.screens().stream()
                    .filter(sc -> sc.key().equals(item.key()))
                    .findFirst()
                    .map(TemplatePackage.ScreenDefinition::labels)
                    .orElse(java.util.Map.of());
            case APPROVAL -> pkg.approvals().stream()
                    .filter(a -> a.bindingKey().equals(item.key()))
                    .findFirst()
                    .map(RecordApprovalBinding::labels)
                    .orElse(java.util.Map.of());
            case MODEL -> pkg.models().stream()
                    .filter(m -> (m.modelType() + "/" + m.key())
                            .equals(item.key()))
                    .findFirst()
                    .map(TemplatePackage.ModelDefinition::labels)
                    .orElse(java.util.Map.of());
            case APP -> pkg.workspaceApp() == null
                    ? java.util.Map.of()
                    : pkg.workspaceApp().appLabels();
            case PERSONA -> pkg.personas().stream()
                    .filter(pe -> pe.key().equals(item.key()))
                    .findFirst()
                    .map(TemplatePackage.Persona::labels)
                    .orElse(java.util.Map.of());
            case SURFACE_ACCESS -> pkg.surfaceAccess().stream()
                    .filter(sa -> sa.group().equals(item.key()))
                    .findFirst()
                    .map(TemplatePackage.SurfaceAccess::labels)
                    .orElse(java.util.Map.of());
            case SAMPLE -> pkg.labels();
            default -> item.labels();
        };
        String detail = item.detail();
        if ("Tạo mới và phát hành".equals(detail)) {
            detail = "";
        }
        return new TemplateInstallPreview.Item(item.kind(), item.key(),
                item.action(), detail, labels);
    }

    private TemplateInstallPreview.Item typeItem(ActorContext actor,
                                                 RecordTypeDefinition want) {
        var published = definitions.published(actor.tenantId(),
                want.typeKey());
        if (published.isPresent()) {
            boolean same = canonicalType(published.get())
                    .equals(canonicalType(want));
            return item(TemplateInstallPreview.ItemKind.TYPE,
                    want.typeKey(),
                    same ? TemplateInstallPreview.ItemAction
                                    .ALREADY_INSTALLED
                            : TemplateInstallPreview.ItemAction.CONFLICT,
                    same ? "Đã có đúng nội dung gói"
                            : "Đã có loại trùng mã khác nội dung, "
                                    + "không ghi đè");
        }
        var draft = definitions.draft(actor.tenantId(), want.typeKey());
        if (draft.isPresent()) {
            boolean same = canonicalType(draft.get())
                    .equals(canonicalType(want));
            return item(TemplateInstallPreview.ItemKind.TYPE,
                    want.typeKey(),
                    same ? TemplateInstallPreview.ItemAction.CREATE
                            : TemplateInstallPreview.ItemAction.CONFLICT,
                    same ? "Draft đúng nội dung gói, cài sẽ publish"
                            : "Đang có draft trùng mã khác nội dung, "
                                    + "không ghi đè");
        }
        return item(TemplateInstallPreview.ItemKind.TYPE, want.typeKey(),
                TemplateInstallPreview.ItemAction.CREATE,
                "Tạo mới và phát hành");
    }

    private TemplateInstallPreview.Item actionItem(ActorContext actor,
                                                   DataActionDefinition want) {
        var published = findAction(actor, want.actionKey(), true);
        if (published != null) {
            boolean same = canonicalAction(published)
                    .equals(canonicalAction(want));
            return item(TemplateInstallPreview.ItemKind.ACTION,
                    want.actionKey(),
                    same ? TemplateInstallPreview.ItemAction
                                    .ALREADY_INSTALLED
                            : TemplateInstallPreview.ItemAction.CONFLICT,
                    same ? "Đã có đúng nội dung gói"
                            : "Đã có hành động trùng mã khác nội dung, "
                                    + "không ghi đè");
        }
        var draft = findAction(actor, want.actionKey(), false);
        if (draft != null) {
            boolean same = canonicalAction(draft)
                    .equals(canonicalAction(want));
            return item(TemplateInstallPreview.ItemKind.ACTION,
                    want.actionKey(),
                    same ? TemplateInstallPreview.ItemAction.CREATE
                            : TemplateInstallPreview.ItemAction.CONFLICT,
                    same ? "Draft đúng nội dung gói, cài sẽ publish"
                            : "Đang có draft trùng mã khác nội dung, "
                                    + "không ghi đè");
        }
        return item(TemplateInstallPreview.ItemKind.ACTION,
                want.actionKey(),
                TemplateInstallPreview.ItemAction.CREATE,
                "Tạo mới và phát hành");
    }

    private DataActionDefinition findAction(ActorContext actor,
                                            String actionKey,
                                            boolean published) {
        try {
            if (published) {
                DataActionDefinition current = actions.current(actor,
                        actionKey);
                return current.status()
                        == DataActionDefinition.Status.PUBLISHED
                        ? current : null;
            }
            return actions.draft(actor, actionKey).orElse(null);
        } catch (RecordStoreException e) {
            return null;
        }
    }

    private TemplateInstallPreview.Item policyItem(ActorContext actor,
                                                   TemplatePackage pkg) {
        DataAccessPolicyService service = policies.getIfAvailable();
        if (service == null) {
            return item(TemplateInstallPreview.ItemKind.POLICY,
                    DataAccessPolicy.DEFAULT_POLICY_KEY,
                    TemplateInstallPreview.ItemAction.CONFLICT,
                    "Chính sách phân quyền chưa sẵn sàng");
        }
        if (!actor.groups().contains("admin")) {
            // Designer xem diff khong doc grant hien hanh (quan tri
            // chinh sach chi admin); chi neu hanh dong hop nhat.
            return item(TemplateInstallPreview.ItemKind.POLICY,
                    DataAccessPolicy.DEFAULT_POLICY_KEY,
                    TemplateInstallPreview.ItemAction.MERGE,
                    "Hợp nhất " + pkg.grants().size()
                            + " quyền dữ liệu của gói");
        }
        Set<String> existing = grantKeys(service
                .published(actor, DataAccessPolicy.DEFAULT_POLICY_KEY)
                .map(DataAccessPolicy::safeGrants).orElse(List.of()));
        long missing = pkg.grants().stream()
                .filter(g -> !existing.contains(canonicalGrant(g)))
                .count();
        return item(TemplateInstallPreview.ItemKind.POLICY,
                DataAccessPolicy.DEFAULT_POLICY_KEY,
                missing == 0 ? TemplateInstallPreview.ItemAction
                                .ALREADY_INSTALLED
                        : TemplateInstallPreview.ItemAction.MERGE,
                missing == 0 ? "Quyền dữ liệu của gói đã có đủ"
                        : "Hợp nhất " + missing
                                + " quyền dữ liệu vào chính sách");
    }

    private static TemplateInstallPreview.Item item(
            TemplateInstallPreview.ItemKind kind, String key,
            TemplateInstallPreview.ItemAction action, String detail) {
        return new TemplateInstallPreview.Item(kind, key, action,
                detail);
    }

    // ---- Cài ----

    public TemplateInstallResult install(ActorContext actor,
                                         TemplatePackage pkg,
                                         InstallOptions options) {
        TemplatePackage effective = renamed(pkg, options.suffix());
        List<TemplateInstallResult.Step> steps = new ArrayList<>();
        List<TemplateInstallPreview.Item> plan = plan(actor, effective, options.suffix());
        boolean conflict = plan.stream().anyMatch(i -> i.action()
                == TemplateInstallPreview.ItemAction.CONFLICT);
        if (conflict) {
            plan.stream()
                    .filter(i -> i.action()
                            == TemplateInstallPreview.ItemAction
                                    .CONFLICT)
                    .forEach(i -> steps.add(step(i.kind().name(),
                            i.key(),
                            TemplateInstallResult.StepOutcome.CONFLICT,
                            i.detail())));
            return result(pkg, options,
                    TemplateInstallResult.Status.BLOCKED, steps, actor);
        }
        boolean changed = false;
        try {
            for (RecordTypeDefinition type : effective.types()) {
                TemplateInstallResult.Step s = installType(actor, type);
                steps.add(s);
                changed |= s.outcome()
                        == TemplateInstallResult.StepOutcome.CREATED;
            }
            for (DataActionDefinition action : effective.actions()) {
                TemplateInstallResult.Step s =
                        installAction(actor, action);
                steps.add(s);
                changed |= s.outcome()
                        == TemplateInstallResult.StepOutcome.CREATED;
            }
            if (!effective.grants().isEmpty()) {
                TemplateInstallResult.Step s =
                        installPolicy(actor, effective);
                steps.add(s);
                changed |= s.outcome()
                        == TemplateInstallResult.StepOutcome.MERGED;
            }
            for (TemplatePackage.SurfaceAccess access
                    : effective.surfaceAccess()) {
                TemplateInstallResult.Step s =
                        installSurfaceAccess(actor, effective, access);
                steps.add(s);
                changed |= s.outcome()
                        == TemplateInstallResult.StepOutcome.CREATED
                        || s.outcome()
                                == TemplateInstallResult.StepOutcome
                                        .MERGED;
            }
        } catch (RuntimeException e) {
            steps.add(step("INSTALL", pkg.templateKey(),
                    TemplateInstallResult.StepOutcome.FAILED,
                    safeMessage(e)));
            return result(pkg, options,
                    TemplateInstallResult.Status.PARTIAL, steps, actor);
        }
        for (TemplatePackage.NamedDefinition report
                : effective.reports()) {
            TemplateInstallResult.Step s = installReport(actor, report);
            steps.add(s);
            changed |= s.outcome()
                    == TemplateInstallResult.StepOutcome.CREATED;
            if (s.outcome()
                    == TemplateInstallResult.StepOutcome.FAILED
                    || s.outcome()
                            == TemplateInstallResult.StepOutcome
                                    .CONFLICT) {
                return result(pkg, options,
                        TemplateInstallResult.Status.PARTIAL, steps,
                        actor);
            }
        }
        for (TemplatePackage.NamedDefinition print
                : effective.printTemplates()) {
            TemplateInstallResult.Step s = installPrint(actor, print);
            steps.add(s);
            changed |= s.outcome()
                    == TemplateInstallResult.StepOutcome.CREATED;
            if (s.outcome()
                    == TemplateInstallResult.StepOutcome.FAILED
                    || s.outcome()
                            == TemplateInstallResult.StepOutcome
                                    .CONFLICT) {
                return result(pkg, options,
                        TemplateInstallResult.Status.PARTIAL, steps,
                        actor);
            }
        }
        for (TemplatePackage.ScreenDefinition screen
                : effective.screens()) {
            TemplateInstallResult.Step s =
                    installScreen(actor, effective, screen, options.suffix());
            steps.add(s);
            changed |= s.outcome()
                    == TemplateInstallResult.StepOutcome.CREATED;
            if (s.outcome()
                    == TemplateInstallResult.StepOutcome.FAILED
                    || s.outcome()
                            == TemplateInstallResult.StepOutcome
                                    .CONFLICT) {
                return result(pkg, options,
                        TemplateInstallResult.Status.PARTIAL, steps,
                        actor);
            }
        }
        for (RecordApprovalBinding approval
                : effective.approvals()) {
            TemplateInstallResult.Step s =
                    installApproval(actor, approval);
            steps.add(s);
            changed |= s.outcome()
                    == TemplateInstallResult.StepOutcome.CREATED;
            if (s.outcome()
                    == TemplateInstallResult.StepOutcome.FAILED
                    || s.outcome()
                            == TemplateInstallResult.StepOutcome
                                    .CONFLICT) {
                return result(pkg, options,
                        TemplateInstallResult.Status.PARTIAL, steps,
                        actor);
            }
        }
        for (TemplatePackage.ModelDefinition model
                : sortedModels(effective)) {
            TemplateInstallResult.Step s = installModel(actor,
                    effective, model, options.suffix());
            steps.add(s);
            changed |= s.outcome()
                    == TemplateInstallResult.StepOutcome.CREATED
                    || s.outcome()
                            == TemplateInstallResult.StepOutcome
                                    .UPGRADED;
            if (s.outcome()
                    == TemplateInstallResult.StepOutcome.FAILED
                    || s.outcome()
                            == TemplateInstallResult.StepOutcome
                                    .CONFLICT) {
                return result(pkg, options,
                        TemplateInstallResult.Status.PARTIAL, steps,
                        actor);
            }
        }
        if (!effective.appShell().isEmpty()) {
            TemplateInstallResult.Step s = installApp(actor, effective,
                    options.suffix());
            steps.add(s);
            changed |= s.outcome()
                    == TemplateInstallResult.StepOutcome.CREATED
                    || s.outcome()
                            == TemplateInstallResult.StepOutcome
                                    .UPGRADED;
            for (TemplatePackage.Persona persona
                    : effective.personas()) {
                steps.add(step("PERSONA", persona.key(),
                        s.outcome() == TemplateInstallResult
                                .StepOutcome.DEFERRED
                                ? TemplateInstallResult.StepOutcome
                                        .DEFERRED
                                : TemplateInstallResult.StepOutcome
                                        .MERGED,
                        "Persona " + persona.key() + " theo group "
                                + persona.groups()));
            }
            if (s.outcome()
                    == TemplateInstallResult.StepOutcome.FAILED
                    || s.outcome()
                            == TemplateInstallResult.StepOutcome
                                    .CONFLICT) {
                return result(pkg, options,
                        TemplateInstallResult.Status.PARTIAL, steps,
                        actor);
            }
        }
        if (options.includeSample()
                && !effective.sampleRows().isEmpty()) {
            TemplateInstallResult.Step s =
                    installSample(actor, effective, options.suffix());
            steps.add(s);
            changed |= s.outcome()
                    == TemplateInstallResult.StepOutcome.CREATED;
            if (s.outcome()
                    == TemplateInstallResult.StepOutcome.FAILED
                    || s.outcome()
                            == TemplateInstallResult.StepOutcome
                                    .CONFLICT) {
                return result(pkg, options,
                        TemplateInstallResult.Status.PARTIAL, steps,
                        actor);
            }
        }
        return result(pkg, options,
                changed ? TemplateInstallResult.Status.INSTALLED
                        : TemplateInstallResult.Status.ALREADY_INSTALLED,
                steps, actor);
    }


    private RecordReportService reportService() {
        return reports == null ? null : reports.getIfAvailable();
    }

    private RecordPrintService printService() {
        return prints == null ? null : prints.getIfAvailable();
    }

    private TemplateScreenPublisher screenPublisher() {
        return screens == null ? null : screens.getIfAvailable();
    }

    private TemplateScreenPublisher.Screen screenOf(
            TemplatePackage pkg,
            TemplatePackage.ScreenDefinition screen) {
        TemplatePackage.WorkspaceApp workspaceApp =
                pkg.workspaceApp();
        if (workspaceApp == null) {
            return new TemplateScreenPublisher.Screen(screen.key(),
                    screen.modelType(), screen.labels(),
                    mapper.writeValueAsString(screen.schema()));
        }
        return new TemplateScreenPublisher.Screen(screen.key(),
                screen.modelType(), screen.labels(),
                mapper.writeValueAsString(screen.schema()),
                workspaceApp.workspaceKey(),
                workspaceApp.workspaceName(), workspaceApp.appKey(),
                workspaceApp.appName());
    }

    private TemplateInstallPreview.Item screenItem(
            ActorContext actor,
            TemplatePackage pkg,
            TemplatePackage.ScreenDefinition screen) {
        return screenItem(actor, pkg, screen, "");
    }

    private TemplateInstallPreview.Item screenItem(
            ActorContext actor,
            TemplatePackage pkg,
            TemplatePackage.ScreenDefinition screen, String suffix) {
        TemplateInstallPreview.ItemKind kind = "page"
                .equals(screen.modelType())
                ? TemplateInstallPreview.ItemKind.PAGE
                : TemplateInstallPreview.ItemKind.FORM;
        TemplateScreenPublisher publisher = screenPublisher();
        if (publisher == null) {
            return item(kind, screen.key(),
                    TemplateInstallPreview.ItemAction.DEFERRED,
                    "Chờ bề mặt Design sẵn sàng");
        }
        TemplateScreenPublisher.Screen wanted = screenOf(pkg, screen);
        return switch (publisher.state(actor.tenantId(), wanted)) {
            case CREATE -> item(kind, screen.key(),
                    TemplateInstallPreview.ItemAction.CREATE,
                    "Tạo mới và phát hành");
            case ALREADY_INSTALLED -> item(kind, screen.key(),
                    TemplateInstallPreview.ItemAction
                            .ALREADY_INSTALLED,
                    "Đã có đúng nội dung gói");
            case CONFLICT -> upgradeable(actor, pkg, suffix,
                    kind.name(), screen.key(),
                    publisher.currentHash(actor.tenantId(), wanted))
                    ? item(kind, screen.key(),
                            TemplateInstallPreview.ItemAction.UPGRADE,
                            "Đã cài từ gói, chưa tuỳ biến, nâng cấp"
                                    + " lên nội dung mới")
                    : item(kind, screen.key(),
                            TemplateInstallPreview.ItemAction.CONFLICT,
                            "Đã có màn hình trùng mã khác nội dung"
                                    + " hoặc đã tuỳ biến sau khi cài,"
                                    + " giữ nguyên, không ghi đè");
        };
    }

    private TemplateInstallResult.Step installScreen(
            ActorContext actor,
            TemplatePackage pkg,
            TemplatePackage.ScreenDefinition screen) {
        return installScreen(actor, pkg, screen, "");
    }

    private TemplateInstallResult.Step installScreen(
            ActorContext actor,
            TemplatePackage pkg,
            TemplatePackage.ScreenDefinition screen, String suffix) {
        String kind = "page".equals(screen.modelType())
                ? "PAGE" : "FORM";
        TemplateScreenPublisher publisher = screenPublisher();
        if (publisher == null) {
            return step(kind, screen.key(),
                    TemplateInstallResult.StepOutcome.DEFERRED,
                    "Chờ bề mặt Design sẵn sàng");
        }
        TemplateScreenPublisher.Screen wanted = screenOf(pkg, screen);
        try {
            TemplateScreenPublisher.State state = publisher.publish(
                    actor.tenantId(), actor.userId(), wanted);
            if (state == TemplateScreenPublisher.State.CONFLICT
                    && upgradeable(actor, pkg, suffix, kind,
                            screen.key(),
                            publisher.currentHash(actor.tenantId(),
                                    wanted))) {
                state = publisher.publishUpgrade(actor.tenantId(),
                        actor.userId(), wanted);
                recordLedger(actor, pkg, suffix, kind, screen.key(),
                        publisher.hashOf(wanted.schemaJson()),
                        wanted.schemaJson());
                return step(kind, screen.key(),
                        TemplateInstallResult.StepOutcome.UPGRADED,
                        "Đã nâng cấp màn hình chưa tuỳ biến");
            }
            if (state != TemplateScreenPublisher.State.CONFLICT) {
                recordLedger(actor, pkg, suffix, kind, screen.key(),
                        publisher.hashOf(wanted.schemaJson()),
                        wanted.schemaJson());
            }
            return switch (state) {
                case CREATE -> step(kind, screen.key(),
                        TemplateInstallResult.StepOutcome.CREATED,
                        "Đã tạo + publish");
                case ALREADY_INSTALLED -> step(kind, screen.key(),
                        TemplateInstallResult.StepOutcome
                                .ALREADY_INSTALLED,
                        "Đã có đúng nội dung gói, không ghi đè");
                case CONFLICT -> step(kind, screen.key(),
                        TemplateInstallResult.StepOutcome.CONFLICT,
                        "Đã có màn hình trùng mã khác nội dung hoặc"
                                + " đã tuỳ biến, giữ nguyên");
            };
        } catch (RuntimeException e) {
            return step(kind, screen.key(),
                    TemplateInstallResult.StepOutcome.FAILED,
                    safeMessage(e));
        }
    }

    /**
     * Trạng thái báo cáo của gói như loại/hành động/màn hình:
     * published đúng nội dung = đã cài, published/draft trùng mã
     * khác nội dung = xung đột chặn toàn bộ (không ghi đè, kể cả
     * draft đang soạn dở), draft đúng nội dung = cài sẽ publish.
     * Published đúng nội dung mà có draft khác (đang soạn bản
     * mới) vẫn là đã cài và draft được giữ nguyên.
     */
    private TemplateInstallPreview.Item reportItem(
            ActorContext actor,
            TemplatePackage.NamedDefinition named) {
        RecordReportService service = reportService();
        if (service == null) {
            return item(TemplateInstallPreview.ItemKind.REPORT,
                    named.key(),
                    TemplateInstallPreview.ItemAction.DEFERRED,
                    "Chờ bề mặt báo cáo sẵn sàng");
        }
        if (named.key().length() > ReportLimits.MAX_KEY_LENGTH) {
            return item(TemplateInstallPreview.ItemKind.REPORT,
                    named.key(),
                    TemplateInstallPreview.ItemAction.CONFLICT,
                    "Mã báo cáo vượt trần "
                            + ReportLimits.MAX_KEY_LENGTH
                            + " ký tự, chọn hậu tố ngắn hơn");
        }
        String want = canonicalReport(desiredReport(actor, named));
        var published = service.publishedOf(actor, named.key());
        if (published.isPresent()) {
            boolean same = canonicalReport(published.get())
                    .equals(want);
            return item(TemplateInstallPreview.ItemKind.REPORT,
                    named.key(),
                    same ? TemplateInstallPreview.ItemAction
                                    .ALREADY_INSTALLED
                            : TemplateInstallPreview.ItemAction.CONFLICT,
                    same ? "Đã có đúng nội dung gói"
                            : "Đã có báo cáo trùng mã khác nội dung, "
                                    + "không ghi đè");
        }
        var draft = service.draftOf(actor, named.key());
        if (draft.isPresent()) {
            boolean same = canonicalReport(draft.get()).equals(want);
            return item(TemplateInstallPreview.ItemKind.REPORT,
                    named.key(),
                    same ? TemplateInstallPreview.ItemAction.CREATE
                            : TemplateInstallPreview.ItemAction.CONFLICT,
                    same ? "Draft đúng nội dung gói, cài sẽ publish"
                            : "Đang có draft báo cáo trùng mã khác "
                                    + "nội dung, không ghi đè");
        }
        return item(TemplateInstallPreview.ItemKind.REPORT,
                named.key(), TemplateInstallPreview.ItemAction.CREATE,
                "Tạo mới và phát hành");
    }

    private TemplateInstallPreview.Item printItem(
            ActorContext actor,
            TemplatePackage.NamedDefinition named) {
        RecordPrintService service = printService();
        if (service == null) {
            return item(TemplateInstallPreview.ItemKind.PRINT_TEMPLATE,
                    named.key(),
                    TemplateInstallPreview.ItemAction.DEFERRED,
                    "Chờ bề mặt mẫu in sẵn sàng");
        }
        if (named.key().length() > ReportLimits.MAX_KEY_LENGTH) {
            return item(TemplateInstallPreview.ItemKind.PRINT_TEMPLATE,
                    named.key(),
                    TemplateInstallPreview.ItemAction.CONFLICT,
                    "Mã mẫu in vượt trần "
                            + ReportLimits.MAX_KEY_LENGTH
                            + " ký tự, chọn hậu tố ngắn hơn");
        }
        String want = canonicalPrint(desiredPrint(actor, named));
        var published = service.publishedOf(actor, named.key());
        if (published.isPresent()) {
            boolean same = canonicalPrint(published.get()).equals(want);
            return item(TemplateInstallPreview.ItemKind.PRINT_TEMPLATE,
                    named.key(),
                    same ? TemplateInstallPreview.ItemAction
                                    .ALREADY_INSTALLED
                            : TemplateInstallPreview.ItemAction.CONFLICT,
                    same ? "Đã có đúng nội dung gói"
                            : "Đã có mẫu in trùng mã khác nội dung, "
                                    + "không ghi đè");
        }
        var draft = service.draftOf(actor, named.key());
        if (draft.isPresent()) {
            boolean same = canonicalPrint(draft.get()).equals(want);
            return item(TemplateInstallPreview.ItemKind.PRINT_TEMPLATE,
                    named.key(),
                    same ? TemplateInstallPreview.ItemAction.CREATE
                            : TemplateInstallPreview.ItemAction.CONFLICT,
                    same ? "Draft đúng nội dung gói, cài sẽ publish"
                            : "Đang có draft mẫu in trùng mã khác "
                                    + "nội dung, không ghi đè");
        }
        return item(TemplateInstallPreview.ItemKind.PRINT_TEMPLATE,
                named.key(), TemplateInstallPreview.ItemAction.CREATE,
                "Tạo mới và phát hành");
    }

    private TemplateInstallResult.Step installReport(
            ActorContext actor,
            TemplatePackage.NamedDefinition named) {
        RecordReportService service = reportService();
        if (service == null) {
            return step("REPORT", named.key(),
                    TemplateInstallResult.StepOutcome.DEFERRED,
                    "Chờ bề mặt báo cáo sẵn sàng");
        }
        try {
            String want = canonicalReport(desiredReport(actor, named));
            var published = service.publishedOf(actor, named.key());
            if (published.isPresent()) {
                boolean same = canonicalReport(published.get())
                        .equals(want);
                return step("REPORT", named.key(),
                        same ? TemplateInstallResult.StepOutcome
                                        .ALREADY_INSTALLED
                                : TemplateInstallResult.StepOutcome
                                        .CONFLICT,
                        same ? "Đã có đúng nội dung gói, không ghi đè"
                                : "Đã có báo cáo trùng mã khác nội "
                                        + "dung, không ghi đè");
            }
            var draft = service.draftOf(actor, named.key());
            if (draft.isPresent()
                    && !canonicalReport(draft.get()).equals(want)) {
                return step("REPORT", named.key(),
                        TemplateInstallResult.StepOutcome.CONFLICT,
                        "Đang có draft báo cáo trùng mã khác nội "
                                + "dung, không ghi đè");
            }
            if (draft.isEmpty()) {
                service.saveDraft(actor, desiredReport(actor, named));
            }
            service.publish(actor, named.key());
            return step("REPORT", named.key(),
                    TemplateInstallResult.StepOutcome.CREATED,
                    "Đã tạo + publish");
        } catch (RuntimeException e) {
            return step("REPORT", named.key(),
                    TemplateInstallResult.StepOutcome.FAILED,
                    safeMessage(e));
        }
    }

    private TemplateInstallResult.Step installPrint(
            ActorContext actor,
            TemplatePackage.NamedDefinition named) {
        RecordPrintService service = printService();
        if (service == null) {
            return step("PRINT_TEMPLATE", named.key(),
                    TemplateInstallResult.StepOutcome.DEFERRED,
                    "Chờ bề mặt mẫu in sẵn sàng");
        }
        try {
            String want = canonicalPrint(desiredPrint(actor, named));
            var published = service.publishedOf(actor, named.key());
            if (published.isPresent()) {
                boolean same = canonicalPrint(published.get())
                        .equals(want);
                return step("PRINT_TEMPLATE", named.key(),
                        same ? TemplateInstallResult.StepOutcome
                                        .ALREADY_INSTALLED
                                : TemplateInstallResult.StepOutcome
                                        .CONFLICT,
                        same ? "Đã có đúng nội dung gói, không ghi đè"
                                : "Đã có mẫu in trùng mã khác nội "
                                        + "dung, không ghi đè");
            }
            var draft = service.draftOf(actor, named.key());
            if (draft.isPresent()
                    && !canonicalPrint(draft.get()).equals(want)) {
                return step("PRINT_TEMPLATE", named.key(),
                        TemplateInstallResult.StepOutcome.CONFLICT,
                        "Đang có draft mẫu in trùng mã khác nội "
                                + "dung, không ghi đè");
            }
            if (draft.isEmpty()) {
                service.saveDraft(actor, desiredPrint(actor, named));
            }
            service.publish(actor, named.key());
            return step("PRINT_TEMPLATE", named.key(),
                    TemplateInstallResult.StepOutcome.CREATED,
                    "Đã tạo + publish");
        } catch (RuntimeException e) {
            return step("PRINT_TEMPLATE", named.key(),
                    TemplateInstallResult.StepOutcome.FAILED,
                    safeMessage(e));
        }
    }

    /** Định nghĩa báo cáo gói muốn cài, dựng từ thân JSON của gói. */
    private static ReportDefinition desiredReport(
            ActorContext actor,
            TemplatePackage.NamedDefinition named) {
        Map<String, Object> def = named.definition() == null
                ? Map.of() : named.definition();
        List<ReportDefinition.Measure> measures = new ArrayList<>();
        if (def.get("measures") instanceof List<?> rawMeasures) {
            for (Object raw : rawMeasures) {
                if (raw instanceof Map<?, ?> measure) {
                    measures.add(new ReportDefinition.Measure(
                            text(measure.get("function")),
                            text(measure.get("field")),
                            textMap(measure.get("labels"))));
                }
            }
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> filter = def.get("filter")
                instanceof Map<?, ?> rawFilter
                ? (Map<String, Object>) rawFilter : null;
        return new ReportDefinition(actor.tenantId(), named.key(), 0,
                null, named.labels(), text(def.get("sourceTypeKey")),
                text(def.get("groupByField")), measures, filter,
                text(def.get("timeField")), text(def.get("timeBucket")),
                text(def.get("chartType")), null);
    }

    /** Định nghĩa mẫu in gói muốn cài, dựng từ thân JSON của gói. */
    private static PrintTemplateDefinition desiredPrint(
            ActorContext actor,
            TemplatePackage.NamedDefinition named) {
        Map<String, Object> def = named.definition() == null
                ? Map.of() : named.definition();
        String title = text(def.get("title"));
        if (title == null) {
            title = text(def.get("titleField"));
        }
        return new PrintTemplateDefinition(actor.tenantId(),
                named.key(), 0, null, named.labels(),
                text(def.get("typeKey")), title,
                textList(def.get("fields")),
                text(def.get("childField")),
                textList(def.get("childFields")),
                textList(def.get("totalFields")), null);
    }

    /**
     * Chuẩn hoá so nội dung báo cáo: bỏ tenant/version/status/hash,
     * nhãn sắp khoá, hàm chỉ tiêu viết thường, chuỗi cắt khoảng
     * trắng và hạ thường ở trường service tự hạ (kỳ/biểu đồ) —
     * cùng nội dung qua vòng draft→publish phải khớp gói.
     */
    private String canonicalReport(ReportDefinition def) {
        ReportDefinition normalized = new ReportDefinition(null,
                def.reportKey(), 0, ReportDefinition.Status.DRAFT,
                new TreeMap<>(def.labels()),
                trimText(def.sourceTypeKey()),
                trimText(def.groupByField()),
                def.measures().stream()
                        .map(m -> new ReportDefinition.Measure(
                                lowerText(m.function()),
                                trimText(m.field()),
                                new TreeMap<>(m.labels())))
                        .toList(),
                sortDeepMap(def.filter()), trimText(def.timeField()),
                lowerText(def.timeBucket()), lowerText(def.chartType()),
                null);
        return mapper.writeValueAsString(normalized);
    }

    private String canonicalPrint(PrintTemplateDefinition def) {
        PrintTemplateDefinition normalized =
                new PrintTemplateDefinition(null, def.templateKey(), 0,
                        PrintTemplateDefinition.Status.DRAFT,
                        new TreeMap<>(def.labels()),
                        trimText(def.typeKey()), trimText(def.title()),
                        def.fields(), trimText(def.childField()),
                        def.childFields(), def.totalFields(), null);
        return mapper.writeValueAsString(normalized);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> sortDeepMap(
            Map<String, Object> value) {
        return value == null ? null
                : (Map<String, Object>) sortDeep(value);
    }

    private static Object sortDeep(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new TreeMap<>();
            map.forEach((k, v) -> sorted.put(String.valueOf(k),
                    sortDeep(v)));
            return sorted;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(
                    TemplateInstallExecutor::sortDeep).toList();
        }
        return value;
    }

    private static Map<String, String> textMap(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        map.forEach((k, v) -> {
            if (k != null && v != null) {
                out.put(String.valueOf(k), String.valueOf(v));
            }
        });
        return out;
    }

    private static String trimText(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String lowerText(String value) {
        String trimmed = trimText(value);
        return trimmed == null ? null
                : trimmed.toLowerCase(java.util.Locale.ROOT);
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static List<String> textList(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        return list.stream().map(String::valueOf).toList();
    }

    private TemplateInstallResult.Step installType(ActorContext actor,
                                                   RecordTypeDefinition want) {
        var published = definitions.published(actor.tenantId(),
                want.typeKey());
        if (published.isPresent()) {
            return step("TYPE", want.typeKey(),
                    TemplateInstallResult.StepOutcome.ALREADY_INSTALLED,
                    "Đã có đúng nội dung gói");
        }
        var draft = definitions.draft(actor.tenantId(), want.typeKey());
        if (draft.isEmpty()) {
            definitions.saveDraft(actor.tenantId(), actor.userId(),
                    withTenant(want, actor.tenantId()));
        }
        definitions.publish(actor.tenantId(), actor.userId(),
                want.typeKey());
        return step("TYPE", want.typeKey(),
                TemplateInstallResult.StepOutcome.CREATED,
                "Đã tạo + publish");
    }

    private TemplateInstallResult.Step installAction(ActorContext actor,
                                                     DataActionDefinition want) {
        if (findAction(actor, want.actionKey(), true) != null) {
            return step("ACTION", want.actionKey(),
                    TemplateInstallResult.StepOutcome.ALREADY_INSTALLED,
                    "Đã có đúng nội dung gói");
        }
        if (findAction(actor, want.actionKey(), false) == null) {
            actions.saveDraft(actor, want);
        }
        actions.publish(actor, want.actionKey());
        return step("ACTION", want.actionKey(),
                TemplateInstallResult.StepOutcome.CREATED,
                "Đã tạo + publish");
    }

    private TemplateInstallResult.Step installPolicy(ActorContext actor,
                                                     TemplatePackage pkg) {
        DataAccessPolicyService service = policies.getIfAvailable();
        if (service == null) {
            throw new RecordStoreException(
                    com.example.spike.recordstore.api.TemplateErrorCodes
                            .UNAVAILABLE,
                    "Chính sách phân quyền chưa sẵn sàng");
        }
        String key = DataAccessPolicy.DEFAULT_POLICY_KEY;
        List<DataGrant> existing = service.published(actor, key)
                .map(DataAccessPolicy::safeGrants).orElse(List.of());
        Set<String> existingKeys = grantKeys(existing);
        List<DataGrant> merged = new ArrayList<>(existing);
        pkg.grants().stream()
                .filter(g -> !existingKeys.contains(canonicalGrant(g)))
                .forEach(merged::add);
        if (merged.size() == existing.size()) {
            return step("POLICY", key,
                    TemplateInstallResult.StepOutcome.ALREADY_INSTALLED,
                    "Grant của gói đã có đủ");
        }
        var draft = service.draft(actor, key);
        if (draft.isPresent()
                && !grantKeys(draft.get().safeGrants())
                        .equals(grantKeys(merged))) {
            throw new RecordStoreException(
                    com.example.spike.recordstore.api.TemplateErrorCodes
                            .CONFLICT,
                    "Đang có draft chính sách soạn dở khác nội dung "
                            + "hợp nhất; publish hoặc bỏ draft đó trước");
        }
        if (draft.isEmpty()) {
            service.saveDraft(actor, new DataAccessPolicy(
                    actor.tenantId(), key, 0,
                    DataAccessPolicy.Status.DRAFT, merged, null));
        }
        service.publish(actor, key);
        return step("POLICY", key,
                TemplateInstallResult.StepOutcome.MERGED,
                "Đã hợp nhất " + (merged.size() - existing.size())
                        + " grant + publish");
    }


    private TemplateSurfaceAccessPort surfaceAccessPort() {
        return surfaceAccess == null ? null
                : surfaceAccess.getIfAvailable();
    }

    private static TemplateSurfaceAccessPort.SurfaceGrant surfaceGrant(
            TemplatePackage pkg,
            TemplatePackage.SurfaceAccess access) {
        return new TemplateSurfaceAccessPort.SurfaceGrant(pkg.templateKey(),
                access.group(), access.labels(),
                access.permissions());
    }

    private TemplateInstallPreview.Item surfaceAccessItem(
            ActorContext actor, TemplatePackage pkg,
            TemplatePackage.SurfaceAccess access) {
        // Chỉ số lượng quyền, không liệt kê mã permission thô
        // trên màn hình xem trước.
        String groupName = access.labels().getOrDefault("vi",
                access.labels().getOrDefault("en", access.group()));
        String detail = "Nhóm " + groupName + " nhận "
                + access.permissions().size() + " quyền bề mặt";
        TemplateSurfaceAccessPort port = surfaceAccessPort();
        if (port == null) {
            return item(
                    TemplateInstallPreview.ItemKind.SURFACE_ACCESS,
                    access.group(),
                    TemplateInstallPreview.ItemAction.CONFLICT,
                    "Bề mặt phân quyền chưa sẵn sàng; " + detail);
        }
        try {
            return switch (port.state(actor.tenantId(),
                    surfaceGrant(pkg, access))) {
                case CREATE -> item(
                        TemplateInstallPreview.ItemKind.SURFACE_ACCESS,
                        access.group(),
                        TemplateInstallPreview.ItemAction.CREATE,
                        detail);
                case MERGE -> item(
                        TemplateInstallPreview.ItemKind.SURFACE_ACCESS,
                        access.group(),
                        TemplateInstallPreview.ItemAction.MERGE,
                        detail);
                case ALREADY_INSTALLED -> item(
                        TemplateInstallPreview.ItemKind.SURFACE_ACCESS,
                        access.group(),
                        TemplateInstallPreview.ItemAction
                                .ALREADY_INSTALLED,
                        detail);
                case CONFLICT -> item(
                        TemplateInstallPreview.ItemKind.SURFACE_ACCESS,
                        access.group(),
                        TemplateInstallPreview.ItemAction.CONFLICT,
                        "Vai trò bề mặt trùng mã khác nội dung hoặc "
                                + "quyền không hợp lệ; "
                                + detail);
            };
        } catch (RuntimeException e) {
            return item(
                    TemplateInstallPreview.ItemKind.SURFACE_ACCESS,
                    access.group(),
                    TemplateInstallPreview.ItemAction.CONFLICT,
                    safeMessage(e));
        }
    }

    private RecordApprovalBindings approvalService() {
        return approvals == null ? null : approvals.getIfAvailable();
    }

    private TemplateInstallPreview.Item approvalItem(
            ActorContext actor, RecordApprovalBinding want) {
        RecordApprovalBindings service = approvalService();
        if (service == null) {
            return item(TemplateInstallPreview.ItemKind.APPROVAL,
                    want.bindingKey(),
                    TemplateInstallPreview.ItemAction.DEFERRED,
                    "Hàng đợi duyệt chờ bề mặt Work sẵn sàng");
        }
        var existing = service.find(actor.tenantId(),
                want.bindingKey());
        if (existing.isEmpty()) {
            return item(TemplateInstallPreview.ItemKind.APPROVAL,
                    want.bindingKey(),
                    TemplateInstallPreview.ItemAction.CREATE,
                    "Tạo hàng đợi duyệt");
        }
        boolean same = existing.get().equals(want);
        return item(TemplateInstallPreview.ItemKind.APPROVAL,
                want.bindingKey(),
                same ? TemplateInstallPreview.ItemAction
                                .ALREADY_INSTALLED
                        : TemplateInstallPreview.ItemAction.CONFLICT,
                same ? "Đã có đúng nội dung gói"
                        : "Đã có khai báo duyệt trùng mã khác nội "
                                + "dung, không ghi đè");
    }

    private TemplateInstallResult.Step installApproval(
            ActorContext actor, RecordApprovalBinding want) {
        RecordApprovalBindings service = approvalService();
        if (service == null) {
            return step("APPROVAL", want.bindingKey(),
                    TemplateInstallResult.StepOutcome.DEFERRED,
                    "Hàng đợi duyệt chờ bề mặt Work sẵn sàng");
        }
        var existing = service.find(actor.tenantId(),
                want.bindingKey());
        if (existing.isPresent()) {
            return step("APPROVAL", want.bindingKey(),
                    existing.get().equals(want)
                            ? TemplateInstallResult.StepOutcome
                                    .ALREADY_INSTALLED
                            : TemplateInstallResult.StepOutcome
                                    .CONFLICT,
                    existing.get().equals(want)
                            ? "Đã có đúng nội dung gói"
                            : "Trùng mã khác nội dung, không ghi đè");
        }
        try {
            service.upsert(actor, want);
            return step("APPROVAL", want.bindingKey(),
                    TemplateInstallResult.StepOutcome.CREATED,
                    "Đã tạo hàng đợi duyệt cho loại "
                            + want.typeKey());
        } catch (RuntimeException e) {
            return step("APPROVAL", want.bindingKey(),
                    TemplateInstallResult.StepOutcome.FAILED,
                    safeMessage(e));
        }
    }

    private TemplateInstallResult.Step installSurfaceAccess(
            ActorContext actor, TemplatePackage pkg,
            TemplatePackage.SurfaceAccess access) {
        TemplateSurfaceAccessPort port = surfaceAccessPort();
        if (port == null) {
            throw new RecordStoreException(
                    com.example.spike.recordstore.api.TemplateErrorCodes
                            .UNAVAILABLE,
                    "Bề mặt RBAC chưa sẵn sàng");
        }
        var state = port.ensure(actor.tenantId(), actor.userId(),
                surfaceGrant(pkg, access));
        return switch (state) {
            case CREATE -> step("SURFACE_ACCESS", access.group(),
                    TemplateInstallResult.StepOutcome.CREATED,
                    "Đã tạo role bề mặt + gán group "
                            + access.group());
            case MERGE -> step("SURFACE_ACCESS", access.group(),
                    TemplateInstallResult.StepOutcome.MERGED,
                    "Đã gán role bề mặt cho group "
                            + access.group());
            case ALREADY_INSTALLED -> step("SURFACE_ACCESS",
                    access.group(),
                    TemplateInstallResult.StepOutcome.ALREADY_INSTALLED,
                    "Group " + access.group()
                            + " đã có đủ quyền bề mặt của gói");
            case CONFLICT -> throw new RecordStoreException(
                    com.example.spike.recordstore.api.TemplateErrorCodes
                            .CONFLICT,
                    "Role bề mặt của group " + access.group()
                            + " trùng mã khác nội dung, không ghi đè");
        };
    }

    private TemplateInstallResult.Step installSample(ActorContext actor,
                                                     TemplatePackage pkg,
                                                     String suffix) {
        Map<String, UUID> ids = new HashMap<>();
        int created = 0;
        int replayed = 0;
        try {
            for (TemplatePackage.SampleRow row
                    : sampleOrder(pkg.sampleRows())) {
                Map<String, Object> data = new LinkedHashMap<>();
                row.safeData().forEach((k, v) ->
                        data.put(k, resolveSample(v, ids)));
                // Hậu tố nhân bản vào seed: bản clone là bản ghi
                // riêng của loại clone, không replay bản ghi gốc
                // (cùng clientId khác loại bị kho chối NOT_FOUND).
                // Hậu tố rỗng giữ nguyên seed cũ để cài lại gói gốc
                // vẫn idempotent với dữ liệu đã cài trước đây.
                String cloneSeed = suffix == null || suffix.isEmpty()
                        ? "" : "|clone:" + suffix;
                UUID clientId = UUID.nameUUIDFromBytes(
                        (actor.tenantId() + "|" + pkg.templateKey()
                                + "|" + pkg.version() + "|"
                                + row.sampleKey() + cloneSeed)
                                .getBytes(StandardCharsets.UTF_8));
                var outcome = store.createOutcome(actor,
                        new RecordCommands.CreateRecordCommand(
                                row.typeKey(), clientId,
                                row.parentSampleKey() == null ? null
                                        : ids.get(row
                                                .parentSampleKey()),
                                row.businessKey(),
                                "template:" + pkg.templateKey() + ":"
                                        + pkg.version() + ":"
                                        + row.sampleKey()
                                        + (cloneSeed.isEmpty() ? ""
                                                : ":" + suffix),
                                data));
                ids.put(row.sampleKey(), outcome.view().id());
                if (outcome.replayed()) {
                    replayed++;
                } else {
                    created++;
                }
            }
            for (TemplatePackage.SampleRow row : pkg.sampleRows()) {
                row.safeRelations().forEach((field, targets) -> {
                    List<UUID> toIds = targets.stream()
                            .map(ids::get).toList();
                    store.replaceRelations(actor, ids.get(row.sampleKey()),
                            field, toIds);
                });
            }
        } catch (RuntimeException e) {
            return step("SAMPLE", pkg.templateKey(),
                    TemplateInstallResult.StepOutcome.FAILED,
                    "Dữ liệu mẫu lỗi sau " + created + " dòng tạo mới, "
                            + replayed + " dòng đã có: "
                            + safeMessage(e));
        }
        return step("SAMPLE", pkg.templateKey(),
                created > 0 ? TemplateInstallResult.StepOutcome.CREATED
                        : TemplateInstallResult.StepOutcome
                                .ALREADY_INSTALLED,
                created + " dòng tạo mới, " + replayed
                        + " dòng đã có từ lần cài trước");
    }

    private static List<TemplatePackage.SampleRow> sampleOrder(
            List<TemplatePackage.SampleRow> rows) {
        List<TemplatePackage.SampleRow> out = new ArrayList<>();
        Set<String> done = new TreeSet<>();
        List<TemplatePackage.SampleRow> pending =
                new ArrayList<>(rows);
        while (!pending.isEmpty()) {
            boolean progressed = false;
            var it = pending.iterator();
            while (it.hasNext()) {
                TemplatePackage.SampleRow row = it.next();
                if (row.parentSampleKey() == null
                        || done.contains(row.parentSampleKey())) {
                    out.add(row);
                    done.add(row.sampleKey());
                    it.remove();
                    progressed = true;
                }
            }
            if (!progressed) {
                throw new RecordStoreException(
                        com.example.spike.recordstore.api
                                .TemplateErrorCodes.INVALID,
                        "Dữ liệu mẫu có vòng cha-con");
            }
        }
        return out;
    }

    private static Object resolveSample(Object value,
                                        Map<String, UUID> ids) {
        if (value instanceof String text
                && text.startsWith("$sample:")) {
            UUID id = ids.get(text.substring("$sample:".length()));
            if (id == null) {
                throw new RecordStoreException(
                        com.example.spike.recordstore.api
                                .TemplateErrorCodes.INVALID,
                        "Dữ liệu mẫu trỏ khoá mẫu chưa tạo: " + text);
            }
            return id.toString();
        }
        return value;
    }

    // ---- Nhân bản mã (hậu tố tường minh) ----

    TemplatePackage renamed(TemplatePackage pkg, String suffix) {
        if (suffix == null || suffix.isBlank()) {
            return pkg;
        }
        Set<String> typeKeys = new TreeSet<>();
        pkg.types().forEach(t -> typeKeys.add(t.typeKey()));
        Set<String> actionKeys = new TreeSet<>();
        pkg.actions().forEach(a -> actionKeys.add(a.actionKey()));
        Set<String> reportKeys = new TreeSet<>();
        pkg.reports().forEach(r -> reportKeys.add(r.key()));
        Set<String> printKeys = new TreeSet<>();
        pkg.printTemplates().forEach(p -> printKeys.add(p.key()));
        return new TemplatePackage(pkg.templateKey(), pkg.version(),
                pkg.labels(), pkg.descriptions(), pkg.domainLabels(),
                renamedWorkspaceApp(pkg, suffix),
                renameList(pkg.types(), suffix, typeKeys, actionKeys,
                        reportKeys, printKeys,
                        new TypeReference<
                                List<RecordTypeDefinition>>() {
                        }),
                pkg.actions().stream()
                        .map(a -> renameAction(a, suffix, typeKeys))
                        .toList(),
                renameList(pkg.grants(), suffix, typeKeys, actionKeys,
                        reportKeys, printKeys,
                        new TypeReference<List<DataGrant>>() {
                        }),
                renameNamed(pkg.reports(), suffix, typeKeys,
                        actionKeys, reportKeys, printKeys),
                renameNamed(pkg.printTemplates(), suffix, typeKeys,
                        actionKeys, reportKeys, printKeys),
                renameList(pkg.sampleRows(), suffix, typeKeys,
                        actionKeys, reportKeys, printKeys,
                        new TypeReference<
                                List<TemplatePackage.SampleRow>>() {
                        }),
                renameScreens(pkg, suffix, typeKeys, actionKeys,
                        reportKeys, printKeys),
                // Group bề mặt là group tenant, bản clone dùng
                // chung role/assignment với bản gốc.
                pkg.surfaceAccess(),
                pkg.approvals().stream()
                        .map(a -> renameApproval(a, suffix, typeKeys,
                                actionKeys))
                        .toList(),
                pkg.kind(), pkg.dependsOn(),
                renameAppShell(pkg, suffix),
                pkg.personas().stream()
                        .map(persona -> new TemplatePackage.Persona(
                                persona.key() + suffix,
                                persona.labels(), persona.groups(),
                                persona.roles()))
                        .toList(),
                renameModels(pkg, suffix, typeKeys, actionKeys,
                        reportKeys, printKeys));
    }



    /** Nhân bản model: mã + tham chiếu loại/hành động trong thân. */
    private List<TemplatePackage.ModelDefinition> renameModels(
            TemplatePackage pkg, String suffix, Set<String> typeKeys,
            Set<String> actionKeys, Set<String> reportKeys,
            Set<String> printKeys) {
        Set<String> modelKeys = new TreeSet<>();
        pkg.models().forEach(m -> modelKeys.add(m.key()));
        Set<String> screenKeys = new TreeSet<>();
        pkg.screens().forEach(screen -> screenKeys.add(screen.key()));
        List<TemplatePackage.ModelDefinition> out = new ArrayList<>();
        for (TemplatePackage.ModelDefinition model : pkg.models()) {
            JsonNode tree = mapper.valueToTree(model.definition());
            renameNode(tree, suffix, typeKeys, actionKeys, reportKeys,
                    printKeys);
            renameKeyRefs(tree, suffix, modelKeys, screenKeys);
            if (tree instanceof ObjectNode object
                    && object.hasNonNull("key")) {
                object.put("key", model.key() + suffix);
            }
            // XML BPMN/CMMN/DMN chứa id process/case/decision trùng
            // mã model trong thuộc tính; đổi cả trong chuỗi XML,
            // không chỉ giá trị JSON bằng đúng mã.
            if (tree instanceof ObjectNode object
                    && object.path("xml").isTextual()) {
                String xml = object.path("xml").asText();
                for (String modelKey : modelKeys) {
                    xml = xml.replace("\"" + modelKey + "\"",
                            "\"" + modelKey + suffix + "\"");
                }
                object.put("xml", xml);
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> definition = mapper.convertValue(tree,
                    Map.class);
            out.add(new TemplatePackage.ModelDefinition(
                    model.modelType(), model.key() + suffix,
                    model.labels(), definition));
        }
        return out;
    }

    /** Nhân bản app.json: page/placeholder/persona/landing theo hậu tố. */
    private Map<String, Object> renameAppShell(TemplatePackage pkg,
                                               String suffix) {
        if (pkg.appShell().isEmpty()) {
            return pkg.appShell();
        }
        Set<String> screenKeys = new TreeSet<>();
        pkg.screens().forEach(screen -> screenKeys.add(screen.key()));
        Set<String> personaKeys = new TreeSet<>();
        pkg.personas().forEach(p -> personaKeys.add(p.key()));
        JsonNode tree = mapper.valueToTree(pkg.appShell());
        Set<String> placeholderKeys = new TreeSet<>();
        for (JsonNode placeholder : tree.path("placeholders")) {
            placeholderKeys.add(placeholder.path("key").asText());
        }
        renameAppNode(tree, suffix, screenKeys, placeholderKeys,
                personaKeys);
        @SuppressWarnings("unchecked")
        Map<String, Object> out = mapper.convertValue(tree, Map.class);
        return out;
    }

    private void renameAppNode(JsonNode node, String suffix,
                               Set<String> screenKeys,
                               Set<String> placeholderKeys,
                               Set<String> personaKeys) {
        if (node.isObject()) {
            ObjectNode object = (ObjectNode) node;
            for (String field : List.of("pageKey", "fallbackPageKey",
                    "landingPageKey")) {
                String value = object.path(field).asText(null);
                if (value != null && screenKeys.contains(value)) {
                    object.put(field, value + suffix);
                } else if (value != null
                        && placeholderKeys.contains(value)) {
                    object.put(field, value + suffix);
                }
            }
            String placeholderKey = object.path("placeholderKey")
                    .asText(null);
            if (placeholderKey != null
                    && placeholderKeys.contains(placeholderKey)) {
                object.put("placeholderKey", placeholderKey + suffix);
            }
            String key = object.path("key").asText(null);
            if (key != null && placeholderKeys.contains(key)) {
                object.put("key", key + suffix);
            }
            JsonNode personas = object.get("personas");
            if (personas != null && personas.isArray()) {
                ArrayNode renamed = mapper.createArrayNode();
                for (JsonNode persona : personas) {
                    String value = persona.asText();
                    renamed.add(personaKeys.contains(value)
                            ? value + suffix : value);
                }
                object.set("personas", renamed);
            }
            object.properties().forEach(entry -> renameAppNode(
                    entry.getValue(), suffix, screenKeys,
                    placeholderKeys, personaKeys));
        } else if (node.isArray()) {
            node.forEach(child -> renameAppNode(child, suffix,
                    screenKeys, placeholderKeys, personaKeys));
        }
    }

    /** Đổi tham chiếu mã model/màn hình trong thân model clone. */
    private void renameKeyRefs(JsonNode node, String suffix,
                               Set<String> modelKeys,
                               Set<String> screenKeys) {
        if (node.isObject()) {
            ObjectNode object = (ObjectNode) node;
            object.properties().forEach(entry -> {
                JsonNode value = entry.getValue();
                if (value.isTextual()
                        && (modelKeys.contains(value.asText())
                                || screenKeys.contains(
                                        value.asText()))) {
                    object.put(entry.getKey(),
                            value.asText() + suffix);
                } else {
                    renameKeyRefs(value, suffix, modelKeys,
                            screenKeys);
                }
            });
        } else if (node.isArray()) {
            node.forEach(child -> renameKeyRefs(child, suffix,
                    modelKeys, screenKeys));
        }
    }

    private RecordApprovalBinding renameApproval(
            RecordApprovalBinding a, String suffix,
            Set<String> typeKeys, Set<String> actionKeys) {
        return new RecordApprovalBinding(a.bindingKey() + suffix,
                a.labels(), renameType(a.typeKey(), suffix, typeKeys),
                a.pendingStatuses(), a.approverGroups(),
                a.approverUserField(), a.scopeField(),
                a.approveActionKey() != null
                        && actionKeys.contains(a.approveActionKey())
                        ? a.approveActionKey() + suffix
                        : a.approveActionKey(),
                a.approveTransition(), a.rejectTransition(),
                a.cancelTransition(), a.approvedStatuses(),
                a.rejectedStatuses(), a.cancelledStatuses(),
                a.dueHours(), a.atRiskHours(), a.titleField(),
                a.detailFields(), a.enabled());
    }

    /**
     * Nhân bản workspace/app theo hậu tố như mọi mã khác của gói:
     * bản clone có workspace/app riêng, không dùng chung app gốc.
     * Nhãn hiển thị giữ nguyên như nhãn màn hình clone.
     */
    private static TemplatePackage.WorkspaceApp
            renamedWorkspaceApp(TemplatePackage pkg, String suffix) {
        TemplatePackage.WorkspaceApp workspaceApp =
                pkg.workspaceApp();
        if (workspaceApp == null) {
            return null;
        }
        return new TemplatePackage.WorkspaceApp(
                workspaceApp.workspaceKey() + suffix,
                workspaceApp.workspaceLabels(),
                workspaceApp.appKey() + suffix,
                workspaceApp.appLabels());
    }

    private DataActionDefinition renameAction(
            DataActionDefinition action, String suffix,
            Set<String> typeKeys) {
        return new DataActionDefinition(action.tenantId(),
                action.actionKey() + suffix, action.version(),
                action.status(), action.safeLabels(),
                action.safeCallerGroups(),
                renameType(action.targetTypeKey(), suffix, typeKeys),
                action.safeInputs(),
                action.safeSteps().stream()
                        .map(step -> renameStep(step, suffix, typeKeys))
                        .toList(),
                action.contentHash(), action.sod());
    }

    private static String renameType(String typeKey, String suffix,
                                     Set<String> typeKeys) {
        return typeKey != null && typeKeys.contains(typeKey)
                ? typeKey + suffix : typeKey;
    }

    private com.example.spike.recordstore.api.DataActionCommand.Step
            renameStep(
                    com.example.spike.recordstore.api.DataActionCommand
                            .Step step,
                    String suffix, Set<String> typeKeys) {
        var steps = com.example.spike.recordstore.api.DataActionCommand
                .Step.class;
        if (step instanceof com.example.spike.recordstore.api
                .DataActionCommand.Step.CreateStep create) {
            return new com.example.spike.recordstore.api
                    .DataActionCommand.Step.CreateStep(create.stepId(),
                            create.when(),
                            renameType(create.typeKey(), suffix, typeKeys),
                            create.parentId(), create.parentStepId(),
                            create.businessKey(), create.externalId(),
                            create.fieldValues());
        }
        if (step instanceof com.example.spike.recordstore.api
                .DataActionCommand.Step.UpdateStep update) {
            return new com.example.spike.recordstore.api
                    .DataActionCommand.Step.UpdateStep(update.stepId(),
                            update.when(),
                            renameType(update.typeKey(), suffix, typeKeys),
                            update.targetId(), update.fieldValues());
        }
        if (step instanceof com.example.spike.recordstore.api
                .DataActionCommand.Step.DeleteStep delete) {
            return new com.example.spike.recordstore.api
                    .DataActionCommand.Step.DeleteStep(delete.stepId(),
                            delete.when(),
                            renameType(delete.typeKey(), suffix, typeKeys),
                            delete.targetId());
        }
        if (step instanceof com.example.spike.recordstore.api
                .DataActionCommand.Step.TransitionStep transition) {
            return new com.example.spike.recordstore.api
                    .DataActionCommand.Step.TransitionStep(
                            transition.stepId(), transition.when(),
                            renameType(transition.typeKey(), suffix,
                                    typeKeys),
                            transition.targetId(),
                            transition.transitionName());
        }
        if (step instanceof com.example.spike.recordstore.api
                .DataActionCommand.Step.ForEachStep forEach) {
            return new com.example.spike.recordstore.api
                    .DataActionCommand.Step.ForEachStep(forEach.stepId(),
                            forEach.when(), forEach.source(),
                            renameStep(forEach.inner(), suffix, typeKeys));
        }
        if (step instanceof com.example.spike.recordstore.api
                .DataActionCommand.Step.AppendMovementStep append) {
            return new com.example.spike.recordstore.api
                    .DataActionCommand.Step.AppendMovementStep(
                            append.stepId(), append.when(),
                            append.targetKind(),
                            renameType(append.typeKey(), suffix, typeKeys),
                            append.targetId(), append.referenceField(),
                            append.businessKey(), append.onMissing(),
                            append.createFields(), append.deltas(),
                            append.reason(), append.guardOverride(),
                            append.movementKind());
        }
        return step;
    }

    private <T> List<T> renameList(List<T> values, String suffix,
                                   Set<String> typeKeys,
                                   Set<String> actionKeys,
                                   Set<String> reportKeys,
                                   Set<String> printKeys,
                                   TypeReference<List<T>> type) {
        JsonNode tree = mapper.valueToTree(values);
        renameNode(tree, suffix, typeKeys, actionKeys, reportKeys,
                printKeys);
        return mapper.convertValue(tree, type);
    }

    /**
     * Nhân bản báo cáo/mẫu in: chính mã của định nghĩa đổi theo
     * hậu tố như loại/hành động/màn hình, thân định nghĩa đổi
     * tham chiếu loại (sourceTypeKey/typeKey) qua renameNode.
     * Trước đây mã giữ nguyên nên bản clone không tạo báo cáo/in
     * riêng mà báo "đã cài" trên bản gốc trỏ loại gốc.
     */
    private List<TemplatePackage.NamedDefinition> renameNamed(
            List<TemplatePackage.NamedDefinition> values,
            String suffix, Set<String> typeKeys,
            Set<String> actionKeys, Set<String> reportKeys,
            Set<String> printKeys) {
        return renameList(values, suffix, typeKeys, actionKeys,
                        reportKeys, printKeys,
                        new TypeReference<
                                List<TemplatePackage
                                        .NamedDefinition>>() {
                        })
                .stream()
                .map(named -> new TemplatePackage.NamedDefinition(
                        named.key() + suffix, named.labels(),
                        named.definition()))
                .toList();
    }

    /**
     * Nhân bản màn hình: mã màn hình + tham chiếu loại/hành động/
     * báo cáo/mẫu in đổi theo hậu tố như phần còn lại của gói,
     * để màn hình clone trỏ đúng báo cáo/in clone (không trỏ bản
     * gốc trỏ loại gốc).
     */
    private List<TemplatePackage.ScreenDefinition> renameScreens(
            TemplatePackage pkg, String suffix, Set<String> typeKeys,
            Set<String> actionKeys, Set<String> reportKeys,
            Set<String> printKeys) {
        List<TemplatePackage.ScreenDefinition> out = new ArrayList<>();
        for (TemplatePackage.ScreenDefinition screen : pkg.screens()) {
            JsonNode tree = mapper.valueToTree(screen.schema());
            if (tree instanceof ObjectNode object) {
                object.put("key", screen.key() + suffix);
            }
            renameScreenNode(tree, suffix, typeKeys, actionKeys,
                    reportKeys, printKeys);
            @SuppressWarnings("unchecked")
            Map<String, Object> schema = mapper.convertValue(tree,
                    Map.class);
            out.add(new TemplatePackage.ScreenDefinition(
                    screen.key() + suffix, screen.modelType(),
                    screen.labels(), schema));
        }
        return out;
    }

    private void renameScreenNode(JsonNode node, String suffix,
                                  Set<String> typeKeys,
                                  Set<String> actionKeys,
                                  Set<String> reportKeys,
                                  Set<String> printKeys) {
        if (node.isObject()) {
            ObjectNode object = (ObjectNode) node;
            List<String> names = new ArrayList<>();
            object.properties().forEach(e -> names.add(e.getKey()));
            for (String name : names) {
                JsonNode value = object.get(name);
                if (value.isTextual() && name.equals("typeKey")
                        && typeKeys.contains(value.asText())) {
                    object.put(name, value.asText() + suffix);
                } else if (value.isTextual()
                        && name.equals("actionKey")
                        && actionKeys.contains(value.asText())) {
                    object.put(name, value.asText() + suffix);
                } else if (value.isTextual()
                        && name.equals("reportKey")
                        && reportKeys.contains(value.asText())) {
                    object.put(name, value.asText() + suffix);
                } else if (value.isTextual()
                        && name.equals("printTemplateKey")
                        && printKeys.contains(value.asText())) {
                    object.put(name, value.asText() + suffix);
                } else {
                    renameScreenNode(value, suffix, typeKeys,
                            actionKeys, reportKeys, printKeys);
                }
            }
        } else if (node.isArray()) {
            node.forEach(child -> renameScreenNode(child, suffix,
                    typeKeys, actionKeys, reportKeys, printKeys));
        }
    }

    private void renameNode(JsonNode node, String suffix,
                            Set<String> typeKeys,
                            Set<String> actionKeys,
                            Set<String> reportKeys,
                            Set<String> printKeys) {
        if (node.isObject()) {
            ObjectNode object = (ObjectNode) node;
            List<String> names = new ArrayList<>();
            object.properties().forEach(e -> names.add(e.getKey()));
            for (String name : names) {
                JsonNode value = object.get(name);
                if (value.isTextual()
                        && Set.of("typeKey", "targetTypeKey",
                                "childTypeKey", "sourceTypeKey")
                                .contains(name)
                        && typeKeys.contains(value.asText())) {
                    object.put(name, value.asText() + suffix);
                } else if (value.isTextual()
                        && name.equals("actionKey")
                        && actionKeys.contains(value.asText())) {
                    object.put(name, value.asText() + suffix);
                } else if (value.isTextual()
                        && name.equals("reportKey")
                        && reportKeys.contains(value.asText())) {
                    object.put(name, value.asText() + suffix);
                } else if (value.isTextual()
                        && name.equals("printTemplateKey")
                        && printKeys.contains(value.asText())) {
                    object.put(name, value.asText() + suffix);
                } else if (name.equals("actions") && value.isArray()) {
                    ArrayNode array = (ArrayNode) value;
                    for (int i = 0; i < array.size(); i++) {
                        JsonNode entry = array.get(i);
                        if (entry.isTextual()
                                && actionKeys.contains(entry.asText())) {
                            array.set(i, mapper.getNodeFactory()
                                    .textNode(entry.asText() + suffix));
                        }
                    }
                } else {
                    renameNode(value, suffix, typeKeys, actionKeys,
                            reportKeys, printKeys);
                }
            }
        } else if (node.isArray()) {
            node.forEach(child -> renameNode(child, suffix, typeKeys,
                    actionKeys, reportKeys, printKeys));
        }
    }

    // ---- Chuẩn hoá so sánh nội dung ----

    private String canonicalType(RecordTypeDefinition type) {
        List<FieldDef> fields = type.safeFields().stream()
                .map(TemplateInstallExecutor::normalizeField)
                .sorted(java.util.Comparator.comparing(FieldDef::name))
                .toList();
        RecordTypeDefinition normalized = new RecordTypeDefinition(
                null, type.typeKey(), 0, RecordTypeDefinition.DefinitionStatus.DRAFT,
                type.dictionaryKey(), fields,
                type.safeAllowedGroups().stream().sorted().toList(),
                type.initialStatus(), null,
                new java.util.TreeMap<>(type.safeLabels()),
                type.safeTransitions().stream()
                        .map(t -> new com.example.spike.recordmodel.api
                                .StateTransition(t.name(),
                                        t.safeFromStatuses().stream()
                                                .sorted().toList(),
                                        t.toStatus(),
                                        t.guardExpression(),
                                        new java.util.TreeMap<>(
                                                t.labels() == null
                                                        ? Map.of()
                                                        : t.labels()),
                                        t.safeCallerGroups().stream()
                                                .sorted().toList(),
                                        t.actionOnly()))
                        .sorted(java.util.Comparator.comparing(
                                com.example.spike.recordmodel.api
                                        .StateTransition::name))
                        .toList(),
                type.safeConstraints().stream()
                        .map(c -> new com.example.spike.recordmodel.api
                                .RecordConstraint(c.name(), c.kind(),
                                        c.expression() == null ? null
                                                : c.expression().trim(),
                                        c.safeGroupFields().stream()
                                                .sorted().toList(),
                                        c.startField(), c.endField(),
                                        c.safeStatuses().stream()
                                                .sorted().toList(),
                                        new java.util.TreeMap<>(
                                                c.safeMessages())))
                        .sorted(java.util.Comparator.comparing(
                                com.example.spike.recordmodel.api
                                        .RecordConstraint::name))
                        .toList(),
                type.safeLockedStatuses().stream().sorted().toList());
        return mapper.writeValueAsString(normalized);
    }

    private static FieldDef normalizeField(FieldDef f) {
        return new FieldDef(f.name(),
                "REFERENCE".equals(f.effectiveKind().name()) ? null : f.typeRef(), f.effectiveKind(),
f.required(), f.unique(), f.indexed(), f.searchable(),
                f.aggregatable(), normalizeExpr(f.defaultExpression()),
                normalizeExpr(f.computedExpression()), f.pattern(),
                f.minValue(), f.maxValue(),
                normalizeExpr(f.requiredWhen()), f.reference(),
                f.child(), new java.util.TreeMap<>(f.safeLabels()), 0, f.projectable(),
                f.sensitive(), f.movement(), f.rollup());
    }

    private static ExpressionSource normalizeExpr(
            ExpressionSource expr) {
        if (expr == null || expr.source() == null
                || expr.source().isBlank()) {
            return null;
        }
        return new ExpressionSource(expr.source().trim(), null,
                expr.semanticsVersion(), expr.legacy());
    }

    private String canonicalAction(DataActionDefinition action) {
        DataActionDefinition normalized = new DataActionDefinition(
                null, action.actionKey(), 0,
                DataActionDefinition.Status.DRAFT, new java.util.TreeMap<>(action.safeLabels()),
                action.safeCallerGroups().stream().sorted().toList(),
                action.targetTypeKey(), action.safeInputs(),
                action.safeSteps().stream()
                        .map(TemplateInstallExecutor::normalizeStep)
                        .toList(),
                null, action.sod());
        return mapper.writeValueAsString(normalized);
    }

    /**
     * Thứ tự khóa trong map giá trị trường không mang nghĩa; bản
     * đọc lại từ DB có thể khác thứ tự bản trong gói nên canonical
     * hoá phải sắp xếp, nếu không cài lại báo conflict giả.
     */
    private static DataActionCommand.Step normalizeStep(
            DataActionCommand.Step step) {
        return switch (step) {
            case DataActionCommand.Step.CreateStep c ->
                    new DataActionCommand.Step.CreateStep(c.stepId(),
                            c.when(), c.typeKey(), c.parentId(),
                            c.parentStepId(), c.businessKey(),
                            c.externalId(),
                            sortedFieldValues(c.fieldValues()));
            case DataActionCommand.Step.UpdateStep u ->
                    new DataActionCommand.Step.UpdateStep(u.stepId(),
                            u.when(), u.typeKey(), u.targetId(),
                            sortedFieldValues(u.fieldValues()));
            case DataActionCommand.Step.ForEachStep f ->
                    new DataActionCommand.Step.ForEachStep(f.stepId(),
                            f.when(), f.source(),
                            normalizeStep(f.inner()));
            case DataActionCommand.Step.AppendMovementStep a ->
                    new DataActionCommand.Step.AppendMovementStep(
                            a.stepId(), a.when(), a.targetKind(),
                            a.typeKey(), a.targetId(),
                            a.referenceField(),
                            normalizeFieldValue(a.businessKey()),
                            a.onMissing(),
                            sortedFieldValues(a.createFields()),
                            sortedFieldValues(a.deltas()),
                            normalizeFieldValue(a.reason()),
                            a.guardOverride(), a.movementKind());
            case DataActionCommand.Step.ReverseMovementsStep r ->
                    new DataActionCommand.Step.ReverseMovementsStep(
                            r.stepId(), r.when(), r.allowEmpty(),
                            normalizeFieldValue(r.reason()),
                            r.guardOverride());
            default -> step;
        };
    }

    private static java.util.Map<String, DataActionCommand.FieldValue>
            sortedFieldValues(
                    java.util.Map<String, DataActionCommand.FieldValue> values) {
        java.util.Map<String, DataActionCommand.FieldValue> out =
                new java.util.TreeMap<>();
        if (values != null) {
            values.forEach((key, value) -> out.put(key,
                    normalizeFieldValue(value)));
        }
        return out;
    }

    private static DataActionCommand.FieldValue normalizeFieldValue(
            DataActionCommand.FieldValue value) {
        if (value instanceof DataActionCommand.FieldValue.Literal literal) {
            return new DataActionCommand.FieldValue.Literal(
                    normalizeLiteral(literal.value()));
        }
        return value;
    }

    private static Object normalizeLiteral(Object value) {
        if (value instanceof java.util.Map<?, ?> map) {
            java.util.Map<String, Object> out =
                    new java.util.TreeMap<>();
            map.forEach((key, item) -> out.put(String.valueOf(key),
                    normalizeLiteral(item)));
            return out;
        }
        if (value instanceof java.util.List<?> list) {
            return list.stream()
                    .map(TemplateInstallExecutor::normalizeLiteral)
                    .toList();
        }
        return value;
    }

    private String canonicalGrant(DataGrant grant) {
        DataGrant normalized = new DataGrant(grant.subjectKind(),
                grant.subjectKey(), grant.typeKey(),
                new TreeSet<>(grant.operations()),
                grant.rowPredicate(), grant.fieldDefault(),
                new java.util.TreeMap<>(grant.fieldOverrides()),
                new TreeSet<>(grant.actions()));
        return mapper.writeValueAsString(normalized);
    }

    private Set<String> grantKeys(List<DataGrant> grants) {
        Set<String> keys = new TreeSet<>();
        grants.forEach(g -> keys.add(canonicalGrant(g)));
        return keys;
    }

    private static RecordTypeDefinition withTenant(
            RecordTypeDefinition type, String tenantId) {
        return new RecordTypeDefinition(tenantId, type.typeKey(), 0,
                RecordTypeDefinition.DefinitionStatus.DRAFT, type.dictionaryKey(),
                type.safeFields(), type.safeAllowedGroups(),
                type.initialStatus(), null, type.safeLabels(),
                type.safeTransitions(), type.safeConstraints(),
                type.safeLockedStatuses());
    }


    // ---- Marketplace: model / vỏ ứng dụng / persona / rollback ----

    private TemplateModelPublisher modelPublisher() {
        return models == null ? null : models.getIfAvailable();
    }

    private TemplateAppPublisher appPublisher() {
        return apps == null ? null : apps.getIfAvailable();
    }

    private TemplateItemLedgerRepository ledgerRepository() {
        return ledger == null ? null : ledger.getIfAvailable();
    }

    /** Model theo thứ tự deploy phụ thuộc app-package. */
    static List<TemplatePackage.ModelDefinition> sortedModels(
            TemplatePackage pkg) {
        List<TemplatePackage.ModelDefinition> out =
                new ArrayList<>(pkg.models());
        out.sort(java.util.Comparator.comparingInt(model -> {
            int index = TemplatePackageLoader.MODEL_DEPLOY_ORDER
                    .indexOf(model.modelType());
            return index < 0
                    ? TemplatePackageLoader.MODEL_DEPLOY_ORDER.size()
                    : index;
        }));
        return out;
    }

    private TemplateModelPublisher.Model modelOf(
            TemplatePackage pkg,
            TemplatePackage.ModelDefinition model) {
        TemplatePackage.WorkspaceApp workspaceApp = pkg.workspaceApp();
        String definitionJson = mapper.writeValueAsString(
                model.definition());
        if (workspaceApp == null) {
            return new TemplateModelPublisher.Model(model.modelType(),
                    model.key(), model.labels(), definitionJson,
                    null, null, null, null);
        }
        return new TemplateModelPublisher.Model(model.modelType(),
                model.key(), model.labels(), definitionJson,
                workspaceApp.workspaceKey(),
                workspaceApp.workspaceName(), workspaceApp.appKey(),
                workspaceApp.appName());
    }

    private TemplateAppPublisher.AppShell appShellOf(
            TemplatePackage pkg) {
        TemplatePackage.WorkspaceApp workspaceApp = pkg.workspaceApp();
        return new TemplateAppPublisher.AppShell(
                workspaceApp.workspaceKey(),
                workspaceApp.workspaceName(), workspaceApp.appKey(),
                workspaceApp.appName(), workspaceApp.appLabels(),
                mapper.writeValueAsString(pkg.appShell()),
                mapper.writeValueAsString(pkg.personas()),
                pkg.personas().stream()
                        .map(TemplatePackage.Persona::key).toList());
    }

    /**
     * Hạng mục nâng cấp được khi hash hiện tại trong tenant trùng
     * hash đã ghi lúc cài gói: chưa ai tuỳ biến sau khi cài. Không
     * có sổ hạng mục (chưa PostgreSQL) thì không nâng cấp tại chỗ.
     */
    private boolean upgradeable(ActorContext actor,
                                TemplatePackage pkg, String suffix,
                                String kind, String key,
                                String currentHash) {
        TemplateItemLedgerRepository repository = ledgerRepository();
        if (repository == null || currentHash == null) {
            return false;
        }
        return repository.find(actor.tenantId(), pkg.templateKey(),
                suffix, kind, key)
                .map(record -> record.contentHash()
                        .equals(currentHash))
                .orElse(false);
    }

    private void recordLedger(ActorContext actor,
                              TemplatePackage pkg, String suffix,
                              String kind, String key, String hash,
                              String contentJson) {
        TemplateItemLedgerRepository repository = ledgerRepository();
        if (repository == null || hash == null || contentJson == null) {
            return;
        }
        repository.record(actor.tenantId(), pkg.templateKey(), suffix,
                kind, key, pkg.version(), hash, contentJson,
                Instant.now());
    }

    private TemplateInstallPreview.Item modelItem(
            ActorContext actor, TemplatePackage pkg,
            TemplatePackage.ModelDefinition model, String suffix) {
        String itemKey = model.modelType() + "/" + model.key();
        TemplateModelPublisher publisher = modelPublisher();
        if (publisher == null) {
            return item(TemplateInstallPreview.ItemKind.MODEL, itemKey,
                    TemplateInstallPreview.ItemAction.DEFERRED,
                    "Chờ bề mặt Design sẵn sàng");
        }
        TemplateModelPublisher.Model wanted = modelOf(pkg, model);
        return switch (publisher.state(actor.tenantId(), wanted)) {
            case CREATE -> item(TemplateInstallPreview.ItemKind.MODEL,
                    itemKey, TemplateInstallPreview.ItemAction.CREATE,
                    "Tạo mới + deploy qua module sở hữu");
            case ALREADY_INSTALLED -> item(
                    TemplateInstallPreview.ItemKind.MODEL, itemKey,
                    TemplateInstallPreview.ItemAction.ALREADY_INSTALLED,
                    "Đã có đúng nội dung gói");
            case CONFLICT -> upgradeable(actor, pkg, suffix, "MODEL",
                    itemKey,
                    publisher.currentHash(actor.tenantId(), wanted))
                    ? item(TemplateInstallPreview.ItemKind.MODEL,
                            itemKey,
                            TemplateInstallPreview.ItemAction.UPGRADE,
                            "Đã cài từ gói, chưa tuỳ biến, nâng cấp")
                    : item(TemplateInstallPreview.ItemKind.MODEL,
                            itemKey,
                            TemplateInstallPreview.ItemAction.CONFLICT,
                            "Trùng mã khác nội dung hoặc đã tuỳ biến"
                                    + " sau khi cài, giữ nguyên");
        };
    }

    private TemplateInstallPreview.Item appItem(ActorContext actor,
                                                TemplatePackage pkg,
                                                String suffix) {
        String appKey = pkg.workspaceApp().appKey();
        TemplateAppPublisher publisher = appPublisher();
        if (publisher == null) {
            return item(TemplateInstallPreview.ItemKind.APP, appKey,
                    TemplateInstallPreview.ItemAction.DEFERRED,
                    "Chờ bề mặt Workspace App sẵn sàng");
        }
        TemplateAppPublisher.AppShell wanted = appShellOf(pkg);
        return switch (publisher.state(actor.tenantId(), wanted)) {
            case CREATE -> item(TemplateInstallPreview.ItemKind.APP,
                    appKey, TemplateInstallPreview.ItemAction.CREATE,
                    "Tạo menu/menu con + placeholder + access");
            case ALREADY_INSTALLED -> item(
                    TemplateInstallPreview.ItemKind.APP, appKey,
                    TemplateInstallPreview.ItemAction.ALREADY_INSTALLED,
                    "Vỏ ứng dụng đã đúng nội dung gói");
            case CONFLICT -> upgradeable(actor, pkg, suffix, "APP",
                    appKey,
                    publisher.currentHash(actor.tenantId(), wanted))
                    ? item(TemplateInstallPreview.ItemKind.APP, appKey,
                            TemplateInstallPreview.ItemAction.UPGRADE,
                            "Menu của gói chưa tuỳ biến, nâng cấp;"
                                    + " node tự thêm được giữ nguyên")
                    : item(TemplateInstallPreview.ItemKind.APP, appKey,
                            TemplateInstallPreview.ItemAction.CONFLICT,
                            "Vỏ ứng dụng đã tuỳ biến sau khi cài,"
                                    + " giữ nguyên, không ghi đè");
        };
    }

    private TemplateInstallPreview.Item personaItem(
            ActorContext actor, TemplatePackage pkg,
            TemplatePackage.Persona persona, String suffix) {
        TemplateInstallPreview.Item app = appItem(actor, pkg, suffix);
        return item(TemplateInstallPreview.ItemKind.PERSONA,
                persona.key(), app.action(),
                "Vai trò người dùng của gói");
    }

    private TemplateInstallResult.Step installModel(
            ActorContext actor, TemplatePackage pkg,
            TemplatePackage.ModelDefinition model, String suffix) {
        String itemKey = model.modelType() + "/" + model.key();
        TemplateModelPublisher publisher = modelPublisher();
        if (publisher == null) {
            return step("MODEL", itemKey,
                    TemplateInstallResult.StepOutcome.DEFERRED,
                    "Chờ bề mặt Design sẵn sàng");
        }
        TemplateModelPublisher.Model wanted = modelOf(pkg, model);
        try {
            TemplateModelPublisher.State state = publisher.state(
                    actor.tenantId(), wanted);
            if (state == TemplateModelPublisher.State.CONFLICT) {
                if (!upgradeable(actor, pkg, suffix, "MODEL", itemKey,
                        publisher.currentHash(actor.tenantId(),
                                wanted))) {
                    return step("MODEL", itemKey,
                            TemplateInstallResult.StepOutcome.CONFLICT,
                            "Trùng mã khác nội dung hoặc đã tuỳ"
                                    + " biến, giữ nguyên");
                }
                publisher.publish(actor.tenantId(), actor.userId(),
                        wanted, true);
                recordLedger(actor, pkg, suffix, "MODEL", itemKey,
                        publisher.hashOf(wanted.definitionJson()),
                        wanted.definitionJson());
                return step("MODEL", itemKey,
                        TemplateInstallResult.StepOutcome.UPGRADED,
                        "Đã nâng cấp model chưa tuỳ biến");
            }
            TemplateModelPublisher.State published = publisher.publish(
                    actor.tenantId(), actor.userId(), wanted, false);
            recordLedger(actor, pkg, suffix, "MODEL", itemKey,
                    publisher.hashOf(wanted.definitionJson()),
                    wanted.definitionJson());
            return step("MODEL", itemKey,
                    published == TemplateModelPublisher.State.CREATE
                            ? TemplateInstallResult.StepOutcome.CREATED
                            : TemplateInstallResult.StepOutcome
                                    .ALREADY_INSTALLED,
                    published == TemplateModelPublisher.State.CREATE
                            ? "Đã tạo + deploy qua module sở hữu"
                            : "Đã có đúng nội dung gói");
        } catch (RuntimeException e) {
            return step("MODEL", itemKey,
                    TemplateInstallResult.StepOutcome.FAILED,
                    safeMessage(e));
        }
    }

    private TemplateInstallResult.Step installApp(ActorContext actor,
                                                  TemplatePackage pkg,
                                                  String suffix) {
        String appKey = pkg.workspaceApp().appKey();
        TemplateAppPublisher publisher = appPublisher();
        if (publisher == null) {
            return step("APP", appKey,
                    TemplateInstallResult.StepOutcome.DEFERRED,
                    "Chờ bề mặt Workspace App sẵn sàng");
        }
        TemplateAppPublisher.AppShell wanted = appShellOf(pkg);
        String ledgerContent = appLedgerContent(wanted);
        try {
            TemplateAppPublisher.State state = publisher.state(
                    actor.tenantId(), wanted);
            if (state == TemplateAppPublisher.State.CONFLICT) {
                if (!upgradeable(actor, pkg, suffix, "APP", appKey,
                        publisher.currentHash(actor.tenantId(),
                                wanted))) {
                    return step("APP", appKey,
                            TemplateInstallResult.StepOutcome.CONFLICT,
                            "Vỏ ứng dụng đã tuỳ biến sau khi cài,"
                                    + " giữ nguyên");
                }
                publisher.publish(actor.tenantId(), actor.userId(),
                        wanted, true);
                recordLedger(actor, pkg, suffix, "APP", appKey,
                        publisher.hashOf(ledgerContent), ledgerContent);
                return step("APP", appKey,
                        TemplateInstallResult.StepOutcome.UPGRADED,
                        "Đã nâng cấp menu của gói, node tự thêm"
                                + " được giữ nguyên");
            }
            TemplateAppPublisher.State published = publisher.publish(
                    actor.tenantId(), actor.userId(), wanted, false);
            recordLedger(actor, pkg, suffix, "APP", appKey,
                    publisher.hashOf(ledgerContent), ledgerContent);
            return step("APP", appKey,
                    published == TemplateAppPublisher.State.CREATE
                            ? TemplateInstallResult.StepOutcome.CREATED
                            : TemplateInstallResult.StepOutcome
                                    .ALREADY_INSTALLED,
                    published == TemplateAppPublisher.State.CREATE
                            ? "Đã tạo menu/placeholder/access"
                            : "Vỏ ứng dụng đã đúng nội dung gói");
        } catch (RuntimeException e) {
            return step("APP", appKey,
                    TemplateInstallResult.StepOutcome.FAILED,
                    safeMessage(e));
        }
    }

    private String appLedgerContent(
            TemplateAppPublisher.AppShell shell) {
        ObjectNode node = mapper.createObjectNode();
        node.set("appShell", mapper.readTree(shell.appShellJson()));
        node.set("personas", mapper.readTree(shell.personasJson()));
        return mapper.writeValueAsString(node);
    }

    /**
     * Xem trước hoàn tác: hạng mục nào quay về revision trước (kèm
     * version đích từng hạng mục), hạng mục nào bị chặn vì đã tuỳ
     * biến. Không ghi gì.
     */
    public TemplateInstallPreview previewRollback(
            ActorContext actor, TemplatePackage pkg,
            InstallOptions options) {
        TemplatePackage effective = renamed(pkg, options.suffix());
        List<TemplateInstallPreview.Item> items = new ArrayList<>();
        TemplateItemLedgerRepository repository = ledgerRepository();
        if (repository == null) {
            return new TemplateInstallPreview(pkg.templateKey(),
                    pkg.version(), options.suffix(), false,
                    List.of(), 0,
                    List.of("ROLLBACK_NEEDS_LEDGER"));
        }
        for (TemplateItemLedgerRepository.ItemRecord item
                : repository.list(actor.tenantId(), pkg.templateKey(),
                        options.suffix())) {
            if (item.previousJson() == null) {
                continue;
            }
            PreparedRollback prepared =
                    prepareRollback(actor, effective, item,
                            options.suffix());
            TemplateInstallPreview.ItemKind kind = rollbackKind(item);
            TemplateInstallPreview.Item previewItem;
            if (prepared.blockedStep() != null) {
                boolean skipped = prepared.blockedStep().outcome()
                        == TemplateInstallResult.StepOutcome.SKIPPED;
                previewItem = new TemplateInstallPreview.Item(kind,
                        item.itemKey(),
                        skipped
                                ? TemplateInstallPreview.ItemAction
                                        .DEFERRED
                                : TemplateInstallPreview.ItemAction
                                        .CONFLICT,
                        prepared.blockedStep().detail());
            } else {
                previewItem = new TemplateInstallPreview.Item(kind,
                        item.itemKey(),
                        TemplateInstallPreview.ItemAction.UPGRADE,
                        "Quay về bản gói v" + item.previousVersion());
            }
            items.add(withDisplay(effective, previewItem));
        }
        boolean installable = items.stream().anyMatch(i -> i.action()
                == TemplateInstallPreview.ItemAction.UPGRADE)
                && items.stream().noneMatch(i -> i.action()
                        == TemplateInstallPreview.ItemAction.CONFLICT);
        return new TemplateInstallPreview(pkg.templateKey(),
                pkg.version(), options.suffix(), installable, items,
                0, List.of());
    }

    private static TemplateInstallPreview.ItemKind rollbackKind(
            TemplateItemLedgerRepository.ItemRecord item) {
        return switch (item.kind()) {
            case "MODEL" -> TemplateInstallPreview.ItemKind.MODEL;
            case "APP" -> TemplateInstallPreview.ItemKind.APP;
            case "PAGE" -> TemplateInstallPreview.ItemKind.PAGE;
            case "FORM" -> TemplateInstallPreview.ItemKind.FORM;
            default -> TemplateInstallPreview.ItemKind.MODEL;
        };
    }

    /**
     * Rollback định nghĩa model/app/màn hình về revision trước trong
     * sổ hạng mục. Preflight toàn bộ hạng mục trước khi ghi: một
     * hạng mục conflict/không sẵn sàng thì không hạng mục nào đổi
     * (BLOCKED đúng nghĩa). Publish lỗi giữa chừng sau preflight là
     * PARTIAL, không báo BLOCKED. Không xoá dữ liệu nghiệp vụ,
     * không hạ cấp loại/hành động.
     */
    public TemplateInstallResult rollback(ActorContext actor,
                                          TemplatePackage pkg,
                                          InstallOptions options) {
        TemplatePackage effective = renamed(pkg, options.suffix());
        List<TemplateInstallResult.Step> steps = new ArrayList<>();
        TemplateItemLedgerRepository repository = ledgerRepository();
        if (repository == null) {
            steps.add(step("ROLLBACK", pkg.templateKey(),
                    TemplateInstallResult.StepOutcome.FAILED,
                    "Rollback cần kho PostgreSQL (sổ hạng mục)"));
            return result(pkg, options,
                    TemplateInstallResult.Status.BLOCKED, steps, actor);
        }
        List<TemplateItemLedgerRepository.ItemRecord> items =
                repository.list(actor.tenantId(), pkg.templateKey(),
                        options.suffix()).stream()
                        .filter(item -> item.previousJson() != null)
                        .toList();
        if (items.isEmpty()) {
            steps.add(step("ROLLBACK", pkg.templateKey(),
                    TemplateInstallResult.StepOutcome.SKIPPED,
                    "Không có revision trước để rollback"));
            return result(pkg, options,
                    TemplateInstallResult.Status.ALREADY_INSTALLED,
                    steps, actor);
        }
        // Pha 1: kiểm tra toàn bộ, chưa ghi gì.
        List<PreparedRollback> prepared = new ArrayList<>();
        boolean blocked = false;
        for (TemplateItemLedgerRepository.ItemRecord item : items) {
            PreparedRollback candidate =
                    prepareRollback(actor, effective, item,
                            options.suffix());
            prepared.add(candidate);
            if (candidate.blockedStep() != null
                    && candidate.blockedStep().outcome()
                            != TemplateInstallResult.StepOutcome
                                    .SKIPPED) {
                blocked = true;
            }
        }
        if (blocked) {
            for (PreparedRollback candidate : prepared) {
                steps.add(candidate.blockedStep() != null
                        ? candidate.blockedStep()
                        : step(candidate.item().kind(),
                                candidate.item().itemKey(),
                                TemplateInstallResult.StepOutcome
                                        .SKIPPED,
                                "Chưa hoàn tác vì hạng mục khác "
                                        + "bị chặn"));
            }
            return result(pkg, options,
                    TemplateInstallResult.Status.BLOCKED, steps,
                    actor);
        }
        // Pha 2: publish từng hạng mục đã qua preflight.
        boolean partial = false;
        for (PreparedRollback candidate : prepared) {
            if (candidate.blockedStep() != null) {
                steps.add(candidate.blockedStep());
                continue;
            }
            try {
                candidate.apply().run();
                steps.add(step(candidate.item().kind(),
                        candidate.item().itemKey(),
                        TemplateInstallResult.StepOutcome.UPGRADED,
                        "Đã rollback về revision trước (gói v"
                                + candidate.item().previousVersion()
                                + ")"));
            } catch (RuntimeException e) {
                partial = true;
                steps.add(step(candidate.item().kind(),
                        candidate.item().itemKey(),
                        TemplateInstallResult.StepOutcome.FAILED,
                        safeMessage(e)));
            }
        }
        return result(pkg, options,
                partial ? TemplateInstallResult.Status.PARTIAL
                        : TemplateInstallResult.Status.ROLLED_BACK,
                steps, actor);
    }

    /** Hạng mục rollback đã qua kiểm tra, sẵn sàng publish. */
    private record PreparedRollback(
            TemplateItemLedgerRepository.ItemRecord item,
            Runnable apply,
            TemplateInstallResult.Step blockedStep) {
        static PreparedRollback ready(
                TemplateItemLedgerRepository.ItemRecord item,
                Runnable apply) {
            return new PreparedRollback(item, apply, null);
        }

        static PreparedRollback blocked(
                TemplateItemLedgerRepository.ItemRecord item,
                TemplateInstallResult.Step step) {
            return new PreparedRollback(item, null, step);
        }
    }

    /**
     * Kiểm tra một hạng mục rollback mà không ghi: bề mặt sở hữu sẵn
     * sàng, nội dung hiện tại đúng hash đã ghi lúc nâng cấp (chưa
     * tuỳ biến), revision trước parse được.
     */
    private PreparedRollback prepareRollback(
            ActorContext actor, TemplatePackage pkg,
            TemplateItemLedgerRepository.ItemRecord item,
            String suffix) {
        try {
            switch (item.kind()) {
                case "MODEL" -> {
                    TemplateModelPublisher publisher =
                            modelPublisher();
                    if (publisher == null) {
                        return PreparedRollback.blocked(item,
                                step(item.kind(), item.itemKey(),
                                        TemplateInstallResult
                                                .StepOutcome.FAILED,
                                        "Chờ bề mặt Design sẵn sàng"));
                    }
                    String[] parts = item.itemKey().split("/", 2);
                    TemplatePackage.ModelDefinition definition =
                            new TemplatePackage.ModelDefinition(
                                    parts[0], parts[1], Map.of(),
                                    mapper.convertValue(
                                            mapper.readTree(item
                                                    .previousJson()),
                                            new TypeReference<
                                                    Map<String,
                                                            Object>>() {
                                                    }));
                    TemplateModelPublisher.Model wanted =
                            modelOf(pkg, definition);
                    if (!item.contentHash().equals(publisher
                            .currentHash(actor.tenantId(), wanted))) {
                        return PreparedRollback.blocked(item,
                                step(item.kind(), item.itemKey(),
                                        TemplateInstallResult
                                                .StepOutcome.CONFLICT,
                                        "Đã tuỳ biến sau nâng cấp, "
                                                + "giữ nguyên, không "
                                                + "rollback"));
                    }
                    return PreparedRollback.ready(item, () -> {
                        publisher.publish(actor.tenantId(),
                                actor.userId(), wanted, true);
                        recordLedger(actor, pkg, suffix, item.kind(),
                                item.itemKey(),
                                publisher.hashOf(
                                        wanted.definitionJson()),
                                wanted.definitionJson());
                    });
                }
                case "APP" -> {
                    TemplateAppPublisher publisher = appPublisher();
                    if (publisher == null) {
                        return PreparedRollback.blocked(item,
                                step(item.kind(), item.itemKey(),
                                        TemplateInstallResult
                                                .StepOutcome.FAILED,
                                        "Chờ bề mặt Workspace App "
                                                + "sẵn sàng"));
                    }
                    JsonNode previous = mapper.readTree(
                            item.previousJson());
                    TemplateAppPublisher.AppShell current =
                            appShellOf(pkg);
                    TemplateAppPublisher.AppShell wanted =
                            new TemplateAppPublisher.AppShell(
                                    current.workspaceKey(),
                                    current.workspaceName(),
                                    current.appKey(),
                                    current.appName(),
                                    current.labels(),
                                    mapper.writeValueAsString(previous
                                            .path("appShell")),
                                    mapper.writeValueAsString(previous
                                            .path("personas")),
                                    current.personaKeys());
                    if (!item.contentHash().equals(publisher
                            .currentHash(actor.tenantId(), wanted))) {
                        return PreparedRollback.blocked(item,
                                step(item.kind(), item.itemKey(),
                                        TemplateInstallResult
                                                .StepOutcome.CONFLICT,
                                        "Đã tuỳ biến sau nâng cấp, "
                                                + "giữ nguyên, không "
                                                + "rollback"));
                    }
                    return PreparedRollback.ready(item, () -> {
                        publisher.publish(actor.tenantId(),
                                actor.userId(), wanted, true);
                        String content = appLedgerContent(wanted);
                        recordLedger(actor, pkg, suffix, item.kind(),
                                item.itemKey(),
                                publisher.hashOf(content), content);
                    });
                }
                case "PAGE", "FORM" -> {
                    TemplateScreenPublisher publisher =
                            screenPublisher();
                    if (publisher == null) {
                        return PreparedRollback.blocked(item,
                                step(item.kind(), item.itemKey(),
                                        TemplateInstallResult
                                                .StepOutcome.FAILED,
                                        "Chờ bề mặt Design sẵn sàng"));
                    }
                    TemplatePackage.ScreenDefinition screen =
                            new TemplatePackage.ScreenDefinition(
                                    item.itemKey(),
                                    "PAGE".equals(item.kind())
                                            ? "page" : "form",
                                    Map.of(),
                                    mapper.convertValue(
                                            mapper.readTree(item
                                                    .previousJson()),
                                            new TypeReference<
                                                    Map<String,
                                                            Object>>() {
                                                    }));
                    TemplateScreenPublisher.Screen wanted =
                            screenOf(pkg, screen);
                    if (!item.contentHash().equals(publisher
                            .currentHash(actor.tenantId(), wanted))) {
                        return PreparedRollback.blocked(item,
                                step(item.kind(), item.itemKey(),
                                        TemplateInstallResult
                                                .StepOutcome.CONFLICT,
                                        "Đã tuỳ biến sau nâng cấp, "
                                                + "giữ nguyên, không "
                                                + "rollback"));
                    }
                    return PreparedRollback.ready(item, () -> {
                        publisher.publishUpgrade(actor.tenantId(),
                                actor.userId(), wanted);
                        recordLedger(actor, pkg, suffix, item.kind(),
                                item.itemKey(),
                                publisher.hashOf(wanted.schemaJson()),
                                wanted.schemaJson());
                    });
                }
                default -> {
                    return PreparedRollback.blocked(item,
                            step(item.kind(), item.itemKey(),
                                    TemplateInstallResult.StepOutcome
                                            .SKIPPED,
                                    "Loại hạng mục không rollback "
                                            + "định nghĩa"));
                }
            }
        } catch (RuntimeException e) {
            return PreparedRollback.blocked(item,
                    step(item.kind(), item.itemKey(),
                            TemplateInstallResult.StepOutcome.FAILED,
                            safeMessage(e)));
        }
    }

    private static TemplateInstallResult.Step step(
            String kind, String key,
            TemplateInstallResult.StepOutcome outcome, String detail) {
        return new TemplateInstallResult.Step(kind, key, outcome,
                detail);
    }

    private static TemplateInstallResult result(TemplatePackage pkg,
                                                InstallOptions options,
                                                TemplateInstallResult
                                                        .Status status,
                                                List<TemplateInstallResult
                                                        .Step> steps,
                                                ActorContext actor) {
        return new TemplateInstallResult(pkg.templateKey(),
                pkg.version(), options.suffix(), status, steps,
                actor.userId(), Instant.now());
    }

    private static String safeMessage(RuntimeException e) {
        String message = e.getMessage();
        return message == null || message.isBlank()
                ? e.getClass().getSimpleName() : message;
    }
}
