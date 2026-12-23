package com.example.spike.dmn.application;

import com.example.spike.engineshared.api.DeployValidationSupport;

import org.springframework.stereotype.Service;

/**
 * DMN deploy guard (step 7d split of the former core guard):
 * content alone validates against the XML the server compiles
 * from it on save, so validate and deployable agree before the
 * first save; then the full DMN validator, through the shared
 * support logic.
 */
@Service
public class DmnDeployValidationGuard extends DeployValidationSupport {

    public DmnDeployValidationGuard(DmnValidator validator) {
        super((tenantId, definition, content, xml) -> {
            String effectiveXml = xml;
            // Frozen DMN model-type string (EngineModelTypes.DMN).
            if ("dmn".equals(definition.type())
                    && (effectiveXml == null || effectiveXml.isBlank())
                    && content != null) {
                effectiveXml = DmnContentXmlCompiler.compile(
                        definition.key(), definition.key(), content)
                        .orElse(effectiveXml);
            }
            return validator.validateProblems(definition.key(), content,
                    effectiveXml);
        });
    }
}
