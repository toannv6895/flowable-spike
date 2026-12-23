package com.example.spike.serviceregistry.api;

/**
 * Resolves secret references of the form {@code secret://name} from
 * configuration/environment (in production: Vault/KMS). Models only ever
 * store the reference, never the raw secret.
 *
 * <p>Transitional shared-infrastructure contract published through the
 * Service Registry api (step 3 decision DL-3-1); its long-term home is
 * revisited when the platform module is split in step 6.
 *
 * <p>A null or blank reference resolves to {@code null}. An unknown
 * reference throws {@link ServiceRegistryException} with error code
 * {@code SECRET_NOT_FOUND} and status 0; the exception message contains
 * the secret reference, never the secret value.
 */
public interface SecretResolver {

    String resolve(String secretRef);
}
