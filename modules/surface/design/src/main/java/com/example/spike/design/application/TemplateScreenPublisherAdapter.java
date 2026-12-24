package com.example.spike.design.application;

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
 */
@Component
public class TemplateScreenPublisherAdapter
        implements TemplateScreenPublisher {

    private final FormDefinitions forms;
    private final PageDefinitions pages;
    private final ObjectMapper mapper = new ObjectMapper();

    public TemplateScreenPublisherAdapter(FormDefinitions forms,
                                          PageDefinitions pages) {
        this.forms = forms;
        this.pages = pages;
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
        if (current != State.CREATE) {
            return current;
        }
        JsonNode content = mapper.readTree(screen.schemaJson());
        if ("page".equals(screen.modelType())) {
            pages.deployForKeyInternal(tenantId, screen.key(),
                    content, actor);
        } else {
            forms.deployForKeyInternal(tenantId, screen.key(),
                    content, actor);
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
