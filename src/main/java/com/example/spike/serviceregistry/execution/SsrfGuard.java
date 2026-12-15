package com.example.spike.serviceregistry.execution;

import java.net.URI;
import java.util.List;

import com.example.spike.serviceregistry.domain.ErrorCodes;
import com.example.spike.serviceregistry.domain.PropertyKeys;
import com.example.spike.serviceregistry.domain.ServiceRegistryException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Optional host allowlist guarding REST calls against SSRF. */
@Component
public class SsrfGuard {

    private final String allowedHosts;

    public SsrfGuard(@Value("${" + PropertyKeys.ALLOWED_HOSTS + ":}") String allowedHosts) {
        this.allowedHosts = allowedHosts;
    }

    public void check(String url) {
        if (allowedHosts == null || allowedHosts.isBlank()) {
            return;
        }
        String host = URI.create(url).getHost();
        boolean allowed = List.of(allowedHosts.split(",")).stream().map(String::trim).anyMatch(host::equalsIgnoreCase);
        if (!allowed) {
            throw new ServiceRegistryException(ErrorCodes.SERVICE_HOST_NOT_ALLOWED, 403,
                    "Host " + host + " is not in the Service Registry allowlist");
        }
    }
}
