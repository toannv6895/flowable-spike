package com.example.spike.ledger.http;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.ledger.api.LedgerApi.Actor;
import com.example.spike.ledger.api.LedgerException;

/**
 * Dựng actor từ danh tính đã xác thực, fail-closed như
 * recordstore ActorFactory: principal có mặt thì thắng header,
 * header lệch principal bị từ chối, groups header bị bỏ qua khi
 * có principal, thiếu user/tenant là 403 (không thành hệ thống).
 */
@Component
class LedgerActorFactory {

    private final CurrentUserContext userContext;

    LedgerActorFactory(CurrentUserContext userContext) {
        this.userContext = userContext;
    }

    Actor actor(String userHeader, String tenantHeader,
                String groupsHeader) {
        CurrentUserContext.Principal principal = userContext.get();
        String user = blankToNull(userHeader);
        String tenant = blankToNull(tenantHeader);
        Set<String> groups = parseGroups(groupsHeader);
        if (principal != null) {
            String principalUser = blankToNull(principal.userId());
            String principalTenant = blankToNull(principal.tenantId());
            if (principalUser != null && user != null
                    && !principalUser.equals(user)) {
                throw LedgerException.forbidden();
            }
            if (principalTenant != null && tenant != null
                    && !principalTenant.equals(tenant)) {
                throw LedgerException.forbidden();
            }
            user = principalUser != null ? principalUser : user;
            tenant = principalTenant != null ? principalTenant : tenant;
            groups = principal.groups() == null ? Set.of()
                    : principal.groups();
        }
        if (user == null || tenant == null) {
            throw LedgerException.forbidden();
        }
        return new Actor(tenant, user, groups);
    }

    private static Set<String> parseGroups(String header) {
        if (header == null || header.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(header.split(",")).map(String::trim)
                .filter(g -> !g.isEmpty()).collect(Collectors.toSet());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
