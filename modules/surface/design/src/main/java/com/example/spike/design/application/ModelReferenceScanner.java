package com.example.spike.design.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.dashboard.api.DashboardReferenceRows;
import com.example.spike.design.infrastructure.persistence.DesignModelEntity;
import com.example.spike.design.infrastructure.persistence.DesignModelRepository;
import com.example.spike.form.api.FormDefinitions;
import com.example.spike.engineshared.api.EngineDefinitionReader;
import com.example.spike.page.api.PageDefinitions;
import com.example.spike.design.api.ModelReferences;
import com.example.spike.design.api.ModelTypes;
import com.example.spike.design.api.VersionedModelReadContribution;
import com.example.spike.design.api.VersionedModelReadContribution.VersionedRow;
import com.example.spike.sla.api.SlaDefinitions;
import com.example.spike.search.api.VariableExtractorDefinitions;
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
public class ModelReferenceScanner implements ModelReferences {

    private final DesignModelRepository designModels;
    private final EngineDefinitionReader modelingDefinitions;
    private final FormDefinitions formDefinitions;
    private final PageDefinitions pageDefinitions;
    private final DashboardReferenceRows dashboards;
    private final SlaDefinitions slaDefinitions;
    private final VariableExtractorDefinitions variableExtractors;
    private final Map<String, VersionedModelReadContribution> versioned;

    public ModelReferenceScanner(DesignModelRepository designModels,
                                 EngineDefinitionReader modelingDefinitions,
                                 FormDefinitions formDefinitions,
                                 PageDefinitions pageDefinitions,
                                 DashboardReferenceRows dashboards,
                                 SlaDefinitions slaDefinitions,
                                 VariableExtractorDefinitions
                                         variableExtractors,
                                 List<VersionedModelReadContribution>
                                         contributions) {
        this.designModels = designModels;
        this.modelingDefinitions = modelingDefinitions;
        this.formDefinitions = formDefinitions;
        this.pageDefinitions = pageDefinitions;
        this.dashboards = dashboards;
        this.slaDefinitions = slaDefinitions;
        this.variableExtractors = variableExtractors;
        // Hard type set (step 6b B2): a missing or duplicated
        // contribution is a wiring error and fails startup instead
        // of silently dropping a model type from reference scans.
        Map<String, VersionedModelReadContribution> byType =
                new LinkedHashMap<>();
        for (VersionedModelReadContribution contribution
                : contributions) {
            if (byType.putIfAbsent(contribution.type(), contribution)
                    != null) {
                throw new IllegalStateException(
                        "Duplicate versioned-model read contribution"
                                + " for type " + contribution.type());
            }
        }
        if (!byType.keySet().equals(java.util.Set.of(ModelTypes.USER,
                ModelTypes.BUSINESS_API, ModelTypes.TEST))) {
            throw new IllegalStateException(
                    "Versioned-model read contributions must be exactly"
                            + " user/businessApi/test, got "
                            + byType.keySet());
        }
        this.versioned = byType;
    }

    /** Referencing models as "type/key" labels, latest versions only. */
    @Override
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
        Map<String, EngineDefinitionReader.ReferenceRow> latestModeling =
                new LinkedHashMap<>();
        for (EngineDefinitionReader.ReferenceRow row : modelingDefinitions
                .referenceRows(tenant)) {
            latestModeling.putIfAbsent(
                    row.type() + "/" + row.key(), row);
        }
        for (EngineDefinitionReader.ReferenceRow row
                : latestModeling.values()) {
            if (contains(row.contentJson(), quoted)
                    || contains(row.xml(), quoted)) {
                String label = row.type() + "/" + row.key();
                found.put(label, label);
            }
        }
        Map<String, FormDefinitions.DefinitionRow> latestForms =
                new LinkedHashMap<>();
        for (FormDefinitions.DefinitionRow row
                : formDefinitions.rows(tenant)) {
            latestForms.putIfAbsent(row.key(), row);
        }
        for (FormDefinitions.DefinitionRow row
                : latestForms.values()) {
            if (contains(row.definitionJson(), quoted)) {
                found.put("form/" + row.key(), "form/" + row.key());
            }
        }
        Map<String, PageDefinitions.DefinitionRow> latestPages =
                new LinkedHashMap<>();
        for (PageDefinitions.DefinitionRow row
                : pageDefinitions.rows(tenant)) {
            latestPages.putIfAbsent(row.key(), row);
        }
        for (PageDefinitions.DefinitionRow row
                : latestPages.values()) {
            if (contains(row.definitionJson(), quoted)) {
                found.put("page/" + row.key(), "page/" + row.key());
            }
        }
        // Đợt 2 sources: dashboard widgets_json (dashboardComponent
        // instances live there) and SLA definitions (notificationKey /
        // bodyTemplateModel in email actions).
        for (DashboardReferenceRows.Row row : dashboards.rows(tenant)) {
            if (contains(row.widgetsJson(), quoted)) {
                String label = "dashboard/" + row.key();
                found.put(label, label);
            }
        }
        for (SlaDefinitions.DefinitionRow row : slaDefinitions
                .rows(tenant)) {
            if (contains(row.definitionJson(), quoted)) {
                String label = "sla/" + row.key();
                found.put(label, label);
            }
        }
        // Variable extractor definitions (B10): scopeDefinitionKey
        // references a bpmn/cmmn definition key as a quoted string,
        // so the same text match finds where-used. Informational
        // only: no delete guard consults this scanner for
        // bpmn/cmmn, so a referenced process stays deletable.
        for (VariableExtractorDefinitions.DefinitionRow row
                : variableExtractors.rows(tenant)) {
            if (ModelTypes.VARIABLE_EXTRACTOR.equals(ownType)
                    && row.key().equals(key)) {
                continue;
            }
            if (contains(row.contentJson(), quoted)) {
                String label = ModelTypes.VARIABLE_EXTRACTOR + "/"
                        + row.key();
                found.put(label, label);
            }
        }
        // Đợt 3 sources: user/businessApi/test contents reference
        // forms, actions, bpmn/cmmn/dmn targets and each other.
        // Hard scan order user -> businessApi -> test (result order
        // is observable); contributions only look up by type.
        for (String type : List.of(ModelTypes.USER,
                ModelTypes.BUSINESS_API, ModelTypes.TEST)) {
            scanVersioned(found, type, ownType, key, quoted,
                    versioned.get(type).rows(tenant));
        }
        return List.copyOf(found.values());
    }

    private void scanVersioned(Map<String, String> found, String type,
            String ownType, String ownKey, String quoted,
            List<VersionedRow> rows) {
        Map<String, VersionedRow> latest = new LinkedHashMap<>();
        for (VersionedRow row : rows) {
            latest.merge(row.modelKey(), row,
                    (a, b) -> a.version() >= b.version() ? a : b);
        }
        for (VersionedRow row : latest.values()) {
            if (row.deleted()
                    || (type.equals(ownType)
                            && row.modelKey().equals(ownKey))) {
                continue;
            }
            if (contains(row.contentJson(), quoted)) {
                String label = type + "/" + row.modelKey();
                found.put(label, label);
            }
        }
    }

    @Override
    public long usageCount(String tenant, String ownType, String key) {
        return references(tenant, ownType, key).size();
    }

    private boolean contains(String text, String quoted) {
        return text != null && text.contains(quoted);
    }
}
