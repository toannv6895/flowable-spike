package com.example.spike.hub.api;

import java.util.Map;

import com.example.spike.hub.application.HubAccessControl;
import com.example.spike.hub.application.HubPanelService;
import com.example.spike.kernel.http.ApiHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Unified Hub read panels [docs]:
 * {@code GET /api/hub/panels/{panel}} for decisions, master-data,
 * form-instances, action-instances, sequence-values, sla-audit,
 * variable-extractors.
 * Gate {@code hub:panel:<panel>:read}; a custom role sees only
 * its panel, unknown panel is 404 for operator/reader.
 */
@RestController
public class HubPanelController {

    private final HubAccessControl access;
    private final HubPanelService panels;

    public HubPanelController(HubAccessControl access,
                              HubPanelService panels) {
        this.access = access;
        this.panels = panels;
    }

    @GetMapping(ApiPaths.PANEL)
    public Map<String, Object> panel(
            @PathVariable String panel,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer perPage,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.require(user, tenant, groups,
                HubAccessControl.panelRead(panel));
        return panels.panel(identity, panel, q, page, perPage);
    }
}
