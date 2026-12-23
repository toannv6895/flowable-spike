package com.example.spike.serviceregistry.application;

import java.util.List;
import java.util.Map;

import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceExecutionLog;
import com.example.spike.serviceregistry.domain.ExecutionStatuses;
import com.example.spike.serviceregistry.infrastructure.persistence.ExecutionLogEntity;
import com.example.spike.serviceregistry.infrastructure.persistence.ExecutionLogRepository;
import org.springframework.stereotype.Component;

/**
 * Writes execution log entries. Summaries never contain secrets, and a
 * logging failure must never break the business execution.
 */
@Component
public class ExecutionLogger implements ServiceExecutionLog {

    private static final int MAX_SUMMARY_LENGTH = 2000;

    private final ExecutionLogRepository logRepository;

    public ExecutionLogger(ExecutionLogRepository logRepository) {
        this.logRepository = logRepository;
    }

    public void log(String tenant, ServiceDefinition definition, String operationKey, String status,
                    String errorCode, long startMillis, String summary) {
        try {
            logRepository.save(new ExecutionLogEntity(tenant, definition.key(), operationKey,
                    definition.version(), status, errorCode,
                    System.currentTimeMillis() - startMillis,
                    summary == null ? null : summary.substring(0, Math.min(MAX_SUMMARY_LENGTH, summary.length()))));
        } catch (Exception ignored) {
            // execution log must never break the business execution
        }
    }

    @Override
    public List<Entry> recent(String tenantId) {
        // Exact tenant as resolved by the caller: no defaulting here.
        return logRepository.findTop100ByTenantIdOrderByCreatedAtDesc(tenantId).stream()
                .map(e -> new Entry(e.getId(), e.getTenantId(), e.getServiceKey(),
                        e.getOperationKey(), e.getDefinitionVersion(), e.getStatus(),
                        e.getErrorCode(), e.getDurationMs(), e.getSummary(), e.getCreatedAt()))
                .toList();
    }

    @Override
    public Map<String, Long> metrics(String tenantId) {
        return Map.of(
                "success", logRepository.countByTenantIdAndStatus(tenantId, ExecutionStatuses.SUCCESS),
                "error", logRepository.countByTenantIdAndStatus(tenantId, ExecutionStatuses.ERROR));
    }
}
