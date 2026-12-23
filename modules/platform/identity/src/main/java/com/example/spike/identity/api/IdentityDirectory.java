package com.example.spike.identity.api;

import java.util.Map;

/**
 * Identity directory read surface used by comments/form/hub pickers
 * (step 6a contract; implementation stays inside identity). The map
 * shape ({@code items} list) is the existing wire shape, unchanged.
 */
public interface IdentityDirectory {

    Map<String, Object> users(String tenantId);

    Map<String, Object> groups(String tenantId);
}
