package com.example.spike.design.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.dashboard.infrastructure.persistence.DashboardEntity;
import com.example.spike.dashboard.infrastructure.persistence.DashboardRepository;
import com.example.spike.design.infrastructure.persistence.DesignModelEntity;
import com.example.spike.design.infrastructure.persistence.DesignModelRepository;
import com.example.spike.form.infrastructure.persistence.FormDefinitionEntity;
import com.example.spike.form.infrastructure.persistence.FormDefinitionRepository;
import com.example.spike.modeling.infrastructure.persistence.ModelingDefinitionEntity;
import com.example.spike.modeling.infrastructure.persistence.ModelingDefinitionRepository;
import com.example.spike.page.infrastructure.persistence.PageDefinitionEntity;
import com.example.spike.page.infrastructure.persistence.PageDefinitionRepository;
import com.example.spike.sla.infrastructure.persistence.SlaDefinitionEntity;
import com.example.spike.sla.infrastructure.persistence.SlaDefinitionRepository;
import org.springframework.stereotype.Component;

/**
 * Finds models that reference a model key, for the delete-409 guard of
 * the đợt-1/2 model types (action/query/security/sequence/
dashboardComponent/notification/decisionService). Scans the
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
    private final DashboardRepository dashboards;
    private final SlaDefinitionRepository slaDefinitions;

    public ModelReferenceScanner(DesignModelRepository designModels,
                                 ModelingDefinitionRepository modelingDefinitions,
                                 FormDefinitionRepository formDefinitions,
                                 PageDefinitionRepository pageDefinitions,
                                 DashboardRepository dashboards,
                                 SlaDefinitionRepository slaDefinitions) {
        this.designModels = designModels;
        this.modelingDefinitions = modelingDefinitions;
        this.formDefinitions = formDefinitions;
        this.pageDefinitions = pageDefinitions;
        this.dashboards = dashboards;
        this.slaDefinitions = slaDefinitions;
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
        // Đợt 2 sources: dashboard widgets_json (dashboardComponent
        // instances live there) and SLA definitions (notificationKey /
        // bodyTemplateModel in email actions).
        for (DashboardEntity row : dashboards
                .findByTenantIdOrderByFavoriteDescUpdatedAtDesc(tenant)) {
            if (contains(row.getWidgetsJson(), quoted)) {
                String label = "dashboard/" + row.getDashboardKey();
                found.put(label, label);
            }
        }
        Map<String, SlaDefinitionEntity> latestSla = new LinkedHashMap<>();
        for (SlaDefinitionEntity row : slaDefinitions
                .findByTenantIdOrderBySlaKeyAscVersionDesc(tenant)) {
            latestSla.putIfAbsent(row.getSlaKey(), row);
        }
        for (SlaDefinitionEntity row : latestSla.values()) {
            if (contains(row.getDefinitionJson(), quoted)) {
                String label = "sla/" + row.getSlaKey();
                found.put(label, label);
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
