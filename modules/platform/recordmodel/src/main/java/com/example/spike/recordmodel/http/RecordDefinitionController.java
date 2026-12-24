package com.example.spike.recordmodel.http;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.recordmodel.api.DirtyDataAnalyzer;
import com.example.spike.recordmodel.api.DirtyDataReport;
import com.example.spike.recordmodel.api.ErrorCodes;
import com.example.spike.recordmodel.api.LegacyInstanceSample;
import com.example.spike.recordmodel.api.RecordModelException;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.application.RecordDefinitionServiceImpl;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API định nghĩa loại bản ghi (lát C). Danh tính: principal đã xác
 * thực trong {@link CurrentUserContext} là nguồn duy nhất ngoài
 * profile dev; header X-User/X-Tenant/X-Groups chỉ là dev-header
 * (F-G5-01, gd5-design.md §6) — đặt X-Groups:admin không thành
 * admin khi đã có principal, header lệch principal là 403. Principal
 * rỗng/thiếu tenant bị từ chối 403, không "unset = system bypass".
 * Quyền mức loại: {@code allowedGroups} rỗng = chỉ admin tenant;
 * ngoài quyền trả 404 thống nhất như không tồn tại, định nghĩa cũng
 * là dữ liệu. Quyền thiết kế tách quyền dữ liệu (F-G5-03): publish
 * và đổi cờ an toàn của trường/allowedGroups/callerGroups chỉ
 * admin/designer; thành viên allowedGroups chỉ sửa draft thường.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class RecordDefinitionController {

    /** Nhóm admin tenant theo quy ước quyền quản trị hiện có. */
    static final String ADMIN_GROUP = "admin";
    /** Nhóm quyền thiết kế (F-G5-03), tách khỏi quyền dữ liệu. */
    static final String DESIGNER_GROUP = "designer";
    static final int MAX_DIRTY_SAMPLES = 10_000;

    private final RecordDefinitionServiceImpl service;
    private final DirtyDataAnalyzer dirtyDataAnalyzer;
    private final CurrentUserContext userContext;
    private final Environment environment;

    public RecordDefinitionController(RecordDefinitionServiceImpl service,
                                      DirtyDataAnalyzer dirtyDataAnalyzer,
                                      CurrentUserContext userContext,
                                      Environment environment) {
        this.service = service;
        this.dirtyDataAnalyzer = dirtyDataAnalyzer;
        this.userContext = userContext;
        this.environment = environment;
    }

    private record Identity(String userId, String tenantId, Set<String> groups) {
        boolean isAdmin() {
            return groups.contains(ADMIN_GROUP);
        }

        boolean isDesigner() {
            return isAdmin() || groups.contains(DESIGNER_GROUP);
        }
    }

    /** Thân yêu cầu đếm bẩn P5.1 trên mẫu dữ liệu cũ đã xuất ra. */
    public record DirtyCheckRequest(List<LegacyInstanceSample> samples,
                                    Map<String, Set<String>> knownReferenceIds) {
    }

    @GetMapping
    public List<RecordTypeDefinition> list(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        Identity identity = requireIdentity(user, tenant, groups);
        return service.listCurrent(identity.tenantId()).stream()
                .filter(definition -> canAccess(identity, definition))
                .toList();
    }

    @PostMapping
    public ResponseEntity<RecordTypeDefinition> createDraft(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody RecordTypeDefinition definition) {
        Identity identity = requireIdentity(user, tenant, groups);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(saveDraft(identity, definition));
    }

    @PutMapping(ApiPaths.DEFINITION)
    public RecordTypeDefinition updateDraft(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody RecordTypeDefinition definition) {
        Identity identity = requireIdentity(user, tenant, groups);
        if (definition == null || !key.equals(definition.typeKey())) {
            throw new RecordModelException(ErrorCodes.DEFINITION_INVALID, 400,
                    "typeKey trong nội dung phải khớp đường dẫn");
        }
        return saveDraft(identity, definition);
    }

    /** Draft nếu có, không thì bản published hiện hành (status phân biệt). */
    @GetMapping(ApiPaths.DEFINITION)
    public RecordTypeDefinition get(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        Identity identity = requireIdentity(user, tenant, groups);
        RecordTypeDefinition definition = requireVisible(identity, key);
        requireAccess(identity, definition);
        return definition;
    }

    @PostMapping(ApiPaths.VALIDATE)
    public RecordDefinitionServiceImpl.ValidationResult validate(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        Identity identity = requireIdentity(user, tenant, groups);
        requireAccess(identity, requireVisible(identity, key));
        return service.validateDetailed(identity.tenantId(), key);
    }

    @PostMapping(ApiPaths.PUBLISH)
    public RecordTypeDefinition publish(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        Identity identity = requireIdentity(user, tenant, groups);
        requireAccess(identity, requireVisible(identity, key));
        if (!identity.isDesigner()) {
            throw new RecordModelException(ErrorCodes.DEFINITION_FORBIDDEN, 403,
                    "Chỉ admin/designer publish được định nghĩa");
        }
        return service.publish(identity.tenantId(), identity.userId(), key);
    }

    @GetMapping(ApiPaths.VERSIONS)
    public List<RecordTypeDefinition> versions(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        Identity identity = requireIdentity(user, tenant, groups);
        requireAccess(identity, requireVisible(identity, key));
        return service.versions(identity.tenantId(), key);
    }

    /**
     * Đếm bẩn dữ liệu cũ so với định nghĩa hiện hành (draft ưu tiên để
     * kiểm trước publish, vd thêm unique lên dữ liệu trùng).
     */
    @PostMapping(ApiPaths.DIRTY_CHECK)
    public DirtyDataReport dirtyCheck(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody DirtyCheckRequest request) {
        Identity identity = requireIdentity(user, tenant, groups);
        RecordTypeDefinition definition = requireVisible(identity, key);
        requireAccess(identity, definition);
        List<LegacyInstanceSample> samples =
                request == null || request.samples() == null
                        ? List.of() : request.samples();
        if (samples.size() > MAX_DIRTY_SAMPLES) {
            throw new RecordModelException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Mẫu đếm bẩn tối đa " + MAX_DIRTY_SAMPLES
                            + " bản ghi mỗi lần, nhận " + samples.size()
                            + ": chia lô theo tenant/loại");
        }
        return dirtyDataAnalyzer.analyze(definition,
                service.resolveDictionary(definition), samples,
                request == null ? Map.of() : request.knownReferenceIds());
    }

    private RecordTypeDefinition saveDraft(Identity identity,
                                           RecordTypeDefinition definition) {
        if (definition == null || definition.typeKey() == null
                || definition.typeKey().isBlank()) {
            throw new RecordModelException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Định nghĩa draft phải có typeKey");
        }
        Optional<RecordTypeDefinition> existing = service
                .draft(identity.tenantId(), definition.typeKey())
                .or(() -> service.published(identity.tenantId(), definition.typeKey()));
        if (existing.isPresent()) {
            requireAccess(identity, existing.get());
            boolean groupsChanged = !Set.copyOf(existing.get().safeAllowedGroups())
                    .equals(Set.copyOf(definition.safeAllowedGroups()));
            if (groupsChanged && !identity.isAdmin()) {
                throw new RecordModelException(ErrorCodes.DEFINITION_FORBIDDEN, 403,
                        "Chỉ admin tenant đổi được allowedGroups của loại đã tồn tại");
            }
            if (!identity.isDesigner()
                    && securityFlagsChanged(existing.get(), definition)) {
                throw new RecordModelException(ErrorCodes.DEFINITION_FORBIDDEN, 403,
                        "Chỉ admin/designer đổi được cờ sensitive/projectable/"
                                + "searchable/aggregatable/unique/indexed "
                                + "và callerGroups");
            }
        } else if (!canAccess(identity, definition)) {
            // Loại mới: người tạo phải là admin hoặc thuộc nhóm được khai,
            // allowedGroups rỗng nghĩa là chỉ admin tạo được (fail-closed).
            throw new RecordModelException(ErrorCodes.DEFINITION_FORBIDDEN, 403,
                    "Người tạo phải là admin tenant hoặc thuộc allowedGroups đã khai");
        }
        return service.saveDraft(identity.tenantId(), identity.userId(), definition);
    }

    private RecordTypeDefinition requireVisible(Identity identity, String key) {
        return service.draft(identity.tenantId(), key)
                .or(() -> service.published(identity.tenantId(), key))
                .orElseThrow(() -> notFound(key));
    }

    private boolean canAccess(Identity identity, RecordTypeDefinition definition) {
        if (identity.isAdmin()) {
            return true;
        }
        List<String> allowed = definition.safeAllowedGroups();
        return !allowed.isEmpty()
                && allowed.stream().anyMatch(identity.groups()::contains);
    }

    /** Ngoài quyền = 404 thống nhất, không phân biệt tồn tại hay không. */
    private void requireAccess(Identity identity, RecordTypeDefinition definition) {
        if (!canAccess(identity, definition)) {
            throw notFound(definition.typeKey());
        }
    }

    private RecordModelException notFound(String key) {
        return new RecordModelException(ErrorCodes.DEFINITION_NOT_FOUND, 404,
                "Không tìm thấy định nghĩa loại " + key + " trong tenant này");
    }

    /**
     * F-G5-01: principal đã xác thực thắng tuyệt đối (header groups
     * bị bỏ qua, header user/tenant lệch là 403 như ActorFactory);
     * không principal thì header chỉ nhận ở profile dev.
     */
    private Identity requireIdentity(String user, String tenant, String groups) {
        CurrentUserContext.Principal principal = userContext.get();
        if (principal != null) {
            String principalUser = blankToNull(principal.userId());
            String principalTenant = blankToNull(principal.tenantId());
            if (principalUser == null || principalTenant == null
                    || (blankToNull(user) != null
                            && !principalUser.equals(user.trim()))
                    || (blankToNull(tenant) != null
                            && !principalTenant.equals(tenant.trim()))) {
                throw forbiddenIdentity();
            }
            return new Identity(principalUser, principalTenant,
                    principal.groups() == null ? Set.of()
                            : principal.groups());
        }
        if (!environment.acceptsProfiles(Profiles.of("dev"))) {
            throw forbiddenIdentity();
        }
        if (user == null || user.isBlank() || tenant == null || tenant.isBlank()) {
            throw forbiddenIdentity();
        }
        Set<String> parsed = groups == null || groups.isBlank()
                ? Set.of()
                : Arrays.stream(groups.split(","))
                        .map(String::trim)
                        .filter(group -> !group.isEmpty())
                        .collect(Collectors.toUnmodifiableSet());
        return new Identity(user.trim(), tenant.trim(), parsed);
    }

    private RecordModelException forbiddenIdentity() {
        return new RecordModelException(ErrorCodes.DEFINITION_FORBIDDEN, 403,
                "Thiếu danh tính đã xác thực hoặc tenant: yêu cầu bị từ chối");
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** Cờ an toàn của trường + callerGroups có đổi so với bản hiện có. */
    private boolean securityFlagsChanged(RecordTypeDefinition existing,
                                         RecordTypeDefinition draft) {
        Map<String, com.example.spike.recordmodel.api.FieldDef> before =
                new java.util.HashMap<>();
        existing.safeFields().forEach(field -> before.put(field.name(), field));
        for (var field : draft.safeFields()) {
            var old = before.remove(field.name());
            if (old == null) {
                // Trường mới mang cờ nhạy cảm/chiếu cũng là quyết
                // định an toàn, không để thành viên thường tự khai.
                if (field.sensitive() || field.projectable()) {
                    return true;
                }
                continue;
            }
            if (old.sensitive() != field.sensitive()
                    || old.projectable() != field.projectable()
                    || old.searchable() != field.searchable()
                    || old.aggregatable() != field.aggregatable()
                    || old.unique() != field.unique()
                    || old.indexed() != field.indexed()) {
                return true;
            }
        }
        Map<String, Set<String>> callerBefore = new java.util.HashMap<>();
        existing.safeTransitions().forEach(t ->
                callerBefore.put(t.name(), Set.copyOf(t.safeCallerGroups())));
        for (var transition : draft.safeTransitions()) {
            Set<String> old = callerBefore.remove(transition.name());
            if (old == null
                    ? !transition.safeCallerGroups().isEmpty()
                    : !old.equals(Set.copyOf(transition.safeCallerGroups()))) {
                return true;
            }
        }
        return !callerBefore.isEmpty()
                && callerBefore.values().stream()
                        .anyMatch(groups -> !groups.isEmpty());
    }
}
