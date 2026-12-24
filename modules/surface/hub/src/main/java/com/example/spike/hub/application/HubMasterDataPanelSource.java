package com.example.spike.hub.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.example.spike.hub.domain.HubConstants;
import com.example.spike.masterdata.api.MasterDataCollection;
import com.example.spike.masterdata.api.MasterDataService;
import org.springframework.stereotype.Component;

/**
 * Master Data panel [docs]: read-only in Hub via
 * {@code masterdata.api}; writes stay on the master-data surface,
 * no duplicated CRUD here.
 */
@Component
class HubMasterDataPanelSource implements HubPanelSource {

    private final MasterDataService masterData;

    HubMasterDataPanelSource(MasterDataService masterData) {
        this.masterData = masterData;
    }

    @Override
    public String panel() {
        return HubConstants.PANEL_MASTER_DATA;
    }

    @Override
    public Page fetch(String tenant, String query,
                      HubPaging.Window window) {
        List<MasterDataCollection> all = masterData.list(tenant);
        if (HubPanelJdbc.hasQuery(query)) {
            String needle = query.trim().toLowerCase(Locale.ROOT);
            all = all.stream().filter(c ->
                    contains(c.key(), needle)
                            || contains(c.name(), needle)).toList();
        }
        int from = Math.min(window.offset(), all.size());
        int to = Math.min(from + window.size(), all.size());
        List<Map<String, Object>> items = all.subList(from, to)
                .stream().map(c -> {
                    Map<String, Object> detail = new LinkedHashMap<>();
                    detail.put("key", c.key());
                    detail.put("version", c.version());
                    detail.put("itemCount", c.safeItems().size());
                    return HubPanelJdbc.item(c.key(),
                            c.name() == null || c.name().isBlank()
                                    ? c.key() : c.name(),
                            "active", null, detail);
                }).toList();
        return new Page(items, all.size(), true, false);
    }

    private static boolean contains(String value, String needle) {
        return value != null
                && value.toLowerCase(Locale.ROOT).contains(needle);
    }
}
