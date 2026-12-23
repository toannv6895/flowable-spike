package com.example.spike.secrets.api;

/**
 * Resolves secret references of the form {@code secret://name} from
 * configuration/environment (in production: Vault/KMS). Models only
 * ever store the reference, never the raw secret.
 *
 * <p>Throwing semantics (step 6a home: {@code secrets.api}): a null
 * or blank reference resolves to {@code null}; an unknown reference
 * throws a RuntimeException carrying error code
 * {@code SECRET_NOT_FOUND} and status 0, and each caller surface
 * maps it exactly as it did before the move. The exception message
 * contains the secret reference, never the secret value. Consumer
 * allowlist is frozen in the architecture ratchet (PORT_CONSUMERS).
 */
public interface SecretResolver {

    String resolve(String secretRef);
}
