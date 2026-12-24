package com.example.spike.hub.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.hub.domain.HubConstants;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * SLA Audit panel [docs]: reads the existing
 * {@code sla_audit_event} rows; no second SLA audit table.
 */
@Component
class HubSlaAuditPanelSource implements HubPanelSource {

    private final JdbcTemplate jdbc;

    HubSlaAuditPanelSource(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String panel() {
        return HubConstants.PANEL_SLA_AUDIT;
    }

    @Override
    public Page fetch(String tenant, String query,
                      HubPaging.Window window) {
        String where = "tenant_id = ?";
        List<Object> args = new ArrayList<>(List.of(tenant));
        if (HubPanelJdbc.hasQuery(query)) {
            where += " and (lower(event_type) like ? escape '\\'"
                    + " or lower(coalesce(actor,''))"
                    + " like ? escape '\\'"
                    + " or lower(coalesce(detail,''))"
                    + " like ? escape '\\')";
            String like = HubPanelJdbc.like(query);
            args.addAll(List.of(like, like, like));
        }
        return HubPanelJdbc.page(jdbc, "sla_audit_event",
                "id, sla_instance_id, event_type, actor, detail,"
                        + " created_at",
                where, args, "created_at desc, id desc", window,
                rs -> {
                    Map<String, Object> detail = new LinkedHashMap<>();
                    detail.put("slaInstanceId",
                            rs.getObject("sla_instance_id"));
                    detail.put("eventType",
                            rs.getString("event_type"));
                    detail.put("actor", rs.getString("actor"));
                    detail.put("detail", HubPanelJdbc.truncate(
                            rs.getString("detail"), 500));
                    return HubPanelJdbc.item(rs.getLong("id"),
                            rs.getString("event_type"),
                            rs.getString("event_type"),
                            HubPanelJdbc.instant(rs, "created_at"),
                            detail);
                });
    }
}
