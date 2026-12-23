package com.example.spike.identity.saml;

import java.util.List;
import java.util.Map;

/**
 * Identity mapped from a validated SAML assertion, in the same shape the
 * OIDC bridge produces (user / tenant / groups) so authorization downstream
 * does not fork per protocol. {@code groups} already includes role values
 * (the BFF session carries one group list); {@code roles} keeps them apart
 * for reporting. {@code attributes} is the raw attribute map (name to
 * values) for audit/debug, never for authorization decisions beyond the
 * mapped fields.
 */
public record SamlIdentity(
        String userId,
        String tenantId,
        List<String> groups,
        List<String> roles,
        String name,
        String email,
        String nameId,
        String nameIdFormat,
        String sessionIndex,
        String assertionId,
        Map<String, List<String>> attributes) {

    public SamlIdentity {
        groups = groups == null ? List.of() : List.copyOf(groups);
        roles = roles == null ? List.of() : List.copyOf(roles);
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }
}
