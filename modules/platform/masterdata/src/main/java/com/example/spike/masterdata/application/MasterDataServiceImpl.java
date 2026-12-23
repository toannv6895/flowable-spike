package com.example.spike.masterdata.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.masterdata.api.MasterDataService;
import com.example.spike.masterdata.api.ErrorCodes;
import com.example.spike.masterdata.api.MasterDataCollection;
import com.example.spike.masterdata.api.MasterDataDefaults;
import com.example.spike.masterdata.api.MasterDataException;
import com.example.spike.masterdata.infrastructure.persistence.MasterDataEntity;
import com.example.spike.masterdata.infrastructure.persistence.MasterDataRepository;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Master Data application service: import (replace/merge), sorted items, autocomplete, favorites. */
@Service
public class MasterDataServiceImpl implements MasterDataService {

    private final MasterDataRepository repository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public MasterDataServiceImpl(MasterDataRepository repository) {
        this.repository = repository;
        seedSample();
    }

    @Transactional
    @Override
    public MasterDataCollection importCollection(MasterDataCollection collection, String mode) {
        validate(collection);
        String tenant = collection.effectiveTenant();
        List<MasterDataCollection.Item> items = new ArrayList<>(collection.safeItems());
        if (MasterDataDefaults.IMPORT_MERGE.equalsIgnoreCase(mode)) {
            Map<String, MasterDataCollection.Item> merged = new LinkedHashMap<>();
            try {
                getRequired(tenant, collection.key()).safeItems().forEach(i -> merged.put(i.id(), i));
            } catch (MasterDataException ignored) {
                // merging into a new collection behaves like replace
            }
            items.forEach(i -> merged.put(i.id(), i));
            items = new ArrayList<>(merged.values());
        }
        int nextVersion = repository.findFirstByTenantIdAndCollectionKeyOrderByVersionDesc(tenant, collection.key())
                .map(e -> e.getVersion() + 1).orElse(1);
        MasterDataCollection versioned = new MasterDataCollection(collection.key(), collection.name(), tenant,
                nextVersion, sorted(items));
        repository.save(new MasterDataEntity(tenant, collection.key(), nextVersion, toJson(versioned)));
        return versioned;
    }

    @Override
    public MasterDataCollection getRequired(String tenantId, String key) {
        String tenant = tenant(tenantId);
        return repository.findFirstByTenantIdAndCollectionKeyOrderByVersionDesc(tenant, key)
                .map(e -> fromJson(e.getCollectionJson()))
                .orElseThrow(() -> new MasterDataException(ErrorCodes.COLLECTION_NOT_FOUND, 404,
                        "Master data collection " + key + " not found in tenant " + tenant));
    }

    @Override
    public List<MasterDataCollection> list(String tenantId) {
        Map<String, MasterDataCollection> latest = new LinkedHashMap<>();
        repository.findByTenantId(tenant(tenantId)).stream()
                .sorted(Comparator.comparingInt(MasterDataEntity::getVersion))
                .forEach(e -> latest.put(e.getCollectionKey(), fromJson(e.getCollectionJson())));
        return List.copyOf(latest.values());
    }

    @Override
    public List<MasterDataCollection.Item> items(String tenantId, String key) {
        return sorted(getRequired(tenantId, key).safeItems());
    }

    /** Autocomplete for form select components: favorites first, then sort order, filtered by text. */
    @Override
    public List<MasterDataCollection.Item> autocomplete(String tenantId, String key, String query, int limit) {
        String q = query == null ? "" : query.toLowerCase();
        return items(tenantId, key).stream()
                .filter(i -> q.isBlank()
                        || i.label().toLowerCase().contains(q)
                        || i.id().toLowerCase().contains(q)
                        || (i.value() != null && i.value().toLowerCase().contains(q)))
                .sorted(Comparator.comparing((MasterDataCollection.Item i) -> !i.favorite())
                        .thenComparingInt(MasterDataCollection.Item::effectiveSortOrder)
                        .thenComparing(MasterDataCollection.Item::label))
                .limit(Math.max(1, limit))
                .toList();
    }

    @Transactional
    @Override
    public MasterDataCollection toggleFavorite(String tenantId, String key, String itemId) {
        MasterDataCollection collection = getRequired(tenantId, key);
        boolean found = collection.safeItems().stream().anyMatch(i -> i.id().equals(itemId));
        if (!found) {
            throw new MasterDataException(ErrorCodes.ITEM_NOT_FOUND, 404,
                    "Item " + itemId + " not found in collection " + key);
        }
        List<MasterDataCollection.Item> items = collection.safeItems().stream()
                .map(i -> i.id().equals(itemId) ? i.withFavorite(!i.favorite()) : i)
                .toList();
        return importCollection(new MasterDataCollection(key, collection.name(), collection.effectiveTenant(), 0, items),
                MasterDataDefaults.IMPORT_REPLACE);
    }

    @Transactional
    @Override
    public void delete(String tenantId, String key) {
        repository.deleteByTenantIdAndCollectionKey(tenant(tenantId), key);
    }

    private List<MasterDataCollection.Item> sorted(List<MasterDataCollection.Item> items) {
        return items.stream()
                .sorted(Comparator.comparingInt(MasterDataCollection.Item::effectiveSortOrder)
                        .thenComparing(MasterDataCollection.Item::label))
                .toList();
    }

    private void validate(MasterDataCollection collection) {
        if (collection == null || collection.key() == null || collection.key().isBlank()) {
            throw new MasterDataException(ErrorCodes.COLLECTION_INVALID, 400, "Collection key is required");
        }
        for (MasterDataCollection.Item item : collection.safeItems()) {
            if (item.id() == null || item.id().isBlank() || item.label() == null || item.label().isBlank()) {
                throw new MasterDataException(ErrorCodes.COLLECTION_INVALID, 400, "Every item needs id and label");
            }
        }
    }

    private String tenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? MasterDataDefaults.DEFAULT_TENANT : tenantId;
    }

    private void seedSample() {
        try {
            getRequired(MasterDataDefaults.DEFAULT_TENANT, "businessTypes");
        } catch (MasterDataException e) {
            importCollection(new MasterDataCollection("businessTypes", "Business Types",
                    MasterDataDefaults.DEFAULT_TENANT, 0, List.of(
                    new MasterDataCollection.Item("RETAIL", "Bán lẻ", "RETAIL", 2, false, Map.of()),
                    new MasterDataCollection.Item("MANUFACTURING", "Sản xuất", "MANUFACTURING", 1, true, Map.of()),
                    new MasterDataCollection.Item("SERVICES", "Dịch vụ", "SERVICES", 3, false, Map.of()))),
                    MasterDataDefaults.IMPORT_REPLACE);
        }
    }

    private String toJson(MasterDataCollection collection) {
        try {
            return objectMapper.writeValueAsString(collection);
        } catch (Exception e) {
            throw new MasterDataException(ErrorCodes.COLLECTION_CORRUPT, 500, "Cannot serialize collection: " + e.getMessage());
        }
    }

    private MasterDataCollection fromJson(String json) {
        try {
            return objectMapper.readValue(json, MasterDataCollection.class);
        } catch (Exception e) {
            throw new MasterDataException(ErrorCodes.COLLECTION_CORRUPT, 500, "Stored collection is corrupt: " + e.getMessage());
        }
    }
}
