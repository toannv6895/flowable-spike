package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Base64;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.example.spike.query.application.QueryAggregationService;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Editor depth batch: template blocks/variables/issues/preview,
 * query builder aggregations + range, action picker fields
 * round-trip, model explorer star/lock/status. Tenant 404 and
 * permission 403 included.
 */
@SpringBootTest(properties =
        "spike.form.files.directory=target/test-editor-depth-files")
class EditorDepthApiTest {

    private static final String DESIGNER =
            "access-forms,access-design,access-modeling,"
                    + "access-modeling-write";
    private static final String WORK_USER = "access-forms";

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private QueryAggregationService aggregations;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant = "ed-" + System.nanoTime();
    private final String other = "ed-other-" + System.nanoTime();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String groups,
            String tenantId, String user) {
        return builder.header("X-User", user)
                .header("X-Tenant", tenantId)
                .header("X-Groups", groups);
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder) {
        return as(builder, DESIGNER, tenant, "olivia");
    }

    private JsonNode call(AbstractMockHttpServletRequestBuilder builder,
                          int expected) throws Exception {
        String body = mvc.perform(builder)
                .andExpect(status().is(expected))
                .andReturn().getResponse().getContentAsString();
        return body.isBlank() ? mapper.createObjectNode()
                : mapper.readTree(body);
    }

    private AbstractMockHttpServletRequestBuilder json(
            AbstractMockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    @Test
    void templateBlocksVariablesIssuesAndPreview() throws Exception {
        // Build blocks -> docx bytes -> deploy as variation.
        JsonNode built = call(as(json(post(
                "/api/platform-api/template-models/letter/editor/build"),
                """
                {"templateType":"document","fileName":"letter.docx",
                 "blocks":[
                   {"type":"heading1","text":"Offer ${customerName}"},
                   {"type":"paragraph","text":"Amount ${amount}."},
                   {"type":"bullet","text":"Note ${note}"},
                   {"type":"table","text":"",
                    "rows":[["Item","${item}"]]}]}
                """)), 200);
        String base64 = built.path("contentBase64").asText();
        assertThat(base64).isNotBlank();
        call(as(json(put("/api/platform-api/template-models/letter"),
                "{\"name\":\"Letter\",\"templateType\":\"document\","
                        + "\"variations\":[{\"fileName\":\"letter.docx\","
                        + "\"contentBase64\":\"" + base64 + "\"}]}")), 200);

        JsonNode inspected = call(as(json(post(
                "/api/platform-api/template-models/letter/editor/inspect"),
                """
                {"templateType":"document",
                 "mockVariables":{"customerName":"Olivia","amount":"100"}}
                """)), 200);
        assertThat(inspected.path("blocks")).hasSize(4);
        assertThat(inspected.path("blocks").get(0).path("type").asText())
                .isEqualTo("heading1");
        assertThat(inspected.path("blocks").get(3).path("rows").get(0)
                .get(1).asText()).isEqualTo("${item}");
        List<String> variables = new java.util.ArrayList<>();
        inspected.path("variables").forEach(v ->
                variables.add(v.path("name").asText()));
        assertThat(variables).contains("customerName", "amount", "note",
                "item");
        // Missing mock values are issues, preview still renders.
        assertThat(inspected.path("issues").toString())
                .contains("MISSING_MOCK_VALUE", "note");
        assertThat(inspected.path("previewText").asText())
                .contains("Olivia", "«note»");
        byte[] pdf = Base64.getDecoder().decode(
                inspected.path("previewPdfBase64").asText());
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            assertThat(new PDFTextStripper().getText(doc))
                    .contains("Olivia");
        }
        // Unbalanced if + unclosed placeholder in a text draft.
        JsonNode draft = call(as(json(post(
                "/api/platform-api/template-models/draft/editor/inspect"),
                "{\"templateType\":\"text\",\"contentBase64\":\""
                        + Base64.getEncoder().encodeToString(
                                "{{#if x}}\nHi ${name"
                                        .getBytes(
                                                java.nio.charset
                                                        .StandardCharsets
                                                        .UTF_8))
                        + "\"}")), 200);
        assertThat(draft.path("issues").toString())
                .contains("UNBALANCED_IF");
        // Other tenant: stored template is 404, work user cannot build.
        call(as(json(post(
                "/api/platform-api/template-models/letter/editor/inspect"),
                "{\"templateType\":\"document\"}"), DESIGNER, other,
                "olivia"), 404);
        call(as(json(post(
                "/api/platform-api/template-models/letter/editor/build"),
                "{\"templateType\":\"text\",\"blocks\":"
                        + "[{\"type\":\"paragraph\",\"text\":\"x\"}]}"),
                WORK_USER, tenant, "olivia"), 403);
    }

    @Test
    void queryBuilderAggregationsAndRange() throws Exception {
        String content = """
                {"name":"By status","type":"template-query",
                 "subType":"safe-query","sourceIndex":"case-instances",
                 "parameters":{"status":{"type":"string","index":0}},
                 "sortParameters":{"startTime":{"order":"desc"}},
                 "templateFilter":"{\\"bool\\":{\\"must\\":[{\\"range\\":{\\"variables.amount\\":{\\"gte\\":100}}}]}}",
                 "builder":{"conditions":[{"field":"variables.amount",
                   "operator":"gte","value":"100"}]},
                 "aggregations":[
                   {"name":"byStatus","type":"terms",
                    "field":"businessStatus","size":5},
                   {"name":"total","type":"count"},
                   {"name":"avgAmount","type":"avg",
                    "field":"variables.amount"}]}
                """;
        JsonNode deployed = call(as(json(put(
                "/api/platform-api/query-models/byStatus"), content)), 200);
        assertThat(deployed.path("content").path("builder")
                .path("conditions")).hasSize(1);
        assertThat(deployed.path("content").path("aggregations"))
                .hasSize(3);
        JsonNode run = call(as(json(post(
                "/api/search/query-case-instances/query/byStatus"),
                "{\"parameters\":{},\"page\":0,\"perPage\":10}")), 200);
        assertThat(run.path("aggregations").path("total").get(0)
                .path("docCount").asLong()).isEqualTo(0);
        // Aggregation math over real rows (unit seam).
        JsonNode aggContent = mapper.readTree(content);
        Map<String, Object> computed = aggregations.compute(aggContent,
                List.of(
                        Map.of("businessStatus", "OPEN",
                                "variables", Map.of("amount", 100)),
                        Map.of("businessStatus", "OPEN",
                                "variables", Map.of("amount", 300)),
                        Map.of("businessStatus", "DONE",
                                "variables", Map.of("amount", 200))));
        assertThat(computed.toString()).contains("OPEN", "docCount=2");
        assertThat(computed.get("avgAmount").toString())
                .contains("value=200.0");
        // Invalid aggregation type is rejected at deploy.
        call(as(json(put("/api/platform-api/query-models/badAgg"),
                content.replace("\"terms\"", "\"bogus\""))), 400);
        // Other tenant cannot read the query model.
        call(as(get("/api/platform-api/query-models/byStatus"),
                DESIGNER, other, "olivia"), 404);
    }

    @Test
    void actionPickerFieldsRoundTrip() throws Exception {
        String content = """
                {"name":"Cancel","botKey":"cmmn-cancel-case-bot",
                 "scopeType":"cmmn","channels":["menu","quick-menu"],
                 "mappedTypes":["loanCase"],"mappedSubTypes":["retail"],
                 "mappedStates":["ACTIVE"],"mappedSubStates":["review"],
                 "permissionGroups":["approvers"],
                 "permissionUserIdentityLinkTypes":["assignee"],
                 "form":{"key":"loanApplication"},
                 "confirmationMessage":"Cancel this case?",
                 "labels":{"vi":{"name":"Hủy hồ sơ",
                    "confirmation":"Hủy hồ sơ này?"},
                   "en":{"name":"Cancel case",
                    "confirmation":"Cancel this case?"}},
                 "config":{"reasonRequired":true,"priority":"high"}}
                """;
        JsonNode deployed = call(as(json(put(
                "/api/platform-api/action-models/cancelPicker"),
                content)), 200);
        JsonNode roundTrip = deployed.path("content");
        assertThat(roundTrip.path("mappedSubStates").get(0).asText())
                .isEqualTo("review");
        assertThat(roundTrip.path("labels").path("vi").path("name")
                .asText()).isEqualTo("Hủy hồ sơ");
        assertThat(roundTrip.path("config").path("reasonRequired")
                .asBoolean()).isTrue();
        call(as(json(put("/api/platform-api/action-models/badLabels"),
                content.replace("\"vi\"", "\"fr\""))), 400);
        call(as(get("/api/platform-api/action-models/cancelPicker"),
                DESIGNER, other, "olivia"), 404);
    }

    @Test
    void explorerStarLockAndStatus() throws Exception {
        call(as(json(post("/api/design/workspaces"),
                "{\"key\":\"ws1\",\"name\":\"WS\"}")), 200);
        call(as(json(post("/api/design/apps"),
                "{\"key\":\"app1\",\"name\":\"App\","
                        + "\"workspaceKey\":\"ws1\"}")), 200);
        JsonNode model = call(as(json(post("/api/design/models"),
                "{\"key\":\"loanForm\",\"name\":\"Loan Form\","
                        + "\"type\":\"form\",\"workspaceKey\":\"ws1\","
                        + "\"appKey\":\"app1\"}")), 200);
        assertThat(model.path("status").asText()).isEqualTo("modified");
        assertThat(model.path("updatedBy").asText()).isEqualTo("olivia");
        JsonNode starred = call(as(json(post(
                "/api/design/models/loanForm/star"),
                "{\"type\":\"form\",\"starred\":true}")), 200);
        assertThat(starred.path("starred").asBoolean()).isTrue();
        JsonNode locked = call(as(json(post(
                "/api/design/models/loanForm/lock"),
                "{\"type\":\"form\",\"locked\":true}")), 200);
        assertThat(locked.path("lockedBy").asText()).isEqualTo("olivia");
        // Fail-closed (2026-12-23): olivia owns app1 by bootstrap;
        // bob needs an explicit editor assignment first.
        call(as(json(post("/api/design/governance/apps/app1/roles"),
                "{\"key\":\"editor\",\"permissions\":"
                + "[\"view\",\"edit\"]}")), 200);
        call(as(json(post(
                "/api/design/governance/apps/app1/roles/assignments"),
                "{\"roleKey\":\"editor\",\"subjectType\":\"user\","
                + "\"subjectKey\":\"bob\"}")), 200);
        // Another non-admin user cannot unlock or steal the lock.
        call(as(json(post("/api/design/models/loanForm/lock"),
                "{\"type\":\"form\",\"locked\":false}"),
                DESIGNER, tenant, "bob"), 409);
        // Invalid inline XML reads invalid in the explorer list.
        call(as(json(post("/api/design/models"),
                "{\"key\":\"broken\",\"name\":\"Broken\","
                        + "\"type\":\"bpmn\",\"workspaceKey\":\"ws1\","
                        + "\"appKey\":\"app1\","
                        + "\"content\":\"<bpmn><unclosed\"}")), 200);
        JsonNode list = call(as(get(
                "/api/design/models?appKey=app1")), 200);
        assertThat(list.toString()).contains("\"invalid\":true",
                "\"starred\":true", "\"lockedBy\":\"olivia\"");
        // Other tenant sees nothing / 404; work user cannot star.
        JsonNode otherList = call(as(get(
                "/api/design/models?appKey=app1"),
                DESIGNER, other, "olivia"), 200);
        assertThat(otherList).isEmpty();
        call(as(get("/api/design/models/loanForm?type=form"),
                DESIGNER, other, "olivia"), 404);
        call(as(json(post("/api/design/models/loanForm/star"),
                "{\"type\":\"form\",\"starred\":false}"),
                WORK_USER, tenant, "olivia"), 403);
    }
}
