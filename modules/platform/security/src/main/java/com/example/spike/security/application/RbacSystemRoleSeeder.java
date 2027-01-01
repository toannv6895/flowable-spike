package com.example.spike.security.application;

import java.time.Instant;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.example.spike.security.api.RbacException;
import com.example.spike.security.api.RbacModels;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.application.RbacStore.RoleRow;

/**
 * Seed role hệ thống + mapping group cũ cho một tenant, idempotent
 * và không phá tuỳ biến của admin (lát 2):
 *
 * <ul>
 *   <li>Role chưa tồn tại → tạo thẳng bản published v1 (hash đóng
 *       băng như publish thường), actor {@code system-seed}.</li>
 *   <li>Role đã có bất kỳ version nào (draft/published/retired do
 *       admin quản) → giữ nguyên định nghĩa, không ghi đè, không
 *       tự publish lại bản admin đã retire.</li>
 *   <li>Mapping group → role còn thiếu thì bổ sung; đã có thì
 *       thôi. Chạy lại bao nhiêu lần kết quả như một lần.</li>
 * </ul>
 *
 * Seed lười theo tenant ở lần chạm cổng đầu tiên (tenant động,
 * không liệt kê được lúc khởi động) và cache tenant đã seed trong
 * tiến trình; tenant mới/restart seed lại vẫn idempotent nhờ kiểm
 * tra tồn tại trước khi ghi + unique constraint ở DB.
 */
@Component
public class RbacSystemRoleSeeder {

    static final String SEED_ACTOR = "system-seed";
    private static final int MAX_TEXT = 512;

    /** Kết quả một lần seed (đếm phần thực sự tạo mới). */
    public record SeedOutcome(String tenantId, int rolesCreated,
                              int assignmentsCreated,
                              boolean alreadySeeded) {
    }

    private final RbacStore store;
    private final Set<String> seededTenants =
            ConcurrentHashMap.newKeySet();

    private PlatformTransactionManager transactionManager;

    /**
     * Commit phai nam trong khoa seed: cache seededTenants ghi
     * truoc commit cua @Transactional khien thread khac thay
     * tenant da seed nhung chua thay grant (403 race khi tenant
     * moi bi cham song song).
     */
    @Autowired(required = false)
    void setTransactionManager(
            PlatformTransactionManager transactionManager) {
        this.transactionManager = transactionManager;
    }

    private <T> T inSeedTransaction(
            java.util.function.Supplier<T> work) {
        if (transactionManager == null
                || TransactionSynchronizationManager
                        .isActualTransactionActive()) {
            return work.get();
        }
        return new TransactionTemplate(transactionManager)
                .execute(status -> work.get());
    }

    public RbacSystemRoleSeeder(RbacStore store) {
        this.store = store;
    }

    public synchronized SeedOutcome ensureSeeded(String tenantId) {
        String tenant = requireTenant(tenantId);
        if (seededTenants.contains(tenant)) {
            return new SeedOutcome(tenant, 0, 0, true);
        }
        return inSeedTransaction(() -> {
            SeedOutcome outcome = seed(tenant);
            seededTenants.add(tenant);
            return outcome;
        });
    }

    /**
     * Mapping {@code allowedGroups} của một định nghĩa dữ liệu:
     * group được khai nhận reader thu hẹp theo
     * {@code resourceType:<key>} — đọc đúng loại dữ liệu đó, không
     * mở bề mặt nào khác. Idempotent như seed hệ thống.
     */
    public synchronized SeedOutcome ensureAllowedGroupMapping(
            String tenantId, String group, String resourceTypeKey) {
        String tenant = requireTenant(tenantId);
        String subject = requireText(group, "group");
        String key = requireText(resourceTypeKey, "resourceType");
        return inSeedTransaction(() -> {
            SeedOutcome base = seed(tenant);
            seededTenants.add(tenant);
            int created = ensureAssignment(tenant,
                    RbacSystemRoles.READER, subject,
                    new Scope("resourceType", key));
            return new SeedOutcome(tenant, base.rolesCreated(),
                    base.assignmentsCreated() + created, false);
        });
    }

    private SeedOutcome seed(String tenant) {
        int rolesCreated = 0;
        Instant now = Instant.now();
        for (RbacSystemRoles.SystemRole role
                : RbacSystemRoles.roles()) {
            if (store.maxVersion(tenant, role.roleKey()) > 0) {
                continue;
            }
            store.insertRole(new RoleRow(tenant, role.roleKey(), 1,
                    RbacModels.STATUS_PUBLISHED,
                    RbacRoleService.contentHash(role.roleKey(),
                            role.definition()),
                    role.definition(), SEED_ACTOR, SEED_ACTOR,
                    SEED_ACTOR, now, now, now));
            rolesCreated++;
        }
        int assignmentsCreated = 0;
        for (RbacSystemRoles.GroupMapping mapping
                : RbacSystemRoles.groupMappings()) {
            assignmentsCreated += ensureAssignment(tenant,
                    mapping.roleKey(), mapping.group(),
                    mapping.scope());
        }
        return new SeedOutcome(tenant, rolesCreated,
                assignmentsCreated, false);
    }

    private int ensureAssignment(String tenant, String roleKey,
                                 String group, Scope scope) {
        boolean exists = store.listAssignments(tenant, roleKey)
                .stream().anyMatch(a ->
                        RbacModels.SUBJECT_GROUP.equals(a.subjectType())
                                && group.equals(a.subjectId())
                                && scope.equals(a.scope()));
        if (exists) {
            return 0;
        }
        // Gan group he thong: khong han, ly do seed (lat 2 B).
        store.insertAssignment(tenant, roleKey,
                RbacModels.SUBJECT_GROUP, group, scope, SEED_ACTOR,
                Instant.now(), null, "system-seed");
        return 1;
    }

    private static String requireTenant(String tenantId) {
        return requireText(tenantId, "tenantId");
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()
                || value.trim().length() > MAX_TEXT) {
            throw RbacException.invalid(field + " bắt buộc");
        }
        return value.trim();
    }
}
