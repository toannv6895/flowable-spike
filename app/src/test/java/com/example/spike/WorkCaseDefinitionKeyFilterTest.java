package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.example.spike.work.application.WorkInstanceService;

/**
 * Case list definitionKey pushdown: the page and server total must
 * reflect the filter on every branch (open, completed, all), so a
 * caller with 20+ instances of another case key still gets every
 * matching row of the requested key.
 */
@SpringBootTest
class WorkCaseDefinitionKeyFilterTest {

    @Autowired private WebApplicationContext context;
    @Autowired private CmmnRepositoryService cmmnRepositoryService;
    @Autowired private CmmnRuntimeService cmmnRuntimeService;
    @Autowired private WorkInstanceService workInstanceService;

    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "d9-case-" + System.nanoTime();
    private final String alphaKey = "d9Alpha" + System.nanoTime();
    private final String betaKey = "d9Beta" + System.nanoTime();
    private final List<String> alphaIds = new ArrayList<>();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        cmmnRepositoryService.createDeployment().tenantId(tenant)
                .addString("alpha.cmmn", cmmn(alphaKey))
                .addString("beta.cmmn", cmmn(betaKey))
                .deploy();
        for (int i = 0; i < 25; i++) {
            alphaIds.add(startCase(alphaKey));
        }
        for (int i = 0; i < 3; i++) {
            startCase(betaKey);
        }
    }

    private String startCase(String key) {
        return cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey(key).tenantId(tenant).start().getId();
    }

    private String cmmn(String key) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:flowable="http://flowable.org/cmmn"
                             targetNamespace="http://example.com/spike">
                  <case id="%s" name="%s">
                    <casePlanModel id="plan" name="Plan">
                      <planItem id="piReview" definitionRef="reviewTask"/>
                      <humanTask id="reviewTask" name="Review" flowable:assignee="alice"/>
                    </casePlanModel>
                  </case>
                </definitions>
                """.formatted(key, key);
    }

    private JsonNode getCases(String query) throws Exception {
        String body = mvc.perform(get("/api/work/case-instances" + query)
                        .header("X-User", "alice")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "access-forms"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body);
    }

    @Test
    void openListPushesDefinitionKeyToPageAndTotal() throws Exception {
        JsonNode beta = getCases(
                "?start=0&size=20&filter=open&definitionKey=" + betaKey);
        assertThat(beta.path("total").asInt()).isEqualTo(3);
        assertThat(beta.path("items").size()).isEqualTo(3);
        beta.path("items").forEach(i ->
                assertThat(i.path("definitionKey").asString()).isEqualTo(betaKey));

        JsonNode alphaPage1 = getCases(
                "?start=0&size=20&filter=open&definitionKey=" + alphaKey);
        assertThat(alphaPage1.path("total").asInt()).isEqualTo(25);
        assertThat(alphaPage1.path("items").size()).isEqualTo(20);

        JsonNode alphaPage2 = getCases(
                "?start=20&size=20&filter=open&definitionKey=" + alphaKey);
        assertThat(alphaPage2.path("items").size()).isEqualTo(5);
        alphaPage2.path("items").forEach(i ->
                assertThat(i.path("definitionKey").asString()).isEqualTo(alphaKey));
    }

    @Test
    void completedAndAllFiltersAlsoApplyDefinitionKey() throws Exception {
        for (int i = 0; i < 4; i++) {
            cmmnRuntimeService.terminateCaseInstance(alphaIds.get(i));
        }
        cmmnRuntimeService.terminateCaseInstance(startCase(betaKey));

        Map<String, Object> completed = workInstanceService.caseInstances(
                tenant, "alice", Set.of("access-forms"), 0, 20, null,
                "completed", betaKey);
        assertThat(((Number) completed.get("total")).intValue()).isEqualTo(1);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> completedItems =
                (List<Map<String, Object>>) completed.get("items");
        assertThat(completedItems).hasSize(1);
        assertThat(completedItems.get(0).get("definitionKey"))
                .isEqualTo(betaKey);

        Map<String, Object> all = workInstanceService.caseInstances(
                tenant, "alice", Set.of("access-forms"), 0, 50, null,
                "all", betaKey);
        assertThat(((Number) all.get("total")).intValue()).isEqualTo(4);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> allItems =
                (List<Map<String, Object>>) all.get("items");
        assertThat(allItems).hasSize(4).allSatisfy(item ->
                assertThat(item.get("definitionKey")).isEqualTo(betaKey));
    }
}
