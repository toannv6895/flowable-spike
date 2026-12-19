package com.example.spike.history.api;

import java.util.Map;

import com.example.spike.history.application.HistoryLevelConfigService;
import com.example.spike.modeling.application.ModelingAccessControl;
import com.example.spike.serviceregistry.api.ApiHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Per-model history level config (batch D), Design gate (read) /
 * modeling-write gate (put):
 * GET /api/design/history-level-configs -&gt; {items:[...]}
 * GET /api/design/history-level-configs/{bpmn|cmmn}/{key} -&gt;
 * {modelType, modelKey, historyLevel|null, effectiveHistoryLevel,
 * source: config|engineDefault, levels, appliesAt: nextDeploy}
 * PUT same path {historyLevel: none|instance|task|activity|audit|
 * full|null} -&gt; same view; null/default clears back to the engine
 * default. The level is written into the deploy XML as the engine
 * historyLevel extension element, so it takes effect on next deploy.
 */
@RestController
public class HistoryLevelConfigController {

    private final HistoryLevelConfigService configs;
    private final ModelingAccessControl access;

    public HistoryLevelConfigController(HistoryLevelConfigService configs,
                                        ModelingAccessControl access) {
        this.configs = configs;
        this.access = access;
    }

    @GetMapping(ApiPaths.HISTORY_LEVEL_CONFIGS)
    public Map<String, Object> list(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.identity(user, tenant, groups);
        access.requireRead(identity);
        return Map.of("items",
                configs.list(identity.effectiveTenant()));
    }

    @GetMapping(ApiPaths.HISTORY_LEVEL_CONFIG)
    public Map<String, Object> get(
            @PathVariable String kind,
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.identity(user, tenant, groups);
        access.requireRead(identity);
        return configs.get(identity.effectiveTenant(), kind, key);
    }

    @PutMapping(ApiPaths.HISTORY_LEVEL_CONFIG)
    public Map<String, Object> put(
            @PathVariable String kind,
            @PathVariable String key,
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.identity(user, tenant, groups);
        access.requireWrite(identity);
        Object level = body == null ? null : body.get("historyLevel");
        return configs.put(identity.effectiveTenant(), kind, key,
                level == null ? null : String.valueOf(level),
                identity.userId());
    }
}
