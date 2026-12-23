package com.example.spike.design.api;

import java.util.List;
import java.util.Map;

import com.example.spike.web.api.HeaderAccessService;

/**
 * Shared Design/Work gate + view shaping for the versioned model-type
 * controllers (step 8a-4: contract at the design api door, impl stays
 * in design.application). Gate semantics are unchanged: design read /
 * write resolve the effective tenant through the engine access gate,
 * work resolves the header identity and requires access-forms, and
 * {@link #view} shapes the controller payload exactly as before.
 */
public interface AuthoringGate {

    /** Design read gate; returns the effective tenant. */
    String designRead(String user, String tenant, String groups);

    /** Design write gate; returns the effective tenant. */
    String designWrite(String user, String tenant, String groups);

    /** Work gate; returns the header identity with access-forms. */
    HeaderAccessService.Identity work(String user, String tenant,
                                      String groups);

    /** Controller payload for one model, flattened fields included. */
    Map<String, Object> view(VersionedModelView model,
                             List<String> flattenedFields);
}
