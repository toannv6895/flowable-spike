package com.example.spike.secrets.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.secrets.api.BoundSecretPort;
import com.example.spike.secrets.api.OAuthClientAdmin;
import com.example.spike.secrets.api.OAuthTokenRevocationPort;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.infrastructure.SecretHttpTransport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Minted-token ledger, denylist and RFC 7009 revocation for
 * registered OAuth2 clients (table {@code oauth_minted_token}:
 * Flyway V48 under postgres, {@code OAuthClientSchemaInitializer}
 * with the same DDL where Flyway is off).
 *
 * <p>Security shape: the ledger keys tokens by SHA-256 hash;
 * the value is kept only as a {@link TenantSecretCrypto}
 * envelope (AAD tenant + client key + hash) so provider
 * revocation stays possible across instances, and the
 * envelope is cleared once the provider confirms. Without an
 * encryption key the ledger is hash-only: the local denylist
 * still applies immediately, provider revocation is reported
 * UNSUPPORTED, never faked. No token value, secret value,
 * provider response body or secret reference is ever logged;
 * the only log line carries client key and HTTP status.
 *
 * <p>Cutover (disable / credential rotate / delete, driven by
 * {@link OAuthClientStoreService}) marks rows REVOKED in the
 * same database the runtime reads on every call, so internal
 * use stops immediately in every instance regardless of the
 * provider call outcome. Provider attempts are claimed
 * row-by-row (PENDING -&gt; REVOKING conditional update), so
 * concurrent instances never double-send; failures return to
 * PENDING with backoff and end FAILED after the attempt cap,
 * visible in the admin summary.
 */
@Service
public class OAuthTokenRevocationService
        implements OAuthTokenRevocationPort {

    static final String KIND_ACCESS = "ACCESS";
    static final String KIND_REFRESH = "REFRESH";
    static final String STATUS_ACTIVE = "ACTIVE";
    static final String STATUS_REVOKED = "REVOKED";
    static final String REV_NONE = "NONE";
    static final String REV_PENDING = "PENDING";
    static final String REV_REVOKING = "REVOKING";
    static final String REV_DONE = "DONE";
    static final String REV_FAILED = "FAILED";
    static final String REV_UNSUPPORTED = "UNSUPPORTED";
    static final String REASON_DISABLED = "DISABLED";
    static final String REASON_ROTATED = "ROTATED";
    static final String REASON_DELETED = "DELETED";
    static final String REASON_SECRET_ROTATED = "SECRET_ROTATED";
    static final String REASON_MINT_RACED = "MINT_RACED_CUTOVER";

    private static final Logger LOG = LoggerFactory.getLogger(
            OAuthTokenRevocationService.class);
    private static final int MAX_ATTEMPTS = 10;
    private static final int SYNC_ATTEMPT_LIMIT = 20;
    /** Synchronous provider attempts never block the admin
     * or mint call longer than this; the rest stay pending
     * for the sweeper. */
    private static final Duration SYNC_ATTEMPT_BUDGET =
            Duration.ofSeconds(10);
    private static final Duration REFRESH_LEDGER_TTL =
            Duration.ofDays(90);
    private static final Duration MAX_ACCESS_LEDGER_TTL =
            Duration.ofDays(30);

    private final JdbcTemplate jdbc;
    private final TenantSecretCrypto crypto;
    private final BoundSecretPort boundSecrets;
    private final SecretHttpTransport transport;
    private Clock clock = Clock.systemUTC();

    @Autowired
    public OAuthTokenRevocationService(JdbcTemplate jdbc,
            TenantSecretCrypto crypto,
            BoundSecretPort boundSecrets,
            SecretHttpTransport transport) {
        this.jdbc = jdbc;
        this.crypto = crypto;
        this.boundSecrets = boundSecrets;
        this.transport = transport;
    }

    /** Hash-only ledger (no provider call possible). */
    public OAuthTokenRevocationService(JdbcTemplate jdbc) {
        this(jdbc, null, null, null);
    }

    OAuthTokenRevocationService(JdbcTemplate jdbc,
            TenantSecretCrypto crypto,
            BoundSecretPort boundSecrets,
            SecretHttpTransport transport, Clock clock) {
        this(jdbc, crypto, boundSecrets, transport);
        this.clock = clock;
    }

    @Override
    public boolean recordMinted(Minted minted) {
        if (minted == null || blank(minted.tenantId())
                || blank(minted.clientKey())
                || blank(minted.accessToken())) {
            return false;
        }
        Instant now = clock.instant();
        boolean current = registrationCurrent(minted);
        Instant accessExpiry = clampExpiry(minted.expiresAt(), now);
        boolean accessAllowed = recordOne(minted, KIND_ACCESS,
                minted.accessToken(), accessExpiry, current, now);
        if (!blank(minted.refreshToken())) {
            recordOne(minted, KIND_REFRESH, minted.refreshToken(),
                    now.plus(REFRESH_LEDGER_TTL), current, now);
        }
        if (!accessAllowed) {
            // Discarded mint: queue its provider revocation now.
            attemptPending(minted.tenantId(), minted.clientKey(),
                    SYNC_ATTEMPT_LIMIT);
            return false;
        }
        if (!blank(minted.secretFingerprint())) {
            int cut = markRevoked(minted.tenantId(),
                    minted.clientKey(),
                    "registration_id is not distinct from ? "
                            + "and secret_fingerprint is not null "
                            + "and secret_fingerprint <> ?",
                    java.util.Arrays.asList(minted.registrationId(),
                            minted.secretFingerprint()),
                    REASON_SECRET_ROTATED, now, null);
            if (cut > 0) {
                attemptPending(minted.tenantId(),
                        minted.clientKey(), SYNC_ATTEMPT_LIMIT);
            }
        }
        return true;
    }

    @Override
    public boolean isTokenRevoked(String tenantId,
                                  String clientKey,
                                  String tokenValue) {
        if (blank(tenantId) || blank(clientKey)
                || blank(tokenValue)) {
            return true;
        }
        try {
            List<String> statuses = jdbc.queryForList(
                    "select status from oauth_minted_token "
                            + "where tenant_id = ? "
                            + "and client_key = ? "
                            + "and token_hash = ?",
                    String.class, tenantId, clientKey,
                    hash(tokenValue));
            return statuses.stream()
                    .anyMatch(STATUS_REVOKED::equals);
        } catch (RuntimeException e) {
            // Ledger unreadable: fail closed, never serve a
            // token whose revocation state cannot be checked.
            return true;
        }
    }

    /**
     * Denylist every still-valid token minted at or before
     * {@code throughVersion} of this registration and attempt
     * provider revocation for a bounded batch. Rows revoked
     * earlier without a usable endpoint become PENDING when
     * {@code revocationUrl} now provides one. Returns how
     * many rows this cutover newly revoked.
     */
    int cutover(String tenantId, String clientKey,
                String registrationId, long throughVersion,
                String reason, String revocationUrl) {
        Instant now = clock.instant();
        int cut = markRevoked(tenantId, clientKey,
                "client_version <= ? and "
                        + "(? is null or registration_id is null "
                        + "or registration_id = ?)",
                java.util.Arrays.asList(throughVersion,
                        registrationId, registrationId),
                reason, now, revocationUrl);
        if (!blank(revocationUrl)) {
            jdbc.update("update oauth_minted_token set "
                    + "revocation_url = ?, "
                    + "revocation_status = ? "
                    + "where tenant_id = ? and client_key = ? "
                    + "and status = ? "
                    + "and revocation_status = ? "
                    + "and token_ciphertext is not null "
                    + "and expires_at > ?",
                    revocationUrl, REV_PENDING, tenantId,
                    clientKey, STATUS_REVOKED, REV_UNSUPPORTED,
                    Timestamp.from(now));
        }
        attemptPending(tenantId, clientKey, SYNC_ATTEMPT_LIMIT);
        return cut;
    }

    OAuthClientAdmin.RevocationSummary summary(String tenantId,
                                               String clientKey) {
        Instant now = clock.instant();
        Map<String, Long> counts = new LinkedHashMap<>();
        jdbc.query("select revocation_status, count(*) as n "
                        + "from oauth_minted_token "
                        + "where tenant_id = ? and client_key = ? "
                        + "and status = ? and expires_at > ? "
                        + "group by revocation_status",
                rs -> {
                    counts.put(rs.getString(1), rs.getLong(2));
                }, tenantId, clientKey, STATUS_REVOKED,
                Timestamp.from(now));
        long pending = counts.getOrDefault(REV_PENDING, 0L)
                + counts.getOrDefault(REV_REVOKING, 0L)
                + counts.getOrDefault(REV_FAILED, 0L);
        return new OAuthClientAdmin.RevocationSummary(pending,
                counts.getOrDefault(REV_DONE, 0L),
                counts.getOrDefault(REV_UNSUPPORTED, 0L));
    }

    /** Retry due provider revocations; purge expired rows. */
    @Scheduled(initialDelayString =
            "${spike.oauth.revocation.initial-delay-ms:60000}",
            fixedDelayString =
                    "${spike.oauth.revocation.poll-ms:60000}")
    public void sweep() {
        Instant now = clock.instant();
        // Reclaim claims whose owner died mid-attempt.
        jdbc.update("update oauth_minted_token set "
                + "revocation_status = ? "
                + "where revocation_status = ? "
                + "and last_attempt_at < ?",
                REV_PENDING, REV_REVOKING,
                Timestamp.from(now.minus(Duration.ofMinutes(5))));
        List<PendingRow> due = jdbc.query(
                "select tenant_id, client_key, token_hash "
                        + "from oauth_minted_token "
                        + "where revocation_status = ? "
                        + "and attempts < ? and expires_at > ? "
                        + "and (last_attempt_at is null "
                        + "or last_attempt_at < ?) "
                        + "order by created_at limit 50",
                (rs, row) -> new PendingRow(rs.getString(1),
                        rs.getString(2), rs.getString(3)),
                REV_PENDING, MAX_ATTEMPTS, Timestamp.from(now),
                Timestamp.from(now.minus(Duration.ofMinutes(1))));
        for (PendingRow row : due) {
            attemptOne(row.tenantId(), row.clientKey(),
                    row.tokenHash());
        }
        jdbc.update("delete from oauth_minted_token "
                + "where expires_at < ?",
                Timestamp.from(now.minus(Duration.ofDays(1))));
    }

    private record PendingRow(String tenantId, String clientKey,
                              String tokenHash) {
    }

    private boolean registrationCurrent(Minted minted) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "select status, version, registration_id "
                        + "from oauth_client where tenant_id = ? "
                        + "and client_key = ?",
                minted.tenantId(), minted.clientKey());
        if (rows.isEmpty()) {
            return false;
        }
        Map<String, Object> row = rows.get(0);
        if (!OAuthClientAdmin.STATUS_ACTIVE.equals(
                row.get("status"))) {
            return false;
        }
        long version = ((Number) row.get("version")).longValue();
        if (version != minted.clientVersion()) {
            return false;
        }
        Object registrationId = row.get("registration_id");
        // Exact incarnation match: a legacy null id minted
        // before V48 must not pass against a recreated client
        // that now carries an id (delete/recreate race).
        return java.util.Objects.equals(minted.registrationId(),
                registrationId);
    }

    private boolean recordOne(Minted minted, String kind,
                              String tokenValue, Instant expiresAt,
                              boolean current, Instant now) {
        String tokenHash = hash(tokenValue);
        String ciphertext = encrypt(minted, tokenHash, tokenValue);
        String status = current ? STATUS_ACTIVE : STATUS_REVOKED;
        String revocation = current ? REV_NONE
                : pendingOrUnsupported(minted.revocationUrl(),
                        ciphertext);
        try {
            jdbc.update("insert into oauth_minted_token "
                    + "(tenant_id, client_key, registration_id, "
                    + "client_version, token_kind, token_hash, "
                    + "token_ciphertext, secret_fingerprint, "
                    + "revocation_url, client_id, "
                    + "client_secret_ref, auth_method, status, "
                    + "revocation_status, revoke_reason, attempts, "
                    + "expires_at, created_at, revoked_at) values "
                    + "(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, "
                    + "?, 0, ?, ?, ?)",
                    minted.tenantId(), minted.clientKey(),
                    minted.registrationId(),
                    minted.clientVersion(), kind, tokenHash,
                    ciphertext, minted.secretFingerprint(),
                    minted.revocationUrl(), minted.clientId(),
                    minted.clientSecretRef(), minted.authMethod(),
                    status, revocation,
                    current ? null : REASON_MINT_RACED,
                    Timestamp.from(expiresAt),
                    Timestamp.from(now),
                    current ? null : Timestamp.from(now));
        } catch (DuplicateKeyException exists) {
            if (!current) {
                // Same token re-recorded after cutover (single-
                // flight follower): denylist wins.
                jdbc.update("update oauth_minted_token set "
                        + "status = ?, revoke_reason = ?, "
                        + "revoked_at = ?, revocation_status = "
                        + "case when revocation_status in (?, ?) "
                        + "then revocation_status "
                        + "when revocation_url is not null "
                        + "and token_ciphertext is not null "
                        + "then ? else ? end "
                        + "where tenant_id = ? and client_key = ? "
                        + "and token_hash = ? and status = ?",
                        STATUS_REVOKED, REASON_MINT_RACED,
                        Timestamp.from(now), REV_DONE,
                        REV_REVOKING, REV_PENDING,
                        REV_UNSUPPORTED, minted.tenantId(),
                        minted.clientKey(), tokenHash,
                        STATUS_ACTIVE);
            }
        }
        List<String> statuses = jdbc.queryForList(
                "select status from oauth_minted_token "
                        + "where tenant_id = ? and client_key = ? "
                        + "and token_hash = ?",
                String.class, minted.tenantId(),
                minted.clientKey(), tokenHash);
        return current && statuses.stream()
                .allMatch(STATUS_ACTIVE::equals)
                && !statuses.isEmpty();
    }

    private int markRevoked(String tenantId, String clientKey,
                            String extraPredicate,
                            List<Object> extraParams,
                            String reason, Instant now,
                            String revocationUrl) {
        String sql = "update oauth_minted_token set status = ?, "
                + "revoke_reason = ?, revoked_at = ?, "
                + "revocation_url = coalesce(revocation_url, ?), "
                + "revocation_status = case "
                + "when coalesce(revocation_url, ?) is not null "
                + "and token_ciphertext is not null then ? "
                + "else ? end "
                + "where tenant_id = ? and client_key = ? "
                + "and status = ? and expires_at > ? and ("
                + extraPredicate + ")";
        List<Object> params = new java.util.ArrayList<>();
        params.add(STATUS_REVOKED);
        params.add(reason);
        params.add(Timestamp.from(now));
        params.add(revocationUrl);
        params.add(revocationUrl);
        params.add(REV_PENDING);
        params.add(REV_UNSUPPORTED);
        params.add(tenantId);
        params.add(clientKey);
        params.add(STATUS_ACTIVE);
        params.add(Timestamp.from(now));
        params.addAll(extraParams);
        return jdbc.update(sql, params.toArray());
    }

    private void attemptPending(String tenantId, String clientKey,
                                int limit) {
        if (transport == null || boundSecrets == null) {
            return;
        }
        List<String> hashes = jdbc.queryForList(
                "select token_hash from oauth_minted_token "
                        + "where tenant_id = ? and client_key = ? "
                        + "and revocation_status = ? "
                        + "and attempts < ? and expires_at > ? "
                        + "order by created_at limit ?",
                String.class, tenantId, clientKey, REV_PENDING,
                MAX_ATTEMPTS, Timestamp.from(clock.instant()),
                limit);
        long deadline = System.nanoTime()
                + SYNC_ATTEMPT_BUDGET.toNanos();
        for (String tokenHash : hashes) {
            if (System.nanoTime() > deadline) {
                break;
            }
            attemptOne(tenantId, clientKey, tokenHash);
        }
    }

    private void attemptOne(String tenantId, String clientKey,
                            String tokenHash) {
        Instant now = clock.instant();
        int claimed = jdbc.update("update oauth_minted_token set "
                + "revocation_status = ?, attempts = attempts + 1, "
                + "last_attempt_at = ? where tenant_id = ? "
                + "and client_key = ? and token_hash = ? "
                + "and revocation_status = ?",
                REV_REVOKING, Timestamp.from(now), tenantId,
                clientKey, tokenHash, REV_PENDING);
        if (claimed == 0) {
            return;
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "select token_kind, token_ciphertext, "
                        + "revocation_url, client_id, "
                        + "client_secret_ref, auth_method, attempts "
                        + "from oauth_minted_token "
                        + "where tenant_id = ? and client_key = ? "
                        + "and token_hash = ?",
                tenantId, clientKey, tokenHash);
        if (rows.isEmpty()) {
            return;
        }
        Map<String, Object> row = rows.get(0);
        int attempts = ((Number) row.get("attempts")).intValue();
        boolean done = false;
        try {
            done = revokeAtProvider(tenantId, clientKey, tokenHash,
                    row);
        } catch (RuntimeException e) {
            // Message may carry endpoint detail; never log it.
            LOG.warn("OAuth token revocation failed for client "
                    + "{} (attempt {})", clientKey, attempts);
        }
        if (done) {
            jdbc.update("update oauth_minted_token set "
                    + "revocation_status = ?, "
                    + "token_ciphertext = null "
                    + "where tenant_id = ? and client_key = ? "
                    + "and token_hash = ?",
                    REV_DONE, tenantId, clientKey, tokenHash);
        } else {
            jdbc.update("update oauth_minted_token set "
                    + "revocation_status = ? "
                    + "where tenant_id = ? and client_key = ? "
                    + "and token_hash = ?",
                    attempts >= MAX_ATTEMPTS
                            ? REV_FAILED : REV_PENDING,
                    tenantId, clientKey, tokenHash);
        }
    }

    /**
     * RFC 7009 §2.1: form {@code token} + {@code token_type_hint},
     * client authentication exactly as registered
     * (CLIENT_SECRET_BASIC header, otherwise client_id +
     * client_secret in the form). The secret resolves through
     * the bound gate bound to the revocation destination; a
     * binding that does not cover that destination fails
     * closed. HTTP 200 is the only success (RFC 7009 §2.2:
     * invalid tokens also answer 200). Redirects are not
     * followed by the transport, so a 3xx is a failure.
     */
    private boolean revokeAtProvider(String tenantId,
                                     String clientKey,
                                     String tokenHash,
                                     Map<String, Object> row) {
        String revocationUrl = text(row.get("revocation_url"));
        String ciphertext = text(row.get("token_ciphertext"));
        String clientId = text(row.get("client_id"));
        String secretRef = text(row.get("client_secret_ref"));
        if (blank(revocationUrl) || blank(ciphertext)
                || blank(clientId) || crypto == null
                || !crypto.enabled() || transport == null
                || boundSecrets == null) {
            return false;
        }
        String token = crypto.decrypt(tenantId,
                aadName(clientKey, tokenHash), ciphertext);
        SecretContext.Destination destination =
                SecretContext.Destination.fromUrl(revocationUrl);
        if (destination == null) {
            return false;
        }
        String secret = null;
        if (!blank(secretRef)) {
            secret = boundSecrets.resolveBound(
                    SecretContext.tenant(tenantId,
                            SecretContext.Purpose.SERVICE_OAUTH2,
                            destination),
                    secretRef).value();
        }
        boolean basic = OAuthClientAdmin.AUTH_METHOD_BASIC
                .equals(text(row.get("auth_method")));
        StringBuilder form = new StringBuilder("token=")
                .append(encode(token))
                .append("&token_type_hint=")
                .append(KIND_REFRESH.equals(row.get("token_kind"))
                        ? "refresh_token" : "access_token");
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type",
                "application/x-www-form-urlencoded");
        if (basic && secret != null) {
            headers.put("Authorization", "Basic " + Base64
                    .getEncoder().encodeToString(
                            (encode(clientId) + ":"
                                    + encode(secret)).getBytes(
                                            StandardCharsets.UTF_8)));
        } else {
            form.append("&client_id=").append(encode(clientId));
            if (secret != null) {
                form.append("&client_secret=")
                        .append(encode(secret));
            }
        }
        SecretHttpTransport.Response response;
        try {
            response = transport.send("POST", revocationUrl,
                    headers, form.toString());
        } catch (Exception e) {
            LOG.warn("OAuth token revocation transport failed "
                    + "for client {}", clientKey);
            return false;
        }
        if (response.status() != 200) {
            LOG.warn("OAuth token revocation answered HTTP {} "
                    + "for client {}", response.status(),
                    clientKey);
            return false;
        }
        return true;
    }

    private String encrypt(Minted minted, String tokenHash,
                           String tokenValue) {
        if (crypto == null || !crypto.enabled()) {
            return null;
        }
        try {
            return crypto.encrypt(minted.tenantId(),
                    aadName(minted.clientKey(), tokenHash),
                    tokenValue);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String aadName(String clientKey,
                                  String tokenHash) {
        return "oauth-token:" + clientKey + ":" + tokenHash;
    }

    private static String pendingOrUnsupported(
            String revocationUrl, String ciphertext) {
        return !blank(revocationUrl) && ciphertext != null
                ? REV_PENDING : REV_UNSUPPORTED;
    }

    private static Instant clampExpiry(Instant expiresAt,
                                       Instant now) {
        if (expiresAt == null) {
            return now.plus(Duration.ofMinutes(5));
        }
        Instant cap = now.plus(MAX_ACCESS_LEDGER_TTL);
        return expiresAt.isAfter(cap) ? cap : expiresAt;
    }

    static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256").digest(
                            value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encode(String value) {
        return java.net.URLEncoder.encode(value,
                StandardCharsets.UTF_8);
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
