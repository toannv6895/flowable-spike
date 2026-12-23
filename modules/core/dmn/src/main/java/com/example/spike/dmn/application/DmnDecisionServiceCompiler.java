package com.example.spike.dmn.application;

import com.example.spike.engineshared.api.XmlDom;

import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * Strips {@code <decisionService>} from DMN XML before deploy. The editor
 * keeps the standard DMN 1.3 decision service in the stored XML (DRD
 * round-trip), but the Flowable OSS DMN deployer registers a decision
 * service <em>instead of</em> the individual decisions when the element is
 * present, so evaluating any decision by key then fails with "No decision
 * found for key". Decision-service orchestration (dependency order, input
 * mapping) stays in the editor; the engine deploys the decision tables.
 */
@Component
public class DmnDecisionServiceCompiler {

    public String compile(String xml) {
        if (xml == null || !xml.contains("decisionService")) {
            return xml;
        }
        try {
            Document document = XmlDom.parse(xml);
            boolean changed = false;
            for (Element service : XmlDom.elements(document, "decisionService")) {
                service.getParentNode().removeChild(service);
                changed = true;
            }
            return changed ? XmlDom.serialize(document) : xml;
        } catch (Exception e) {
            // Deploy will surface the real parse error from the engine.
            return xml;
        }
    }
}
