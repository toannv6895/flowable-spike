package com.example.spike.governance.application;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * GitHub dialect: github.com maps to api.github.com, any other
 * allowlisted host is GitHub Enterprise at
 * {@code https://<host>/api/v3}. Slug is exactly two strict
 * segments; percent-encoding or extra slashes are a 400, never
 * a different API path.
 */
final class GitHubPullRequestProvider
        implements GitPullRequestProvider {

    static final String ID = "GITHUB";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String noun() {
        return "Pull request";
    }

    @Override
    public RepoRef repoRef(
            GovernanceService.ValidatedRemote validated) {
        URI uri = URI.create(validated.remote());
        String path = uri.getPath() == null ? "" : uri.getPath();
        String[] parts = path.split("/", -1);
        if (parts.length != 3 || parts[1].isBlank()
                || parts[2].isBlank() || path.contains("%")) {
            throw GitPullRequestProvider.invalid(
                    "git remote path must be /<owner>/<repo> "
                            + "for pull requests");
        }
        String owner = parts[1];
        String repo = stripGitSuffix(parts[2]);
        if (!owner.matches("[A-Za-z0-9][A-Za-z0-9-]*")
                || !repo.matches("[A-Za-z0-9][A-Za-z0-9._-]*")
                || repo.contains("..")) {
            throw GitPullRequestProvider.invalid(
                    "git remote owner/repo is not a valid "
                            + "GitHub coordinate");
        }
        String project = owner + "/" + repo;
        if ("github.com".equals(validated.host())
                && validated.port() == 443) {
            return new RepoRef(project, "https://api.github.com",
                    "api.github.com", 443);
        }
        return new RepoRef(project,
                GitPullRequestProvider.authority(validated)
                        + "/api/v3",
                validated.host(), validated.port());
    }

    @Override
    public String listPath(RepoRef repo, String state, int cap) {
        return "/repos/" + repo.apiProject() + "/pulls?state="
                + state + "&per_page=" + cap;
    }

    @Override
    public String getPath(RepoRef repo, int number) {
        return "/repos/" + repo.apiProject() + "/pulls/"
                + number;
    }

    @Override
    public String findOpenPath(RepoRef repo, String head,
                               String base, int cap) {
        String owner = repo.apiProject().split("/")[0];
        return "/repos/" + repo.apiProject()
                + "/pulls?state=open&head="
                + GitPullRequestProvider.query(owner + ":" + head)
                + "&per_page=" + cap;
    }

    @Override
    public String createPath(RepoRef repo) {
        return "/repos/" + repo.apiProject() + "/pulls";
    }

    @Override
    public ObjectNode createPayload(ObjectMapper mapper,
                                    String title, String body,
                                    String head, String base,
                                    boolean draft) {
        ObjectNode payload = mapper.createObjectNode();
        payload.put("title", title);
        payload.put("head", head);
        payload.put("base", base);
        payload.put("draft", draft);
        if (body != null) {
            payload.put("body", body);
        }
        return payload;
    }

    @Override
    public Map<String, Object> item(JsonNode pr) {
        Map<String, Object> view =
                GitPullRequestProvider.baseItem(ID);
        view.put("number", pr.path("number").asInt());
        view.put("title", pr.path("title").asText(null));
        view.put("state", pr.path("state").asText(null));
        view.put("merged",
                !pr.path("merged_at").isMissingNode()
                        && !pr.path("merged_at").isNull());
        view.put("draft", pr.path("draft").asBoolean(false));
        view.put("headBranch",
                pr.path("head").path("ref").asText(null));
        view.put("baseBranch",
                pr.path("base").path("ref").asText(null));
        view.put("headSha",
                pr.path("head").path("sha").asText(null));
        view.put("url", pr.path("html_url").asText(null));
        view.put("createdAt",
                pr.path("created_at").asText(null));
        view.put("updatedAt",
                pr.path("updated_at").asText(null));
        return view;
    }

    @Override
    public boolean matchesOpen(JsonNode pr, String head,
                               String base) {
        return "open".equals(pr.path("state").asText())
                && head.equals(pr.path("head").path("ref")
                        .asText())
                && base.equals(pr.path("base").path("ref")
                        .asText());
    }

    @Override
    public Map<String, String> headers(String token,
                                       boolean hasBody) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization", "Bearer " + token);
        headers.put("Accept", "application/vnd.github+json");
        headers.put("X-GitHub-Api-Version", "2022-11-28");
        headers.put("User-Agent", "flowable-governance");
        if (hasBody) {
            headers.put("Content-Type", "application/json");
        }
        return headers;
    }

    @Override
    public int conflictStatus() {
        return 422;
    }

    static String stripGitSuffix(String segment) {
        return segment.endsWith(".git")
                ? segment.substring(0, segment.length() - 4)
                : segment;
    }
}
