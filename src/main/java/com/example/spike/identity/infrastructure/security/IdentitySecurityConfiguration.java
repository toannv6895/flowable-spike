package com.example.spike.identity.infrastructure.security;

import java.util.ArrayList;
import java.util.List;

import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.domain.ErrorCodes;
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
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Authentication for the whole API, selected by
 * {@code spike.identity.mode}:
 * <ul>
 *   <li>{@code dev-header} (default): permit all at the filter layer;
 *       identity comes from the X-User/X-Tenant/X-Groups header stand-in
 *       exactly as before OIDC. Local dev only — a startup warning says
 *       so.</li>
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

    private final IdentityProperties properties;
    private final ObjectProvider<JwtDecoder> jwtDecoderProvider;

    public IdentitySecurityConfiguration(
            IdentityProperties properties,
            ObjectProvider<JwtDecoder> jwtDecoderProvider) {
        this.properties = properties;
        this.jwtDecoderProvider = jwtDecoderProvider;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http)
            throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        if (!properties.isOidcMode()) {
            LOG.warn("spike.identity.mode={} — identity headers "
                    + "(X-User/X-Tenant/X-Groups) are trusted as-is; "
                    + "local dev only, set SPIKE_IDENTITY_MODE=oidc "
                    + "with OIDC_ISSUER_URI or OIDC_JWK_SET_URI for real "
                    + "authentication", properties.getMode());
            http.authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
            return http.build();
        }
        JwtDecoder decoder = jwtDecoderProvider.getIfAvailable(
                this::buildDecoderFromProperties);
        List<String> publicPaths = properties.getOidc().getPublicPaths();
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
                .addFilterAfter(new JwtIdentityBridgeFilter(properties),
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

    private JwtDecoder buildDecoderFromProperties() {
        IdentityProperties.Oidc oidc = properties.getOidc();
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
        NimbusJwtDecoder decoder = jwkSetUri != null
                ? NimbusJwtDecoder.withJwkSetUri(jwkSetUri).build()
                : (NimbusJwtDecoder) JwtDecoders.fromIssuerLocation(issuer);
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
