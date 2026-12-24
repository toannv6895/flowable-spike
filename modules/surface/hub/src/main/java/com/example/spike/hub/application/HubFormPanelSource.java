package com.example.spike.hub.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.hub.domain.HubConstants;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Form Instances panel [docs]: real submissions from
 * {@code form_submission}. Submitted variables JSON is not
 * exposed (may carry sensitive values); identity/outcome only.
 */
@Component
class HubFormPanelSource implements HubPanelSource {

    private final JdbcTemplate jdbc;

    HubFormPanelSource(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String panel() {
        return HubConstants.PANEL_FORM_INSTANCES;
    }

    @Override
    public Page fetch(String tenant, String query,
                      HubPaging.Window window) {
        String where = "tenant_id = ?";
        List<Object> args = new ArrayList<>(List.of(tenant));
        if (HubPanelJdbc.hasQuery(query)) {
            where += " and (lower(form_key) like ? escape '\\'"
                    + " or lower(actor) like ? escape '\\'"
                    + " or lower(outcome) like ? escape '\\')";
            String like = HubPanelJdbc.like(query);
            args.addAll(List.of(like, like, like));
        }
        return HubPanelJdbc.page(jdbc, "form_submission",
                "id, form_key, definition_version, outcome, actor,"
                        + " scope_type, scope_id, task_id, created_at",
                where, args, "created_at desc, id desc", window,
                rs -> {
                    Map<String, Object> detail = new LinkedHashMap<>();
                    detail.put("formKey", rs.getString("form_key"));
                    detail.put("definitionVersion",
                            rs.getInt("definition_version"));
                    detail.put("outcome", rs.getString("outcome"));
                    detail.put("actor", rs.getString("actor"));
                    detail.put("scopeType", rs.getString("scope_type"));
                    detail.put("scopeId", rs.getString("scope_id"));
                    detail.put("taskId", rs.getString("task_id"));
                    return HubPanelJdbc.item(rs.getLong("id"),
                            rs.getString("form_key"),
                            rs.getString("outcome"),
                            HubPanelJdbc.instant(rs, "created_at"),
                            detail);
                });
    }
}
