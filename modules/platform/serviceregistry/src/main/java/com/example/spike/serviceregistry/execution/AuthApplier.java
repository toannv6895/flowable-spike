package com.example.spike.serviceregistry.execution;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

import com.example.spike.serviceregistry.api.AuthTypes;
import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.secrets.api.SecretResolver;
import com.example.spike.web.api.HttpConstants;
import org.springframework.stereotype.Component;

/** Applies a definition's auth profile to outgoing request headers. */
@Component
public class AuthApplier {

    private final SecretResolver secretResolver;
    private final OAuth2TokenProvider oauth2TokenProvider;

    public AuthApplier(SecretResolver secretResolver, OAuth2TokenProvider oauth2TokenProvider) {
        this.secretResolver = secretResolver;
        this.oauth2TokenProvider = oauth2TokenProvider;
    }

    public void apply(ServiceDefinition definition, Map<String, String> headers) {
        ServiceDefinition.AuthProfile auth = definition.auth();
        if (auth == null || auth.type() == null || AuthTypes.NONE.equalsIgnoreCase(auth.type())) {
            return;
        }
        switch (auth.type().toUpperCase()) {
            case AuthTypes.BASIC -> headers.put(HttpConstants.AUTHORIZATION, HttpConstants.BASIC_PREFIX
                    + Base64.getEncoder().encodeToString(
                            (auth.username() + ":" + secretResolver.resolve(auth.secretRef()))
                                    .getBytes(StandardCharsets.UTF_8)));
            case AuthTypes.BEARER -> headers.put(HttpConstants.AUTHORIZATION,
                    HttpConstants.BEARER_PREFIX + secretResolver.resolve(auth.secretRef()));
            case AuthTypes.API_KEY, AuthTypes.CUSTOM_HEADER -> headers.put(
                    auth.headerName() == null ? HttpConstants.API_KEY : auth.headerName(),
                    secretResolver.resolve(auth.secretRef()));
            case AuthTypes.OAUTH2 -> headers.put(HttpConstants.AUTHORIZATION,
                    HttpConstants.BEARER_PREFIX + oauth2TokenProvider.token(definition, auth));
            default -> throw new ServiceRegistryException(ErrorCodes.AUTH_TYPE_UNSUPPORTED, 400,
                    "Unsupported auth type " + auth.type());
        }
    }
}
