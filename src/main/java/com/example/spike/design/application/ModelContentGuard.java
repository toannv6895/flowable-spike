package com.example.spike.design.application;

import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

import tools.jackson.databind.JsonNode;

/**
 * Rejects credential material inside authored model content (đợt 2:
 * notification/dashboardComponent/decisionService). A field whose name
 * looks like a credential (password/secret/apiKey/token/...) may only
 * carry a {@code secret://} reference, never a plain value — models are
 * versioned, snapshotted into app packages and shown in Design, so a
 * plain credential there would leak. The caller maps the message to
 * its module exception.
 */
public final class ModelContentGuard {

    private static final Set<String> CREDENTIAL_WORDS = Set.of(
            "password", "passwd", "secret", "credential", "credentials",
            "apikey", "api_key", "accesstoken", "access_token",
            "privatekey", "private_key", "clientsecret",
            "client_secret", "authorization");

    private ModelContentGuard() {
    }

    public static <E extends RuntimeException> void rejectCredentials(
            JsonNode node, Function<String, E> error) {
        walk(node, "", error);
    }

    private static <E extends RuntimeException> void walk(
            JsonNode node, String path, Function<String, E> error) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            node.properties().forEach(entry -> {
                String fieldPath = path.isEmpty()
                        ? entry.getKey() : path + "." + entry.getKey();
                if (isCredentialField(entry.getKey())
                        && !isSecretReference(entry.getValue())) {
                    throw error.apply("Field '" + fieldPath
                            + "' must not carry a credential value; "
                            + "use a secret:// reference");
                }
                walk(entry.getValue(), fieldPath, error);
            });
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                walk(node.get(i), path + "[" + i + "]", error);
            }
        }
    }

    private static boolean isCredentialField(String field) {
        String normalized = field.toLowerCase(Locale.ROOT)
                .replace("-", "").replace("_", "");
        for (String word : CREDENTIAL_WORDS) {
            if (normalized.contains(word.replace("_", ""))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSecretReference(JsonNode value) {
        return value != null && value.isString()
                && value.asText().trim().startsWith("secret://");
    }
}
