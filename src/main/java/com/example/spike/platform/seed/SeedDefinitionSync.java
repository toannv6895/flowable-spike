package com.example.spike.platform.seed;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;
import java.util.TreeMap;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Decides whether a code-defined seed definition (form/page) should be
 * written over the latest stored version in the default tenant, so seed
 * changes in code reach databases that were seeded by an older build
 * (the old {@code seedIfAbsent} never updated an existing row).
 *
 * <p>Mechanism: a seed write stamps {@code seedHash} (SHA-256 of the
 * canonical content, volatile fields excluded) and {@code seedManaged:true}
 * into the stored document. Any user/package deploy stamps
 * {@code seedManaged:false} and drops the hash, so a definition a user has
 * saved is never overwritten by a later seed. A stored seed whose content
 * no longer hashes to its {@code seedHash} was edited outside the deploy
 * path and is likewise left alone.
 *
 * <p>Tradeoff (one-time legacy adoption): a stored definition with neither
 * field predates this mechanism. It is indistinguishable from a legacy seed
 * the user may have edited in place, and it is adopted once: the current
 * seed is stored as a new version (the previous version stays in history
 * and can be restored) and stamped, after which the protections above
 * apply. This only ever applies to the exact seed keys in the default
 * tenant. Deleting a seed definition still re-seeds it on next start,
 * as before.
 */
public final class SeedDefinitionSync {

    public static final String FIELD_SEED_HASH = "seedHash";
    public static final String FIELD_SEED_MANAGED = "seedManaged";

    /** Fields that change on every store and must not affect the hash. */
    private static final Set<String> VOLATILE_FIELDS = Set.of(
            "version", "tenantId", "deployedAt",
            FIELD_SEED_HASH, FIELD_SEED_MANAGED);

    public enum Decision { INSERT, UPDATE, SKIP }

    private SeedDefinitionSync() {
    }

    /**
     * @param existing latest stored document in stored shape (page: already
     *                 converted to the unified schema), or null if absent
     * @param seed     current seed content in the same stored shape
     */
    public static Decision decide(JsonNode existing, JsonNode seed) {
        if (existing == null || !existing.isObject()) {
            return Decision.INSERT;
        }
        JsonNode managed = existing.get(FIELD_SEED_MANAGED);
        if (managed != null && managed.isBoolean() && !managed.asBoolean()) {
            return Decision.SKIP; // user/package-owned since the last seed
        }
        JsonNode storedHash = existing.get(FIELD_SEED_HASH);
        if (storedHash == null || !storedHash.isString()) {
            return Decision.UPDATE; // legacy row: adopt once (see class doc)
        }
        if (!contentHash(existing).equals(storedHash.asString())) {
            return Decision.SKIP; // edited after seeding, however it was saved
        }
        return storedHash.asString().equals(contentHash(seed))
                ? Decision.SKIP : Decision.UPDATE;
    }

    /** Stamps the seed markers onto seed content about to be stored. */
    public static void stampSeed(ObjectNode content) {
        content.put(FIELD_SEED_HASH, contentHash(content));
        content.put(FIELD_SEED_MANAGED, true);
    }

    /** Marks a user/package deploy as no longer seed-managed. */
    public static void markUserOwned(ObjectNode content) {
        content.remove(FIELD_SEED_HASH);
        content.put(FIELD_SEED_MANAGED, false);
    }

    /** SHA-256 of the canonical JSON (object keys sorted, volatile fields
     *  at the top level excluded). */
    public static String contentHash(JsonNode content) {
        StringBuilder canonical = new StringBuilder();
        appendCanonical(content, canonical, true);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static void appendCanonical(JsonNode node, StringBuilder out,
                                        boolean topLevel) {
        if (node == null || node.isNull()) {
            out.append("null");
            return;
        }
        if (node.isObject()) {
            TreeMap<String, JsonNode> fields = new TreeMap<>();
            node.properties().forEach(entry -> {
                if (!topLevel || !VOLATILE_FIELDS.contains(entry.getKey())) {
                    fields.put(entry.getKey(), entry.getValue());
                }
            });
            out.append('{');
            boolean first = true;
            for (var entry : fields.entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                out.append('"').append(entry.getKey()).append("\":");
                appendCanonical(entry.getValue(), out, false);
            }
            out.append('}');
            return;
        }
        if (node.isArray()) {
            out.append('[');
            boolean first = true;
            for (JsonNode item : node) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                appendCanonical(item, out, false);
            }
            out.append(']');
            return;
        }
        out.append(node.toString());
    }
}
