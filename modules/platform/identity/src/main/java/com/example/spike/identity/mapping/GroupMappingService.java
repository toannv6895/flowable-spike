package com.example.spike.identity.mapping;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Resolves IdP group object ids to stable business group keys.
 * Canonical key on first sight: the displayName when no other group in
 * the same tenant+source (in this batch or already mapped) uses it,
 * otherwise {@code displayName#<first 8 of objectId>}. Once a row
 * exists its key never changes automatically (rename-safe); admins edit
 * it explicitly. Disabled rows resolve to empty (no authority).
 */
@Service
public class GroupMappingService {
    private final GroupMappingRepository mappings;

    public GroupMappingService(GroupMappingRepository mappings) {
        this.mappings = mappings;
    }

    public record GroupRef(String externalId, String displayName) {}

    /**
     * Batch resolve + auto-create. Returns externalId -> groupKey for
     * enabled mappings only.
     */
    @Transactional
    public synchronized Map<String, String> resolveBatch(String tenantId,
            String source, Collection<GroupRef> groups) {
        String tenant = tenant(tenantId);
        Map<String, String> result = new HashMap<>();
        if (groups == null || groups.isEmpty()) {
            return result;
        }
        List<GroupMapping> existing = mappings.findByTenantIdAndSource(tenant, source);
        Map<String, GroupMapping> byExternal = new HashMap<>();
        Map<String, String> keyOwner = new HashMap<>();
        for (GroupMapping row : existing) {
            byExternal.put(row.getExternalId(), row);
            keyOwner.put(row.getGroupKey(), row.getExternalId());
        }
        // Display-name collisions inside this batch force disambiguation
        // even before any row exists.
        Map<String, Integer> displayCounts = new HashMap<>();
        for (GroupRef ref : groups) {
            if (ref.displayName() != null) {
                displayCounts.merge(ref.displayName(), 1, Integer::sum);
            }
        }
        for (GroupRef ref : groups) {
            if (ref.externalId() == null || ref.externalId().isBlank()) {
                continue;
            }
            GroupMapping row = byExternal.get(ref.externalId());
            if (row == null) {
                String key = canonicalKey(ref, displayCounts, keyOwner);
                row = new GroupMapping();
                row.setTenantId(tenant);
                row.setSource(source);
                row.setExternalId(ref.externalId());
                row.setGroupKey(key);
                row.setDisplayName(ref.displayName());
                row.setAutoCreated(true);
                row = mappings.save(row);
                byExternal.put(ref.externalId(), row);
                keyOwner.put(key, ref.externalId());
            } else if (ref.displayName() != null
                    && !ref.displayName().equals(row.getDisplayName())) {
                row.setDisplayName(ref.displayName());
                row.touch();
                mappings.save(row);
            }
            if (row.isEnabled()) {
                result.put(ref.externalId(), row.getGroupKey());
            }
        }
        return result;
    }

    /** Single resolve without auto-create (claim path); empty when unmapped/disabled. */
    @Transactional(readOnly = true)
    public Optional<String> lookup(String tenantId, String source, String externalId) {
        if (externalId == null || externalId.isBlank()) {
            return Optional.empty();
        }
        if (tenantId != null && !tenantId.isBlank()) {
            var hit = mappings.findByTenantIdAndSourceAndExternalId(
                    tenant(tenantId), source, externalId.trim());
            if (hit.isPresent()) {
                return hit.get().isEnabled()
                        ? Optional.of(hit.get().getGroupKey()) : Optional.empty();
            }
        }
        // Tenant not known yet on the claim path: accept a unique row.
        List<GroupMapping> rows = mappings.findBySourceAndExternalId(
                source, externalId.trim());
        if (rows.size() == 1 && rows.get(0).isEnabled()) {
            return Optional.of(rows.get(0).getGroupKey());
        }
        return Optional.empty();
    }

    @Transactional(readOnly = true)
    public List<GroupMapping> list(String tenantId) {
        return mappings.findByTenantIdOrderBySourceAscGroupKeyAsc(tenant(tenantId));
    }

    @Transactional
    public GroupMapping upsert(String tenantId, String source, String externalId,
                               String groupKey, String displayName,
                               boolean enabled, String actor) {
        if (externalId == null || externalId.isBlank()
                || groupKey == null || groupKey.isBlank()) {
            throw new IllegalArgumentException("externalId and groupKey are required");
        }
        GroupMapping row = mappings.findByTenantIdAndSourceAndExternalId(
                        tenant(tenantId), source, externalId.trim())
                .orElseGet(GroupMapping::new);
        row.setTenantId(tenant(tenantId));
        row.setSource(source);
        row.setExternalId(externalId.trim());
        row.setGroupKey(groupKey.trim());
        if (displayName != null && !displayName.isBlank()) {
            row.setDisplayName(displayName.trim());
        }
        row.setEnabled(enabled);
        row.setAutoCreated(false);
        row.setUpdatedBy(actor);
        row.touch();
        return mappings.save(row);
    }

    public static String canonicalKey(GroupRef ref, Map<String, Integer> displayCounts,
                               Map<String, String> keyOwner) {
        String display = ref.displayName() == null || ref.displayName().isBlank()
                ? ref.externalId() : ref.displayName().trim();
        boolean collision = displayCounts.getOrDefault(display, 0) > 1
                || (keyOwner.containsKey(display)
                        && !ref.externalId().equals(keyOwner.get(display)));
        if (!collision) {
            return display;
        }
        String suffix = ref.externalId().replaceAll("[^A-Za-z0-9]", "");
        return display + "#" + suffix.substring(0, Math.min(8, suffix.length()));
    }

    private String tenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? "default" : tenantId.trim();
    }
}
