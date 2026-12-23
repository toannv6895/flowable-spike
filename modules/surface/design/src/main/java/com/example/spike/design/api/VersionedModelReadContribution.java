package com.example.spike.design.api;

import java.util.List;

/**
 * Read SPI (step 6b B2): one versioned model-type module contributes
 * its definition rows to the design reference scanner. The bean
 * injects only its own repository — no definition service, no seed
 * materialisation, no write transaction — so the bean graph stays
 * acyclic (scanner -> read bean -> repository). The scanner scans
 * contributions in the hard order user -> businessApi -> test and
 * fails startup when the contributed type set is missing or
 * duplicated; contribution order never decides result order.
 */
public interface VersionedModelReadContribution {

    /** Model type string, e.g. {@code user}. */
    String type();

    /** All rows of the tenant, repository name order, verbatim. */
    List<VersionedRow> rows(String tenant);

    record VersionedRow(String modelKey, String name, int version,
                        boolean deleted, String contentJson) {
    }
}
