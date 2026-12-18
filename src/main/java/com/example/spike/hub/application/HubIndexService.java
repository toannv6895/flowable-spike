package com.example.spike.hub.application;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.form.application.FormAccessControl;
import com.example.spike.hub.domain.HubConstants;
import com.example.spike.search.application.SearchIndexingService;
import org.springframework.stereotype.Service;

/**
 * Hub indexes: status/counts and rebuild over the existing search
 * index job, wrapped in the Hub gate (the Design-side rebuild gate is
 * unchanged). Rebuild stays synchronous in phase 1; the returned job
 * row is already completed/failed.
 */
@Service
public class HubIndexService {

    private final HubSupport support;
    private final SearchIndexingService indexing;
    private final HubContentService content;

    public HubIndexService(HubSupport support,
                           SearchIndexingService indexing,
                           HubContentService content) {
        this.support = support;
        this.indexing = indexing;
        this.content = content;
    }

    public Map<String, Object> status(FormAccessControl.Identity identity) {
        String tenant = support.tenant(identity);
        Map<String, Object> body = new LinkedHashMap<>(indexing.status(tenant));
        body.put("contentItems", content.count(tenant));
        body.put("rebuildMode", "synchronous");
        return body;
    }

    public Map<String, Object> rebuild(FormAccessControl.Identity identity) {
        String tenant = support.tenant(identity);
        return support.audited(identity, "index.rebuild",
                HubConstants.RES_INDEX, tenant, null, () -> {
                    Map<String, Object> job = indexing.rebuild(tenant);
                    if ("failed".equals(job.get("status"))) {
                        throw new IllegalStateException(
                                "Index rebuild failed: " + job.get("error"));
                    }
                    return job;
                });
    }
}
