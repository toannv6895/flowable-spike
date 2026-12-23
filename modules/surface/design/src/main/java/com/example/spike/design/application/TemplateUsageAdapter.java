package com.example.spike.design.application;

import com.example.spike.content.api.TemplateUsagePort;
import com.example.spike.design.infrastructure.persistence.DesignModelEntity;
import com.example.spike.design.infrastructure.persistence.DesignModelRepository;
import org.springframework.stereotype.Component;

/**
 * Adapter for content's {@link TemplateUsagePort}: exact-tenant scan
 * of design models in repository order, substring match, break at
 * the first model containing the key — identical to the scan content
 * ran before step 4. No transaction annotation of its own.
 */
@Component
public class TemplateUsageAdapter implements TemplateUsagePort {

    private final DesignModelRepository designModels;

    public TemplateUsageAdapter(DesignModelRepository designModels) {
        this.designModels = designModels;
    }

    @Override
    public boolean anyDesignModelReferences(String tenantId,
                                            String templateKey) {
        for (DesignModelEntity model : designModels
                .findByTenantIdOrderByModelTypeAscModelKeyAscVersionDesc(
                        tenantId)) {
            String content = model.getContent();
            if (content != null && content.contains(templateKey)) {
                return true;
            }
        }
        return false;
    }
}
