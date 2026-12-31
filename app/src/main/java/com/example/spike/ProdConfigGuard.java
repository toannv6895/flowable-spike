package com.example.spike;

import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Fail-closed production configuration guard (Robert L60 residual).
 *
 * <p>Identity mode and the session encryption key already fail startup
 * outside dev (IdentityProperties / SessionCrypto). What remained
 * fail-open by omission in the {@code prod} profile: the audit diff
 * HMAC key was optional-empty (secret/sensitive diff fields then store
 * no hash at all, silently weakening the audit chain evidence), and
 * nothing pinned the secure-cookie / identity invariants at the app
 * assembly layer. This guard refuses to start {@code prod} with those
 * degraded settings instead of warn-and-continue. Dev/test profiles
 * are untouched.
 */
@Component
public class ProdConfigGuard implements InitializingBean {

    private final Environment environment;

    public ProdConfigGuard(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        List<String> errors = errors(environment);
        if (!errors.isEmpty()) {
            throw new IllegalStateException(
                    "Production configuration is not allowed: "
                            + String.join("; ", errors));
        }
    }

    /** Pure check, unit-testable without a Spring context. */
    public static List<String> errors(Environment environment) {
        List<String> errors = new ArrayList<>();
        if (environment == null
                || !environment.acceptsProfiles(Profiles.of("prod"))) {
            return errors;
        }
        String hmac = environment.getProperty(
                "spike.audit.chain.diff-hmac-key");
        if (hmac == null || hmac.isBlank()) {
            errors.add("spike.audit.chain.diff-hmac-key is required in "
                    + "prod (set AUDIT_DIFF_HMAC_KEY); without it "
                    + "secret/sensitive audit diffs store no hash");
        }
        String mode = environment.getProperty("spike.identity.mode");
        if (mode != null && !"oidc".equalsIgnoreCase(mode.trim())) {
            errors.add("spike.identity.mode must be oidc in prod, was: "
                    + mode.trim());
        }
        String secure = environment.getProperty(
                "spike.identity.oidc.session-cookie-secure");
        if (secure != null && "false".equalsIgnoreCase(secure.trim())) {
            errors.add("spike.identity.oidc.session-cookie-secure must "
                    + "not be false in prod");
        }
        return errors;
    }
}
