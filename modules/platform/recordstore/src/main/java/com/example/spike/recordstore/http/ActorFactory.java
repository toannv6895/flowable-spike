package com.example.spike.recordstore.http;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.recordstore.api.ActorContext;

/**
 * Dựng {@link ActorContext} từ danh tính đã xác thực. Principal rỗng
 * (không user hoặc không tenant) là 403 — core mới không kế thừa
 * hành vi "unset = system bypass" của {@link CurrentUserContext}
 * (cổng E4, lỗ identity rỗng-thành-hệ-thống là P0).
 *
 * <p>Nguồn danh tính: principal trong {@link CurrentUserContext}
 * nếu lớp bảo mật đã đặt; nếu không, header {@code X-User}/
 * {@code X-Tenant}/{@code X-Groups} (dev-header hoặc header do OIDC
 * bridge đặt). Hai nguồn cùng có mà lệch user/tenant thì 403, không
 * chọn nguồn tiện hơn.
 */
@Component
class ActorFactory {

    static final String FORBIDDEN = "RECORD_FORBIDDEN";

    private final CurrentUserContext userContext;

    ActorFactory(CurrentUserContext userContext) {
        this.userContext = userContext;
    }

    ActorContext actor(String userHeader, String tenantHeader,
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
                throw forbidden();
            }
            if (principalTenant != null && tenant != null
                    && !principalTenant.equals(tenant)) {
                throw forbidden();
            }
            user = principalUser != null ? principalUser : user;
            tenant = principalTenant != null ? principalTenant : tenant;
            // Principal có mặt thì header groups bị bỏ qua hoàn toàn:
            // không cho header tự gắn nhóm vượt danh tính đã xác thực.
            groups = principal.groups() == null ? Set.of()
                    : principal.groups();
        }
        if (user == null || tenant == null) {
            throw forbidden();
        }
        return new ActorContext(tenant, user, groups,
                ActorContext.Source.API);
    }

    static RecordHttpException forbidden() {
        return new RecordHttpException(FORBIDDEN, 403,
                "Thiếu danh tính người dùng hoặc tenant");
    }

    private static Set<String> parseGroups(String header) {
        if (header == null || header.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(header.split(","))
                .map(String::trim)
                .filter(g -> !g.isEmpty())
                .collect(Collectors.toSet());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
