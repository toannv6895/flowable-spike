package com.example.spike.secrets.api;

/**
 * Resolves secret references of the form {@code secret://name}.
 * Models only ever store the reference, never the raw secret.
 *
 * <p>Throwing semantics: a null or blank reference resolves to
 * {@code null}; an unknown or out-of-scope reference throws a
 * RuntimeException carrying error code {@code SECRET_NOT_FOUND} and
 * status 0, and each caller surface maps it exactly as it did
 * before. The exception message never contains the raw reference
 * (it may carry a store path) and never the secret value; "not
 * found" and "outside scope" are deliberately indistinguishable.
 * Every call carries a {@link SecretContext} — there is no
 * context-free overload (P0 residual). Consumer allowlist is frozen
 * in the architecture ratchet (PORT_CONSUMERS).
 */
public interface SecretResolver {

    String resolve(SecretContext context, String secretRef);
}
