package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.spike.identity.application.IdentityClaimMapper;
import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.application.OidcClientService;
import com.example.spike.identity.domain.IdentityException;
import com.example.spike.identity.session.ClusterSessionStore;
import com.example.spike.kernel.net.AddressScope;
import com.example.spike.secrets.api.SecretResolver;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.serviceregistry.execution.OAuth2TokenProvider;
import com.example.spike.serviceregistry.execution.SsrfGuard;
import com.example.spike.serviceregistry.execution.UrlCodec;
import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.HttpTransport;
import org.junit.jupiter.api.Test;

/**
 * P0 SSRF cross-module pins (design §6): OAuth2 token URL and OIDC
 * discovery endpoints pass the egress guard before any secret is
 * resolved or transport hit; stub hit count stays zero on block.
 * DNS is scripted through the guard resolver seam.
 */
class EgressSsrfP0Test {

    private static InetAddress ip(String literal) {
        try {
            return InetAddress.getByAddress(
                    AddressScope.parseLiteral(literal).orElseThrow());
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    private static EgressGuard guard() {
        Map<String, List<InetAddress>> dns = Map.of(
                "idp.example.com", List.of(ip("93.184.216.34")),
                "api.example.com", List.of(ip("93.184.216.34")));
        return new EgressGuard(host -> {
            List<InetAddress> answer = dns.get(host);
            if (answer == null) {
                throw new UnknownHostException(host);
            }
            return answer;
        }, List.of(), List.of(), true);
    }

    @Test
    void oauth2TokenUrlToMetadataBlockedBeforeSecretAndSend() {
        AtomicInteger transportHits = new AtomicInteger();
        AtomicInteger secretResolves = new AtomicInteger();
        HttpTransport transport = (method, url, headers, body) -> {
            transportHits.incrementAndGet();
            return new HttpTransport.Response(200,
                    "{\"access_token\":\"x\"}");
        };
        SecretResolver secrets = (ctx, ref) -> {
            secretResolves.incrementAndGet();
            return "client-secret-value";
        };
        OAuth2TokenProvider provider = new OAuth2TokenProvider(
                transport, secrets, new UrlCodec(), null,
                new SsrfGuard(guard(), ""));
        ServiceDefinition definition = new ServiceDefinition(
                "svc", "Svc", "REST", "default", 1,
                "https://api.example.com", null, List.of(), Map.of());
        ServiceDefinition.AuthProfile auth =
                new ServiceDefinition.AuthProfile("OAUTH2", null, null,
                        null, "http://169.254.169.254/token",
                        "client-1", "secret://oauth-secret", null);
        ServiceRegistryException e = assertThrows(
                ServiceRegistryException.class,
                () -> provider.token(definition, auth));
        assertEquals("SERVICE_HOST_NOT_ALLOWED", e.getErrorCode());
        assertEquals(403, e.getStatus());
        assertEquals(0, transportHits.get());
        assertEquals(0, secretResolves.get());
    }

    @Test
    void oauth2TokenUrlPublicStillWorks() {
        HttpTransport transport = (method, url, headers, body) ->
                new HttpTransport.Response(200,
                        "{\"access_token\":\"tok\"}");
        OAuth2TokenProvider provider = new OAuth2TokenProvider(
                transport, (ctx, ref) -> "client-secret-value",
                new UrlCodec(), null, new SsrfGuard(guard(), ""));
        ServiceDefinition definition = new ServiceDefinition(
                "svc", "Svc", "REST", "default", 1,
                "https://api.example.com", null, List.of(), Map.of());
        ServiceDefinition.AuthProfile auth =
                new ServiceDefinition.AuthProfile("OAUTH2", null, null,
                        null, "https://idp.example.com/token",
                        "client-1", "secret://oauth-secret", null);
        assertEquals("tok", provider.token(definition, auth));
    }

    private OidcClientService oidcClient(String discoveryBody,
                                         AtomicInteger hits) {
        IdentityProperties properties = new IdentityProperties();
        properties.getOidc().setIssuerUri("https://idp.example.com");
        properties.getOidc().setClientId("client-1");
        OidcClientService.Transport transport =
                (method, uri, headers, body) -> {
                    hits.incrementAndGet();
                    return new OidcClientService.Transport.Response(
                            200, discoveryBody);
                };
        return new OidcClientService(properties,
                new IdentityClaimMapper(properties),
                (ctx, ref) -> "secret-value", transport,
                new ClusterSessionStore(), null, guard());
    }

    @Test
    void discoveryPointingTokenEndpointPrivateIsRefused() {
        AtomicInteger hits = new AtomicInteger();
        OidcClientService client = oidcClient("""
                {"issuer":"https://idp.example.com",
                 "authorization_endpoint":"https://idp.example.com/auth",
                 "token_endpoint":"http://169.254.169.254/token",
                 "userinfo_endpoint":"https://idp.example.com/userinfo",
                 "jwks_uri":"https://idp.example.com/jwks"}
                """, hits);
        IdentityException e = assertThrows(IdentityException.class,
                client::endpoints);
        assertEquals(OidcClientService.ERR_DISCOVERY, e.getErrorCode());
        assertEquals(502, e.getStatus());
        // Only the discovery fetch itself happened; the private
        // token endpoint was never called.
        assertEquals(1, hits.get());
    }

    @Test
    void discoveryIssuerMismatchIsRefused() {
        AtomicInteger hits = new AtomicInteger();
        OidcClientService client = oidcClient("""
                {"issuer":"https://evil.example.com",
                 "authorization_endpoint":"https://idp.example.com/auth",
                 "token_endpoint":"https://idp.example.com/token",
                 "userinfo_endpoint":"https://idp.example.com/userinfo",
                 "jwks_uri":"https://idp.example.com/jwks"}
                """, hits);
        IdentityException e = assertThrows(IdentityException.class,
                client::endpoints);
        assertTrue(e.getMessage().contains("issuer differs"));
    }

    @Test
    void discoveryPublicEndpointsPass() {
        AtomicInteger hits = new AtomicInteger();
        OidcClientService client = oidcClient("""
                {"issuer":"https://idp.example.com",
                 "authorization_endpoint":"https://idp.example.com/auth",
                 "token_endpoint":"https://idp.example.com/token",
                 "userinfo_endpoint":"https://idp.example.com/userinfo",
                 "jwks_uri":"https://idp.example.com/jwks"}
                """, hits);
        assertEquals("https://idp.example.com/token",
                client.endpoints().tokenUri());
    }
}
