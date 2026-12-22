package com.example.spike.masterdata.domain;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Master data collection: relatively static reference items for form select/autocomplete. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record MasterDataCollection(String key, String name, String tenantId, int version, List<Item> items) {

    public String effectiveTenant() {
        return tenantId == null || tenantId.isBlank() ? MasterDataDefaults.DEFAULT_TENANT : tenantId;
    }

    public MasterDataCollection withTenant(String newTenantId) {
        return new MasterDataCollection(key, name, newTenantId, version, items);
    }

    public MasterDataCollection withVersion(int newVersion) {
        return new MasterDataCollection(key, name, effectiveTenant(), newVersion, items);
    }

    public List<Item> safeItems() {
        return items == null ? List.of() : items;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Item(String id, String label, String value, Integer sortOrder, boolean favorite,
                       Map<String, Object> attributes) {
        public Item withFavorite(boolean newFavorite) {
            return new Item(id, label, value, sortOrder, newFavorite, attributes);
        }
        public int effectiveSortOrder() {
            return sortOrder == null ? Integer.MAX_VALUE : sortOrder;
        }
    }
}
