package com.example.spike.hub.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.hub.domain.HubConstants;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Variable Extractors panel: latest deployed definition per key
 * from {@code variable_extractor_definition}, tenant-bound, gated
 * by {@code hub:panel:variable-extractors:read} (operator/reader
 * included). This is the Hub-owned read the Indexes panel uses;
 * a Hub-only caller no longer needs Design read. A missing table
 * is {@code sourceAvailable:false}, never a fake row.
 */
@Component
class HubVariableExtractorPanelSource implements HubPanelSource {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();

    HubVariableExtractorPanelSource(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String panel() {
        return HubConstants.PANEL_VARIABLE_EXTRACTORS;
    }

    @Override
    public Page fetch(String tenant, String query,
                      HubPaging.Window window) {
        String where = "d.tenant_id = ? and d.deleted = false"
                + " and d.version = (select max(d2.version)"
                + " from variable_extractor_definition d2"
                + " where d2.tenant_id = d.tenant_id"
                + " and d2.extractor_key = d.extractor_key"
                + " and d2.deleted = false)";
        List<Object> args = new ArrayList<>(List.of(tenant));
        if (HubPanelJdbc.hasQuery(query)) {
            where += " and (lower(d.extractor_key) like ? escape '\\'"
                    + " or lower(d.name) like ? escape '\\')";
            String like = HubPanelJdbc.like(query);
            args.addAll(List.of(like, like));
        }
        return HubPanelJdbc.page(jdbc,
                "variable_extractor_definition d",
                "d.extractor_key, d.name, d.version,"
                        + " d.content_json, d.updated_at",
                where, args, "d.name asc, d.extractor_key asc",
                window, rs -> {
                    Map<String, Object> detail = new LinkedHashMap<>();
                    detail.put("extractorKey",
                            rs.getString("extractor_key"));
                    detail.put("version", rs.getInt("version"));
                    JsonNode content = parse(rs.getString(
                            "content_json"));
                    JsonNode extendsNode = content == null ? null
                            : content.get("extends");
                    detail.put("extends", extendsNode != null
                            && extendsNode.isTextual()
                            ? extendsNode.asText() : null);
                    JsonNode rules = content == null ? null
                            : content.get("variableExtractors");
                    detail.put("ruleCount", rules != null
                            && rules.isArray() ? rules.size() : 0);
                    return HubPanelJdbc.item(
                            rs.getString("extractor_key"),
                            rs.getString("name"), "active",
                            HubPanelJdbc.instant(rs, "updated_at"),
                            detail);
                });
    }

    private JsonNode parse(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return mapper.readTree(json);
        } catch (RuntimeException unreadable) {
            return null;
        }
    }
}
