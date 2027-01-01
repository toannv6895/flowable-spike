package com.example.spike.hub.application;

import com.example.spike.hub.domain.HubConstants;
import org.springframework.stereotype.Component;

/**
 * Action Instances panel [docs]: the action module stores
 * definitions only (no execution-instance table). The panel
 * therefore reports
 * {@code sourceAvailable:false} with an empty list instead of
 * fabricating rows; wiring a real producer is carry-over.
 */
@Component
class HubUnavailablePanelSource implements HubPanelSource {

    private final String panel;

    HubUnavailablePanelSource() {
        this(HubConstants.PANEL_ACTION_INSTANCES);
    }

    private HubUnavailablePanelSource(String panel) {
        this.panel = panel;
    }

    @Override
    public String panel() {
        return panel;
    }

    @Override
    public Page fetch(String tenant, String query,
                      HubPaging.Window window) {
        return Page.unavailable();
    }
}
