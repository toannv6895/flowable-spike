package com.example.spike.recordstore.http;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.ProjectionApi;

/**
 * Bề mặt HTTP lớp chiếu {@code /api/records/projection/**}. Đáp ứng
 * chỉ dùng ngôn ngữ nghiệp vụ (cập nhật tới, tồn đọng, suy giảm) —
 * tên công nghệ chiếu không lộ ra giao diện.
 */
@RestController
@RequestMapping(ApiPaths.BASE + "/projection")
public class ProjectionController {

    private final ProjectionApi projection;
    private final ActorFactory actors;

    public ProjectionController(ProjectionApi projection,
                                ActorFactory actors) {
        this.projection = projection;
        this.actors = actors;
    }

    public record SearchRequest(String text, List<String> typeKeys,
                                String status,
                                Map<String, String> fieldEquals,
                                Boolean includeDeleted, Integer page,
                                Integer size) {
    }

    public record SkipFailureRequest(String eventId) {
    }

    @PostMapping("/search")
    public ProjectionApi.SearchResult search(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) SearchRequest request) {
        ActorContext actor = actors.actor(user, tenant, groups);
        SearchRequest body = request == null
                ? new SearchRequest(null, null, null, null, null, null,
                        null)
                : request;
        return projection.search(actor, new ProjectionApi.SearchQuery(
                body.text(), body.typeKeys(), body.status(),
                body.fieldEquals(),
                Boolean.TRUE.equals(body.includeDeleted()),
                body.page() == null ? 0 : body.page(),
                body.size() == null ? 20 : body.size()));
    }

    @GetMapping("/history")
    public ProjectionApi.HistoryResult history(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestParam String typeKey,
            @RequestParam UUID recordId,
            @RequestParam(required = false) Integer limit) {
        return projection.history(actors.actor(user, tenant, groups),
                typeKey, recordId, limit == null ? 100 : limit);
    }

    @GetMapping("/admin/status")
    public ProjectionApi.Status status(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return projection.status(actors.actor(user, tenant, groups));
    }

    @PostMapping("/admin/rebuild")
    public ProjectionApi.AdminResult rebuild(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return projection.rebuild(actors.actor(user, tenant, groups));
    }

    @PostMapping("/admin/desensitize")
    public ProjectionApi.AdminResult desensitize(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return projection.desensitize(actors.actor(user, tenant, groups));
    }

    @PostMapping("/admin/skip-failure")
    public ProjectionApi.AdminResult skipFailure(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody SkipFailureRequest request) {
        return projection.skipFailure(actors.actor(user, tenant, groups),
                request == null ? null : request.eventId());
    }
}
