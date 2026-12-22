package com.example.spike.form.application;

import java.util.List;
import java.util.Map;
import java.util.Set;

import tools.jackson.databind.JsonNode;

/**
 * Server-side existence lookup for picker/record values submitted to a
 * form/page (W2-FORMPAGE-RUNTIME1-EXIST). The frontend picker is never
 * trusted: every submitted user/group/record value must resolve in the
 * caller's tenant against the same internal sources the picker reads
 * (identity/org directory, assignment options, master-data / data-object
 * items). An external (service-registry) datasource is verified by
 * executing its operation exactly like the datasource endpoint the
 * renderer called; when that cannot be done the verdict is
 * {@link Verdict#UNVERIFIABLE} and the submission fails closed instead of
 * accepting the value on trust. A value belonging to another tenant is
 * {@link Verdict#NOT_FOUND}, indistinguishable from a missing one.
 */
public interface PickerExistenceLookup {

    enum Verdict {
        EXISTS, NOT_FOUND, UNVERIFIABLE
    }

    /** Who submits: tenant scope plus actor/groups for datasource access. */
    record Caller(String tenantId, String actor, Set<String> groups, boolean system) {
        public Caller {
            groups = groups == null ? Set.of() : Set.copyOf(groups);
        }
    }

    /** Active user with this id in the caller's tenant. */
    Verdict userExists(Caller caller, String userId);

    /** Group with this id in the caller's tenant. */
    Verdict groupExists(Caller caller, String groupId);

    /**
     * Assignment-target key (user/group/role/orgUnit/position) offered by
     * the assignment options of the caller's tenant.
     */
    Verdict assignmentKeyExists(Caller caller, String type, String key);

    /**
     * Every submitted scalar value belongs to the component's datasource
     * items in the caller's tenant. {@code variables} are the submitted
     * form variables, used to resolve dependent-select {@code parameters}
     * templates the same way the renderer resolves them.
     */
    Verdict recordValuesExist(Caller caller, JsonNode component,
                              List<JsonNode> values, Map<String, Object> variables);
}
