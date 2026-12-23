package com.example.spike.hub.application;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.hub.domain.HubConstants;
import com.example.spike.hub.api.HubException;
import com.example.spike.search.api.SearchIndexAdmin;
import org.springframework.stereotype.Service;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Hub indexes: status/counts and rebuild over the existing search
 * index job, wrapped in the Hub gate (the Design-side rebuild gate is
 * unchanged). Rebuild stays synchronous (upsert-first/delete-stale
 * under the per-tenant DB claim, Hub/Inspect-2 cluster B): the
 * returned job is already completed/failed, audit SUCCESS means it
 * really finished, and a second rebuild while one is running is a
 * 409 audited as FAILURE, never a queued fake success. Status
 * carries activeJob/extractorStale/dirtyPending from the search
 * module.
 */
@Service
public class HubIndexService {

    private final HubSupport support;
    private final SearchIndexAdmin indexing;
    private final HubContentService content;

    public HubIndexService(HubSupport support,
                           SearchIndexAdmin indexing,
                           HubContentService content) {
        this.support = support;
        this.indexing = indexing;
        this.content = content;
    }

    public Map<String, Object> status(HeaderAccessService.Identity identity) {
        String tenant = support.tenant(identity);
        Map<String, Object> body = new LinkedHashMap<>(indexing.status(tenant));
        body.put("contentItems", content.count(tenant));
        body.put("rebuildMode", "synchronous");
        return body;
    }

    public Map<String, Object> rebuild(HeaderAccessService.Identity identity) {
        String tenant = support.tenant(identity);
        return support.audited(identity, "index.rebuild",
                HubConstants.RES_INDEX, tenant, null, () -> {
                    Map<String, Object> job = indexing.rebuild(tenant);
                    if ("conflict".equals(job.get("status"))) {
                        throw HubException.conflict(
                                String.valueOf(job.get("error")));
                    }
                    if ("failed".equals(job.get("status"))) {
                        throw new IllegalStateException(
                                "Index rebuild failed: " + job.get("error"));
                    }
                    return job;
                });
    }

    /** Admin purge (orphan rows + dirty replay); endpoint wiring
     *  in HubController is the integrator's (cluster A file). */
    public Map<String, Object> purge(HeaderAccessService.Identity identity) {
        String tenant = support.tenant(identity);
        return support.audited(identity, "index.purge",
                HubConstants.RES_INDEX, tenant, null, () -> {
                    Map<String, Object> job = indexing.purge(tenant);
                    if ("conflict".equals(job.get("status"))) {
                        throw HubException.conflict(
                                String.valueOf(job.get("error")));
                    }
                    if ("failed".equals(job.get("status"))) {
                        throw new IllegalStateException(
                                "Index purge failed: " + job.get("error"));
                    }
                    return job;
                });
    }

}
