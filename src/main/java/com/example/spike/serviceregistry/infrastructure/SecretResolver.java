package com.example.spike.serviceregistry.infrastructure;

import com.example.spike.serviceregistry.domain.ErrorCodes;
import com.example.spike.serviceregistry.domain.PropertyKeys;
import com.example.spike.serviceregistry.domain.ServiceRegistryException;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Resolves secret references of the form {@code secret://name} from
 * configuration/environment (in production: Vault/KMS). Models only ever
 * store the reference, never the raw secret.
 */
@Component
public class SecretResolver {

    private final Environment environment;

    public SecretResolver(Environment environment) {
        this.environment = environment;
    }

    public String resolve(String secretRef) {
        if (secretRef == null || secretRef.isBlank()) {
            return null;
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
