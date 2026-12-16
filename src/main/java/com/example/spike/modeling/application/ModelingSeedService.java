package com.example.spike.modeling.application;

import com.example.spike.modeling.domain.ModelingDefaults;
import com.example.spike.modeling.domain.ModelingSeedDefinitions;
import com.example.spike.modeling.domain.ModelingTypes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Service;

/**
 * Seeds the default tenant with the sample DMN/BPMN/CMMN definitions the editors
 * open on. Idempotent per definition (an existing latest version is left
 * untouched, so user edits survive restarts) and never fails startup.
 * Engine deployment stays on demand via the deploy/start/evaluate endpoints.
 */
@Service
public class ModelingSeedService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ModelingSeedService.class);

    private final ModelingDefinitionService definitionService;
    private final ModelingJsonCodec codec;

    public ModelingSeedService(ModelingDefinitionService definitionService,
                               ModelingJsonCodec codec) {
        this.definitionService = definitionService;
        this.codec = codec;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            seed(ModelingTypes.DMN, ModelingSeedDefinitions.DMN_KEY,
                    ModelingSeedDefinitions.DMN_NAME, ModelingSeedDefinitions.DMN_CONTENT,
                    ModelingSeedDefinitions.DMN_XML);
            seed(ModelingTypes.BPMN, ModelingSeedDefinitions.BPMN_KEY,
                    ModelingSeedDefinitions.BPMN_NAME, ModelingSeedDefinitions.BPMN_CONTENT,
                    ModelingSeedDefinitions.BPMN_XML);
            seed(ModelingTypes.CMMN, ModelingSeedDefinitions.CMMN_KEY,
                    ModelingSeedDefinitions.CMMN_NAME, ModelingSeedDefinitions.CMMN_CONTENT,
                    ModelingSeedDefinitions.CMMN_XML);
        } catch (RuntimeException e) {
            log.warn("Modeling seed failed: {}", e.getMessage(), e);
        }
    }

    private void seed(String type, String key, String name, String contentJson, String xml) {
        if (definitionService.exists(ModelingDefaults.DEFAULT_TENANT, type, key)) {
            return;
        }
        definitionService.save(ModelingDefaults.DEFAULT_TENANT, type, key, name,
                codec.parse(contentJson), xml);
    }
}
