package com.example.spike.hub.application;

import com.example.spike.hub.domain.HubConstants;
import org.springframework.stereotype.Component;

/**
 * Action Instances + Sequence Values panels [docs]: the action
 * module stores definitions only (no execution-instance table)
 * and there is no sequence-value store in the codebase
 * [observed at a650c2c]. Both panels therefore report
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

    static HubUnavailablePanelSource sequenceValues() {
        return new HubUnavailablePanelSource(
                HubConstants.PANEL_SEQUENCE_VALUES);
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
