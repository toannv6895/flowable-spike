package com.example.spike.hub.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.hub.domain.HubConstants;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Decisions panel [docs]: real DMN decision executions from the
 * {@code decision_audit} projection. Inputs/outputs JSON is
 * deliberately not exposed here (may carry sensitive variables);
 * the panel shows identity, scope, outcome and duration.
 */
@Component
class HubDecisionPanelSource implements HubPanelSource {

    private final JdbcTemplate jdbc;

    HubDecisionPanelSource(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String panel() {
        return HubConstants.PANEL_DECISIONS;
    }

    @Override
    public Page fetch(String tenant, String query,
                      HubPaging.Window window) {
        String where = "tenant_id = ?";
        List<Object> args = new ArrayList<>(List.of(tenant));
        if (HubPanelJdbc.hasQuery(query)) {
            where += " and (lower(decision_key) like ? escape '\\'"
                    + " or lower(coalesce(decision_service_key,''))"
                    + " like ? escape '\\'"
                    + " or lower(coalesce(actor,''))"
                    + " like ? escape '\\')";
            String like = HubPanelJdbc.like(query);
            args.addAll(List.of(like, like, like));
        }
        return HubPanelJdbc.page(jdbc, "decision_audit",
                "id, source, decision_service_key, decision_key,"
                        + " scope_type, scope_id, process_instance_id,"
                        + " case_instance_id, task_id, activity_id,"
                        + " actor, failed, error_message, duration_ms,"
                        + " created_at",
                where, args, "created_at desc, id desc", window,
                rs -> {
                    Map<String, Object> detail = new LinkedHashMap<>();
                    detail.put("source", rs.getString("source"));
                    detail.put("decisionServiceKey",
                            rs.getString("decision_service_key"));
                    detail.put("decisionKey",
                            rs.getString("decision_key"));
                    detail.put("scopeType", rs.getString("scope_type"));
                    detail.put("scopeId", rs.getString("scope_id"));
                    detail.put("processInstanceId",
                            rs.getString("process_instance_id"));
                    detail.put("caseInstanceId",
                            rs.getString("case_instance_id"));
                    detail.put("taskId", rs.getString("task_id"));
                    detail.put("activityId",
                            rs.getString("activity_id"));
                    detail.put("actor", rs.getString("actor"));
                    detail.put("durationMs",
                            rs.getObject("duration_ms"));
                    detail.put("errorMessage", HubPanelJdbc.truncate(
                            rs.getString("error_message"), 500));
                    return HubPanelJdbc.item(rs.getString("id"),
                            rs.getString("decision_key"),
                            rs.getBoolean("failed")
                                    ? "failed" : "completed",
                            HubPanelJdbc.instant(rs, "created_at"),
                            detail);
                });
    }
}
