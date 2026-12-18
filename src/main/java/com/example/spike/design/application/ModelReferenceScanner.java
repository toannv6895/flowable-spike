package com.example.spike.design.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.design.infrastructure.persistence.DesignModelEntity;
import com.example.spike.design.infrastructure.persistence.DesignModelRepository;
import com.example.spike.form.infrastructure.persistence.FormDefinitionEntity;
import com.example.spike.form.infrastructure.persistence.FormDefinitionRepository;
import com.example.spike.modeling.infrastructure.persistence.ModelingDefinitionEntity;
import com.example.spike.modeling.infrastructure.persistence.ModelingDefinitionRepository;
import com.example.spike.page.infrastructure.persistence.PageDefinitionEntity;
import com.example.spike.page.infrastructure.persistence.PageDefinitionRepository;
import org.springframework.stereotype.Component;

/**
 * Finds models that reference a model key, for the delete-409 guard of
 * the đợt-1 model types (action/query/security/sequence). Scans the
 * latest version of every design-registry model (inline content),
 * modeling definition (editor content + XML, where
 * securityPolicyKey/sequenceKey live), and form/page definition
 * (work-action actionKey / datatable queryKey live there). A
 * reference is the key as a quoted JSON/XML string; the model's own
 * registry entry (same type + key) never counts. Textual scan is the
 * same approach the document/template usage counters already use.
 */
@Component
public class ModelReferenceScanner {

    private final DesignModelRepository designModels;
    private final ModelingDefinitionRepository modelingDefinitions;
    private final FormDefinitionRepository formDefinitions;
    private final PageDefinitionRepository pageDefinitions;

    public ModelReferenceScanner(DesignModelRepository designModels,
                                 ModelingDefinitionRepository modelingDefinitions,
                                 FormDefinitionRepository formDefinitions,
                                 PageDefinitionRepository pageDefinitions) {
        this.designModels = designModels;
        this.modelingDefinitions = modelingDefinitions;
        this.formDefinitions = formDefinitions;
        this.pageDefinitions = pageDefinitions;
    }

    /** Referencing models as "type/key" labels, latest versions only. */
    public List<String> references(String tenant, String ownType,
                                   String key) {
        String quoted = "\"" + key + "\"";
        Map<String, String> found = new LinkedHashMap<>();
        Map<String, DesignModelEntity> latestDesign = new LinkedHashMap<>();
        for (DesignModelEntity row : designModels
                .findByTenantIdOrderByModelTypeAscModelKeyAscVersionDesc(
                        tenant)) {
            latestDesign.putIfAbsent(
                    row.getModelType() + "/" + row.getModelKey(), row);
        }
        for (DesignModelEntity row : latestDesign.values()) {
            if (row.getModelType().equals(ownType)
                    && row.getModelKey().equals(key)) {
                continue;
            }
            if (contains(row.getContent(), quoted)) {
                found.put(row.getModelType() + "/" + row.getModelKey(),
                        row.getModelType() + "/" + row.getModelKey());
            }
        }
        Map<String, ModelingDefinitionEntity> latestModeling =
                new LinkedHashMap<>();
        for (ModelingDefinitionEntity row : modelingDefinitions
                .findByTenantIdOrderByModelTypeAscDefinitionKeyAscVersionDesc(
                        tenant)) {
            latestModeling.putIfAbsent(
                    row.getModelType() + "/" + row.getDefinitionKey(),
                    row);
        }
        for (ModelingDefinitionEntity row : latestModeling.values()) {
            if (contains(row.getContentJson(), quoted)
                    || contains(row.getXml(), quoted)) {
                String label = row.getModelType() + "/"
                        + row.getDefinitionKey();
                found.put(label, label);
            }
        }
        Map<String, FormDefinitionEntity> latestForms =
                new LinkedHashMap<>();
        for (FormDefinitionEntity row : formDefinitions
                .findByTenantIdOrderByFormKeyAscVersionDesc(tenant)) {
            latestForms.putIfAbsent(row.getFormKey(), row);
        }
        for (FormDefinitionEntity row : latestForms.values()) {
            if (contains(row.getDefinitionJson(), quoted)) {
                found.put("form/" + row.getFormKey(),
                        "form/" + row.getFormKey());
            }
        }
        Map<String, PageDefinitionEntity> latestPages =
                new LinkedHashMap<>();
        for (PageDefinitionEntity row : pageDefinitions
                .findByTenantIdOrderByPageKeyAscVersionDesc(tenant)) {
            latestPages.putIfAbsent(row.getPageKey(), row);
        }
        for (PageDefinitionEntity row : latestPages.values()) {
            if (contains(row.getDefinitionJson(), quoted)) {
                found.put("page/" + row.getPageKey(),
                        "page/" + row.getPageKey());
            }
        }
        return List.copyOf(found.values());
    }

    public long usageCount(String tenant, String ownType, String key) {
        return references(tenant, ownType, key).size();
    }

    private boolean contains(String text, String quoted) {
        return text != null && text.contains(quoted);
    }
}
