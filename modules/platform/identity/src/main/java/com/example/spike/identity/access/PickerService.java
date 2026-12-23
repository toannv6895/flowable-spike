package com.example.spike.identity.access;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.identity.application.IdentityService;
import com.example.spike.org.api.OrgProfileSync;
import org.springframework.stereotype.Service;

/**
 * Server-side form picker: search + paging + org/position/group
 * filters over the identity directory, enriched with badge data
 * (org unit, positions, OOO/delegate, active, source). Without
 * parameters the legacy full list shape is preserved ({items} plus
 * paging metadata).
 */
@Service
public class PickerService {
    private final IdentityService identity;
    private final OrgProfileSync profiles;
    private final AppAccessService access;

    public PickerService(IdentityService identity,
            OrgProfileSync profiles, AppAccessService access) {
        this.identity = identity; this.profiles = profiles;
        this.access = access;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> users(String tenant, String q, int page,
            int size, String orgUnit, String position, String group,
            Boolean activeOnly) {
        String t = AppAccessService.tenant(tenant);
        List<Map<String, Object>> all = (List<Map<String, Object>>)
                identity.users(t).getOrDefault("items", List.of());
        Map<String, OrgProfileSync.ProfileData> profileById =
                new LinkedHashMap<>();
        profiles.profilesOrdered(t)
                .forEach(p -> profileById.put(p.userId(), p));
        Map<Long, String> unitCode = new LinkedHashMap<>();
        Map<Long, String> unitName = new LinkedHashMap<>();
        profiles.unitsOrdered(t).forEach(u -> {
            unitCode.put(u.id(), u.code());
            unitName.put(u.id(), u.name());
        });
        Map<String, List<String>> positionsByUser = new LinkedHashMap<>();
        Instant now = Instant.now();
        profiles.userPositionsAll(t).stream()
                .filter(up -> up.active() && up.activeAt(now))
                .forEach(up -> positionsByUser
                        .computeIfAbsent(up.userId(), k -> new ArrayList<>())
                        .add(up.positionCode()));

        List<Map<String, Object>> filtered = new ArrayList<>();
        String needle = q == null ? "" : q.trim().toLowerCase();
        for (Map<String, Object> item : all) {
            String id = String.valueOf(item.get("id"));
            var profile = profileById.get(id);
            String unit = profile == null || profile.orgUnitId() == null
                    ? null : unitCode.get(profile.orgUnitId());
            List<String> positions = positionsByUser.getOrDefault(id, List.of());
            boolean active = !Boolean.FALSE.equals(item.get("active"))
                    && (profile == null || profile.active());
            if (Boolean.TRUE.equals(activeOnly) && !active) continue;
            if (orgUnit != null && !orgUnit.isBlank()
                    && !orgUnit.equalsIgnoreCase(String.valueOf(unit))) continue;
            if (position != null && !position.isBlank()
                    && positions.stream().noneMatch(position::equalsIgnoreCase)) continue;
            if (group != null && !group.isBlank()) {
                Object groups = item.get("groups");
                Object roles = item.get("roles");
                boolean in = groups instanceof List<?> g
                        && g.stream().anyMatch(v -> group.equalsIgnoreCase(String.valueOf(v)));
                boolean inRole = roles instanceof List<?> r
                        && r.stream().anyMatch(v -> group.equalsIgnoreCase(String.valueOf(v)));
                if (!in && !inRole) continue;
            }
            if (!needle.isEmpty()) {
                String hay = (id + " " + item.getOrDefault("label", "")
                        + " " + item.getOrDefault("email", "")
                        + " " + item.getOrDefault("department", ""))
                        .toLowerCase();
                if (!hay.contains(needle)) continue;
            }
            Map<String, Object> v = new LinkedHashMap<>(item);
            v.put("orgUnitCode", unit);
            v.put("orgUnitName", profile == null
                    || profile.orgUnitId() == null ? null
                    : unitName.get(profile.orgUnitId()));
            v.put("positions", positions);
            v.put("department", item.getOrDefault("department",
                    profile == null ? null : profile.department()));
            boolean ooo = access.isOoo(t, id, now);
            v.put("ooo", ooo);
            v.put("delegateUserId", ooo
                    ? access.availabilityDelegate(t, id, now) : null);
            List<String> badges = new ArrayList<>();
            if (unit != null) badges.add(unit);
            badges.addAll(positions);
            if (ooo) badges.add("OOO");
            if (!active) badges.add("inactive");
            v.put("badges", badges);
            filtered.add(v);
        }
        int pageSize = size <= 0 ? Math.max(1, filtered.size())
                : Math.min(size, 200);
        int pageNo = Math.max(0, page);
        int from = Math.min(pageNo * pageSize, filtered.size());
        int to = Math.min(from + pageSize, filtered.size());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", filtered.subList(from, to));
        body.put("total", filtered.size());
        body.put("page", pageNo);
        body.put("size", pageSize);
        body.put("hasMore", to < filtered.size());
        return body;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> groups(String tenant, String q, int page,
            int size, String kind) {
        List<Map<String, Object>> all = (List<Map<String, Object>>)
                identity.groups(AppAccessService.tenant(tenant))
                        .getOrDefault("items", List.of());
        String needle = q == null ? "" : q.trim().toLowerCase();
        List<Map<String, Object>> filtered = all.stream()
                .filter(g -> kind == null || kind.isBlank()
                        || kind.equalsIgnoreCase(String.valueOf(g.get("kind"))))
                .filter(g -> needle.isEmpty()
                        || (g.get("id") + " " + g.getOrDefault("label", ""))
                                .toLowerCase().contains(needle))
                .toList();
        int pageSize = size <= 0 ? Math.max(1, filtered.size())
                : Math.min(size, 200);
        int pageNo = Math.max(0, page);
        int from = Math.min(pageNo * pageSize, filtered.size());
        int to = Math.min(from + pageSize, filtered.size());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", filtered.subList(from, to));
        body.put("total", filtered.size());
        body.put("page", pageNo); body.put("size", pageSize);
        body.put("hasMore", to < filtered.size());
        return body;
    }
}
