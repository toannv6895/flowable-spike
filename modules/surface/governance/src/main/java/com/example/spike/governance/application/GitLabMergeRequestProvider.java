package com.example.spike.governance.application;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * GitLab dialect (docs: Merge requests API): API lives on the
 * git host itself at {@code https://<host>[:port]/api/v4}
 * (gitlab.com and self-managed alike), the project is the
 * URL-encoded full path so nested groups
 * ({@code group/sub/project}) work, the item number is the
 * project-scoped {@code iid}, state {@code opened} maps to the
 * shared {@code open} and {@code merged}/{@code closed} to
 * {@code closed} (with {@code merged:true} distinguishing).
 * Draft has no boolean on create: GitLab derives it from a
 * {@code Draft:} title prefix, applied here only when absent.
 * Auth is {@code Authorization: Bearer}, accepted for personal,
 * project and OAuth tokens alike. A relative-URL-root
 * self-managed install is not guessed: its remote path would
 * not be the project path, so it stays carry-over.
 */
final class GitLabMergeRequestProvider
        implements GitPullRequestProvider {

    static final String ID = "GITLAB";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String noun() {
        return "Merge request";
    }

    @Override
    public RepoRef repoRef(
            GovernanceService.ValidatedRemote validated) {
        URI uri = URI.create(validated.remote());
        String path = uri.getPath() == null ? "" : uri.getPath();
        if (path.contains("%")) {
            throw GitPullRequestProvider.invalid(
                    "git remote path must be "
                            + "/<group>/.../<project> for merge "
                            + "requests");
        }
        String[] raw = path.split("/", -1);
        List<String> segments = new ArrayList<>();
        for (int i = 1; i < raw.length; i++) {
            segments.add(raw[i]);
        }
        if (segments.size() < 2) {
            throw GitPullRequestProvider.invalid(
                    "git remote path must be "
                            + "/<group>/.../<project> for merge "
                            + "requests");
        }
        int last = segments.size() - 1;
        segments.set(last, GitHubPullRequestProvider
                .stripGitSuffix(segments.get(last)));
        for (String segment : segments) {
            if (!segment.matches(
                    "[A-Za-z0-9][A-Za-z0-9._-]*")
                    || segment.contains("..")) {
                throw GitPullRequestProvider.invalid(
                        "git remote group/project is not a "
                                + "valid GitLab coordinate");
            }
        }
        String project = GitPullRequestProvider.query(
                String.join("/", segments));
        return new RepoRef(project,
                GitPullRequestProvider.authority(validated)
                        + "/api/v4",
                validated.host(), validated.port());
    }

    private String mergeRequests(RepoRef repo) {
        return "/projects/" + repo.apiProject()
                + "/merge_requests";
    }

    @Override
    public String listPath(RepoRef repo, String state, int cap) {
        // GitLab "closed" excludes merged; the shared contract
        // lists merged under closed, so ask for all and let the
        // service filter (see acceptsState).
        String gitlabState = switch (state) {
            case "open" -> "opened";
            case "closed" -> "all";
            default -> "all";
        };
        return mergeRequests(repo) + "?state=" + gitlabState
                + "&per_page=" + cap
                + "&order_by=created_at&sort=desc";
    }

    @Override
    public String getPath(RepoRef repo, int number) {
        return mergeRequests(repo) + "/" + number;
    }

    @Override
    public String findOpenPath(RepoRef repo, String head,
                               String base, int cap) {
        return mergeRequests(repo) + "?state=opened"
                + "&source_branch="
                + GitPullRequestProvider.query(head)
                + "&target_branch="
                + GitPullRequestProvider.query(base)
                + "&per_page=" + cap;
    }

    @Override
    public String createPath(RepoRef repo) {
        return mergeRequests(repo);
    }

    @Override
    public ObjectNode createPayload(ObjectMapper mapper,
                                    String title, String body,
                                    String head, String base,
                                    boolean draft) {
        ObjectNode payload = mapper.createObjectNode();
        payload.put("source_branch", head);
        payload.put("target_branch", base);
        payload.put("title", draftTitle(title, draft));
        if (body != null) {
            payload.put("description", body);
        }
        return payload;
    }

    static String draftTitle(String title, boolean draft) {
        if (!draft) {
            return title;
        }
        String lower = title.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("draft:") || lower.startsWith("wip:")
                || lower.startsWith("[draft]")
                || lower.startsWith("[wip]")) {
            return title;
        }
        return "Draft: " + title;
    }

    @Override
    public Map<String, Object> item(JsonNode pr) {
        Map<String, Object> view =
                GitPullRequestProvider.baseItem(ID);
        String state = pr.path("state").asText(null);
        view.put("number", pr.path("iid").asInt());
        view.put("title", pr.path("title").asText(null));
        view.put("state", "opened".equals(state) ? "open"
                : state == null ? null : "closed");
        view.put("merged", "merged".equals(state));
        view.put("draft", pr.path("draft").asBoolean(
                pr.path("work_in_progress").asBoolean(false)));
        view.put("headBranch",
                pr.path("source_branch").asText(null));
        view.put("baseBranch",
                pr.path("target_branch").asText(null));
        view.put("headSha", pr.path("sha").asText(null));
        view.put("url", pr.path("web_url").asText(null));
        view.put("createdAt",
                pr.path("created_at").asText(null));
        view.put("updatedAt",
                pr.path("updated_at").asText(null));
        return view;
    }

    @Override
    public boolean matchesOpen(JsonNode pr, String head,
                               String base) {
        return "opened".equals(pr.path("state").asText())
                && head.equals(pr.path("source_branch").asText())
                && base.equals(pr.path("target_branch").asText());
    }

    @Override
    public boolean acceptsListState(JsonNode pr, String state) {
        String gitlabState = pr.path("state").asText();
        return switch (state) {
            case "open" -> "opened".equals(gitlabState);
            case "closed" -> "closed".equals(gitlabState)
                    || "merged".equals(gitlabState);
            default -> true;
        };
    }

    @Override
    public Map<String, String> headers(String token,
                                       boolean hasBody) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization", "Bearer " + token);
        headers.put("Accept", "application/json");
        headers.put("User-Agent", "flowable-governance");
        if (hasBody) {
            headers.put("Content-Type", "application/json");
        }
        return headers;
    }

    @Override
    public int conflictStatus() {
        return 409;
    }
}
