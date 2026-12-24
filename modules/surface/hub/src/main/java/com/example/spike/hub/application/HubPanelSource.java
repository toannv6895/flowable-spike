package com.example.spike.hub.application;

import java.util.List;
import java.util.Map;

/**
 * One read source behind the unified Hub panels [docs]. A source
 * with no real data behind it reports {@code sourceAvailable:
 * false} and an empty list — never a fabricated row
 * [own-decision, architect contract §3.2].
 */
interface HubPanelSource {

    record Page(List<Map<String, Object>> items, long total,
                boolean sourceAvailable, boolean totalIsLowerBound) {

        static Page unavailable() {
            return new Page(List.of(), 0, false, false);
        }
    }

    String panel();

    Page fetch(String tenant, String query, HubPaging.Window window);
}
