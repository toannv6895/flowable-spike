package com.example.spike.identity.directory;

import java.util.List;
import java.util.Map;

/** LDAP search seam: JNDI in production, fake map in tests. */
public interface LdapSearchClient {
    record LdapEntry(String dn, Map<String, List<String>> attributes) {
        public String first(String attribute) {
            List<String> values = attributes == null ? null : attributes.get(attribute);
            return values == null || values.isEmpty() || values.get(0).isBlank() ? null : values.get(0);
        }
        public List<String> all(String attribute) {
            List<String> values = attributes == null ? null : attributes.get(attribute);
            return values == null ? List.of() : values;
        }
    }

    List<LdapEntry> search(String baseDn, String filter, List<String> attributes);
}
