package com.example.spike.hub.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.example.spike.hub.api.HubException;
import com.example.spike.hub.domain.HubConstants;
import com.example.spike.web.api.HeaderAccessService;
import org.springframework.stereotype.Service;

/**
 * Unified Hub read panels [docs]: one contract, six sources.
 * Unknown panel (including case variants / traversal tokens) is
 * a 404, never an empty list pretending to be a panel.
 */
@Service
public class HubPanelService {

    private final HubSupport support;
    private final Map<String, HubPanelSource> sources;

    public HubPanelService(HubSupport support,
                           List<HubPanelSource> sources) {
        this.support = support;
        this.sources = sources.stream().collect(Collectors.toMap(
                HubPanelSource::panel, Function.identity()));
        this.sources.put(HubConstants.PANEL_SEQUENCE_VALUES,
                HubUnavailablePanelSource.sequenceValues());
    }

    public Map<String, Object> panel(
            HeaderAccessService.Identity identity, String panel,
            String query, Integer page, Integer perPage) {
        if (panel == null || !HubConstants.PANELS.contains(panel)) {
            throw HubException.notFound("Hub panel");
        }
        HubPaging.Window window = HubPaging.window(page, perPage);
        HubPanelSource.Page result = sources.get(panel)
                .fetch(support.tenant(identity), query, window);
        Map<String, Object> body = HubPaging.body(result.items(),
                result.total(), window, result.totalIsLowerBound());
        body.put("panel", panel);
        body.put("sourceAvailable", result.sourceAvailable());
        return body;
    }

    /** Search support: one section, already permission-checked by
     * the caller. Unavailable sources contribute no section. */
    Map<String, Object> searchSection(String tenant, String panel,
                                      String query, int limit) {
        HubPanelSource.Page result = sources.get(panel)
                .fetch(tenant, query, new HubPaging.Window(0, limit, 0));
        if (!result.sourceAvailable()) {
            return null;
        }
        Map<String, Object> section = new LinkedHashMap<>();
        section.put("section", panel);
        section.put("total", result.total());
        section.put("items", result.items());
        return section;
    }
}
