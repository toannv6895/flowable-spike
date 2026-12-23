package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ModelTaskCompiler;
import com.example.spike.engineshared.api.XmlDom;

import org.springframework.stereotype.Component;
import org.w3c.dom.Document;

import org.w3c.dom.Node;

/**
 * Compiles đợt-2 model-type task props to delegates at deploy (stored
 * XML keeps the editor form): a task whose sr:reference carries
 * {@code notificationKey} becomes {@code ${notificationTask}}, one
 * with {@code decisionServiceKey} becomes
 * {@code ${decisionServiceTask}} and an audit task
 * ({@code auditTask="true"}) becomes {@code ${auditTask}} — a missing
 * {@code auditType} or a second task kind on the same node is a 422.
 * A decision task referencing a
 * decision service excludes a decision table [observed]: both
 * decisionKey and decisionServiceKey on one node is a 422. The
 * rename targets the element the delegate really runs on in each
 * engine (MRR-283 / IDREF26): CMMN decisionTask becomes the
 * generic cmmn:task, while a BPMN generic task / decisionTask /
 * businessRuleTask / sendTask becomes a serviceTask — a delegate
 * expression on a BPMN generic task is silently ignored by the
 * engine. PlanItem definitionRef and sequence flows keep pointing
 * at the same id.
 *
 * <p>Step 7e split: this class is only the facade (signatures,
 * parse, byte-identical unchanged return, EngineException
 * propagation and the fail-open catch). The locked step order
 * lives in XmlNormalizationPipeline; normalization families in
 * DiNormalization / DefinitionsNormalization /
 * ExtensionNormalization / PlainAttributeNormalization; task
 * rewrites in SrReferenceCompiler / BpmnTaskCompiler /
 * CmmnTaskCompiler -- all package-private in this package, so
 * the split adds no cross-module import (DL7-4: no dispatch by
 * standard, engineshared never imports bpmn/cmmn).
 */
@Component
public class ModelTypeTaskCompiler implements ModelTaskCompiler {

    /** Compile for the default tenant (legacy callers/tests). */
    public String compile(String xml) {
        return compile(xml, null);
    }

    /**
     * Compile for one tenant: the processTask fallback injection
     * is tenant-aware (MRR-285 / IDREF28), everything else is
     * tenant-independent.
     */
    public String compile(String xml, String tenantId) {
        if (xml == null) {
            return xml;
        }
        // MRR-325 / IDREF53: no keyword gate — a pure dual
        // vendor:type/vendor:implementation XML contains none of
        // the old gate keywords, so the strip (and every other
        // backstop below) never ran and the engine read the
        // vendor governing value first-wins. Compile always
        // parses; unchanged XML returns byte-identical.
        try {
            Document document = XmlDom.parse(xml);
            boolean changed =
                    XmlNormalizationPipeline.run(document, tenantId);
            return changed ? XmlDom.serialize(document) : xml;
        } catch (EngineException e) {
            throw e;
        } catch (Exception e) {
            // Deploy will surface the real parse error from the engine.
            return xml;
        }
    }
}
