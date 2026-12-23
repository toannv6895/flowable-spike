package com.example.spike.engineshared.api;

import java.util.List;
import java.util.Optional;

/**
 * Read side of the engine-definition store (step 7b inbound closure,
 * contract freeze; read/write split per design M4 so a read-only
 * consumer never holds a write capability). Home is
 * {@code engineshared.api} since the step 7d physical split.
 *
 * <p>Every method delegates verbatim to the definition store: tenant
 * scoping (another tenant's definition is indistinguishable from a
 * missing one, 404), lazy seed materialisation on seed-key reads and
 * list, exception type/status/error code/message, and result order
 * are exactly as before this contract existed. This file must not
 * import JsonNode directly (DL7-8); the content node travels inside
 * {@link EngineDefinition}.
 */
public interface EngineDefinitionReader {

    /**
     * One raw stored row for textual reference scans: every version of
     * every definition of the tenant, in model-type/key/version-desc
     * order, exactly the rows the design reference scanner read from
     * the repository before step 7b. No seed materialisation, no
     * latest-version filtering — the caller keeps its own dedupe.
     */
    record ReferenceRow(String type, String key, int version,
                        String contentJson, String xml) {
    }

    EngineDefinition getRequired(String tenantId, String type, String key);

    Optional<EngineDefinition> findLatest(String tenantId, String type,
                                          String key);

    List<EngineDefinition> list(String tenantId, String type);

    List<EngineDefinition> listVersions(String tenantId, String type,
                                        String key);

    EngineDefinition getVersion(String tenantId, String type, String key,
                                int version);

    boolean exists(String tenantId, String type, String key);

    boolean existsInAnotherTenant(String tenantId, String type, String key);

    List<ReferenceRow> referenceRows(String tenantId);

    /**
     * Latest raw stored row of one definition, exactly the
     * repository query the search-indexing and ABAC policy-key scans
     * ran before step 7b: tenant passed verbatim, no seed
     * materialisation (a read must not write), no content parse
     * (broken content still yields its raw text for regex scans),
     * and no supported-type check (an unknown type is simply
     * absent). Empty when the tenant stores no such definition.
     */
    Optional<ReferenceRow> latestReferenceRow(String tenantId,
                                              String type, String key);
}
