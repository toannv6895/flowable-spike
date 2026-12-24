package com.example.spike.hub.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.hub.api.HubException;
import com.example.spike.hub.domain.HubConstants;

/**
 * Paging for the parity lists [own-decision]: page/perPage,
 * perPage clamped to {@link HubConstants#MAX_PANEL_PAGE_SIZE},
 * a window beyond 10,000 is a 400, negative page / non-positive
 * perPage is a 400 (never a silently clamped dump). Body shape
 * matches the existing Hub lists.
 */
final class HubPaging {

    record Window(int page, int size, int offset) {
    }

    private HubPaging() {
    }

    static Window window(Integer page, Integer perPage) {
        int index = page == null ? 0 : page;
        int size = perPage == null ? HubConstants.DEFAULT_PAGE_SIZE
                : perPage;
        if (index < 0 || size <= 0) {
            throw HubException.invalid(
                    "page must be >= 0 and perPage >= 1");
        }
        size = Math.min(size, HubConstants.MAX_PANEL_PAGE_SIZE);
        long window = ((long) index + 1) * size;
        if (window > HubConstants.MAX_MERGE_WINDOW) {
            throw HubException.invalid("page too deep: (page + 1)"
                    + " * perPage must not exceed "
                    + HubConstants.MAX_MERGE_WINDOW);
        }
        return new Window(index, size, index * size);
    }

    static Map<String, Object> body(List<Map<String, Object>> items,
                                    long total, Window window,
                                    boolean totalIsLowerBound) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items);
        body.put("total", total);
        body.put("page", window.page());
        body.put("perPage", window.size());
        body.put("totalIsLowerBound", totalIsLowerBound);
        return body;
    }
}
