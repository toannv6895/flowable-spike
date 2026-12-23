package com.example.spike.engineshared.application;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import com.example.spike.engineshared.api.EngineDefaults;
import com.example.spike.engineshared.domain.ModelingSeedDefinitions;
import com.example.spike.engineshared.api.EngineModelTypes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

/**
 * Seeds the default tenant at startup with the sample DMN/BPMN/CMMN
 * definitions the editors open on, including the Design-seeded
 * customer/risk models whose XML is read from classpath resources (so
 * opening those Design models no longer 404s in the modeling editors).
 * Idempotent per definition (an existing latest version is left
 * untouched, so user edits survive restarts) and never fails startup.
 * Engine deployment stays on demand via the deploy/start/evaluate
 * endpoints.
 *
 * <p>Other tenants are not seeded here: the loanDecision DMN /
 * loanCase CMMN pair materialises lazily per tenant on first access
 * via {@link ModelingDefinitionService#ensureSeedDefinitions(String)}
 * (EXP-W5-5), matching the per-tenant {@code ensureSeed} of the
 * modules whose defaults reference those keys. The BPMN sample and
 * the customer/risk models stay default-tenant only, as before.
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
            seed(EngineModelTypes.DMN, ModelingSeedDefinitions.DMN_KEY,
                    ModelingSeedDefinitions.DMN_NAME, ModelingSeedDefinitions.DMN_CONTENT,
                    ModelingSeedDefinitions.DMN_XML);
            seed(EngineModelTypes.BPMN, ModelingSeedDefinitions.BPMN_KEY,
                    ModelingSeedDefinitions.BPMN_NAME, ModelingSeedDefinitions.BPMN_CONTENT,
                    ModelingSeedDefinitions.BPMN_XML);
            seed(EngineModelTypes.CMMN, ModelingSeedDefinitions.CMMN_KEY,
                    ModelingSeedDefinitions.CMMN_NAME, ModelingSeedDefinitions.CMMN_CONTENT,
                    ModelingSeedDefinitions.CMMN_XML);
            seedFromResource(EngineModelTypes.BPMN, ModelingSeedDefinitions.CUSTOMER_BPMN_KEY,
                    ModelingSeedDefinitions.CUSTOMER_BPMN_NAME,
                    ModelingSeedDefinitions.CUSTOMER_BPMN_CONTENT,
                    ModelingSeedDefinitions.CUSTOMER_BPMN_XML_RESOURCE);
            seedFromResource(EngineModelTypes.CMMN, ModelingSeedDefinitions.CUSTOMER_CMMN_KEY,
                    ModelingSeedDefinitions.CUSTOMER_CMMN_NAME,
                    ModelingSeedDefinitions.CUSTOMER_CMMN_CONTENT,
                    ModelingSeedDefinitions.CUSTOMER_CMMN_XML_RESOURCE);
            seedFromResource(EngineModelTypes.DMN, ModelingSeedDefinitions.RISK_DMN_KEY,
                    ModelingSeedDefinitions.RISK_DMN_NAME,
                    ModelingSeedDefinitions.RISK_DMN_CONTENT,
                    ModelingSeedDefinitions.RISK_DMN_XML_RESOURCE);
        } catch (RuntimeException e) {
            log.warn("Modeling seed failed: {}", e.getMessage(), e);
        }
    }

    private void seed(String type, String key, String name, String contentJson, String xml) {
        if (definitionService.exists(EngineDefaults.DEFAULT_TENANT, type, key)) {
            return;
        }
        definitionService.save(EngineDefaults.DEFAULT_TENANT, type, key, name,
                codec.parse(contentJson), xml);
    }

    /**
     * Seeds one definition whose XML is a classpath resource. A missing or
     * unreadable resource only skips this definition (logged) instead of
     * seeding an empty XML or aborting the remaining seeds.
     */
    private void seedFromResource(String type, String key, String name, String contentJson,
                                  String xmlResource) {
        if (definitionService.exists(EngineDefaults.DEFAULT_TENANT, type, key)) {
            return;
        }
        String xml;
        try {
            xml = new ClassPathResource(xmlResource).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("Modeling seed skipped {} '{}': cannot read XML resource {}: {}",
                    type, key, xmlResource, e.getMessage());
            return;
        }
        if (xml == null || xml.isBlank()) {
            log.warn("Modeling seed skipped {} '{}': XML resource {} is empty",
                    type, key, xmlResource);
            return;
        }
        definitionService.save(EngineDefaults.DEFAULT_TENANT, type, key, name,
                codec.parse(contentJson), xml);
    }
}
