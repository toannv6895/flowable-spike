package com.example.spike.history.application;

import java.io.StringReader;
import java.io.StringWriter;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import com.example.spike.history.domain.HistoryConstants;
import com.example.spike.history.domain.HistoryException;
import com.example.spike.history.infrastructure.persistence.HistoryLevelConfigEntity;
import com.example.spike.history.infrastructure.persistence.HistoryLevelConfigRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Per-model history level config [docs: none/instance/task/activity/
 * audit/full per model]. Stored in {@code history_level_config} and
 * applied at deploy: {@link #applyToXml} writes the engine
 * {@code historyLevel} extension element (BPMN process / CMMN
 * plan-model stage) into the deploy copy of the XML, which the OSS
 * engine honours because {@link HistoryEngineConfig} enables
 * per-definition history levels. Models without a config keep the
 * engine global level (audit); an explicit level in the authored XML
 * is overridden by the stored config, and reported as such.
 */
@Service
public class HistoryLevelConfigService {

    private static final Logger LOG =
            LoggerFactory.getLogger(HistoryLevelConfigService.class);
    static final String EXTENSION_ELEMENT = "historyLevel";
    /** Engine default when no per-model config exists. */
    public static final String ENGINE_DEFAULT_LEVEL = "audit";

    private final HistoryLevelConfigRepository repository;

    public HistoryLevelConfigService(
            HistoryLevelConfigRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> get(String tenant, String kind, String key) {
        String modelType = requireKind(kind);
        var found = repository.findByTenantIdAndModelTypeAndModelKey(
                HistoryConstants.effectiveTenant(tenant), modelType, key);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("modelType", modelType);
        view.put("modelKey", key);
        view.put("historyLevel",
                found.map(HistoryLevelConfigEntity::getHistoryLevel)
                        .orElse(null));
        view.put("effectiveHistoryLevel",
                found.map(HistoryLevelConfigEntity::getHistoryLevel)
                        .orElse(ENGINE_DEFAULT_LEVEL));
        view.put("source", found.isPresent() ? "config" : "engineDefault");
        view.put("levels", List.of("none", "instance", "task",
                "activity", "audit", "full"));
        view.put("appliesAt", "nextDeploy");
        found.ifPresent(row -> {
            view.put("updatedBy", row.getUpdatedBy());
            view.put("updatedAt", String.valueOf(row.getUpdatedAt()));
        });
        return view;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(String tenant) {
        return repository
                .findByTenantIdOrderByModelTypeAscModelKeyAsc(
                        HistoryConstants.effectiveTenant(tenant))
                .stream().map(row -> get(tenant, row.getModelType(),
                        row.getModelKey())).toList();
    }

    /** Sets (or clears, level null/blank/default) the per-model level. */
    @Transactional
    public Map<String, Object> put(String tenant, String kind, String key,
                                   String level, String actor) {
        String modelType = requireKind(kind);
        if (key == null || key.isBlank()) {
            throw HistoryException.invalid("modelKey is required");
        }
        String normalized = level == null ? null
                : level.trim().toLowerCase(Locale.ROOT);
        var existing = repository.findByTenantIdAndModelTypeAndModelKey(
                HistoryConstants.effectiveTenant(tenant), modelType, key);
        if (normalized == null || normalized.isBlank()
                || "default".equals(normalized)) {
            existing.ifPresent(repository::delete);
            return get(tenant, modelType, key);
        }
        if (!HistoryConstants.HISTORY_LEVELS.contains(normalized)) {
            throw HistoryException.invalid("historyLevel must be one of "
                    + HistoryConstants.HISTORY_LEVELS);
        }
        HistoryLevelConfigEntity row = existing.orElseGet(() -> {
            var created = new HistoryLevelConfigEntity();
            created.setId(UUID.randomUUID().toString());
            created.setTenantId(HistoryConstants.effectiveTenant(tenant));
            created.setModelType(modelType);
            created.setModelKey(key);
            return created;
        });
        row.setHistoryLevel(normalized);
        row.setUpdatedBy(actor);
        row.setUpdatedAt(Instant.now());
        repository.save(row);
        return get(tenant, modelType, key);
    }

    /**
     * Deploy-time application: returns XML carrying the configured
     * historyLevel extension element, or the input unchanged when no
     * config exists / the XML cannot be parsed (deploy must not break
     * on a config overlay; the failure is logged).
     */
    @Transactional(readOnly = true)
    public String applyToXml(String tenant, String kind, String key,
                             String xml) {
        if (xml == null || xml.isBlank()
                || !HistoryConstants.MODEL_KINDS.contains(kind)) {
            return xml;
        }
        var config = repository.findByTenantIdAndModelTypeAndModelKey(
                HistoryConstants.effectiveTenant(tenant), kind, key);
        if (config.isEmpty()) {
            return xml;
        }
        try {
            Document document = parse(xml);
            Element target = HistoryConstants.KIND_BPMN.equals(kind)
                    ? firstByLocalName(document, "process")
                    : firstByLocalName(document, "casePlanModel");
            if (target == null
                    && HistoryConstants.KIND_CMMN.equals(kind)) {
                target = firstByLocalName(document, "stage");
            }
            if (target == null) {
                LOG.warn("No {} element to carry historyLevel for {}",
                        kind, key);
                return xml;
            }
            Element extensions = child(target, "extensionElements");
            if (extensions == null) {
                extensions = createLike(document, target,
                        "extensionElements");
                target.insertBefore(extensions, target.getFirstChild());
            }
            for (Element old : children(extensions, EXTENSION_ELEMENT)) {
                extensions.removeChild(old);
            }
            Element level = document.createElementNS(
                    "http://flowable.org/bpmn",
                    "flowable:" + EXTENSION_ELEMENT);
            level.setTextContent(config.get().getHistoryLevel());
            extensions.appendChild(level);
            return serialize(document);
        } catch (Exception e) {
            LOG.warn("historyLevel overlay failed for {}/{}: {}",
                    kind, key, e.getMessage());
            return xml;
        }
    }

    private String requireKind(String kind) {
        String normalized = kind == null ? ""
                : kind.trim().toLowerCase(Locale.ROOT);
        // Accept the Work/Design aliases process/case as well.
        normalized = switch (normalized) {
            case "process" -> HistoryConstants.KIND_BPMN;
            case "case" -> HistoryConstants.KIND_CMMN;
            default -> normalized;
        };
        if (!HistoryConstants.MODEL_KINDS.contains(normalized)) {
            throw HistoryException.invalid(
                    "modelType must be bpmn or cmmn");
        }
        return normalized;
    }

    private static Document parse(String xml) throws Exception {
        DocumentBuilderFactory factory =
                DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature(
                "http://apache.org/xml/features/disallow-doctype-decl",
                true);
        return factory.newDocumentBuilder()
                .parse(new InputSource(new StringReader(xml)));
    }

    private static String serialize(Document document) throws Exception {
        TransformerFactory factory = TransformerFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        StringWriter writer = new StringWriter();
        var transformer = factory.newTransformer();
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        transformer.transform(new DOMSource(document),
                new StreamResult(writer));
        return writer.toString();
    }

    private static Element firstByLocalName(Document document,
                                            String localName) {
        NodeList nodes = document.getElementsByTagNameNS("*", localName);
        return nodes.getLength() == 0 ? null : (Element) nodes.item(0);
    }

    private static List<Element> children(Element parent,
                                          String localName) {
        List<Element> result = new java.util.ArrayList<>();
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (node instanceof Element child
                    && localName.equals(child.getLocalName())) {
                result.add(child);
            }
        }
        return result;
    }

    private static Element child(Element parent, String localName) {
        List<Element> found = children(parent, localName);
        return found.isEmpty() ? null : found.get(0);
    }

    private static Element createLike(Document document, Element template,
                                      String localName) {
        String prefix = template.getPrefix() == null
                ? "" : template.getPrefix() + ":";
        return document.createElementNS(template.getNamespaceURI(),
                prefix + localName);
    }
}
