package com.example.spike.design.application;

import java.util.List;

import com.example.spike.decisionservice.api.ModelReferencePort;
import com.example.spike.design.api.DesignException;
import com.example.spike.design.api.ModelTypes;
import org.springframework.stereotype.Component;

/**
 * Adapter for the decisionservice model-reference port (step 6b B1): closes the
 * own type decisionService so the scanner's own-exclusion and result
 * order stay exactly as before, and translates a design exception at
 * the boundary into the port exception with the same error code,
 * status and message. One adapter per owner module: a single adapter
 * cannot close five different own types.
 */
@Component
public class DecisionServiceModelReferenceAdapter implements ModelReferencePort {

    private final ModelReferenceScanner scanner;

    public DecisionServiceModelReferenceAdapter(ModelReferenceScanner scanner) {
        this.scanner = scanner;
    }

    @Override
    public List<String> references(String tenant, String key) {
        try {
            return scanner.references(tenant, ModelTypes.DECISION_SERVICE, key);
        } catch (DesignException e) {
            throw new PortException(e.getErrorCode(), e.getStatus(),
                    e.getMessage());
        }
    }

    @Override
    public long usageCount(String tenant, String key) {
        try {
            return scanner.usageCount(tenant, ModelTypes.DECISION_SERVICE, key);
        } catch (DesignException e) {
            throw new PortException(e.getErrorCode(), e.getStatus(),
                    e.getMessage());
        }
    }
}
