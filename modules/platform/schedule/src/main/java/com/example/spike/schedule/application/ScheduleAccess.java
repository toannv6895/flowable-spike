package com.example.spike.schedule.application;

import java.util.List;
import java.util.Set;

import com.example.spike.schedule.api.ScheduleException;
import com.example.spike.security.api.RbacAccess;
import com.example.spike.security.api.RbacModels.Scope;
import org.springframework.stereotype.Component;

/**
 * Cổng RBAC fail-closed của schedule: không user = 401 (controller),
 * decide deny / lỗi registry = 403. Không đường bypass legacy.
 */
@Component
public class ScheduleAccess {

    private final RbacAccess rbac;

    public ScheduleAccess(RbacAccess rbac) {
        this.rbac = rbac;
    }

    public void require(String tenant, String user, Set<String> groups,
            String permission) {
        boolean allowed;
        try {
            rbac.ensureSeeded(tenant);
            allowed = rbac.decide(tenant, user, groups, permission,
                    List.of(Scope.tenant())).allowed();
        } catch (RuntimeException e) {
            allowed = false;
        }
        if (!allowed) {
            throw ScheduleException.forbidden();
        }
    }
}
