package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.example.spike.content.api.ContentFileService;
import com.example.spike.content.api.LegacyFormFilePort;
import com.example.spike.content.api.MetadataFormPort;
import com.example.spike.content.api.TemplateUsagePort;
import com.example.spike.design.application.DesignRegistryService;
import com.example.spike.form.api.FormDefinitions;
import com.example.spike.form.api.FormDefaults;
import com.example.spike.form.api.ModelRegistryPort;
import com.example.spike.form.api.PageDefinitionPort;
import com.example.spike.form.api.SecurityPolicyPort;
import com.example.spike.form.api.TaskHistoryPort;
import com.example.spike.form.application.FormDefinitionService;
import com.example.spike.page.api.PageAccessPort;
import com.example.spike.page.api.PageDefinitions;
import com.example.spike.page.api.WorkDatasourcePort;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.AopProxyUtils;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Step 4 constructor-graph proof (adversarial M5): the full context
 * starts with every driven-port adapter wired (no bean cycle), the
 * FormDefinitionService self proxy still carries the REQUIRES_NEW
 * seed transaction now that the bean also implements FormDefinitions,
 * seed-on-touch materialises through the contract, and a deploy
 * through FormDefinitions registers the design model immediately
 * (registry join-transaction semantics).
 */
@SpringBootTest
class Step4ContextSeedTest {

    @Autowired private ApplicationContext context;
    @Autowired private FormDefinitions formDefinitions;
    @Autowired private FormDefinitionService formDefinitionService;
    @Autowired private DesignRegistryService registry;

    @Test
    void contextWiresEveryStep4PortExactlyOnce() {
        assertThat(context.getBeansOfType(MetadataFormPort.class)).hasSize(1);
        assertThat(context.getBeansOfType(LegacyFormFilePort.class)).hasSize(1);
        assertThat(context.getBeansOfType(TemplateUsagePort.class)).hasSize(1);
        assertThat(context.getBeansOfType(PageDefinitionPort.class)).hasSize(1);
        assertThat(context.getBeansOfType(TaskHistoryPort.class)).hasSize(1);
        assertThat(context.getBeansOfType(SecurityPolicyPort.class)).hasSize(1);
        assertThat(context.getBeansOfType(WorkDatasourcePort.class)).hasSize(1);
        assertThat(context.getBeansOfType(PageAccessPort.class)).hasSize(1);
        assertThat(context.getBeansOfType(ContentFileService.class)).hasSize(1);
        assertThat(context.getBeansOfType(PageDefinitions.class)).hasSize(1);
        // One adapter bean serves both ModelRegistryPort contracts.
        assertThat(context.getBeansOfType(ModelRegistryPort.class)).hasSize(1);
        assertThat(context.getBeansOfType(
                com.example.spike.page.api.ModelRegistryPort.class)).hasSize(1);
        assertThat(context.containsBean("filesystemFormFileStorage")
                || context.containsBean("s3FormFileStorage")).isTrue();
    }

    @Test
    void seedTxProxyAndSeedOnTouchThroughContract() throws Exception {
        assertThat(AopUtils.isAopProxy(formDefinitionService)).isTrue();
        assertThat(AopProxyUtils.ultimateTargetClass(formDefinitionService))
                .isEqualTo(FormDefinitionService.class);
        Transactional seedTx = FormDefinitionService.class
                .getMethod("seedTx", String.class)
                .getAnnotation(Transactional.class);
        assertThat(seedTx).isNotNull();
        assertThat(seedTx.propagation()).isEqualTo(Propagation.REQUIRES_NEW);
        String tenant = "step4seed" + UUID.randomUUID().toString()
                .replace("-", "").substring(0, 12);
        JsonNode seed = formDefinitions.getRequired(tenant,
                FormDefaults.SEED_FORM_KEY, null);
        assertThat(seed.path("key").asString())
                .isEqualTo(FormDefaults.SEED_FORM_KEY);
        // Second touch reads the materialised row, same definition.
        assertThat(formDefinitions.getRequired(tenant,
                FormDefaults.SEED_FORM_KEY, null)).isEqualTo(seed);
    }

    @Test
    void deployThroughContractRegistersDesignModelImmediately()
            throws Exception {
        String tenant = "step4deploy" + UUID.randomUUID().toString()
                .replace("-", "").substring(0, 12);
        String key = "step4Form" + UUID.randomUUID().toString()
                .replace("-", "").substring(0, 8);
        JsonNode content = new ObjectMapper().readTree(
                "{\"key\":\"" + key + "\",\"name\":\"Step4 Form\","
                        + "\"components\":[{\"id\":\"c1\",\"type\":\"text\","
                        + "\"variable\":\"applicant\",\"label\":\"Applicant\"}]}");
        formDefinitions.deploy(tenant, content);
        assertThat(registry.getModel(tenant, key, "form"))
                .containsEntry("key", key);
    }
}
