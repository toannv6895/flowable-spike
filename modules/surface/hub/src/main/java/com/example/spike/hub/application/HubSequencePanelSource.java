package com.example.spike.hub.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.hub.domain.HubConstants;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Sequence Values panel [docs]: real counters from
 * {@code design_sequence} joined with scope/period counters and
 * allocation counts. One row per counter (a sequence without any
 * allocation yet shows its definition row). Tenant-bound; a missing
 * table is {@code sourceAvailable:false}, never a fake row.
 */
@Component
class HubSequencePanelSource implements HubPanelSource {

    private final JdbcTemplate jdbc;

    HubSequencePanelSource(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String panel() {
        return HubConstants.PANEL_SEQUENCE_VALUES;
    }

    @Override
    public Page fetch(String tenant, String query,
                      HubPaging.Window window) {
        String where = "s.tenant_id = ? and s.deleted = false";
        List<Object> args = new ArrayList<>(List.of(tenant));
        if (HubPanelJdbc.hasQuery(query)) {
            where += " and (lower(s.sequence_key) like ? escape '\\'"
                    + " or lower(coalesce(s.name,'')) like ? escape '\\'"
                    + " or lower(coalesce(c.scope_key,''))"
                    + " like ? escape '\\')";
            String like = HubPanelJdbc.like(query);
            args.addAll(List.of(like, like, like));
        }
        String from = "design_sequence s"
                + " left join design_sequence_counter c"
                + " on c.sequence_id = s.id";
        try {
            Long total = jdbc.queryForObject(
                    "select count(*) from " + from + " where " + where,
                    Long.class, args.toArray());
            List<Object> pageArgs = new ArrayList<>(args);
            pageArgs.add(window.size());
            pageArgs.add(window.offset());
            List<Map<String, Object>> items = jdbc.query(
                    "select s.id, s.sequence_key, s.name,"
                            + " s.current_value, s.reset_period,"
                            + " s.scope_mode, s.updated_at,"
                            + " c.scope_key, c.period_key,"
                            + " c.current_value as counter_next,"
                            + " (select count(*) from"
                            + " design_sequence_allocation a"
                            + " where a.tenant_id = s.tenant_id"
                            + " and a.sequence_key = s.sequence_key)"
                            + " as allocation_count"
                            + " from " + from + " where " + where
                            + " order by s.sequence_key asc,"
                            + " c.scope_key asc, c.period_key asc"
                            + " limit ? offset ?",
                    (rs, i) -> {
                        Map<String, Object> detail =
                                new LinkedHashMap<>();
                        detail.put("sequenceKey",
                                rs.getString("sequence_key"));
                        detail.put("scopeKey",
                                rs.getString("scope_key"));
                        detail.put("periodKey",
                                rs.getString("period_key"));
                        Object counterNext =
                                rs.getObject("counter_next");
                        detail.put("nextValue", counterNext != null
                                ? counterNext
                                : rs.getObject("current_value"));
                        detail.put("resetPeriod",
                                rs.getString("reset_period"));
                        detail.put("scopeMode",
                                rs.getString("scope_mode"));
                        detail.put("allocationCount",
                                rs.getObject("allocation_count"));
                        String name = rs.getString("name");
                        return HubPanelJdbc.item(rs.getString("id"),
                                name != null ? name
                                        : rs.getString("sequence_key"),
                                "active",
                                HubPanelJdbc.instant(rs, "updated_at"),
                                detail);
                    }, pageArgs.toArray());
            return new Page(items, total == null ? 0 : total, true,
                    false);
        } catch (DataAccessException missing) {
            return Page.unavailable();
        }
    }
}
