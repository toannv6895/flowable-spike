package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.example.spike.design.application.SecurityPolicyService;
import com.example.spike.design.application.SequenceService;
import com.example.spike.engineshared.api.EngineException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Must batch: sequence registry CRUD + concurrency-safe runtime
 * allocation, undefined security policy blocks (422), and app package
 * atomicity (snapshot-phase abort deploys nothing; deploy-phase
 * failure compensates from the baseline package -> ROLLED_BACK, or
 * FAILED with NO_PREVIOUS_SNAPSHOT on a first deploy).
 */
// Governance fail-closed fixture: explicit designer-group legacy
// owner opt-in + isolated DB (shipped default is group:admin).
@SpringBootTest(properties = {
        "spike.governance.legacy-app-owner=group:access-modeling-write",
        "spring.datasource.url=jdbc:h2:mem:govfix-designmust;DB_CLOSE_DELAY=-1"})
class DesignMustBatchTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String WRITE = "access-modeling-write";
    private static final String DESIGN = "/api/design";
    private static final String MODELING = "/api/modeling/definitions";

    @Autowired private WebApplicationContext context;
    @Autowired private SequenceService sequenceService;
    @Autowired private SecurityPolicyService securityPolicies;
    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    // --- sequences ---

    @Test
    void sequenceCrudNextBatchAndTenantIsolation() throws Exception {
        String key = "orderSeq" + System.nanoTime();
        mockMvc.perform(post(DESIGN + "/sequences")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"" + key
                                + "\",\"name\":\"Orders\",\"startValue\":100,"
                                + "\"incrementBy\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentValue").value(100))
                .andExpect(jsonPath("$.version").value(1));
        // Duplicate create conflicts; read-only group cannot create.
        mockMvc.perform(post(DESIGN + "/sequences")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"" + key + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode")
                        .value("DESIGN_SEQUENCE_EXISTS"));
        mockMvc.perform(post(DESIGN + "/sequences")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "access-design")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"" + key + "x\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post(DESIGN + "/sequences/" + key + "/next")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "access-design"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.value").value(100))
                .andExpect(jsonPath("$.nextValue").value(105));
        mockMvc.perform(post(DESIGN + "/sequences/" + key + "/next")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "access-design")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"count\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.values[0]").value(105))
                .andExpect(jsonPath("$.values[2]").value(115))
                .andExpect(jsonPath("$.nextValue").value(120));

        // Redefine keeps the counter; explicit reset moves it.
        mockMvc.perform(put(DESIGN + "/sequences/" + key)
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Orders v2\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentValue").value(120))
                .andExpect(jsonPath("$.version").value(2));
        mockMvc.perform(put(DESIGN + "/sequences/" + key)
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reset\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentValue").value(100));

        // Tenant isolation + delete.
        mockMvc.perform(get(DESIGN + "/sequences/" + key)
                        .header(USER, "other").header(TENANT, "other-tenant")
                        .header(GROUPS, WRITE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode")
                        .value("DESIGN_SEQUENCE_NOT_FOUND"));
        mockMvc.perform(delete(DESIGN + "/sequences/" + key)
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(true));
        mockMvc.perform(post(DESIGN + "/sequences/" + key + "/next")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isNotFound());
    }

    @Test
    void sequenceNextIsConcurrencySafe() throws Exception {
        String key = "concSeq" + System.nanoTime();
        sequenceService.create("default", objectMapper.readTree(
                "{\"key\":\"" + key + "\",\"startValue\":1}"));
        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<Long>> tasks = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                tasks.add(() -> sequenceService.next("default", key).value());
            }
            List<Long> values = new ArrayList<>();
            for (Future<Long> future : pool.invokeAll(tasks)) {
                values.add(future.get());
            }
            assertThat(values).hasSize(threads);
            assertThat(Set.copyOf(values)).hasSize(threads);
            assertThat(values.stream().mapToLong(Long::longValue).min()
                    .orElseThrow()).isEqualTo(1L);
            assertThat(values.stream().mapToLong(Long::longValue).max()
                    .orElseThrow()).isEqualTo((long) threads);
        } finally {
            pool.shutdownNow();
        }
        assertThat(sequenceService.getRequired("default", key).currentValue())
                .isEqualTo(threads + 1L);
    }

    // --- security policy undefined blocks ---

    @Test
    void undefinedSecurityPolicyBlocksEveryone() throws Exception {
        String missing = "noSuchPolicy" + System.nanoTime();
        assertThatThrownBy(() -> securityPolicies.enforce("default",
                Set.of("admin"), Set.of(missing), "start process"))
                .isInstanceOf(EngineException.class)
                .satisfies(e -> {
                    EngineException ex = (EngineException) e;
                    assertThat(ex.getStatus()).isEqualTo(422);
                    assertThat(ex.getErrorCode())
                            .isEqualTo("DESIGN_SECURITY_POLICY_UNDEFINED");
                });
        // Even the dev/system caller (no groups) is blocked.
        assertThatThrownBy(() -> securityPolicies.enforce("default",
                Set.of(), Set.of(missing), "start process"))
                .isInstanceOf(EngineException.class);
        // Defined policy still enforces groups as before.
        String key = "definedPolicy" + System.nanoTime();
        securityPolicies.save("default", objectMapper.readTree(
                "{\"key\":\"" + key + "\",\"allowedGroups\":[\"reviewers\"]}"));
        assertThat(securityPolicies.enforce("default", Set.of("reviewers"),
                Set.of(key), "start process")).isEmpty();
        assertThatThrownBy(() -> securityPolicies.enforce("default",
                Set.of("others"), Set.of(key), "start process"))
                .isInstanceOf(EngineException.class)
                .satisfies(e -> assertThat(((EngineException) e).getStatus())
                        .isEqualTo(403));
    }

    // --- app package atomicity ---

    @Test
    void packageSnapshotFailureDeploysNothing() throws Exception {
        String suffix = String.valueOf(System.nanoTime());
        String workspace = "atomicWs" + suffix;
        String app = "atomicApp" + suffix;
        String processKey = "atomicProcess" + suffix;
        createWorkspaceApp(workspace, app);
        saveModeling(processKey, simpleProcessXml(processKey, "Review V1"));
        registerModel(workspace, app, "bpmn", processKey);
        registerModel(workspace, app, "form",
                "missingForm" + suffix);

        JsonNode result = packagePost(app, "/package/deploy", workspace);
        assertThat(result.path("status").asText()).isEqualTo("FAILED");
        assertThat(modelEntry(result, "bpmn", processKey).path("status")
                .asText()).isEqualTo("SKIPPED");
        assertThat(modelEntry(result, "form", "missingForm" + suffix)
                .path("status").asText()).isEqualTo("FAILED");
        assertThat(result.path("message").asText())
                .contains("no model was deployed");
    }

    @Test
    void packageDeployFailureCompensatesToRolledBack() throws Exception {
        String suffix = String.valueOf(System.nanoTime());
        String workspace = "compWs" + suffix;
        String app = "compApp" + suffix;
        String processKey = "compProcess" + suffix;
        createWorkspaceApp(workspace, app);
        saveModeling(processKey, simpleProcessXml(processKey, "Review V1"));
        // Own form (not the seed) so redeploys do not bump seed versions
        // other tests assert on in the shared test database.
        String formKey = "compForm" + suffix;
        mockMvc.perform(post("/api/forms")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "access-forms,access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"" + formKey
                                + "\",\"name\":\"Comp Form\","
                                + "\"components\":[{\"id\":\"title\","
                                + "\"type\":\"text\",\"variable\":\"title\"}],"
                                + "\"outcomes\":[{\"value\":\"submit\","
                                + "\"primary\":true}]}"))
                .andExpect(status().isOk());
        registerModel(workspace, app, "form", formKey);
        registerModel(workspace, app, "bpmn", processKey);

        JsonNode v1 = packagePost(app, "/package/deploy", workspace);
        assertThat(v1.path("status").asText()).isEqualTo("DEPLOYED");

        // Break the process definition: snapshot still works, deploy
        // fails after the form already redeployed. Saving over the
        // existing definition requires its current version
        // (overwrite protection is not opt-in).
        saveModeling(processKey, "<bpmn:definitions><broken", 1);
        JsonNode v2 = packagePost(app, "/package/deploy", workspace);
        assertThat(v2.path("version").asInt()).isEqualTo(2);
        assertThat(v2.path("status").asText()).isEqualTo("ROLLED_BACK");
        assertThat(v2.path("baselineVersion").asInt()).isEqualTo(1);
        JsonNode form = modelEntry(v2, "form", formKey);
        assertThat(form.path("status").asText()).isEqualTo("DEPLOYED");
        assertThat(form.path("compensation").asText())
                .isEqualTo("ROLLED_BACK");
        JsonNode bpmn = modelEntry(v2, "bpmn", processKey);
        assertThat(bpmn.path("status").asText()).isEqualTo("FAILED");
        assertThat(bpmn.path("compensation").asText())
                .isEqualTo("ROLLED_BACK");
        // The modeling definition itself is restored to the V1 snapshot.
        MvcResult definition = mockMvc.perform(
                        get(MODELING + "/bpmn/" + processKey)
                                .header(USER, "olivia")
                                .header(TENANT, "default")
                                .header(GROUPS, WRITE))
                .andExpect(status().isOk()).andReturn();
        assertThat(read(definition).path("xml").asText())
                .contains("Review V1");
    }

    @Test
    void packageFirstDeployFailureIsFailedWithoutBaseline()
            throws Exception {
        String suffix = String.valueOf(System.nanoTime());
        String workspace = "firstWs" + suffix;
        String app = "firstApp" + suffix;
        String processKey = "firstProcess" + suffix;
        createWorkspaceApp(workspace, app);
        saveModeling(processKey, "<bpmn:definitions><broken");
        registerModel(workspace, app, "bpmn", processKey);

        JsonNode result = packagePost(app, "/package/deploy", workspace);
        assertThat(result.path("status").asText()).isEqualTo("FAILED");
        JsonNode bpmn = modelEntry(result, "bpmn", processKey);
        assertThat(bpmn.path("status").asText()).isEqualTo("FAILED");
        assertThat(bpmn.path("compensation").asText())
                .isEqualTo("NO_PREVIOUS_SNAPSHOT");
    }

    // --- helpers ---

    private void createWorkspaceApp(String workspace, String app)
            throws Exception {
        designPost("/workspaces", "{\"key\":\"" + workspace
                + "\",\"name\":\"WS\"}");
        designPost("/apps", "{\"key\":\"" + app + "\",\"name\":\"App\","
                + "\"workspaceKey\":\"" + workspace + "\"}");
    }

    private void saveModeling(String key, String xml) throws Exception {
        saveModeling(key, xml, null);
    }

    private void saveModeling(String key, String xml,
                              Integer expectedVersion) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "bpmn");
        body.put("key", key);
        body.put("name", key);
        body.put("content", objectMapper.readTree(
                "{\"nodes\":[{\"id\":\"start\",\"type\":\"startEvent\","
                        + "\"props\":{}},{\"id\":\"review\","
                        + "\"type\":\"userTask\",\"props\":{}},"
                        + "{\"id\":\"end\",\"type\":\"endEvent\",\"props\":{}}],"
                        + "\"edges\":[{\"id\":\"f1\",\"source\":\"start\","
                        + "\"target\":\"review\"},{\"id\":\"f2\","
                        + "\"source\":\"review\",\"target\":\"end\"}]}"));
        body.put("xml", xml);
        if (expectedVersion != null) {
            body.put("expectedVersion", expectedVersion);
        }
        mockMvc.perform(post(MODELING).header(USER, "olivia")
                        .header(TENANT, "default").header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());
    }

    private String simpleProcessXml(String key, String taskName) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    id="Defs" targetNamespace="http://example">
                  <bpmn:process id="%s" isExecutable="true">
                    <bpmn:startEvent id="start"/>
                    <bpmn:userTask id="review" name="%s"/>
                    <bpmn:endEvent id="end"/>
                    <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <bpmn:sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                  </bpmn:process>
                </bpmn:definitions>
                """.formatted(key, taskName);
    }

    /**
     * Registers a model into the app the way a client must now:
     * saving a definition through the modeling/form API already
     * auto-registers it in the default app (ensureModel), so
     * assigning it here is a save over an existing registry model
     * and requires the loaded version (expectedVersion); a model
     * that does not exist yet is created without one.
     */
    private void registerModel(String workspace, String app, String type,
                               String key) throws Exception {
        MvcResult current = mockMvc.perform(
                        get(DESIGN + "/models/" + key)
                                .param("type", type)
                                .header(USER, "olivia")
                                .header(TENANT, "default")
                                .header(GROUPS, WRITE))
                .andReturn();
        String body = modelBody(workspace, app, type, key);
        if (current.getResponse().getStatus() == 200) {
            int version = read(current).path("version").asInt();
            body = body.substring(0, body.length() - 1)
                    + ",\"expectedVersion\":" + version + "}";
        } else {
            assertThat(current.getResponse().getStatus())
                    .as(current.getResponse().getContentAsString())
                    .isEqualTo(404);
        }
        designPost("/models", body);
    }

    private String modelBody(String workspace, String app, String type,
                             String key) {
        return "{\"key\":\"" + key + "\",\"name\":\"" + key
                + "\",\"type\":\"" + type + "\",\"workspaceKey\":\""
                + workspace + "\",\"appKey\":\"" + app
                + "\",\"refKey\":\"" + key + "\"}";
    }

    private void designPost(String path, String body) throws Exception {
        mockMvc.perform(post(DESIGN + path)
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
    }

    private JsonNode packagePost(String app, String path, String workspace)
            throws Exception {
        MvcResult result = mockMvc.perform(post(DESIGN + "/apps/" + app + path)
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workspaceKey\":\"" + workspace + "\"}"))
                .andExpect(status().isOk()).andReturn();
        return read(result);
    }

    private JsonNode modelEntry(JsonNode manifest, String type, String key) {
        for (JsonNode model : manifest.path("models")) {
            if (type.equals(model.path("type").asText())
                    && key.equals(model.path("key").asText())) {
                return model;
            }
        }
        throw new AssertionError("No model " + type + "/" + key
                + " in " + manifest);
    }

    private JsonNode read(MvcResult result) throws Exception {
        return objectMapper.readTree(
                result.getResponse().getContentAsString());
    }
}
