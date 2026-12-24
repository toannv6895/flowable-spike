package com.example.spike.governance.application;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * One git-hosting dialect for pull/merge requests (own-decision
 * provider abstraction, 2026-12-24): coordinates, paths,
 * payload, item mapping and auth headers only. Everything
 * security-bearing — permission, claim, https remote, operator
 * host allowlist, egress pinning, bound-secret resolution
 * (tenant/purpose/destination), audit, idempotent-create flow —
 * lives once in {@link GitPullRequestService}, so a new
 * provider cannot accidentally skip a gate. Providers are pure
 * value objects: no Spring, no I/O, no secret access.
 */
interface GitPullRequestProvider {

    /** Stored provider id, e.g. {@code GITHUB} / {@code GITLAB}. */
    String id();

    /** Human noun for error messages. */
    String noun();

    /**
     * API coordinates from the validated https remote. The API
     * host returned here is allowlist-checked and becomes the
     * exact secret destination before any token resolves.
     */
    RepoRef repoRef(GovernanceService.ValidatedRemote validated);

    String listPath(RepoRef repo, String state, int cap);

    String getPath(RepoRef repo, int number);

    String findOpenPath(RepoRef repo, String head, String base,
                        int cap);

    String createPath(RepoRef repo);

    ObjectNode createPayload(ObjectMapper mapper, String title,
                             String body, String head,
                             String base, boolean draft);

    /** Normalised item view shared by every provider. */
    Map<String, Object> item(JsonNode pr);

    /**
     * Client-side re-check of a find-open result: provider query
     * parameters are a filter hint, never the idempotency proof.
     */
    boolean matchesOpen(JsonNode pr, String head, String base);

    /**
     * Client-side list-state filter for providers whose state
     * vocabulary does not line up 1:1 with open/closed/all.
     */
    default boolean acceptsListState(JsonNode pr, String state) {
        return true;
    }

    /** Auth + dialect headers; token appears only here. */
    Map<String, String> headers(String token, boolean hasBody);

    /**
     * Create-conflict status meaning "an open request for this
     * head already exists" (GitHub 422, GitLab 409): the service
     * re-queries and returns the existing item instead of
     * failing or duplicating.
     */
    int conflictStatus();

    /** Provider coordinates parsed from the https remote. */
    record RepoRef(String apiProject, String apiBase,
                   String apiHost, int apiPort) {
    }

    /**
     * Invalid provider coordinate; the service converts it to
     * the shared 400 vocabulary. Kept design-free so the
     * dialect layer adds no cross-module coupling.
     */
    final class InvalidCoordinateException
            extends RuntimeException {
        InvalidCoordinateException(String message) {
            super(message);
        }
    }

    static InvalidCoordinateException invalid(String message) {
        return new InvalidCoordinateException(message);
    }

    static String query(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8)
                .replace("+", "%20");
    }

    static Map<String, Object> baseItem(String provider) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("provider", provider);
        return view;
    }

    /** https://host[:port] authority for a validated remote. */
    static String authority(
            GovernanceService.ValidatedRemote validated) {
        String host = validated.host().contains(":")
                ? "[" + validated.host() + "]" : validated.host();
        return "https://" + host + (validated.port() == 443
                ? "" : ":" + validated.port());
    }
}
