package com.example.spike.ledger.application;

import java.util.List;

import org.springframework.stereotype.Component;

import com.example.spike.ledger.api.LedgerApi.Actor;
import com.example.spike.ledger.api.LedgerException;
import com.example.spike.security.api.RbacAccess;
import com.example.spike.security.api.RbacModels;

/**
 * Cổng quyền ledger, fail-closed: RBAC allow mở; RBAC deny tường
 * minh đóng kể cả operator legacy; group operator
 * {@code access-hub}/{@code admin} giữ đường vận hành hiện hành
 * khi chưa có grant/deny ledger (carry-over: seed role ledger rồi
 * bỏ fallback này). Thiếu actor đã bị chặn ở {@link Actor}.
 * Scope đường: tenant &gt; book:&lt;bookKey&gt;.
 */
@Component
public class LedgerAccessGate {

    private final RbacAccess rbac;

    public LedgerAccessGate(RbacAccess rbac) {
        this.rbac = rbac;
    }

    public void require(Actor actor, String bookKey, String permission) {
        if (!allowed(actor, bookKey, permission)) {
            throw LedgerException.forbidden();
        }
    }

    public boolean allowed(Actor actor, String bookKey, String permission) {
        RbacModels.Decision decision = null;
        if (rbac != null) {
            try {
                List<RbacModels.Scope> path = bookKey == null ? List.of()
                        : List.of(new RbacModels.Scope("book", bookKey));
                decision = rbac.decide(actor.tenantId(), actor.userId(),
                        actor.groups(), permission, path);
            } catch (RuntimeException ex) {
                // Lỗi cổng quyền = deny, không mở theo legacy.
                return false;
            }
        }
        if (decision != null && decision.allowed()) {
            return true;
        }
        if (decision != null
                && "DENY".equalsIgnoreCase(decision.matchedEffect())) {
            return false;
        }
        return actor.groups().contains("access-hub")
                || actor.groups().contains("admin");
    }
}
