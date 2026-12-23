package com.example.spike.serviceregistry.infrastructure;

import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.SecretResolver;
import com.example.spike.serviceregistry.domain.PropertyKeys;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import org.springframework.core.env.Environment;
import com.example.spike.platform.secrets.PlatformSecretResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Resolves secret references of the form {@code secret://name} from
 * configuration/environment (in production: Vault/KMS). Models only ever
 * store the reference, never the raw secret.
 */
@Component
public class SecretResolverImpl implements SecretResolver {

    private final Environment environment;
    private final PlatformSecretResolver platform;

    public SecretResolverImpl(Environment environment) {
        this(environment, null);
    }

    @Autowired
    public SecretResolverImpl(Environment environment,
                          PlatformSecretResolver platform) {
        this.environment = environment;
        this.platform = platform;
    }

    @Override
    public String resolve(String secretRef) {
        if (secretRef == null || secretRef.isBlank()) {
            return null;
        }
        // External-store schemes (vault/aws/azure/env) go to the platform
        // resolver; legacy secret://name keeps config/env precedence and
        // only falls through to an enabled external store when absent.
        if (platform != null && PlatformSecretResolver.isReference(secretRef)) {
            String rest = secretRef.substring(PropertyKeys.SECRET_REF_PREFIX.length());
            boolean external = rest.startsWith("vault/") || rest.startsWith("aws/")
                    || rest.startsWith("azure/") || rest.startsWith("env/");
            String legacy = environment.getProperty(PropertyKeys.SECRETS_PREFIX + rest);
            if (external || legacy == null) {
                String resolved = platform.resolveOrNull(secretRef);
                if (resolved != null) {
                    return resolved;
                }
                if (external) {
                    throw new ServiceRegistryException(ErrorCodes.SECRET_NOT_FOUND, 0, "No secret configured for reference " + secretRef);
                }
            }
        }
        String name = secretRef.startsWith(PropertyKeys.SECRET_REF_PREFIX) ? secretRef.substring(PropertyKeys.SECRET_REF_PREFIX.length()) : secretRef;
        String value = environment.getProperty(PropertyKeys.SECRETS_PREFIX + name);
        if (value == null) {
            value = System.getenv(PropertyKeys.SECRET_ENV_PREFIX + name.toUpperCase().replace('-', '_').replace('.', '_'));
        }
        if (value == null) {
            throw new ServiceRegistryException(ErrorCodes.SECRET_NOT_FOUND, 0, "No secret configured for reference " + secretRef);
        }
        return value;
    }
}
