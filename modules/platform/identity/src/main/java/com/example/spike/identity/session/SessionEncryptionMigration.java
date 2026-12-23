package com.example.spike.identity.session;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Optional one-time session re-encryption at startup (design §3.4):
 * runs only when {@code spike.identity.session.migrate-encryption=true}
 * (with {@code allow-plain-read=true} during the same window when
 * plain rows exist), converts plain/enc:v1/old-kid rows to the
 * current enc:v2 envelope, and is idempotent. Default off — the
 * pilot cutover is forced re-login. Counts only are logged, never
 * values.
 */
@Component
public class SessionEncryptionMigration implements ApplicationRunner {

    private static final Logger log =
            LoggerFactory.getLogger(SessionEncryptionMigration.class);

    private final ClusterSessionStore store;
    private final boolean enabled;

    public SessionEncryptionMigration(
            ClusterSessionStore store,
            @Value("${spike.identity.session.migrate-encryption:false}")
            boolean enabled) {
        this.store = store;
        this.enabled = enabled;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) {
            return;
        }
        int[] result = store.migrateEncryption();
        log.info("Session encryption migration: {} row(s) re-encrypted, "
                + "{} unreadable row(s) left to invalidate on read",
                result[0], result[1]);
    }
}
