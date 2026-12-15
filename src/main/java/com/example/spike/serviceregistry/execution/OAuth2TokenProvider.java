package com.example.spike.serviceregistry.execution;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.example.spike.serviceregistry.domain.ErrorCodes;
import com.example.spike.serviceregistry.domain.ServiceDefinition;
import com.example.spike.serviceregistry.domain.ServiceRegistryException;
import com.example.spike.serviceregistry.infrastructure.HttpTransport;
import com.example.spike.serviceregistry.infrastructure.SecretResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

/** Fetches and caches OAuth2 client-credentials access tokens per service. */
@Component
public class OAuth2TokenProvider {

    private static final String ACCESS_TOKEN_FIELD = "access_token";

    private final HttpTransport transport;
    private final SecretResolver secretResolver;
    private final UrlCodec urlCodec;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Map<String, String> tokenCache = new ConcurrentHashMap<>();

    public OAuth2TokenProvider(HttpTransport transport, SecretResolver secretResolver, UrlCodec urlCodec) {
        this.transport = transport;
        this.secretResolver = secretResolver;
        this.urlCodec = urlCodec;
    }

    public String token(ServiceDefinition definition, ServiceDefinition.AuthProfile auth) {
        String cacheKey = definition.effectiveTenant() + ":" + definition.key();
        return tokenCache.computeIfAbsent(cacheKey, k -> fetchToken(definition, auth));
    }

    private String fetchToken(ServiceDefinition definition, ServiceDefinition.AuthProfile auth) {
        String form = "grant_type=client_credentials"
                + "&client_id=" + urlCodec.encode(auth.clientId())
                + "&client_secret=" + urlCodec.encode(secretResolver.resolve(auth.clientSecretRef()))
                + (auth.scope() == null ? "" : "&scope=" + urlCodec.encode(auth.scope()));
        try {
            HttpTransport.Response response = transport.send(HttpMethods.POST, auth.tokenUrl(),
                    Map.of(HttpHeaders.CONTENT_TYPE, HttpHeaders.APPLICATION_FORM_URLENCODED), form);
            JsonNode node = objectMapper.readTree(response.body());
            if (response.status() >= 400 || !node.has(ACCESS_TOKEN_FIELD)) {
                throw new ServiceRegistryException(ErrorCodes.OAUTH2_TOKEN_FAILED, response.status(),
                        "OAuth2 token request failed for " + definition.key());
            }
            return node.get(ACCESS_TOKEN_FIELD).asText();
        } catch (ServiceRegistryException e) {
            throw e;
        } catch (Exception e) {
            throw new ServiceRegistryException(ErrorCodes.OAUTH2_TOKEN_FAILED, 0, e.getMessage());
        }
    }
}
