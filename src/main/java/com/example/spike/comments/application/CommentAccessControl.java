package com.example.spike.comments.application;

import java.util.Set;

import com.example.spike.comments.api.CommentConstants;
import com.example.spike.comments.api.CommentException;
import com.example.spike.comments.api.ErrorCodes;
import org.springframework.stereotype.Component;
import com.example.spike.web.api.HeaderIdentity;

/**
 * Identity resolution for the Comments API from the same
 * X-User/X-Tenant/X-Groups headers the other modules use (OIDC
 * stand-in until real auth is integrated). Unlike read-only internal
 * APIs, comments are user-authored content, so this fails closed: no
 * declared user is 401, never an anonymous/system author. Tenant
 * defaults to the platform default tenant when the header is absent,
 * matching the other modules; every query is then scoped to it.
 */
@Component
public class CommentAccessControl {

    public record Identity(String userId, String tenantId,
                           Set<String> groups) {

        public String effectiveTenant() {
            return tenantId == null || tenantId.isBlank()
                    ? CommentConstants.DEFAULT_TENANT : tenantId;
        }

        public boolean isAdmin() {
            return groups.contains(CommentConstants.ADMIN_GROUP);
        }
    }

    public Identity identity(String user, String tenant, String groupsHeader) {
        if (user == null || user.isBlank()) {
            throw new CommentException(ErrorCodes.UNAUTHENTICATED, 401,
                    "A user identity is required");
        }
        HeaderIdentity parsed = HeaderIdentity.parse(user, tenant,
                groupsHeader, HeaderIdentity.Policy.COMMENT);
        return new Identity(parsed.userId(), parsed.tenantId(),
                parsed.groups());
    }
}
