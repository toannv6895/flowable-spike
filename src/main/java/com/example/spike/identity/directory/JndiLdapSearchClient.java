package com.example.spike.identity.directory;

import java.util.ArrayList;
import java.util.Hashtable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.naming.Context;
import javax.naming.NamingEnumeration;
import javax.naming.directory.Attribute;
import javax.naming.directory.Attributes;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;
import javax.naming.directory.SearchControls;
import javax.naming.directory.SearchResult;

import org.springframework.stereotype.Component;

/**
 * JDK JNDI LDAP search. LDAPS required by default (plain ldap:// only with
 * ldap.allow-plain=true for local test servers); simple bind with the
 * secret:// bind password; referrals followed, subtree scope.
 */
@Component
public class JndiLdapSearchClient implements LdapSearchClient {
    private final DirectoryProperties properties;
    private final DirectoryHttp http; // only for secret:// resolution

    public JndiLdapSearchClient(DirectoryProperties properties, DirectoryHttp http) {
        this.properties = properties;
        this.http = http;
    }

    @Override
    public List<LdapEntry> search(String baseDn, String filter, List<String> attributes) {
        DirectoryProperties.Ldap cfg = properties.getLdap();
        if (cfg.getUrl() == null || cfg.getUrl().isBlank()) {
            throw new DirectoryException("LDAP directory not configured (url)");
        }
        if (!cfg.getUrl().toLowerCase().startsWith("ldaps://") && !cfg.isAllowPlain()) {
            throw new DirectoryException("LDAP url must be ldaps:// (set ldap.allow-plain=true only for local tests)");
        }
        Hashtable<String, String> env = new Hashtable<>();
        env.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.ldap.LdapCtxFactory");
        env.put(Context.PROVIDER_URL, cfg.getUrl());
        env.put(Context.REFERRAL, "follow");
        env.put("com.sun.jndi.ldap.connect.timeout", "5000");
        env.put("com.sun.jndi.ldap.read.timeout", "10000");
        if (cfg.getBindDn() != null && !cfg.getBindDn().isBlank()) {
            env.put(Context.SECURITY_AUTHENTICATION, "simple");
            env.put(Context.SECURITY_PRINCIPAL, cfg.getBindDn());
            env.put(Context.SECURITY_CREDENTIALS, http.secret(cfg.getBindPasswordRef()));
        }
        SearchControls controls = new SearchControls();
        controls.setSearchScope(SearchControls.SUBTREE_SCOPE);
        controls.setReturningAttributes(attributes.toArray(String[]::new));
        List<LdapEntry> entries = new ArrayList<>();
        DirContext ctx = null;
        try {
            ctx = new InitialDirContext(env);
            NamingEnumeration<SearchResult> results = ctx.search(baseDn, filter, controls);
            while (results.hasMore()) {
                SearchResult result = results.next();
                Map<String, List<String>> attrs = new LinkedHashMap<>();
                Attributes found = result.getAttributes();
                NamingEnumeration<? extends Attribute> all = found.getAll();
                while (all.hasMore()) {
                    Attribute attribute = all.next();
                    List<String> values = new ArrayList<>();
                    NamingEnumeration<?> valueEnum = attribute.getAll();
                    while (valueEnum.hasMore()) {
                        values.add(String.valueOf(valueEnum.next()));
                    }
                    attrs.put(attribute.getID(), values);
                }
                entries.add(new LdapEntry(result.getNameInNamespace(), attrs));
            }
            return entries;
        } catch (DirectoryException e) {
            throw e;
        } catch (Exception e) {
            throw new DirectoryException("LDAP search failed at " + baseDn + ": " + e.getMessage(), e);
        } finally {
            if (ctx != null) {
                try { ctx.close(); } catch (Exception ignored) { /* close best effort */ }
            }
        }
    }
}
