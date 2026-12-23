package com.example.spike.form.application;

import com.example.spike.content.api.MetadataFormPort;
import com.example.spike.form.infrastructure.persistence.FormDefinitionRepository;
import org.springframework.stereotype.Component;

/**
 * Adapter for content's {@link MetadataFormPort}: exact-tenant
 * repository existence check, identical to the query content ran
 * before step 4 (no tenant normalisation, no seed side effect). No
 * transaction annotation of its own; the repository query joins the
 * caller's transaction.
 */
@Component
public class MetadataFormAdapter implements MetadataFormPort {

    private final FormDefinitionRepository forms;

    public MetadataFormAdapter(FormDefinitionRepository forms) {
        this.forms = forms;
    }

    @Override
    public boolean exists(String tenantId, String formKey) {
        return !forms.findByTenantIdAndFormKeyOrderByVersionDesc(tenantId,
                formKey).isEmpty();
    }
}
