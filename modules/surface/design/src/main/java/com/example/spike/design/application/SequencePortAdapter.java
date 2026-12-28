package com.example.spike.design.application;

import com.example.spike.design.api.DesignException;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.SequencePort;
import org.springframework.stereotype.Component;

/**
 * Adapter for modeling's {@link SequencePort} (step 7c, cluster
 * B): the design file that references the port. Delegates verbatim
 * to {@link SequenceService} (tenant, key, ordering and the
 * service's own transaction unchanged; no transaction annotation
 * of its own) and translates only {@link DesignException} to
 * {@link EngineException} with error code, HTTP status and
 * message byte-identical, so the fail-closed sequence errors keep
 * their exact HTTP shape without a design type leaking into core.
 */
@Component
public class SequencePortAdapter implements SequencePort {

    private final SequenceService sequenceService;

    public SequencePortAdapter(SequenceService sequenceService) {
        this.sequenceService = sequenceService;
    }

    @Override
    public void requireDefined(String tenantId, String key) {
        try {
            sequenceService.requireDefined(tenantId, key);
        } catch (DesignException e) {
            throw translate(e);
        }
    }

    @Override
    public String nextFormattedValue(String tenantId, String key) {
        try {
            return sequenceService.nextRequired(tenantId, key)
                    .formattedValue();
        } catch (DesignException e) {
            throw translate(e);
        }
    }

    @Override
    public String nextFormattedValue(String tenantId, String key,
                                     String scope) {
        try {
            return sequenceService.nextRequired(tenantId, key, scope)
                    .formattedValue();
        } catch (DesignException e) {
            throw translate(e);
        }
    }

    private EngineException translate(DesignException e) {
        return new EngineException(e.getErrorCode(), e.getStatus(),
                e.getMessage());
    }
}
