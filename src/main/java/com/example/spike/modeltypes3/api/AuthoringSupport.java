package com.example.spike.modeltypes3.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.form.application.FormAccessControl;
import com.example.spike.modeling.application.ModelingAccessControl;
import com.example.spike.modeltypes3.application.AbstractModelDefinitionService.Model;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/** Shared Design/Work gate + view shaping for đợt-3 controllers. */
@Component
public class AuthoringSupport {

    private final ModelingAccessControl designAccess;
    private final FormAccessControl workAccess;

    public AuthoringSupport(ModelingAccessControl designAccess,
                            FormAccessControl workAccess) {
        this.designAccess = designAccess;
        this.workAccess = workAccess;
    }

    public String designRead(String user, String tenant, String groups) {
        var identity = designAccess.identity(user, tenant, groups);
        designAccess.requireRead(identity);
        return identity.effectiveTenant();
    }

    public String designWrite(String user, String tenant,
                              String groups) {
        var identity = designAccess.identity(user, tenant, groups);
        designAccess.requireWrite(identity);
        return identity.effectiveTenant();
    }

    public FormAccessControl.Identity work(String user, String tenant,
                                           String groups) {
        var identity = workAccess.identity(user, tenant, groups);
        workAccess.requireAccessForms(identity);
        return identity;
    }

    public Map<String, Object> view(Model model,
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
