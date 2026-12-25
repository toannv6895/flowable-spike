package com.example.spike.security.application;

import java.util.List;

import org.springframework.stereotype.Component;

import com.example.spike.datasource.api.DataSourceActor;
import com.example.spike.datasource.api.DataSourcePermissionGate;
import com.example.spike.security.api.RbacAccess;

/**
 * RBAC-backed gate for the data source registry (ADR-0013).
 * Legacy admin group keeps working during the RBAC migration,
 * matching the surface gates; everyone else needs an explicit
 * RBAC allow. Deny wins inside {@link RbacAccess#decide}.
 */
@Component
public class DataSourcePermissionGateAdapter
        implements DataSourcePermissionGate {

    private final RbacAccess rbac;

    public DataSourcePermissionGateAdapter(RbacAccess rbac) {
        this.rbac = rbac;
    }

    @Override
    public boolean allowed(DataSourceActor actor, String permission) {
        if (permission == null || permission.isBlank()) {
            return true;
        }
        if (actor.admin()) {
            return true;
        }
        return rbac.decide(actor.tenantId(), actor.userId(),
                actor.groups(), permission, List.of()).allowed();
    }
}
