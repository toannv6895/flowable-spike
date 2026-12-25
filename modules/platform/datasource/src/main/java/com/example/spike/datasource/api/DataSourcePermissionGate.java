package com.example.spike.datasource.api;

/**
 * Permission decision port. The security module supplies a bean
 * backed by RBAC; without one the registry fails closed for
 * permission-bearing sources except the legacy admin group.
 * This module never depends on security (that would cycle
 * through audit/identity/org providers).
 */
@FunctionalInterface
public interface DataSourcePermissionGate {

    boolean allowed(DataSourceActor actor, String permission);
}
