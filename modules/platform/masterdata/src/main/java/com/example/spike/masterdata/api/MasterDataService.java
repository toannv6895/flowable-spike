package com.example.spike.masterdata.api;

import java.util.List;

/**
 * Public contract of the master data module: import (replace/merge),
 * resolve, list, sorted items, autocomplete, favorites, delete. Other
 * modules depend on this interface and the published types in this
 * package only.
 */
public interface MasterDataService {

    MasterDataCollection importCollection(MasterDataCollection collection, String mode);

    MasterDataCollection getRequired(String tenantId, String key);

    List<MasterDataCollection> list(String tenantId);

    List<MasterDataCollection.Item> items(String tenantId, String key);

    List<MasterDataCollection.Item> autocomplete(String tenantId, String key,
                                                 String query, int limit);

    MasterDataCollection toggleFavorite(String tenantId, String key, String itemId);

    void delete(String tenantId, String key);
}
