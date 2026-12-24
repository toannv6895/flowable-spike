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
import javax.naming.directory.SearchControls;
import javax.naming.directory.SearchResult;
import javax.naming.ldap.Control;
import javax.naming.ldap.InitialLdapContext;
import javax.naming.ldap.LdapContext;
import javax.naming.ldap.PagedResultsControl;
import javax.naming.ldap.PagedResultsResponseControl;

import org.springframework.stereotype.Component;

/**
 * JDK JNDI LDAP search. LDAPS required by default (plain ldap:// only with
 * ldap.allow-plain=true for local test servers); simple bind with the
 * secret:// bind password; referrals followed, subtree scope.
 * RFC 2696 simple paged results (ldap.page-size) walk large result sets;
 * AD range retrieval: when a multi-valued attribute returns as
 * {@code member;range=0-1499}, follow-up range queries fetch the rest and
 * merge under the plain attribute name.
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
            env.put(Context.SECURITY_CREDENTIALS, http.secret(cfg.getBindPasswordRef(), cfg.getUrl()));
        }
        SearchControls controls = new SearchControls();
        controls.setSearchScope(SearchControls.SUBTREE_SCOPE);
        controls.setReturningAttributes(attributes.toArray(String[]::new));
        List<LdapEntry> entries = new ArrayList<>();
        LdapContext ctx = null;
        try {
            ctx = new InitialLdapContext(env, null);
            int pageSize = cfg.getPageSize();
            byte[] cookie = null;
            do {
                if (pageSize > 0) {
                    ctx.setRequestControls(new Control[] {
                            new PagedResultsControl(pageSize, cookie, Control.CRITICAL)});
                }
                NamingEnumeration<SearchResult> results = ctx.search(baseDn, filter, controls);
                while (results.hasMore()) {
                    SearchResult result = results.next();
                    entries.add(toEntry(ctx, result));
                }
                cookie = null;
                if (pageSize > 0 && ctx.getResponseControls() != null) {
                    for (Control control : ctx.getResponseControls()) {
                        if (control instanceof PagedResultsResponseControl paged) {
                            cookie = paged.getCookie();
                        }
                    }
                }
            } while (cookie != null && cookie.length > 0);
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

    private LdapEntry toEntry(LdapContext ctx, SearchResult result) throws Exception {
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
            String id = attribute.getID();
            int rangeAt = id.indexOf(";range=");
            if (rangeAt > 0) {
                // AD range retrieval: member;range=0-1499 -> fetch the rest.
                String base = id.substring(0, rangeAt);
                String range = id.substring(rangeAt + ";range=".length());
                List<String> merged = new ArrayList<>(values);
                merged.addAll(fetchRange(ctx, result.getNameInNamespace(), base, range));
                attrs.merge(base, merged, (a, b) -> {
                    List<String> both = new ArrayList<>(a);
                    both.addAll(b);
                    return both;
                });
            } else {
                attrs.put(id, values);
            }
        }
        return new LdapEntry(result.getNameInNamespace(), attrs);
    }

    /** Follow member;range=start-end / start-* until the final chunk. */
    private List<String> fetchRange(LdapContext ctx, String dn, String attribute,
                                   String firstRange) throws Exception {
        List<String> values = new ArrayList<>();
        String range = firstRange;
        while (range != null && !range.endsWith("-*")) {
            int dash = range.indexOf('-');
            if (dash < 0) {
                break;
            }
            long end;
            try {
                end = Long.parseLong(range.substring(dash + 1));
            } catch (NumberFormatException e) {
                break;
            }
            long nextStart = end + 1;
            String ranged = attribute + ";range=" + nextStart + "-*";
            SearchControls controls = new SearchControls();
            controls.setSearchScope(SearchControls.OBJECT_SCOPE);
            controls.setReturningAttributes(new String[] {ranged});
            ctx.setRequestControls(null);
            NamingEnumeration<SearchResult> results =
                    ctx.search(dn, "(objectClass=*)", controls);
            range = null;
            while (results.hasMore()) {
                Attributes found = results.next().getAttributes();
                NamingEnumeration<? extends Attribute> all = found.getAll();
                while (all.hasMore()) {
                    Attribute attr = all.next();
                    if (attr.getID().startsWith(attribute + ";range=")) {
                        range = attr.getID().substring(
                                (attribute + ";range=").length());
                        NamingEnumeration<?> valueEnum = attr.getAll();
                        while (valueEnum.hasMore()) {
                            values.add(String.valueOf(valueEnum.next()));
                        }
                    }
                }
            }
        }
        return values;
    }
}
