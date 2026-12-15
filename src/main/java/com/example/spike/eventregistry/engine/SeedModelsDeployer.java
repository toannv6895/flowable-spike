package com.example.spike.eventregistry.engine;

import com.example.spike.eventregistry.application.ChannelDefinitionService;
import com.example.spike.eventregistry.application.EventDefinitionService;
import com.example.spike.eventregistry.domain.EventDefaults;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.engine.RepositoryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Deploys the seed BPMN/CMMN models that consume/publish the seed events,
 * under the default tenant so event correlation subscriptions match the
 * tenant of the seed event/channel definitions. Runs after the definition
 * services have seeded (constructor dependency), once per database.
 */
@Component
@Order(50)
public class SeedModelsDeployer implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(SeedModelsDeployer.class);
    private static final String DEPLOYMENT_NAME = "channel-event-seed-models";

    private final RepositoryService repositoryService;
    private final CmmnRepositoryService cmmnRepositoryService;

    public SeedModelsDeployer(RepositoryService repositoryService,
                              CmmnRepositoryService cmmnRepositoryService,
                              EventDefinitionService eventDefinitionService,
                              ChannelDefinitionService channelDefinitionService) {
        this.repositoryService = repositoryService;
        this.cmmnRepositoryService = cmmnRepositoryService;
        // Dependencies only: ensure seed event/channel definitions exist first.
        LOG.debug("Seed definitions ready: {} events, {} channels",
                eventDefinitionService.list(EventDefaults.DEFAULT_TENANT).size(),
                channelDefinitionService.list(EventDefaults.DEFAULT_TENANT).size());
    }

    @Override
    public void run(ApplicationArguments args) {
        boolean processDeployed = repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey("loanEventProcess")
                .processDefinitionTenantId(EventDefaults.DEFAULT_TENANT)
                .count() > 0;
        if (!processDeployed) {
            repositoryService.createDeployment()
                    .name(DEPLOYMENT_NAME)
                    .tenantId(EventDefaults.DEFAULT_TENANT)
                    .addClasspathResource("eventregistry-seed/loan-event-process.bpmn20.xml")
                    .addClasspathResource("eventregistry-seed/loan-notifier.bpmn20.xml")
                    .deploy();
            LOG.info("Deployed seed BPMN event models for tenant {}",
                    EventDefaults.DEFAULT_TENANT);
        }
        boolean caseDeployed = cmmnRepositoryService.createCaseDefinitionQuery()
                .caseDefinitionKey("loanEventCase")
                .caseDefinitionTenantId(EventDefaults.DEFAULT_TENANT)
                .count() > 0;
        if (!caseDeployed) {
            cmmnRepositoryService.createDeployment()
                    .name(DEPLOYMENT_NAME)
                    .tenantId(EventDefaults.DEFAULT_TENANT)
                    .addClasspathResource("eventregistry-seed/loan-event-case.cmmn")
                    .deploy();
            LOG.info("Deployed seed CMMN event model for tenant {}",
                    EventDefaults.DEFAULT_TENANT);
        }
    }
}
