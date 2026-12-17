package com.example.spike.identity.saml;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.w3c.dom.Element;

/**
 * Maps a validated assertion's NameID + AttributeStatement to the shared
 * principal shape (user / tenant / groups / roles / name / email), using
 * the configured attribute names or the Entra/Okta/Keycloak/WSO2 defaults
 * in {@link SamlConstants}. Attribute lookup matches both {@code Name} and
 * {@code FriendlyName}. Role values are merged into groups (the BFF
 * session carries one list) and also kept separately.
 */
@Component
public class SamlAttributeMapper {

    private final SamlProperties properties;

    public SamlAttributeMapper(SamlProperties properties) {
        this.properties = properties;
    }

    /** Raw attributes of an assertion: name (and FriendlyName) to values. */
    public Map<String, List<String>> rawAttributes(Element assertion) {
        Map<String, List<String>> attributes = new LinkedHashMap<>();
        for (Element statement : SamlXml.children(assertion,
                SamlConstants.NS_ASSERTION, "AttributeStatement")) {
            for (Element attribute : SamlXml.children(statement,
                    SamlConstants.NS_ASSERTION, "Attribute")) {
                List<String> values = new ArrayList<>();
                for (Element value : SamlXml.children(attribute,
                        SamlConstants.NS_ASSERTION, "AttributeValue")) {
                    String text = SamlXml.text(value);
                    if (text != null) {
                        values.add(text);
                    }
                }
                String name = SamlXml.attr(attribute, "Name");
                String friendly = SamlXml.attr(attribute, "FriendlyName");
                if (name != null) {
                    attributes.merge(name, values, SamlAttributeMapper::concat);
                }
                if (friendly != null && !friendly.equals(name)) {
                    attributes.merge(friendly, values,
                            SamlAttributeMapper::concat);
                }
            }
        }
        return attributes;
    }

    public SamlIdentity map(Element assertion, String nameId,
                            String nameIdFormat, String sessionIndex) {
        Map<String, List<String>> attributes = rawAttributes(assertion);

        String userId = first(attributes,
                properties.getUserAttribute() == null
                        ? List.of() : List.of(properties.getUserAttribute()));
        if (userId == null) {
            userId = nameId;
        }
        if (userId == null || userId.isBlank()) {
            throw new SamlException(SamlConstants.ERR_USER_MISSING, 401,
                    "SAML assertion carries no NameID / user attribute");
        }

        List<String> groups = values(attributes,
                properties.effectiveGroupsAttributes());
        List<String> roles = values(attributes,
                properties.effectiveRolesAttributes());
        Set<String> mergedGroups = new LinkedHashSet<>(groups);
        mergedGroups.addAll(roles);

        String tenantId = first(attributes,
                properties.effectiveTenantAttributes());
        if (tenantId == null) {
            tenantId = blankToNull(properties.getDefaultTenant());
        }
        if (tenantId == null) {
            throw new SamlException(SamlConstants.ERR_TENANT_MISSING, 403,
                    "SAML assertion carries no tenant attribute and "
                            + "spike.identity.saml.default-tenant is not set");
        }

        String email = first(attributes, properties.effectiveEmailAttributes());
        if (email == null && nameId != null && nameId.contains("@")) {
            email = nameId;
        }
        String name = first(attributes, properties.effectiveNameAttributes());
        if (name == null) {
            name = joinName(attributes);
        }
        if (name == null) {
            name = email != null ? email : userId;
        }

        return new SamlIdentity(userId.trim(), tenantId.trim(),
                List.copyOf(mergedGroups), roles, name, email, nameId,
                nameIdFormat, sessionIndex,
                SamlXml.attr(assertion, "ID"), attributes);
    }

    /** First non-blank value among the named attributes, in order. */
    static String first(Map<String, List<String>> attributes,
                        List<String> names) {
        for (String name : names) {
            for (String value : attributes.getOrDefault(name, List.of())) {
                if (value != null && !value.isBlank()) {
                    return value.trim();
                }
            }
        }
        return null;
    }

    /** All values of the named attributes; comma/semicolon lists split. */
    static List<String> values(Map<String, List<String>> attributes,
                               List<String> names) {
        Set<String> result = new LinkedHashSet<>();
        for (String name : names) {
            for (String value : attributes.getOrDefault(name, List.of())) {
                if (value == null) {
                    continue;
                }
                for (String part : value.split("[,;]")) {
                    if (!part.isBlank()) {
                        result.add(part.trim());
                    }
                }
            }
        }
        return List.copyOf(result);
    }

    private String joinName(Map<String, List<String>> attributes) {
        String given = first(attributes, List.of("givenName", "givenname",
                "http://schemas.xmlsoap.org/ws/2005/05/identity/claims/givenname"));
        String surname = first(attributes, List.of("surname", "sn",
                "http://schemas.xmlsoap.org/ws/2005/05/identity/claims/surname"));
        if (given == null && surname == null) {
            return null;
        }
        return ((given == null ? "" : given) + " "
                + (surname == null ? "" : surname)).trim();
    }

    private static List<String> concat(List<String> a, List<String> b) {
        List<String> merged = new ArrayList<>(a);
        merged.addAll(b);
        return merged;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
