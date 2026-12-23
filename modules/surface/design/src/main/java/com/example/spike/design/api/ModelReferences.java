package com.example.spike.design.api;

import java.util.List;

/**
 * Who references a model key (step 6b B2): the read surface the
 * versioned-definition base service uses for its delete-409 guard
 * and usage count, implemented by the design reference scanner.
 * Consumer modules are allowlisted in ArchitectureRatchetTest
 * (design + the three versioned model-type modules).
 */
public interface ModelReferences {

    /** Referencing models as "type/key" labels, latest versions only. */
    List<String> references(String tenant, String ownType, String key);

    long usageCount(String tenant, String ownType, String key);
}
