package com.example.spike.sla.api;

import java.util.function.Supplier;

/**
 * Operational-timeout tracking around an external service call
 * (step 6c, DL-6-9): the call's result and exception are
 * unchanged, tracked or not. Consumer modules are allowlisted in
 * ArchitectureRatchetTest (serviceregistry only).
 */
public interface ServiceCallTracking {

    <T> T track(String tenantId, String actor, String serviceKey,
                String operationKey, String scopeType, String scopeId,
                Supplier<T> call);
}
