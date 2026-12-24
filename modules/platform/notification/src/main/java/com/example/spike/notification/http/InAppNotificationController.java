package com.example.spike.notification.http;

import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.notification.api.InAppNotifications;
import com.example.spike.notification.application.NotificationAccessControl;

/** Hộp thư thông báo nội bộ của chính người gọi. */
@RestController
public class InAppNotificationController {

    private final InAppNotifications inbox;
    private final NotificationAccessControl accessControl;

    public InAppNotificationController(InAppNotifications inbox,
            NotificationAccessControl accessControl) {
        this.inbox = inbox;
        this.accessControl = accessControl;
    }

    @GetMapping(ApiPaths.INBOX)
    public Map<String, Object> inbox(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestParam(required = false, defaultValue = "50")
            int limit) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireDeclaredUser(identity);
        List<InAppNotifications.Notice> items = inbox.inbox(
                identity.effectiveTenant(), identity.userId(), limit);
        return Map.of("items", items, "unreadCount",
                inbox.unreadCount(identity.effectiveTenant(),
                        identity.userId()));
    }

    @PostMapping(ApiPaths.INBOX_READ)
    public Map<String, Object> markRead(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String id) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireDeclaredUser(identity);
        boolean read = inbox.markRead(identity.effectiveTenant(),
                identity.userId(), id);
        return Map.of("read", read, "unreadCount",
                inbox.unreadCount(identity.effectiveTenant(),
                        identity.userId()));
    }
}
