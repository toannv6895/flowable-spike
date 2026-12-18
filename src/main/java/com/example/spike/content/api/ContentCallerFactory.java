package com.example.spike.content.api;

import com.example.spike.content.domain.ContentCaller;
import com.example.spike.form.application.FormAccessControl;
import org.springframework.stereotype.Component;

/** Builds the content caller from the shared identity headers. */
@Component
public class ContentCallerFactory {

    private final FormAccessControl accessControl;

    public ContentCallerFactory(FormAccessControl accessControl) {
        this.accessControl = accessControl;
    }

    public ContentCaller caller(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        return new ContentCaller(identity.effectiveTenant(), identity.userId(),
                identity.groups(), identity.isSystem());
    }
}
