package com.example.spike.modeling.application;

import com.example.spike.form.infrastructure.persistence.FormDefinitionRepository;
import com.example.spike.modeling.domain.ModelingTypes;
import com.example.spike.page.infrastructure.persistence.PageDefinitionRepository;
import com.example.spike.sla.infrastructure.persistence.SlaDefinitionRepository;
import org.springframework.stereotype.Component;

/**
 * Tenant-scoped existence checks for the references a CMMN graph can point
 * at: modeling definitions (process/case/decision), form definitions, SLA
 * definitions and pages (case view). Reads the other modules' repositories
 * directly — they do not depend on modeling, so there is no cycle — instead
 * of their services, whose not-found exceptions would have to be caught and
 * translated for what is only a validation warning.
 *
 * <p>There is no security-policy or sequence registry module yet, so those
 * keys can only be format-checked by the validator (known partial).
 */
@Component
public class CmmnReferenceChecker {

    private final ModelingDefinitionService definitionService;
    private final FormDefinitionRepository formRepository;
    private final SlaDefinitionRepository slaRepository;
    private final PageDefinitionRepository pageRepository;

    public CmmnReferenceChecker(ModelingDefinitionService definitionService,
                                FormDefinitionRepository formRepository,
                                SlaDefinitionRepository slaRepository,
                                PageDefinitionRepository pageRepository) {
        this.definitionService = definitionService;
        this.formRepository = formRepository;
        this.slaRepository = slaRepository;
        this.pageRepository = pageRepository;
    }

    public boolean processExists(String tenantId, String key) {
        return definitionService.exists(tenantId, ModelingTypes.BPMN, key);
    }

    public boolean caseExists(String tenantId, String key) {
        return definitionService.exists(tenantId, ModelingTypes.CMMN, key);
    }

    public boolean decisionExists(String tenantId, String key) {
        return definitionService.exists(tenantId, ModelingTypes.DMN, key);
    }

    public boolean formExists(String tenantId, String key) {
        return formRepository
                .findFirstByTenantIdAndFormKeyOrderByVersionDesc(tenantId, key)
                .isPresent();
    }

    public boolean slaExists(String tenantId, String key) {
        return slaRepository
                .findFirstByTenantIdAndSlaKeyOrderByVersionDesc(tenantId, key)
                .isPresent();
    }

    public boolean pageExists(String tenantId, String key) {
        return pageRepository
                .findFirstByTenantIdAndPageKeyOrderByVersionDesc(tenantId, key)
                .isPresent();
    }
}
