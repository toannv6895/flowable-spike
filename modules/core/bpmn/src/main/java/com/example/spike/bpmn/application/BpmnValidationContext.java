package com.example.spike.bpmn.application;

import com.example.spike.engineshared.api.EngineDefinitionReader;
import com.example.spike.engineshared.api.ReferenceCatalogPort;
import com.example.spike.engineshared.api.ServiceReferencePort;
import com.example.spike.engineshared.api.SlaReferencePort;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.engineshared.api.XmlInspector;

import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;

/**
 * Explicit mutable state shared by the BPMN validation rules of one
 * {@link BpmnValidator#validateProblems} call (step 7f): the wired
 * ports (null in structural mode, exactly as the validator fields
 * were), the tenant/key/content/XML under validation, the xmlOnly
 * branch decision, the accumulating problem list in emission order,
 * and the parsed editor graph once the graph rule has built it.
 * No rule keeps state anywhere else.
 */
final class BpmnValidationContext {

    final XmlInspector xmlInspector;
    final SlaReferencePort slaReferencePort;
    final ReferenceCatalogPort formCatalog;
    final ServiceReferencePort serviceReferencePort;
    final EngineDefinitionReader definitionReader;
    final ReferenceCatalogPort decisionCatalog;
    final ReferenceCatalogPort notificationCatalog;

    final String tenantId;
    final String key;
    final JsonNode content;
    final String xml;
    final boolean xmlOnly;
    final List<ValidationProblem> problems;

    /** Parsed editor graph, set by the graph rule before its
     *  sub-rules run; null on the xmlOnly path. */
    Map<String, JsonNode> nodesById;
    Map<String, String> typesById;
    JsonNode edges;

    BpmnValidationContext(XmlInspector xmlInspector,
            SlaReferencePort slaReferencePort,
            ReferenceCatalogPort formCatalog,
            ServiceReferencePort serviceReferencePort,
            EngineDefinitionReader definitionReader,
            ReferenceCatalogPort decisionCatalog,
            ReferenceCatalogPort notificationCatalog,
            String tenantId, String key, JsonNode content, String xml,
            boolean xmlOnly, List<ValidationProblem> problems) {
        this.xmlInspector = xmlInspector;
        this.slaReferencePort = slaReferencePort;
        this.formCatalog = formCatalog;
        this.serviceReferencePort = serviceReferencePort;
        this.definitionReader = definitionReader;
        this.decisionCatalog = decisionCatalog;
        this.notificationCatalog = notificationCatalog;
        this.tenantId = tenantId;
        this.key = key;
        this.content = content;
        this.xml = xml;
        this.xmlOnly = xmlOnly;
        this.problems = problems;
    }
}
