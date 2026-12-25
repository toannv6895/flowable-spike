package com.example.spike.security.http;

import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.security.api.PersonaModels.PersonaBinding;
import com.example.spike.security.api.PersonaModels.PersonaDiff;
import com.example.spike.security.api.PersonaModels.PersonaPreview;
import com.example.spike.security.api.PersonaModels.PersonaView;
import com.example.spike.security.api.PersonaModels.TestAsUserResult;
import com.example.spike.security.api.RbacException;
import com.example.spike.security.application.PersonaService;
import com.example.spike.web.api.HeaderIdentity;

/**
 * API persona (P1) dưới {@code /api/rbac/personas}: cùng cổng
 * quản trị vai trò với {@link RbacController} (dùng lại đúng
 * requireAdmin/requireReader, không chép gate). Đọc/preview/diff
 * cấp đọc; ghi/xoá/test-as-user cấp quản trị. Tenant luôn từ
 * danh tính; persona tenant khác 404 như không tồn tại.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class PersonaController {

    private final PersonaService service;
    private final RbacController gate;

    public PersonaController(PersonaService service,
                             RbacController gate) {
        this.service = service;
        this.gate = gate;
    }

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(
            ignoreUnknown = true)
    public record PreviewRequest(List<String> permissions) {
    }

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(
            ignoreUnknown = true)
    public record DiffRequest(String leftKey, Integer leftVersion,
                              String rightKey,
                              Integer rightVersion) {
    }

    @GetMapping(ApiPaths.PERSONAS)
    public List<PersonaView> list(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.list(
                gate.requireReader(user, tenant, groups).tenantId());
    }

    @GetMapping(ApiPaths.PERSONA)
    public PersonaView get(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String personaKey) {
        return service.get(
                gate.requireReader(user, tenant, groups).tenantId(),
                personaKey);
    }

    @GetMapping(ApiPaths.PERSONA_VERSIONS)
    public List<PersonaView> versions(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String personaKey) {
        return service.versions(
                gate.requireReader(user, tenant, groups).tenantId(),
                personaKey);
    }

    @PutMapping(ApiPaths.PERSONA)
    public PersonaView save(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String personaKey,
            @RequestBody(required = false) PersonaBinding binding) {
        HeaderIdentity identity =
                gate.requireAdmin(user, tenant, groups);
        return service.save(identity.tenantId(), identity.userId(),
                personaKey, binding);
    }

    @DeleteMapping(ApiPaths.PERSONA)
    public void delete(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String personaKey) {
        HeaderIdentity identity =
                gate.requireAdmin(user, tenant, groups);
        service.delete(identity.tenantId(), identity.userId(),
                personaKey);
    }

    @PostMapping(ApiPaths.PERSONA_PREVIEW)
    public PersonaPreview preview(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String personaKey,
            @RequestBody(required = false) PreviewRequest body) {
        HeaderIdentity identity =
                gate.requireReader(user, tenant, groups);
        return service.preview(identity.tenantId(),
                identity.userId(), personaKey,
                body == null ? List.of() : body.permissions());
    }

    @PostMapping(ApiPaths.PERSONA_TEST_AS_USER)
    public TestAsUserResult testAsUser(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String personaKey,
            @RequestBody(required = false) PreviewRequest body) {
        HeaderIdentity identity =
                gate.requireAdmin(user, tenant, groups);
        return service.testAsUser(identity.tenantId(),
                identity.userId(), identity.groups(), personaKey,
                body == null ? List.of() : body.permissions());
    }

    @PostMapping(ApiPaths.PERSONA_DIFF)
    public PersonaDiff diff(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) DiffRequest body) {
        HeaderIdentity identity =
                gate.requireReader(user, tenant, groups);
        if (body == null || body.leftKey() == null
                || body.rightKey() == null) {
            throw RbacException.invalid(
                    "leftKey và rightKey bắt buộc");
        }
        return service.diff(identity.tenantId(), identity.userId(),
                body.leftKey(), body.leftVersion(), body.rightKey(),
                body.rightVersion());
    }

    @ExceptionHandler(RbacException.class)
    public ResponseEntity<Map<String, String>> handle(
            RbacException e) {
        return ResponseEntity.status(e.getStatus()).body(Map.of(
                "errorCode", e.getErrorCode(),
                "message", e.getMessage() == null ? ""
                        : e.getMessage()));
    }
}
