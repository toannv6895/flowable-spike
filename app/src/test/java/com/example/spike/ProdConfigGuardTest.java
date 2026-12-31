package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** Seeded regression for Robert L60: prod must fail closed. */
class ProdConfigGuardTest {

    @Test
    void prodWithoutAuditHmacKeyFails() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        env.setProperty("spike.identity.mode", "oidc");
        assertThat(ProdConfigGuard.errors(env))
                .anyMatch(e -> e.contains("diff-hmac-key"));
        assertThatThrownBy(() -> new ProdConfigGuard(env)
                .afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("diff-hmac-key");
    }

    @Test
    void prodWithHmacOidcSecureCookiePasses() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        env.setProperty("spike.audit.chain.diff-hmac-key", "test-key");
        env.setProperty("spike.identity.mode", "oidc");
        env.setProperty("spike.identity.oidc.session-cookie-secure",
                "true");
        assertThat(ProdConfigGuard.errors(env)).isEmpty();
    }

    @Test
    void prodDevHeaderAndInsecureCookieFail() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        env.setProperty("spike.audit.chain.diff-hmac-key", "test-key");
        env.setProperty("spike.identity.mode", "dev-header");
        env.setProperty("spike.identity.oidc.session-cookie-secure",
                "false");
        assertThat(ProdConfigGuard.errors(env)).hasSize(2);
    }

    @Test
    void devProfileIsUntouched() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("dev");
        assertThat(ProdConfigGuard.errors(env)).isEmpty();
    }
}
