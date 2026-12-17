package com.example.spike.identity.application;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import com.example.spike.identity.session.ClusterSessionStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Server-side BFF sessions: the browser only holds an opaque,
 * HttpOnly session cookie; identity, CSRF token and (for OIDC) the
 * access/refresh/ID tokens stay on the server. Shared by the OIDC
 * login and the SAML login — both create a session through
 * {@link #create(String, String, List, String, String, String, String)}
 * and the security filter bridges it to the identity headers.
 *
 * <p>Storage is the cluster session store (JDBC by default, shared
 * across nodes; memory only when configured / in unit tests), so
 * logout, back-channel revoke and deprovision take effect on every
 * node. Session ids are hashed at rest; tokens are encrypted when a
 * session encryption key is configured.
 */
@Service
public class BffSessionService {

    public static final String CSRF_HEADER = "X-CSRF-Token";

    /** What {@link #create} hands back: cookie value + CSRF token. */
    public record CreatedSession(String sessionId, String csrfToken) {
        /** Alias for callers that think in cookie terms. */
        public String id() {
            return sessionId;
        }
    }

    /** One live session. Token fields are OIDC-only (null for SAML). */
    public static final class Session {
        private final String id;
        private final String user;
        private final String tenant;
        private volatile List<String> groups;
        private final String name;
        private final String email;
        private final String sid;
        private final String authMethod;
        private final String csrfToken;
        private final Instant createdAt;
        private final Instant expiresAt;
        private volatile String subject;
        private volatile String accessToken;
        private volatile String refreshToken;
        private volatile String idToken;
        private volatile Instant accessTokenExpiresAt;
        private volatile String acr;
        private volatile java.util.List<String> amr = java.util.List.of();
        private volatile Instant authTime;
        private transient Runnable persister;

        void setPersister(Runnable persister) { this.persister = persister; }
        private void persist() {
            if (persister != null) {
                persister.run();
            }
        }

        Session(String id, String user, String tenant, List<String> groups,
                String name, String email, String sid, String authMethod,
                String csrfToken, Instant createdAt, Instant expiresAt) {
            this.id = id;
            this.user = user;
            this.tenant = tenant;
            this.groups = groups == null ? List.of() : List.copyOf(groups);
            this.name = name;
            this.email = email;
            this.sid = sid;
            this.authMethod = authMethod;
            this.csrfToken = csrfToken;
            this.createdAt = createdAt;
            this.expiresAt = expiresAt;
            // Default subject = user (SAML NameID); OIDC rebinds to sub.
            this.subject = user;
        }

        public String getId() { return id; }
        public String getUser() { return user; }
        public String getTenant() { return tenant; }
        public List<String> getGroups() { return groups; }
        public String getName() { return name; }
        public String getEmail() { return email; }
        public String getSid() { return sid; }
        public String getAuthMethod() { return authMethod; }
        public String getCsrfToken() { return csrfToken; }
        public Instant getCreatedAt() { return createdAt; }
        public Instant getExpiresAt() { return expiresAt; }
        public String getSubject() { return subject; }
        public String getAccessToken() { return accessToken; }
        public String getRefreshToken() { return refreshToken; }
        public String getIdToken() { return idToken; }
        public Instant getAccessTokenExpiresAt() {
            return accessTokenExpiresAt;
        }
        public String getAcr() { return acr; }
        public java.util.List<String> getAmr() { return amr; }
        public Instant getAuthTime() { return authTime; }

        public void setSubject(String subject) {
            this.subject = subject;
            persist();
        }
        void setGroups(List<String> groups) {
            this.groups = groups == null ? List.of() : List.copyOf(groups);
            persist();
        }
        public void setAccessTokenExpiresAt(Instant expiresAt) {
            this.accessTokenExpiresAt = expiresAt;
            persist();
        }

        boolean expired(Instant now) {
            return expiresAt != null && !now.isBefore(expiresAt);
        }
    }

    private final IdentityProperties properties;
    private final ClusterSessionStore store;
    private final SecureRandom random = new SecureRandom();

    public BffSessionService(IdentityProperties properties) {
        this(properties, new ClusterSessionStore());
    }

    @Autowired
    public BffSessionService(IdentityProperties properties,
                             ClusterSessionStore store) {
        this.properties = properties;
        this.store = store;
    }

    private Session attach(Session session) {
        session.setPersister(() -> store.putSession(session.getId(),
                toRow(session)));
        return session;
    }

    private ClusterSessionStore.SessionRow toRow(Session s) {
        return new ClusterSessionStore.SessionRow(null, s.getUser(),
                s.getTenant(), s.getGroups(), s.getName(), s.getEmail(),
                s.getSid(), s.getSubject(), s.getAuthMethod(),
                s.getCsrfToken(), s.getAccessToken(), s.getRefreshToken(),
                s.getIdToken(), s.getAccessTokenExpiresAt(),
                s.getCreatedAt(), s.getExpiresAt(), s.getAcr(), s.getAmr(),
                s.getAuthTime());
    }

    private Session fromRow(String sessionId,
                            ClusterSessionStore.SessionRow row) {
        Session session = new Session(sessionId, row.userId(),
                row.tenantId(), row.groups(), row.name(), row.email(),
                row.sid(), row.authMethod(), row.csrfToken(),
                row.createdAt(), row.expiresAt());
        session.subject = row.subject();
        session.accessToken = row.accessToken();
        session.refreshToken = row.refreshToken();
        session.idToken = row.idToken();
        session.accessTokenExpiresAt = row.accessTokenExpiresAt();
        session.acr = row.acr();
        session.amr = row.amr() == null ? java.util.List.of() : row.amr();
        session.authTime = row.authTime();
        return attach(session);
    }

    /**
     * Creates a session for an authenticated identity. {@code sid} is
     * the IdP session id when known (OIDC {@code sid} claim / SAML
     * SessionIndex), {@code authMethod} is {@code oidc} or
     * {@code saml}. Returns the session id (cookie value) and the CSRF
     * token the frontend must echo on mutating requests.
     */
    public CreatedSession create(String user, String tenant,
                                 List<String> groups, String name,
                                 String email, String sid,
                                 String authMethod) {
        Instant now = Instant.now();
        long ttl = Math.max(60,
                properties.getOidc().getSessionTtlSeconds());
        Session session = new Session(randomToken(), user, tenant, groups,
                name, email, blankToNull(sid),
                authMethod == null || authMethod.isBlank()
                        ? IdentityProperties.AUTH_METHOD_OIDC
                        : authMethod.trim(),
                randomToken(), now, now.plusSeconds(ttl));
        attach(session);
        store.putSession(session.getId(), toRow(session));
        return new CreatedSession(session.getId(), session.getCsrfToken());
    }

    /** Live session by id; expired sessions are evicted and absent. */
    public Optional<Session> find(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Optional.empty();
        }
        return store.findSession(sessionId.trim(), Instant.now())
                .map(row -> fromRow(sessionId.trim(), row));
    }

    /** Destroys one session (logout). True when one existed. */
    public boolean destroy(String sessionId) {
        return sessionId != null && store.deleteSession(sessionId.trim());
    }

    /**
     * Destroys every session matching the IdP session id and/or the
     * subject (back-channel logout / SAML SLO / deprovisioning).
     * Either argument may be null. Returns how many were destroyed.
     */
    public int destroyBySidOrSubject(String sid, String subject) {
        String wantedSid = blankToNull(sid);
        String wantedSubject = blankToNull(subject);
        if (wantedSid == null && wantedSubject == null) {
            return 0;
        }
        return store.deleteBySidOrSubject(wantedSid, wantedSubject);
    }

    /** Single-value form: matches sid or subject, whichever it is. */
    public int destroyBySidOrSubject(String sidOrSubject) {
        return destroyBySidOrSubject(sidOrSubject, sidOrSubject);
    }

    /** Replaces session groups (refresh claims / membership sync). */
    public void updateGroups(String sessionId, List<String> groups) {
        find(sessionId).ifPresent(session -> session.setGroups(groups));
    }

    /** Destroys every session of a user in a tenant (deprovision). */
    public int destroyByUser(String tenant, String user) {
        if (user == null || user.isBlank()) {
            return 0;
        }
        return store.deleteByUser(tenant, user);
    }

    /** Binds the stable IdP subject (OIDC {@code sub}) to a session. */
    public void bindSubject(String sessionId, String subject) {
        find(sessionId).ifPresent(session -> {
            if (blankToNull(subject) != null) {
                session.setSubject(subject.trim());
            }
        });
    }

    /**
     * Stores OIDC tokens server-side after login or refresh. A null
     * refresh token keeps the previous one (IdPs that do not rotate).
     */
    public void attachTokens(String sessionId, String accessToken,
                             String refreshToken, String idToken,
                             Instant accessTokenExpiresAt, String subject) {
        find(sessionId).ifPresent(session -> {
            session.accessToken = accessToken;
            if (refreshToken != null && !refreshToken.isBlank()) {
                session.refreshToken = refreshToken;
            }
            if (idToken != null && !idToken.isBlank()) {
                session.idToken = idToken;
            }
            session.accessTokenExpiresAt = accessTokenExpiresAt;
            if (blankToNull(subject) != null) {
                session.subject = subject.trim();
            }
            session.persist();
        });
    }

    /** Stores MFA step-up context (acr/amr/auth_time) on the session. */
    public void attachAuthContext(String sessionId, String acr,
            java.util.List<String> amr, Instant authTime) {
        find(sessionId).ifPresent(session -> {
            session.acr = acr;
            session.amr = amr == null ? java.util.List.of()
                    : java.util.List.copyOf(amr);
            session.authTime = authTime;
            session.persist();
        });
    }

    public String cookieName() {
        String name = properties.getOidc().getSessionCookieName();
        return name == null || name.isBlank() ? "SPIKE_SESSION"
                : name.trim();
    }

    /** Set-Cookie value for a fresh session (HttpOnly, SameSite). */
    public String sessionCookieHeader(CreatedSession created) {
        long ttl = Math.max(60,
                properties.getOidc().getSessionTtlSeconds());
        return cookieHeader(created.sessionId(), ttl);
    }

    /** Set-Cookie value that clears the session cookie. */
    public String clearCookieHeader() {
        return cookieHeader("", 0);
    }

    private String cookieHeader(String value, long maxAgeSeconds) {
        IdentityProperties.Oidc oidc = properties.getOidc();
        StringBuilder header = new StringBuilder()
                .append(cookieName()).append('=').append(value)
                .append("; Path=/; HttpOnly; Max-Age=")
                .append(maxAgeSeconds);
        String sameSite = oidc.getSessionCookieSameSite();
        if (sameSite != null && !sameSite.isBlank()) {
            header.append("; SameSite=").append(sameSite.trim());
        }
        if (oidc.isSessionCookieSecure()) {
            header.append("; Secure");
        }
        return header.toString();
    }

    /** Extracts our session id from a Cookie header, or null. */
    public String sessionIdFromCookieHeader(String cookieHeader) {
        if (cookieHeader == null || cookieHeader.isBlank()) {
            return null;
        }
        for (String part : cookieHeader.split(";")) {
            String trimmed = part.trim();
            int eq = trimmed.indexOf('=');
            if (eq > 0 && cookieName().equals(trimmed.substring(0, eq))) {
                return blankToNull(trimmed.substring(eq + 1));
            }
        }
        return null;
    }

    private String randomToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(bytes);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
