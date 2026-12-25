package com.example.spike.security.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.security.api.PersonaModels;
import com.example.spike.security.api.PersonaModels.PersonaBinding;
import com.example.spike.security.api.PersonaModels.PersonaDiff;
import com.example.spike.security.api.PersonaModels.PersonaPreview;
import com.example.spike.security.api.PersonaModels.PersonaView;
import com.example.spike.security.api.PersonaModels.TestAsUserResult;
import com.example.spike.security.api.RbacException;
import com.example.spike.security.api.RbacModels.Decision;
import com.example.spike.security.api.RbacModels.Scope;

/**
 * Persona (P1): CRUD binding version hoá + preview/diff/
 * test-as-user chỉ đọc trên cùng engine quyết định RBAC.
 *
 * <p>An toàn (mẫu Keycloak impersonation): test-as-user không
 * tạo phiên/token, không ghi nghiệp vụ; persona giữ permission
 * admin mà người gọi không có thì bị từ chối 403 (chống leo
 * quyền qua persona admin); mọi lần preview/test/diff ghi audit
 * kèm actor thật. Group/role trong persona là giả định mô phỏng
 * và được ghi rõ {@code hypothetical} trong kết quả.
 */
@Service
public class PersonaService {

    private static final Logger LOG =
            LoggerFactory.getLogger(PersonaService.class);
    private static final Pattern PERSONA_KEY =
            Pattern.compile("[a-z][a-z0-9-]{0,63}");
    private static final Pattern SCOPE_TYPE =
            Pattern.compile("[a-z][a-zA-Z0-9-]{0,31}");
    private static final int MAX_ITEMS = 64;
    private static final int MAX_CONTEXT = 32;
    private static final int MAX_TEXT = 512;
    /** Hạn ngữ cảnh test-as-user (own-decision, chỉ hiển thị). */
    static final Duration TEST_WINDOW = Duration.ofMinutes(15);

    private final PersonaStore store;
    private final RbacRoleService rbac;
    private AuditTrail auditTrail;

    public PersonaService(PersonaStore store, RbacRoleService rbac) {
        this.store = store;
        this.rbac = rbac;
    }

    @Autowired(required = false)
    void setAuditTrail(AuditTrail auditTrail) {
        this.auditTrail = auditTrail;
    }

    private void audit(String tenantId, String actor, String action,
                       String personaKey, String outcome,
                       String detail) {
        if (auditTrail == null) {
            return;
        }
        try {
            auditTrail.record(AuditTrail.AuditEvent.user(tenantId,
                    AuditDefaults.AUTHORITY, action, actor, "persona",
                    personaKey, outcome, detail)
                    .withContext(AuditTrail.Context.of("security",
                            "hub/personas").withSensitive(true)));
        } catch (RuntimeException e) {
            LOG.warn("Persona audit failed tenant={} action={}",
                    tenantId, action, e);
        }
    }

    @Transactional(readOnly = true)
    public List<PersonaView> list(String tenantId) {
        return store.listLatest(tenantId);
    }

    @Transactional(readOnly = true)
    public PersonaView get(String tenantId, String personaKey) {
        return store.findLatest(tenantId, personaKey)
                .orElseThrow(RbacException::notFound);
    }

    @Transactional(readOnly = true)
    public List<PersonaView> versions(String tenantId,
                                      String personaKey) {
        List<PersonaView> versions =
                store.listVersions(tenantId, personaKey);
        if (versions.isEmpty()) {
            throw RbacException.notFound();
        }
        return versions;
    }

    /**
     * Ghi version mới. {@code expectedVersion} lệch bản mới nhất
     * thì 409 (chống lost-update); role nêu tên phải có bản
     * published trong tenant (không mô phỏng role ma/draft).
     */
    @Transactional
    public PersonaView save(String tenantId, String actor,
                            String personaKey,
                            PersonaBinding binding) {
        validateKey(personaKey);
        PersonaBinding normalized =
                normalize(tenantId, binding);
        int current = store.maxVersion(tenantId, personaKey);
        if (normalized.expectedVersion() != null
                && normalized.expectedVersion() != current) {
            throw RbacException.conflict(
                    "Persona đã đổi ở version " + current);
        }
        Instant now = Instant.now();
        PersonaView previous = current == 0 ? null
                : store.findLatest(tenantId, personaKey)
                        .orElse(null);
        PersonaBinding stored = new PersonaBinding(
                normalized.displayName(), normalized.description(),
                normalized.userId(), normalized.groups(),
                normalized.roleKeys(), normalized.scope(),
                normalized.context(), null);
        PersonaView view = new PersonaView(tenantId, personaKey,
                current + 1, hash(stored), stored,
                previous == null ? actor : previous.createdBy(),
                actor,
                previous == null ? now : previous.createdAt(), now);
        store.insert(view);
        audit(tenantId, actor, "persona.save", personaKey,
                AuditDefaults.SUCCESS,
                "version=" + view.version());
        return view;
    }

    @Transactional
    public void delete(String tenantId, String actor,
                       String personaKey) {
        validateKey(personaKey);
        if (!store.delete(tenantId, personaKey)) {
            throw RbacException.notFound();
        }
        audit(tenantId, actor, "persona.delete", personaKey,
                AuditDefaults.SUCCESS, "");
    }

    /** Xem trước ngữ cảnh persona (chỉ đọc, cấp đọc). */
    @Transactional(readOnly = true)
    public PersonaPreview preview(String tenantId, String actor,
                                  String personaKey,
                                  List<String> permissions) {
        PersonaView view = get(tenantId, personaKey);
        PersonaPreview preview = buildPreview(tenantId, actor, view,
                permissions);
        audit(tenantId, actor, "persona.preview", personaKey,
                AuditDefaults.SUCCESS,
                "permissions=" + preview.effectivePermissions()
                        .size());
        return preview;
    }

    /**
     * Thử như người dùng (cấp quản trị): như preview nhưng chặn
     * persona admin khi người gọi không giữ quyền admin tương
     * ứng, kèm hạn ngữ cảnh ngắn. Không cấp phiên/token.
     */
    @Transactional(readOnly = true)
    public TestAsUserResult testAsUser(String tenantId, String actor,
                                       Set<String> actorGroups,
                                       String personaKey,
                                       List<String> permissions) {
        PersonaView view = get(tenantId, personaKey);
        PersonaPreview preview = buildPreview(tenantId, actor, view,
                permissions);
        boolean adminPersona = preview.effectivePermissions()
                .stream().anyMatch(
                        PersonaModels.ADMIN_PERMISSIONS::contains);
        if (adminPersona && !actorIsAdmin(tenantId, actor,
                actorGroups)) {
            audit(tenantId, actor, "persona.test-as-user",
                    personaKey, AuditDefaults.DENIED,
                    "admin-persona-guard");
            throw RbacException.forbidden();
        }
        audit(tenantId, actor, "persona.test-as-user", personaKey,
                AuditDefaults.SUCCESS,
                "subject=" + preview.userId() + " groups="
                        + preview.groups() + " roles="
                        + preview.roleKeys());
        return new TestAsUserResult(preview,
                Instant.now().plus(TEST_WINDOW), adminPersona);
    }

    private boolean actorIsAdmin(String tenantId, String actor,
                                 Set<String> actorGroups) {
        if (actorGroups != null && (actorGroups.contains("admin")
                || actorGroups.contains("access-hub"))) {
            return true;
        }
        return rbac.decide(tenantId, actor, actorGroups,
                PersonaModels.ADMIN_PERMISSIONS.get(0),
                List.of(Scope.tenant())).allowed();
    }

    /** Diff hai persona, hoặc một persona ở hai version. */
    @Transactional(readOnly = true)
    public PersonaDiff diff(String tenantId, String actor,
                            String leftKey, Integer leftVersion,
                            String rightKey, Integer rightVersion) {
        PersonaView left = resolve(tenantId, leftKey, leftVersion);
        PersonaView right = resolve(tenantId, rightKey, rightVersion);
        PersonaPreview leftPreview =
                buildPreview(tenantId, actor, left, List.of());
        PersonaPreview rightPreview =
                buildPreview(tenantId, actor, right, List.of());
        Set<String> contextKeys = new TreeSet<>();
        contextKeys.addAll(left.binding().context().keySet());
        contextKeys.addAll(right.binding().context().keySet());
        List<String> contextChanged = contextKeys.stream()
                .filter(key -> !java.util.Objects.equals(
                        left.binding().context().get(key),
                        right.binding().context().get(key)))
                .toList();
        PersonaDiff diff = new PersonaDiff(left.personaKey(),
                left.version(), right.personaKey(), right.version(),
                minus(right.binding().groups(),
                        left.binding().groups()),
                minus(left.binding().groups(),
                        right.binding().groups()),
                minus(right.binding().roleKeys(),
                        left.binding().roleKeys()),
                minus(left.binding().roleKeys(),
                        right.binding().roleKeys()),
                minus(rightPreview.effectivePermissions(),
                        leftPreview.effectivePermissions()),
                minus(leftPreview.effectivePermissions(),
                        rightPreview.effectivePermissions()),
                !java.util.Objects.equals(left.binding().userId(),
                        right.binding().userId()),
                !java.util.Objects.equals(left.binding().scope(),
                        right.binding().scope()),
                contextChanged);
        audit(tenantId, actor, "persona.diff", leftKey,
                AuditDefaults.SUCCESS,
                "right=" + rightKey + " v" + right.version());
        return diff;
    }

    private PersonaView resolve(String tenantId, String key,
                                Integer version) {
        validateKey(key);
        if (version == null) {
            return get(tenantId, key);
        }
        return store.findVersion(tenantId, key, version)
                .orElseThrow(RbacException::notFound);
    }

    private PersonaPreview buildPreview(String tenantId, String actor,
                                        PersonaView view,
                                        List<String> permissions) {
        PersonaBinding binding = view.binding();
        List<Scope> scopePath = scopePath(binding.scope());
        Set<String> groups = new LinkedHashSet<>(binding.groups());
        List<String> effective = rbac.personaEffectivePermissions(
                tenantId, binding.userId(), groups,
                binding.roleKeys(), binding.scope(), scopePath);
        List<String> modules = effective.stream()
                .map(key -> key.split(":", -1)[0])
                .distinct().sorted().toList();
        List<Decision> decisions = new ArrayList<>();
        if (permissions != null) {
            for (String permission : permissions) {
                if (permission == null || permission.isBlank()) {
                    continue;
                }
                decisions.add(rbac.personaDecide(tenantId,
                        binding.userId(), groups, binding.roleKeys(),
                        binding.scope(), permission.trim(),
                        scopePath));
            }
        }
        return new PersonaPreview(tenantId, view.personaKey(),
                view.version(), actor, binding.userId(),
                binding.groups(), binding.roleKeys(), binding.scope(),
                binding.context(), effective, modules,
                List.copyOf(decisions), true, true, Instant.now());
    }

    /** Đường scope từ rộng tới hẹp: tenant rồi scope persona. */
    static List<Scope> scopePath(Scope scope) {
        if (scope == null || scope.tenantScope()) {
            return List.of(Scope.tenant());
        }
        return List.of(Scope.tenant(), scope);
    }

    private static List<String> minus(List<String> left,
                                      List<String> right) {
        Set<String> rightSet = new TreeSet<>(right);
        return left.stream().filter(item -> !rightSet.contains(item))
                .distinct().sorted().toList();
    }

    private void validateKey(String personaKey) {
        if (personaKey == null
                || !PERSONA_KEY.matcher(personaKey).matches()) {
            throw RbacException.invalid(
                    "personaKey phải dạng [a-z][a-z0-9-]{0,63}");
        }
    }

    private PersonaBinding normalize(String tenantId,
                                     PersonaBinding binding) {
        if (binding == null || binding.displayName() == null
                || binding.displayName().isBlank()
                || binding.displayName().length() > MAX_TEXT) {
            throw RbacException.invalid(
                    "displayName bắt buộc, tối đa " + MAX_TEXT);
        }
        String userId = trimToNull(binding.userId());
        List<String> groups = normalizeList(binding.groups(),
                "groups");
        List<String> roleKeys = normalizeList(binding.roleKeys(),
                "roleKeys");
        if (userId == null && groups.isEmpty()
                && roleKeys.isEmpty()) {
            throw RbacException.invalid(
                    "Persona cần ít nhất user, group hoặc role");
        }
        for (String roleKey : roleKeys) {
            if (!rbac.hasPublishedRole(tenantId, roleKey)) {
                throw RbacException.invalid(
                        "Role chưa publish hoặc không tồn tại: "
                                + roleKey);
            }
        }
        Scope scope = binding.scope() == null ? Scope.tenant()
                : binding.scope();
        if (scope.type() == null
                || !SCOPE_TYPE.matcher(scope.type()).matches()) {
            throw RbacException.invalid("scope.type không hợp lệ");
        }
        String scopeKey = scope.key() == null ? ""
                : scope.key().trim();
        if (scope.tenantScope() && !scopeKey.isEmpty()) {
            throw RbacException.invalid(
                    "Scope tenant không mang key");
        }
        if (!scope.tenantScope() && scopeKey.isEmpty()) {
            throw RbacException.invalid(
                    "Scope hẹp bắt buộc có key");
        }
        if (scopeKey.length() > MAX_TEXT) {
            throw RbacException.invalid("scope.key quá dài");
        }
        Map<String, String> context = new TreeMap<>();
        if (binding.context() != null) {
            if (binding.context().size() > MAX_CONTEXT) {
                throw RbacException.invalid(
                        "context tối đa " + MAX_CONTEXT + " mục");
            }
            binding.context().forEach((key, value) -> {
                if (key == null || key.isBlank()
                        || key.length() > 64 || value == null
                        || value.length() > MAX_TEXT) {
                    throw RbacException.invalid(
                            "context không hợp lệ");
                }
                context.put(key.trim(), value);
            });
        }
        String description = binding.description() == null ? ""
                : binding.description().trim();
        if (description.length() > MAX_TEXT) {
            throw RbacException.invalid("description quá dài");
        }
        return new PersonaBinding(binding.displayName().trim(),
                description, userId, groups, roleKeys,
                new Scope(scope.type(), scopeKey), context,
                binding.expectedVersion());
    }

    private List<String> normalizeList(List<String> values,
                                       String field) {
        if (values == null) {
            return List.of();
        }
        if (values.size() > MAX_ITEMS) {
            throw RbacException.invalid(
                    field + " tối đa " + MAX_ITEMS + " mục");
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String value : values) {
            if (value == null || value.isBlank()
                    || value.trim().length() > 255) {
                throw RbacException.invalid(field + " không hợp lệ");
            }
            normalized.add(value.trim());
        }
        return List.copyOf(normalized);
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null
                : value.trim();
    }

    private static String hash(PersonaBinding binding) {
        String canonical = binding.displayName() + "\n"
                + binding.description() + "\n" + binding.userId()
                + "\n" + binding.groups() + "\n"
                + binding.roleKeys() + "\n" + binding.scope()
                + "\n" + new TreeMap<>(binding.context());
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256")
                    .digest(canonical.getBytes(
                            StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
