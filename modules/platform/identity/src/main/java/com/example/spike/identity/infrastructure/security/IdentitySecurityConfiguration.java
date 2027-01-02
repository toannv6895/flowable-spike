package com.example.spike.identity.infrastructure.security;

import java.util.ArrayList;
import java.util.List;

import com.example.spike.identity.admin.TenantProviderRegistry;
import com.example.spike.identity.application.BffSessionService;
import com.example.spike.identity.application.IdentityClaimMapper;
import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.application.OidcClientService;
import com.example.spike.identity.sync.CanonicalMembershipService;
import com.example.spike.identity.domain.ErrorCodes;
import com.example.spike.identity.environment.EnvironmentAccessFilter;
import com.example.spike.identity.environment.EnvironmentHostFilter;
import com.example.spike.identity.environment.EnvironmentRegistryService;
import com.example.spike.web.api.EgressBlockedException;
import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.HttpTransport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

/**
 * Authentication for the whole API, selected by
 * {@code spike.identity.mode}:
 * <ul>
 *   <li>{@code dev-header}: permit all at the filter layer; identity
 *       comes from the X-User/X-Tenant/X-Groups header stand-in exactly
 *       as before OIDC. <b>Dev profile only</b> — startup fails
 *       (DL-P0-01) when dev-header is configured outside the dev
 *       profile, when the mode is unknown (typo never falls back to
 *       permit-all), or when production runs without a Secure session
 *       cookie / with the dev seed directory. See
 *       {@link IdentityProperties#validateStartup}.</li>
 *   <li>{@code oidc}: Spring Security OAuth2 resource server validates
 *       the Bearer JWT (signature via issuer discovery or explicit
 *       jwk-set-uri, expiry, issuer, and audience when configured);
 *       every path requires a token except
 *       {@code spike.identity.oidc.public-paths} (webhooks with their
 *       own API-key/HMAC auth, health). Unauthenticated/invalid token
 *       is 401 {@code IDENTITY_UNAUTHENTICATED}; authenticated but not
 *       allowed is 403 {@code IDENTITY_FORBIDDEN} (per-module permission
 *       checks still produce their own 403s downstream). Validated
 *       claims are bridged to the identity headers by
 *       {@link JwtIdentityBridgeFilter}, overwriting any client-sent
 *       identity headers.</li>
 * </ul>
 * Browser SSO is the BFF flow in IdentityController (Authorization
 * Code + PKCE, server-side session cookie, CSRF on mutating session
 * requests, refresh server-side, RP + back-channel logout); API
 * clients keep using Bearer JWTs, and opaque Bearer tokens are
 * accepted through introspection when enabled. Login/callback/
 * logout/back-channel/config endpoints and SAML endpoints are
 * reachable without prior authentication; everything else still
 * requires a session or a token.
 * A {@link JwtDecoder} bean in the context (tests sign with Nimbus test
 * keys) takes precedence over building one from properties; in oidc
 * mode with neither a bean nor issuer/jwk configuration, startup fails
 * fast instead of silently permitting traffic.
 */
@Configuration
@EnableWebSecurity
public class IdentitySecurityConfiguration {

    private static final Logger LOG =
            LoggerFactory.getLogger(IdentitySecurityConfiguration.class);

    /** Identity endpoints reachable before authentication (oidc mode). */
    static final List<String> IDENTITY_PUBLIC_PATHS = List.of(
            "/api/identity/config",
            "/api/identity/environment/current",
            "/api/identity/discovery",
            "/api/identity/login",
            "/api/identity/callback",
            "/api/identity/logout",
            "/api/identity/back-channel-logout",
            "/api/identity/front-channel-logout",
            "/api/identity/step-up",
            "/api/identity/saml/**",
            // SCIM provisioning carries its own provisioner bearer auth.
            "/api/identity/sync/event",
            "/scim/v2/**");

    private final IdentityProperties properties;
    private final org.springframework.core.env.Environment environment;
    private final ObjectProvider<JwtDecoder> jwtDecoderProvider;
    private final BffSessionService sessions;
    private final OidcClientService oidcClient;
    private final IdentityClaimMapper claimMapper;
    private final CanonicalMembershipService membership;
    private final TenantProviderRegistry registry;
    private final org.springframework.beans.factory.ObjectProvider<
            com.example.spike.identity.access.AppAccessService> access;
    private final org.springframework.beans.factory.ObjectProvider<
            com.example.spike.kernel.context.CurrentUserContext>
            userContext;
    private final EnvironmentRegistryService environments;
    private final EgressGuard egressGuard;
    private final HttpTransport httpTransport;

    public IdentitySecurityConfiguration(
            IdentityProperties properties,
            org.springframework.core.env.Environment environment,
            ObjectProvider<JwtDecoder> jwtDecoderProvider,
            BffSessionService sessions,
            OidcClientService oidcClient,
            IdentityClaimMapper claimMapper,
            CanonicalMembershipService membership,
            TenantProviderRegistry registry,
            org.springframework.beans.factory.ObjectProvider<
                    com.example.spike.identity.access.AppAccessService> access,
            org.springframework.beans.factory.ObjectProvider<
                    com.example.spike.kernel.context
                            .CurrentUserContext> userContext,
            EnvironmentRegistryService environments,
            EgressGuard egressGuard, HttpTransport httpTransport) {
        this.properties = properties;
        this.environment = environment;
        this.jwtDecoderProvider = jwtDecoderProvider;
        this.sessions = sessions;
        this.oidcClient = oidcClient;
        this.claimMapper = claimMapper;
        this.membership = membership;
        this.registry = registry;
        this.access = access;
        this.userContext = userContext;
        this.environments = environments;
        this.egressGuard = egressGuard;
        this.httpTransport = httpTransport;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http)
            throws Exception {
        // P0 fail-closed: unknown mode, dev-header outside the dev
        // profile, production cookie/seed violations fail startup
        // before any chain is built (never warn-and-permit-all).
        properties.validateStartup(environment);
        http.csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                // R96: API-only backend (frontend phuc vu rieng)
                // nen CSP khoa chat: khong tai nguyen, khong
                // frame, khong form/base hijack. nosniff +
                // X-Frame-Options DENY giu mac dinh Spring.
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp
                                .policyDirectives(
                                        "default-src 'none'; "
                                        + "frame-ancestors 'none'; "
                                        + "base-uri 'none'; "
                                        + "form-action 'none'"))
                        .referrerPolicy(referrer -> referrer
                                .policy(org.springframework.security
                                        .web.header.writers
                                        .ReferrerPolicyHeaderWriter
                                        .ReferrerPolicy.NO_REFERRER)))
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        if (!properties.isOidcMode()) {
            LOG.warn("spike.identity.mode={} — identity headers "
                    + "(X-User/X-Tenant/X-Groups) are trusted as-is; "
                    + "local dev only, set SPIKE_IDENTITY_MODE=oidc "
                    + "with OIDC_ISSUER_URI or OIDC_JWK_SET_URI for real "
                    + "authentication", properties.getMode());
            // A BFF session (e.g. SAML login) still bridges identity
            // and enforces CSRF when its cookie is presented.
            http.authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                    .addFilterBefore(environmentHostFilter(),
                            AuthorizationFilter.class)
                    .addFilterBefore(sessionFilter(),
                            AuthorizationFilter.class)
                    .addFilterBefore(
                            new RuntimeIdentityGuardFilter(properties,
                                    environment),
                            AuthorizationFilter.class)
                    .addFilterBefore(new EnvironmentAccessFilter(),
                            AuthorizationFilter.class);
            return http.build();
        }
        String secretRef = properties.getOidc().getClientSecretRef();
        if (secretRef != null && !secretRef.isBlank()
                && !secretRef.trim().startsWith("secret://")) {
            throw new IllegalStateException(
                    "spike.identity.oidc.client-secret-ref must be a "
                            + "secret:// reference, not a plain secret");
        }
        JwtDecoder decoder = jwtDecoderProvider.getIfAvailable(
                () -> new ReloadableJwtDecoder());
        List<String> publicPaths = new ArrayList<>(
                properties.getOidc().getPublicPaths());
        publicPaths.addAll(IDENTITY_PUBLIC_PATHS);
        http.authorizeHttpRequests(auth -> {
                    if (!publicPaths.isEmpty()) {
                        auth.requestMatchers(
                                        publicPaths.toArray(String[]::new))
                                .permitAll();
                    }
                    auth.anyRequest().authenticated();
                })
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.decoder(decoder))
                        .authenticationEntryPoint((request, response, e) ->
                                JwtIdentityBridgeFilter.writeError(response,
                                        401, ErrorCodes.UNAUTHENTICATED,
                                        "A valid Bearer JWT is required"))
                        .accessDeniedHandler((request, response, e) ->
                                JwtIdentityBridgeFilter.writeError(response,
                                        403, ErrorCodes.FORBIDDEN,
                                        "Authenticated caller is not allowed")))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, e) ->
                                JwtIdentityBridgeFilter.writeError(response,
                                        401, ErrorCodes.UNAUTHENTICATED,
                                        "A valid Bearer JWT is required"))
                        .accessDeniedHandler((request, response, e) ->
                                JwtIdentityBridgeFilter.writeError(response,
                                        403, ErrorCodes.FORBIDDEN,
                                        "Authenticated caller is not allowed")))
                .addFilterBefore(environmentHostFilter(),
                        BearerTokenAuthenticationFilter.class)
                .addFilterBefore(opaqueFilter(),
                        BearerTokenAuthenticationFilter.class)
                .addFilterBefore(sessionFilter(),
                        BearerTokenAuthenticationFilter.class)
                .addFilterAfter(jwtBridgeFilter(),
                        BearerTokenAuthenticationFilter.class)
                .addFilterAfter(
                        new RuntimeIdentityGuardFilter(properties,
                                environment),
                        BearerTokenAuthenticationFilter.class)
                .addFilterAfter(new EnvironmentAccessFilter(),
                        BearerTokenAuthenticationFilter.class);
        LOG.info("spike.identity.mode=oidc — Bearer JWT required "
                + "(issuer={}, jwkSetUri={}, userClaim={}, groupsClaim={}, "
                + "tenantClaim={})",
                properties.getOidc().getIssuerUri(),
                properties.getOidc().getJwkSetUri(),
                properties.getOidc().getUserClaim(),
                properties.getOidc().getGroupsClaim(),
                properties.getOidc().getTenantClaim());
        return http.build();
    }

    private EnvironmentHostFilter environmentHostFilter() {
        return new EnvironmentHostFilter(environments, environment);
    }

    private OpaqueTokenIntrospectionFilter opaqueFilter() {
        var filter = new OpaqueTokenIntrospectionFilter(properties,
                oidcClient, claimMapper, registry,
                access == null ? null : access.getIfAvailable());
        filter.setMembership(membership);
        return filter;
    }

    private BffSessionFilter sessionFilter() {
        var filter = new BffSessionFilter(properties, sessions, oidcClient,
                claimMapper, membership, registry);
        filter.setUserContext(userContext == null ? null
                : userContext.getIfAvailable());
        return filter;
    }

    private JwtIdentityBridgeFilter jwtBridgeFilter() {
        var filter = new JwtIdentityBridgeFilter(properties, claimMapper,
                registry, access == null ? null : access.getIfAvailable());
        filter.setUserContext(userContext == null ? null
                : userContext.getIfAvailable());
        filter.setMembership(membership);
        return filter;
    }

    /**
     * Multi-issuer Bearer decoder: the unverified iss claim selects the
     * tenant provider (registry), whose JWKS/issuer/audience validate
     * the token. Decoders are cached per provider fingerprint and
     * rebuilt after runtime reload. Unknown issuer with multiple
     * tenant providers is rejected; single-provider deployments keep
     * the env decoder behaviour.
     */
    final class ReloadableJwtDecoder implements JwtDecoder {
        private final java.util.Map<String, JwtDecoder> decoders =
                new java.util.concurrent.ConcurrentHashMap<>();

        @Override
        public Jwt decode(String token)
                throws org.springframework.security.oauth2.jwt.JwtException {
            String issuer = unverifiedIssuer(token);
            var provider = registry.forIssuer(issuer);
            IdentityProperties.Oidc oidc;
            if (provider.isPresent()) {
                oidc = provider.get().oidc();
            } else if (registry.hasMultipleProviders()) {
                throw new org.springframework.security.oauth2.jwt.JwtException(
                        "Unknown token issuer for tenant providers");
            } else {
                oidc = properties.getOidc();
            }
            String fingerprint = oidc.getIssuerUri() + "|"
                    + oidc.getJwkSetUri() + "|" + oidc.getAudience();
            JwtDecoder decoder = decoders.computeIfAbsent(fingerprint,
                    k -> buildDecoder(oidc));
            return decoder.decode(token);
        }

        private String unverifiedIssuer(String token) {
            try {
                String[] parts = token.split("\\.");
                if (parts.length < 2) {
                    return null;
                }
                String payload = new String(java.util.Base64.getUrlDecoder()
                        .decode(parts[1]),
                        java.nio.charset.StandardCharsets.UTF_8);
                var matcher = java.util.regex.Pattern
                        .compile("\"iss\"\s*:\s*\"([^\"]+)\"")
                        .matcher(payload);
                return matcher.find() ? matcher.group(1) : null;
            } catch (RuntimeException e) {
                return null;
            }
        }
    }

    private JwtDecoder buildDecoder(IdentityProperties.Oidc oidc) {
        String issuer = blankToNull(oidc.getIssuerUri());
        String jwkSetUri = blankToNull(oidc.getJwkSetUri());
        if (issuer == null && jwkSetUri == null) {
            throw new IllegalStateException(
                    "spike.identity.mode=oidc requires "
                            + "spike.identity.oidc.issuer-uri "
                            + "(OIDC_ISSUER_URI) or "
                            + "spike.identity.oidc.jwk-set-uri "
                            + "(OIDC_JWK_SET_URI)");
        }
        // JWKS fetch pinned (P0 residual cụm G): discovery goes
        // through OidcClientService (guard + pinned transport),
        // and Nimbus fetches JWKS through pinned RestOperations
        // instead of its default unpinned RestTemplate.
        String effectiveJwkSetUri = jwkSetUri;
        if (effectiveJwkSetUri == null) {
            effectiveJwkSetUri = blankToNull(
                    oidcClient.endpoints(oidc).jwkSetUri());
            if (effectiveJwkSetUri == null) {
                throw new IllegalStateException(
                        "OIDC discovery for issuer " + issuer
                                + " returned no jwks_uri");
            }
        }
        try {
            egressGuard.checkOperator(effectiveJwkSetUri);
        } catch (EgressBlockedException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withJwkSetUri(effectiveJwkSetUri)
                .restOperations(PinnedJwksRestOperations.create(
                        egressGuard, httpTransport))
                .build();
        List<OAuth2TokenValidator<Jwt>> validators = new ArrayList<>();
        validators.add(issuer != null
                ? JwtValidators.createDefaultWithIssuer(issuer)
                : JwtValidators.createDefault());
        String audience = blankToNull(oidc.getAudience());
        if (audience != null) {
            validators.add(jwt -> jwt.getAudience().contains(audience)
                    ? OAuth2TokenValidatorResult.success()
                    : OAuth2TokenValidatorResult.failure(new OAuth2Error(
                            "invalid_token",
                            "Required audience '" + audience + "' missing",
                            null)));
        }
        decoder.setJwtValidator(
                new DelegatingOAuth2TokenValidator<>(validators));
        return decoder;
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
