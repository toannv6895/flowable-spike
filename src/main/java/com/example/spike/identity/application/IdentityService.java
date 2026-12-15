package com.example.spike.identity.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.identity.domain.IdentityDefaults;
import org.springframework.stereotype.Service;

/**
 * Identity directory stand-in for the user/group picker, backed by
 * {@code spike.identity.*} configuration with a seed fallback. STAND-IN
 * ONLY, waiting for OIDC / platform user directory: there is no per-tenant
 * directory yet, so every tenant sees the same configured list.
 */
@Service
public class IdentityService {

    private final IdentityProperties properties;

    public IdentityService(IdentityProperties properties) {
        this.properties = properties;
    }

    /** {items:[{id, label, email, groups}]} — email omitted when not configured. */
    public Map<String, Object> users() {
        List<Map<String, Object>> items = configuredUsers().stream().map(user -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", user.getId());
            item.put("label", user.getLabel() == null || user.getLabel().isBlank() ? user.getId() : user.getLabel());
            if (user.getEmail() != null && !user.getEmail().isBlank()) {
                item.put("email", user.getEmail());
            }
            item.put("groups", user.getGroups() == null ? List.of() : user.getGroups());
            return item;
        }).toList();
        return Map.of("items", items);
    }

    /** {items:[{id, label}]} */
    public Map<String, Object> groups() {
        List<Map<String, Object>> items = configuredGroups().stream().map(group -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", group.getId());
            item.put("label", group.getLabel() == null || group.getLabel().isBlank()
                    ? group.getId() : group.getLabel());
            return item;
        }).toList();
        return Map.of("items", items);
    }

    private List<IdentityProperties.User> configuredUsers() {
        List<IdentityProperties.User> users = properties.getUsers().stream()
                .filter(u -> u.getId() != null && !u.getId().isBlank())
                .toList();
        if (!users.isEmpty()) {
            return users;
        }
        return IdentityDefaults.SEED_USERS.stream()
                .map(u -> new IdentityProperties.User(u.id(), u.label(), u.email(), u.groups()))
                .toList();
    }

    private List<IdentityProperties.Group> configuredGroups() {
        List<IdentityProperties.Group> groups = properties.getGroups().stream()
                .filter(g -> g.getId() != null && !g.getId().isBlank())
                .toList();
        if (!groups.isEmpty()) {
            return groups;
        }
        return IdentityDefaults.SEED_GROUPS.stream()
                .map(g -> new IdentityProperties.Group(g.id(), g.label()))
                .toList();
    }
}
