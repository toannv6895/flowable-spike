package com.example.spike.allocation.application;

import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.example.spike.allocation.api.AllocationException;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.security.api.RbacAccess;
import com.example.spike.security.api.RbacModels;

/**
 * Cổng RBAC fail-closed cho allocation: allow khi RBAC decide cho
 * phép hoặc actor thuộc group {@code admin} legacy của tenant (cầu
 * nối như recordstore, vì role admin đã seed không tự nhận
 * permission mới; tenant mới nhận qua role hệ thống). RBAC lỗi =
 * deny phần RBAC, không mở lặng. Deny tường minh từ RBAC chặn cả
 * cầu nối admin khi quyết định mang hiệu lực deny có lý do deny —
 * phân biệt được qua reason của decision engine.
 */
@Component
class AllocationAccess {

    static final String ADMIN_GROUP = "admin";

    private final ObjectProvider<RbacAccess> rbac;

    AllocationAccess(ObjectProvider<RbacAccess> rbac) {
        this.rbac = rbac;
    }

    boolean isAdmin(ActorContext actor) {
        return actor.groups().contains(ADMIN_GROUP);
    }

    void require(ActorContext actor, String permission) {
        if (allowed(actor, permission)) {
            return;
        }
        throw AllocationException.forbidden();
    }

    boolean allowed(ActorContext actor, String permission) {
        RbacAccess access = rbac == null ? null : rbac.getIfAvailable();
        if (access != null) {
            try {
                RbacModels.Decision decision = access.decide(
                        actor.tenantId(), actor.userId(), actor.groups(),
                        permission, List.of());
                if (decision != null && decision.allowed()) {
                    return true;
                }
                if (decision != null && isExplicitDeny(decision)) {
                    return false;
                }
            } catch (RuntimeException e) {
                // RBAC lỗi: fail-closed phần RBAC, chỉ còn cầu nối
                // admin legacy xét ở dưới.
            }
        }
        return isAdmin(actor);
    }

    private static boolean isExplicitDeny(RbacModels.Decision decision) {
        return RbacModels.EFFECT_DENY.equals(decision.matchedEffect());
    }

    /** Chủ thể thấy tham chiếu gốc: chính chủ, cùng ownerGroup, admin. */
    boolean canSeeRef(ActorContext actor, String ownerId,
                      String ownerGroup) {
        return isAdmin(actor)
                || actor.userId().equals(ownerId)
                || (ownerGroup != null && !ownerGroup.isBlank()
                        && actor.groups().contains(ownerGroup));
    }
}
