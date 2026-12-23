package com.example.spike.design.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.design.api.AuthoringGate;
import com.example.spike.design.api.VersionedModelView;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;
import com.example.spike.web.api.HeaderAccessService;

/**
 * {@link AuthoringGate} impl (step 8a-4): shared Design/Work gate +
 * view shaping for đợt-3 controllers, semantics unchanged.
 */
@Component
public class AuthoringSupport implements AuthoringGate {

    private final EngineAccess designAccess;
    private final HeaderAccessService workAccess;

    public AuthoringSupport(EngineAccess designAccess,
                            HeaderAccessService workAccess) {
        this.designAccess = designAccess;
        this.workAccess = workAccess;
    }

    @Override
    public String designRead(String user, String tenant, String groups) {
        var identity = designAccess.identity(user, tenant, groups);
        designAccess.requireRead(identity);
        return identity.effectiveTenant();
    }

    @Override
    public String designWrite(String user, String tenant,
                              String groups) {
        var identity = designAccess.identity(user, tenant, groups);
        designAccess.requireWrite(identity);
        return identity.effectiveTenant();
    }

    @Override
    public HeaderAccessService.Identity work(String user, String tenant,
                                           String groups) {
        var identity = workAccess.identity(user, tenant, groups);
        workAccess.requireAccessForms(identity);
        return identity;
    }

    @Override
    public Map<String, Object> view(VersionedModelView model,
                                    List<String> flattenedFields) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", model.id());
        view.put("key", model.key());
        view.put("name", model.name());
        view.put("version", model.version());
        view.put("usageCount", model.usageCount());
        view.put("updatedAt", String.valueOf(model.updatedAt()));
        view.put("content", model.content());
        for (String field : flattenedFields) {
            JsonNode node = model.content() == null ? null
                    : model.content().get(field);
            view.put(field, node);
        }
        return view;
    }
}
