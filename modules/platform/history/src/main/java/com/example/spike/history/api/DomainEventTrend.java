package com.example.spike.history.api;

import java.util.Map;

/**
 * Domain-event trend series for the hub surface (step 6c,
 * DL-6-9). Consumer modules are allowlisted in
 * ArchitectureRatchetTest (hub only).
 */
public interface DomainEventTrend {

    Map<String, Object> trend(String tenant, int days,
                              String category, String action);
}
