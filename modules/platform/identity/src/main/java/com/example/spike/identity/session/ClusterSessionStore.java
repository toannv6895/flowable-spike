package com.example.spike.identity.session;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cluster-shared store for BFF sessions, pending OIDC logins and SAML
 * replay state. Default {@code spike.identity.session.store=jdbc}
 * (shared DB: revoke/expiry visible on every node); {@code memory}
 * keeps the old single-node behaviour; {@code redis} is a config seam
 * only — selecting it without a Redis client fails fast with a clear
 * message instead of silently falling back to per-node memory.
 */
@Component
public class ClusterSessionStore {

    public record SessionRow(String idHash, String userId, String tenantId,
                             List<String> groups, String name, String email,
                             String sid, String subject, String authMethod,
                             String csrfToken, String accessToken,
                             String refreshToken, String idToken,
                             Instant accessTokenExpiresAt, Instant createdAt,
                             Instant expiresAt, String acr,
                             java.util.List<String> amr, Instant authTime) {
        public SessionRow(String idHash, String userId, String tenantId,
                List<String> groups, String name, String email, String sid,
                String subject, String authMethod, String csrfToken,
                String accessToken, String refreshToken, String idToken,
                Instant accessTokenExpiresAt, Instant createdAt,
                Instant expiresAt) {
            this(idHash, userId, tenantId, groups, name, email, sid, subject,
                    authMethod, csrfToken, accessToken, refreshToken, idToken,
                    accessTokenExpiresAt, createdAt, expiresAt, null,
                    List.of(), null);
        }
    }

    public record PendingRow(String nonce, String codeVerifier,
                             String returnTo, Instant expiresAt,
                             String tenantId, String environmentKey) {
        public PendingRow(String nonce, String codeVerifier,
                          String returnTo, Instant expiresAt,
                          String tenantId) {
            this(nonce, codeVerifier, returnTo, expiresAt,
                    tenantId, null);
        }

        public PendingRow(String nonce, String codeVerifier,
                          String returnTo, Instant expiresAt) {
            this(nonce, codeVerifier, returnTo, expiresAt, null,
                    null);
        }
    }

    private final boolean jdbc;
    private final BffSessionRepository sessions;
    private final PendingLoginRepository pending;
    private final SamlReplayRepository replay;
    private final SessionCrypto crypto;
    // Memory mode only.
    private final Map<String, SessionRow> memorySessions =
            new ConcurrentHashMap<>();
    private final Map<String, PendingRow> memoryPending =
            new ConcurrentHashMap<>();
    private final Map<String, Instant> memoryReplay =
            new ConcurrentHashMap<>();

    @Autowired
    public ClusterSessionStore(Environment environment,
                               BffSessionRepository sessions,
                               PendingLoginRepository pending,
                               SamlReplayRepository replay,
                               SessionCrypto crypto) {
        String store = environment.getProperty(
                "spike.identity.session.store", "jdbc");
        if ("redis".equalsIgnoreCase(store.trim())) {
            throw new IllegalStateException(
                    "spike.identity.session.store=redis is a config seam: "
                            + "no Redis client is bundled; use jdbc "
                            + "(shared DB) or add a Redis SessionStore");
        }
        this.jdbc = !"memory".equalsIgnoreCase(store.trim());
        this.sessions = sessions;
        this.pending = pending;
        this.replay = replay;
        this.crypto = crypto;
    }

    /** Memory-only store for unit tests / manual construction. */
    public ClusterSessionStore() {
        this.jdbc = false;
        this.sessions = null;
        this.pending = null;
        this.replay = null;
        this.crypto = new SessionCrypto((String) null);
    }

    public boolean isJdbc() {
        return jdbc;
    }

    // ------------------------------------------------------------- sessions
    @Transactional
    public void putSession(String sessionId, SessionRow row) {
        String hash = SessionCrypto.hash(sessionId);
        if (!jdbc) {
            memorySessions.put(hash, withHash(row, hash));
            return;
        }
        BffSessionEntity entity = sessions.findById(hash)
                .orElseGet(BffSessionEntity::new);
        entity.setIdHash(hash);
        entity.setUserId(row.userId());
        entity.setTenantId(row.tenantId());
        entity.setGroupsCsv(row.groups() == null ? ""
                : String.join(",", row.groups()));
        entity.setName(row.name());
        entity.setEmail(row.email());
        entity.setSid(row.sid());
        entity.setSubject(row.subject());
        entity.setAuthMethod(row.authMethod());
        // csrf_token is encrypted (not hashed): IdentityController must
        // render the original token to the frontend, so a hash-only
        // store would break the CSRF contract (design §3.4).
        entity.setCsrfToken(crypto.encrypt(row.csrfToken(),
                aad(row.tenantId(), row.userId(), "csrf_token")));
        entity.setAccessToken(crypto.encrypt(row.accessToken(),
                aad(row.tenantId(), row.userId(), "access_token")));
        entity.setRefreshToken(crypto.encrypt(row.refreshToken(),
                aad(row.tenantId(), row.userId(), "refresh_token")));
        entity.setIdToken(crypto.encrypt(row.idToken(),
                aad(row.tenantId(), row.userId(), "id_token")));
        entity.setAccessTokenExpiresAt(row.accessTokenExpiresAt());
        entity.setCreatedAt(row.createdAt());
        entity.setExpiresAt(row.expiresAt());
        entity.setAcr(row.acr());
        entity.setAmrCsv(row.amr() == null ? null : String.join(",", row.amr()));
        entity.setAuthTime(row.authTime());
        sessions.save(entity);
    }

    @Transactional
    public Optional<SessionRow> findSession(String sessionId, Instant now) {
        if (sessionId == null || sessionId.isBlank()) {
            return Optional.empty();
        }
        String hash = SessionCrypto.hash(sessionId.trim());
        if (!jdbc) {
            SessionRow row = memorySessions.get(hash);
            if (row == null || expired(row.expiresAt(), now)) {
                memorySessions.remove(hash);
                return Optional.empty();
            }
            return Optional.of(row);
        }
        Optional<BffSessionEntity> found = sessions.findById(hash);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        if (expired(found.get().getExpiresAt(), now)) {
            sessions.deleteById(hash);
            return Optional.empty();
        }
        try {
            return Optional.of(toRow(found.get()));
        } catch (SessionCrypto.SessionInvalidException e) {
            // Plain value after cutover / tampered / wrong AAD: the
            // session is invalid (401 + re-login), never a 500.
            sessions.deleteById(hash);
            return Optional.empty();
        }
    }

    @Transactional
    public boolean deleteSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return false;
        }
        String hash = SessionCrypto.hash(sessionId.trim());
        if (!jdbc) {
            return memorySessions.remove(hash) != null;
        }
        boolean existed = sessions.existsById(hash);
        sessions.deleteById(hash);
        return existed;
    }

    @Transactional
    public int deleteBySidOrSubject(String sid, String subject) {
        if (sid == null && subject == null) {
            return 0;
        }
        if (!jdbc) {
            int before = memorySessions.size();
            memorySessions.values().removeIf(row ->
                    (sid != null && sid.equals(row.sid()))
                            || (subject != null
                                    && subject.equals(row.subject())));
            return before - memorySessions.size();
        }
        return sessions.deleteBySidOrSubject(sid, subject);
    }

    @Transactional
    public int deleteByUser(String tenant, String user) {
        if (user == null || user.isBlank()) {
            return 0;
        }
        if (!jdbc) {
            int before = memorySessions.size();
            memorySessions.values().removeIf(row -> user.equals(row.userId())
                    && (tenant == null || tenant.isBlank()
                            || tenant.equals(row.tenantId())));
            return before - memorySessions.size();
        }
        return sessions.deleteByUser(
                tenant == null || tenant.isBlank() ? null : tenant, user);
    }

    // ------------------------------------------------------- pending logins
    @Transactional
    public void putPending(String state, PendingRow row) {
        String hash = SessionCrypto.hash(state);
        if (!jdbc) {
            memoryPending.put(hash, row);
            return;
        }
        PendingLoginEntity entity = new PendingLoginEntity();
        entity.setStateHash(hash);
        entity.setNonce(crypto.encrypt(row.nonce(),
                aad(row.tenantId(), hash, "nonce")));
        entity.setCodeVerifier(crypto.encrypt(row.codeVerifier(),
                aad(row.tenantId(), hash, "code_verifier")));
        entity.setReturnTo(row.returnTo());
        entity.setExpiresAt(row.expiresAt());
        entity.setTenantId(row.tenantId());
        entity.setEnvironmentKey(row.environmentKey());
        pending.save(entity);
    }

    /** Atomically consumes a pending login (one-time state). */
    @Transactional
    public Optional<PendingRow> consumePending(String state, Instant now) {
        if (state == null || state.isBlank()) {
            return Optional.empty();
        }
        String hash = SessionCrypto.hash(state.trim());
        if (!jdbc) {
            PendingRow row = memoryPending.remove(hash);
            return row == null || expired(row.expiresAt(), now)
                    ? Optional.empty() : Optional.of(row);
        }
        Optional<PendingLoginEntity> found = pending.findById(hash);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        pending.deleteById(hash);
        PendingLoginEntity entity = found.get();
        if (expired(entity.getExpiresAt(), now)) {
            return Optional.empty();
        }
        try {
            return Optional.of(new PendingRow(
                    crypto.decrypt(entity.getNonce(),
                            aad(entity.getTenantId(), hash, "nonce")),
                    crypto.decrypt(entity.getCodeVerifier(),
                            aad(entity.getTenantId(), hash, "code_verifier")),
                    entity.getReturnTo(), entity.getExpiresAt(),
                    entity.getTenantId(),
                    entity.getEnvironmentKey()));
        } catch (SessionCrypto.SessionInvalidException e) {
            return Optional.empty();
        }
    }

    @Transactional
    public void clearPending() {
        if (!jdbc) {
            memoryPending.clear();
            return;
        }
        pending.deleteAll();
    }

    // ------------------------------------------------------------ SAML replay
    @Transactional
    public void rememberReplay(String kind, String id, Instant expiresAt) {
        String key = kind + ":" + SessionCrypto.hash(id);
        if (!jdbc) {
            memoryReplay.put(key, expiresAt);
            return;
        }
        SamlReplayEntity entity = new SamlReplayEntity();
        entity.setReplayKey(key);
        entity.setExpiresAt(expiresAt);
        replay.save(entity);
    }

    /** Consumes an issued-request id; true only when present + unexpired. */
    @Transactional
    public boolean consumeReplay(String kind, String id, Instant now) {
        if (id == null) {
            return false;
        }
        String key = kind + ":" + SessionCrypto.hash(id);
        if (!jdbc) {
            Instant expiry = memoryReplay.remove(key);
            return expiry != null && expiry.isAfter(now);
        }
        Optional<SamlReplayEntity> found = replay.findById(key);
        if (found.isEmpty()) {
            return false;
        }
        replay.deleteById(key);
        return found.get().getExpiresAt().isAfter(now);
    }

    public boolean replayExists(String kind, String id, Instant now) {
        if (id == null) {
            return false;
        }
        String key = kind + ":" + SessionCrypto.hash(id);
        if (!jdbc) {
            Instant expiry = memoryReplay.get(key);
            return expiry != null && expiry.isAfter(now);
        }
        return replay.findById(key)
                .map(e -> e.getExpiresAt().isAfter(now)).orElse(false);
    }

    /**
     * Records a consumed assertion id. False = replay (already recorded
     * and unexpired). The DB unique key makes this atomic across nodes.
     */
    @Transactional
    public boolean consumeAssertion(String assertionId, Instant validUntil,
                                    Instant now) {
        if (assertionId == null) {
            return true;
        }
        String key = "ASSERTION:" + SessionCrypto.hash(assertionId);
        Instant expiry = validUntil != null ? validUntil
                : now.plusSeconds(600);
        if (!jdbc) {
            Instant previous = memoryReplay.putIfAbsent(key, expiry);
            if (previous == null || !previous.isAfter(now)) {
                memoryReplay.put(key, expiry);
                return true;
            }
            return false;
        }
        Optional<SamlReplayEntity> found = replay.findById(key);
        if (found.isPresent() && found.get().getExpiresAt().isAfter(now)) {
            return false;
        }
        SamlReplayEntity entity = found.orElseGet(SamlReplayEntity::new);
        entity.setReplayKey(key);
        entity.setExpiresAt(expiry);
        try {
            replay.saveAndFlush(entity);
            return true;
        } catch (DataIntegrityViolationException e) {
            return false;
        }
    }

    // ---------------------------------------------------------------- cleanup
    /** Periodic expiry cleanup (also callable directly in tests). */
    @Scheduled(fixedDelayString =
            "${spike.identity.session.cleanup-ms:300000}")
    @Transactional
    public int cleanupExpired() {
        Instant now = Instant.now();
        if (!jdbc) {
            int before = memorySessions.size() + memoryPending.size()
                    + memoryReplay.size();
            memorySessions.values()
                    .removeIf(r -> expired(r.expiresAt(), now));
            memoryPending.values()
                    .removeIf(r -> expired(r.expiresAt(), now));
            memoryReplay.values().removeIf(e -> !e.isAfter(now));
            return before - (memorySessions.size() + memoryPending.size()
                    + memoryReplay.size());
        }
        return sessions.deleteExpired(now) + pending.deleteExpired(now)
                + replay.deleteExpired(now);
    }

    private static String aad(String tenantId, String subject,
                              String column) {
        return SessionCrypto.aad(tenantId, subject, column);
    }

    /**
     * One-time, idempotent re-encryption of plain / enc:v1 / old-kid
     * rows to the current enc:v2 envelope (design §3.4 migration job;
     * the pilot default is forced re-login instead). Rows already on
     * the current kid are untouched, so re-running is a no-op.
     * Unreadable rows are left in place (they invalidate on next read)
     * and counted, never logged with values.
     *
     * @return {migratedRows, unreadableRows}
     */
    @Transactional
    public int[] migrateEncryption() {
        if (!jdbc || !crypto.encryptionEnabled()) {
            return new int[] {0, 0};
        }
        int migrated = 0;
        int unreadable = 0;
        for (BffSessionEntity e : sessions.findAll()) {
            try {
                boolean changed = false;
                changed |= reencrypt(e::getCsrfToken, e::setCsrfToken,
                        aad(e.getTenantId(), e.getUserId(), "csrf_token"));
                changed |= reencrypt(e::getAccessToken, e::setAccessToken,
                        aad(e.getTenantId(), e.getUserId(), "access_token"));
                changed |= reencrypt(e::getRefreshToken, e::setRefreshToken,
                        aad(e.getTenantId(), e.getUserId(), "refresh_token"));
                changed |= reencrypt(e::getIdToken, e::setIdToken,
                        aad(e.getTenantId(), e.getUserId(), "id_token"));
                if (changed) {
                    sessions.save(e);
                    migrated++;
                }
            } catch (SessionCrypto.SessionInvalidException ex) {
                unreadable++;
            }
        }
        for (PendingLoginEntity e : pending.findAll()) {
            try {
                boolean changed = false;
                changed |= reencrypt(e::getNonce, e::setNonce,
                        aad(e.getTenantId(), e.getStateHash(), "nonce"));
                changed |= reencrypt(e::getCodeVerifier, e::setCodeVerifier,
                        aad(e.getTenantId(), e.getStateHash(),
                                "code_verifier"));
                if (changed) {
                    pending.save(e);
                    migrated++;
                }
            } catch (SessionCrypto.SessionInvalidException ex) {
                unreadable++;
            }
        }
        return new int[] {migrated, unreadable};
    }

    private boolean reencrypt(java.util.function.Supplier<String> getter,
                              java.util.function.Consumer<String> setter,
                              String aad) {
        String stored = getter.get();
        if (stored == null || crypto.isCurrentEnvelope(stored)) {
            return false;
        }
        setter.accept(crypto.encrypt(crypto.decrypt(stored, aad), aad));
        return true;
    }

    private SessionRow toRow(BffSessionEntity e) {
        return new SessionRow(e.getIdHash(), e.getUserId(), e.getTenantId(),
                e.getGroupsCsv() == null || e.getGroupsCsv().isBlank()
                        ? List.of() : List.of(e.getGroupsCsv().split(",")),
                e.getName(), e.getEmail(), e.getSid(), e.getSubject(),
                e.getAuthMethod(),
                crypto.decrypt(e.getCsrfToken(),
                        aad(e.getTenantId(), e.getUserId(), "csrf_token")),
                crypto.decrypt(e.getAccessToken(),
                        aad(e.getTenantId(), e.getUserId(), "access_token")),
                crypto.decrypt(e.getRefreshToken(),
                        aad(e.getTenantId(), e.getUserId(), "refresh_token")),
                crypto.decrypt(e.getIdToken(),
                        aad(e.getTenantId(), e.getUserId(), "id_token")),
                e.getAccessTokenExpiresAt(), e.getCreatedAt(),
                e.getExpiresAt(), e.getAcr(),
                e.getAmrCsv() == null || e.getAmrCsv().isBlank() ? List.of()
                        : List.of(e.getAmrCsv().split(",")),
                e.getAuthTime());
    }

    private static SessionRow withHash(SessionRow row, String hash) {
        return new SessionRow(hash, row.userId(), row.tenantId(), row.groups(),
                row.name(), row.email(), row.sid(), row.subject(),
                row.authMethod(), row.csrfToken(), row.accessToken(),
                row.refreshToken(), row.idToken(),
                row.accessTokenExpiresAt(), row.createdAt(), row.expiresAt(),
                row.acr(), row.amr(), row.authTime());
    }

    private static boolean expired(Instant expiresAt, Instant now) {
        return expiresAt != null && !now.isBefore(expiresAt);
    }
}
