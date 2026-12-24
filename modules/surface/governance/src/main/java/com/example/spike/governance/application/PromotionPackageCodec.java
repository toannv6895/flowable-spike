package com.example.spike.governance.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.example.spike.design.api.DesignException;
import com.example.spike.governance.api.GovernanceConstants;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Cross-instance promotion package format v1 (lát D,
 * own-decision): one canonical JSON manifest carrying model
 * snapshots in the same {@code {type,key,refKey,snapshot}}
 * envelope the git restore path deploys. {@code modelHash} and
 * {@code snapshotHash} reuse the governance snapshot hash
 * (canonical JSON, bookkeeping segments excluded) so the
 * approval gate compares like with like; {@code packageHash}
 * is SHA-256 over the canonical manifest without the hash
 * field itself, binding every identity field (tenant,
 * workspace, app, environment, actor) into the HMAC the
 * target verifies. No secret and no runtime/instance data is
 * ever in a package.
 */
final class PromotionPackageCodec {

    static final int FORMAT_VERSION = 1;
    static final int MAX_MODELS = 500;
    static final int MAX_PACKAGE_BYTES = 4_000_000;
    static final long TIMESTAMP_WINDOW_SECONDS = 300;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private PromotionPackageCodec() {
    }

    /** One model envelope inside a package. */
    record Model(String type, String key, String refKey,
                 JsonNode snapshot, String modelHash) {
    }

    /** A manifest that passed every structural/hash check. */
    record Parsed(String packageId, String sourceInstanceId,
                  String tenantId, String workspaceKey,
                  String appKey, String envKey, String actor,
                  String reason, String commitSha,
                  String snapshotHash, String packageHash,
                  List<Model> models) {
    }

    /** SHA-256 over the canonical manifest minus packageHash. */
    static String packageHash(JsonNode manifest) {
        ObjectNode copy = (ObjectNode) manifest.deepCopy();
        copy.remove("packageHash");
        return sha256Hex(writeJson(canonical(copy)));
    }

    /** Canonical JSON: object keys sorted at every level. */
    static JsonNode canonical(JsonNode node) {
        if (node == null || node.isNull() || node.isValueNode()) {
            return node == null ? MAPPER.nullNode() : node;
        }
        if (node.isArray()) {
            ArrayNode array = MAPPER.createArrayNode();
            node.forEach(item -> array.add(canonical(item)));
            return array;
        }
        ObjectNode object = MAPPER.createObjectNode();
        List<String> names = new ArrayList<>();
        node.properties().forEach(e -> names.add(e.getKey()));
        names.stream().sorted().forEach(name -> object.set(name,
                canonical(node.get(name))));
        return object;
    }

    /**
     * Approval-style snapshot hash of a model list: the same
     * {@code type/key -> {type,key,refKey,snapshot}} object the
     * approval submit hashes, so an approved snapshot and a
     * promotion package of the same content hash equal.
     */
    static String snapshotHash(GovernanceService governance,
                               List<Model> models) {
        ObjectNode snapshot = MAPPER.createObjectNode();
        for (Model model : models) {
            ObjectNode entry = MAPPER.createObjectNode();
            entry.put("type", model.type());
            entry.put("key", model.key());
            entry.put("refKey", model.refKey());
            entry.set("snapshot", model.snapshot());
            snapshot.set(model.type() + "/" + model.key(), entry);
        }
        return governance.snapshotHash(snapshot);
    }

    /** HMAC-SHA256 over timestamp + idempotency key + hash. */
    static String signature(String secret, String timestamp,
                            String idempotencyKey,
                            String packageHash) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(
                    secret.getBytes(StandardCharsets.UTF_8),
                    "HmacSHA256"));
            String payload = timestamp + "." + idempotencyKey
                    + "." + packageHash;
            return HexFormat.of().formatHex(mac.doFinal(
                    payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Promotion signature failed", e);
        }
    }

    static boolean constantTimeEquals(String expected,
                                      String provided) {
        if (expected == null || provided == null) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                provided.getBytes(StandardCharsets.UTF_8));
    }

    static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256").digest(
                            value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String shortHash(String hash) {
        return hash == null ? null
                : hash.substring(0, Math.min(12, hash.length()));
    }

    static String writeJson(JsonNode node) {
        try {
            return MAPPER.writeValueAsString(node);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static JsonNode readJson(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            throw rejected();
        }
    }

    /**
     * Structural + hash validation of a received manifest.
     * Every failure is the same generic rejection: the target
     * never reveals which field, tenant or environment failed.
     * Size caps are the one distinct signal (413).
     */
    static Parsed validate(JsonNode manifest,
                           GovernanceService governance) {
        if (manifest == null || !manifest.isObject()
                || manifest.path("formatVersion").asInt(-1)
                        != FORMAT_VERSION) {
            throw rejected();
        }
        String packageId = text(manifest, "packageId", 64);
        try {
            UUID.fromString(packageId);
        } catch (RuntimeException e) {
            throw rejected();
        }
        String tenantId = text(manifest, "tenantId", 255);
        String workspaceKey = text(manifest, "workspaceKey", 255);
        String appKey = text(manifest, "appKey", 255);
        String envKey = text(manifest, "envKey", 64);
        String actor = text(manifest, "actor", 255);
        String sourceInstanceId = text(manifest,
                "sourceInstanceId", 255);
        String reason = optionalText(manifest, "reason", 1024);
        String commitSha = optionalText(manifest, "commitSha", 64);
        if (commitSha != null
                && !commitSha.matches("[0-9a-fA-F]{4,64}")) {
            throw rejected();
        }
        String snapshotHash = hex64(manifest, "snapshotHash");
        String packageHash = hex64(manifest, "packageHash");
        JsonNode modelsNode = manifest.get("models");
        if (modelsNode == null || !modelsNode.isArray()) {
            throw rejected();
        }
        if (modelsNode.size() > MAX_MODELS) {
            throw tooLarge();
        }
        List<Model> models = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode node : modelsNode) {
            if (!node.isObject()) {
                throw rejected();
            }
            String type = text(node, "type", 255);
            String key = text(node, "key", 255);
            String refKey = text(node, "refKey", 255);
            JsonNode snapshot = node.get("snapshot");
            String modelHash = hex64(node, "modelHash");
            if (snapshot == null || snapshot.isNull()
                    || !seen.add(type + "/" + refKey)
                    || !constantTimeEquals(modelHash,
                            governance.snapshotHash(snapshot))) {
                throw rejected();
            }
            models.add(new Model(type, key, refKey, snapshot,
                    modelHash));
        }
        if (!constantTimeEquals(snapshotHash,
                snapshotHash(governance, models))
                || !constantTimeEquals(packageHash,
                        packageHash(manifest))) {
            throw rejected();
        }
        return new Parsed(packageId, sourceInstanceId, tenantId,
                workspaceKey, appKey, envKey, actor, reason,
                commitSha, snapshotHash, packageHash,
                List.copyOf(models));
    }

    private static String text(JsonNode node, String field,
                               int maxLength) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual()
                || value.asText().isBlank()
                || value.asText().length() > maxLength) {
            throw rejected();
        }
        return value.asText();
    }

    private static String optionalText(JsonNode node, String field,
                                       int maxLength) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()
                || value.asText().length() > maxLength) {
            throw rejected();
        }
        return value.asText().isBlank() ? null : value.asText();
    }

    private static String hex64(JsonNode node, String field) {
        String value = text(node, field, 64);
        if (!value.matches("[0-9a-f]{64}")) {
            throw rejected();
        }
        return value;
    }

    static DesignException rejected() {
        return new DesignException(
                GovernanceConstants.ERR_PROMOTION_REJECTED, 401,
                "Promotion package was rejected");
    }

    static DesignException tooLarge() {
        return new DesignException(
                GovernanceConstants.ERR_PROMOTION_TOO_LARGE, 413,
                "Promotion package exceeds the size limit");
    }
}
