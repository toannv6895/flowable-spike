package com.example.spike.design.application;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.example.spike.form.api.FormDefinitions;
import com.example.spike.form.api.SeedDefinitionSync;
import com.example.spike.page.api.PageDefinitions;
import com.example.spike.recordstore.api.TemplateScreenPublisher;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Adapter của {@link TemplateScreenPublisher} ở bề mặt Design
 * (core-define integrator 2026-12-24, kế hoạch define §4.1):
 * publish Biểu mẫu/Trang mẫu của gói template qua đúng validator +
 * kho định nghĩa hiện có, đăng ký model vào Design như mọi deploy
 * qua API. Trùng mã đúng nội dung (so hash canonical, bỏ field
 * biến động version/tenant/deployedAt) là no-op; trùng mã khác nội
 * dung là xung đột, không ghi đè — cùng luật D6-2 của cài template.
 *
 * <p>Gói khai workspace/app trong manifest thì model được đăng ký
 * vào đúng app đó (tạo workspace/app nếu chưa có, chuyển model
 * khỏi app mặc định nếu bản cài trước đã rơi vào đó); trùng mã
 * khác nội dung không chuyển. Owner app mới bootstrap theo cấu
 * hình như app mặc định, không first-touch.
 */
@Component
public class TemplateScreenPublisherAdapter
        implements TemplateScreenPublisher {

    private final FormDefinitions forms;
    private final PageDefinitions pages;
    private final DesignRegistryService registry;
    private final ObjectMapper mapper = new ObjectMapper();
    // Lazy provider như ModelRegistryAdapter: tránh vòng bean
    // design -> governance -> ... -> design.
    private ObjectProvider<
            com.example.spike.design.api.AppPermissionPort>
            governanceProvider;
    private ObjectProvider<
            com.example.spike.design.api.WorkspaceAppConfigPort>
            workspaceAppProvider;

    public TemplateScreenPublisherAdapter(FormDefinitions forms,
                                          PageDefinitions pages,
                                          DesignRegistryService registry) {
        this.forms = forms;
        this.pages = pages;
        this.registry = registry;
    }

    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setGovernance(
            ObjectProvider<
                    com.example.spike.design.api.AppPermissionPort>
                    governanceProvider) {
        this.governanceProvider = governanceProvider;
    }

    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setWorkspaceApp(
            ObjectProvider<
                    com.example.spike.design.api.WorkspaceAppConfigPort>
                    workspaceAppProvider) {
        this.workspaceAppProvider = workspaceAppProvider;
    }

    @Override
    public State state(String tenantId, Screen screen) {
        String existing = existingJson(tenantId, screen);
        if (existing == null) {
            return State.CREATE;
        }
        JsonNode stored = mapper.readTree(existing);
        JsonNode wanted = mapper.readTree(screen.schemaJson());
        return SeedDefinitionSync.contentHash(stored)
                .equals(SeedDefinitionSync.contentHash(wanted))
                ? State.ALREADY_INSTALLED : State.CONFLICT;
    }

    @Override
    public State publish(String tenantId, String actor,
                         Screen screen) {
        State current = state(tenantId, screen);
        if (current == State.CONFLICT) {
            return current;
        }
        if (current == State.CREATE) {
            JsonNode content = mapper.readTree(screen.schemaJson());
            if ("page".equals(screen.modelType())) {
                pages.deployForKeyInternal(tenantId, screen.key(),
                        content, actor);
            } else {
                forms.deployForKeyInternal(tenantId, screen.key(),
                        content, actor);
            }
        }
        if (screen.hasWorkspaceApp()) {
            // Cả khi đã cài đúng nội dung: bản cài trước có thể đã
            // đăng ký model vào app mặc định, cài lại phải đưa về
            // đúng app của gói. Mọi bước idempotent.
            registry.ensureWorkspaceApp(tenantId,
                    screen.workspaceKey(), screen.workspaceName(),
                    screen.appKey(), screen.appName(), actor);
            registry.assignModelToApp(tenantId, screen.modelType(),
                    screen.key(), screen.workspaceKey(),
                    screen.appKey(), actor);
            if ("page".equals(screen.modelType())) {
                // Đăng ký model vào app chưa đủ để người dùng Work
                // mở được: Trang mẫu phải được gắn vào Workspace
                // App. Idempotent, không ghi đè cấu hình đã sửa.
                var workspaceApp = workspaceAppProvider == null
                        ? null : workspaceAppProvider.getIfAvailable();
                if (workspaceApp != null) {
                    workspaceApp.ensurePageMount(tenantId,
                            screen.appKey(), screen.key(),
                            screen.labels());
                }
            }
            var governance = governanceProvider == null ? null
                    : governanceProvider.getIfAvailable();
            if (governance != null) {
                governance.bootstrapConfiguredOwner(tenantId,
                        screen.workspaceKey(), screen.appKey(),
                        "template-install");
            }
        }
        return current;
    }

    @Override
    public String currentHash(String tenantId, Screen screen) {
        String existing = existingJson(tenantId, screen);
        return existing == null ? null
                : com.example.spike.recordstore.api.TemplateContentHash
                        .of(mapper.readTree(existing));
    }

    @Override
    public String hashOf(String schemaJson) {
        return com.example.spike.recordstore.api.TemplateContentHash
                .of(schemaJson);
    }

    /**
     * Nâng cấp/rollback màn hình chưa tuỳ biến: deploy version mới
     * qua đúng validator form/page, gắn lại app/mount như publish.
     */
    @Override
    public State publishUpgrade(String tenantId, String actor,
                                Screen screen) {
        JsonNode content = mapper.readTree(screen.schemaJson());
        if ("page".equals(screen.modelType())) {
            pages.deployForKeyInternal(tenantId, screen.key(), content,
                    actor);
        } else {
            forms.deployForKeyInternal(tenantId, screen.key(), content,
                    actor);
        }
        if (screen.hasWorkspaceApp()) {
            registry.ensureWorkspaceApp(tenantId,
                    screen.workspaceKey(), screen.workspaceName(),
                    screen.appKey(), screen.appName(), actor);
            registry.assignModelToApp(tenantId, screen.modelType(),
                    screen.key(), screen.workspaceKey(),
                    screen.appKey(), actor);
            if ("page".equals(screen.modelType())) {
                var workspaceApp = workspaceAppProvider == null
                        ? null : workspaceAppProvider.getIfAvailable();
                if (workspaceApp != null) {
                    workspaceApp.ensurePageMount(tenantId,
                            screen.appKey(), screen.key(),
                            screen.labels());
                }
            }
        }
        return State.CREATE;
    }

    /** Bản mới nhất của đúng tenant + mã, null khi chưa có. */
    private String existingJson(String tenantId, Screen screen) {
        if ("page".equals(screen.modelType())) {
            return pages.rows(tenantId).stream()
                    .filter(row -> row.key().equals(screen.key()))
                    .map(PageDefinitions.DefinitionRow::definitionJson)
                    .findFirst().orElse(null);
        }
        return forms.rows(tenantId).stream()
                .filter(row -> row.key().equals(screen.key()))
                .map(FormDefinitions.DefinitionRow::definitionJson)
                .findFirst().orElse(null);
    }
}
