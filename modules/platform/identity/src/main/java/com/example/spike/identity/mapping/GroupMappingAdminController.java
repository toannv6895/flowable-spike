package com.example.spike.identity.mapping;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.identity.admin.IdentityAdminService;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.example.spike.kernel.http.ApiHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.example.spike.web.api.HeaderIdentity;

/** Admin objectId->groupKey mapping table (Design -> Identity). */
@RestController
@RequestMapping("/api/identity/admin/group-mappings")
public class GroupMappingAdminController {
    private final GroupMappingService mappings;
    private final IdentityAdminService admin;

    public GroupMappingAdminController(GroupMappingService mappings,
                                       IdentityAdminService admin) {
        this.mappings = mappings;
        this.admin = admin;
    }

    // UI sends the full row view back; ignore read-only fields.
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MappingRequest(String source, String externalId, String groupKey,
                                 String displayName, Boolean enabled) {}

    @GetMapping
    public List<Map<String, Object>> list(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        admin.requireAdmin(parse(groups));
        return mappings.list(tenant).stream().map(GroupMappingAdminController::view).toList();
    }

    @PutMapping
    public Map<String, Object> upsert(
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody MappingRequest request) {
        admin.requireAdmin(parse(groups));
        return view(mappings.upsert(tenant,
                request.source() == null || request.source().isBlank()
                        ? "microsoft-graph" : request.source().trim(),
                request.externalId(), request.groupKey(), request.displayName(),
                request.enabled() == null || request.enabled(), user));
    }

    static Map<String, Object> view(GroupMapping row) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", row.getId());
        view.put("tenantId", row.getTenantId());
        view.put("source", row.getSource());
        view.put("externalId", row.getExternalId());
        view.put("groupKey", row.getGroupKey());
        view.put("displayName", row.getDisplayName());
        view.put("enabled", row.isEnabled());
        view.put("autoCreated", row.isAutoCreated());
        view.put("updatedBy", row.getUpdatedBy());
        view.put("updatedAt", row.getUpdatedAt().toString());
        return view;
    }

    private Set<String> parse(String groups) {
        return HeaderIdentity.parseGroups(groups,
                HeaderIdentity.Policy.LEGACY_SET_OF);
    }
}
