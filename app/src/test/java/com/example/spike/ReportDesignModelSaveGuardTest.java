package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import com.example.spike.design.api.AppPackages;
import com.example.spike.design.api.DesignException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Vòng 9 regression (PARTIAL vòng 8): a report definition with
 * a mistyped parameter default (NUMBER "abc-sai") saved straight
 * through POST /api/design/models persisted and bumped the model
 * version, bypassing the validate/draft/render gate. Every
 * design-model save path now refuses it server-side with the
 * sanitized REPORT_PARAMETER_DEFAULT code and no version bump;
 * other model types are not judged by the report gate.
 */
@SpringBootTest(properties =
        "spike.governance.legacy-app-owner=group:access-modeling-write")
class ReportDesignModelSaveGuardTest {

    private static final String DESIGNER = "access-modeling-write";
    private static final String ADMIN =
            "access-modeling-write,access-forms,access-design";

    @Autowired private WebApplicationContext context;
    @Autowired private AppPackages packages;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private ObjectNode definition(String key, String type,
                                  String defaultValue) {
        ObjectNode def = mapper.createObjectNode();
        def.put("key", key);
        ObjectNode param = def.putArray("parameters").addObject();
        param.put("key", "tham_so_1");
        param.put("label", "Tỷ lệ");
        param.put("type", type);
        param.put("required", false);
        if (defaultValue != null) {
            param.put("defaultValue", defaultValue);
        }
        return def;
    }

    private MvcResult postModel(String tenant, String groups,
                                ObjectNode body) throws Exception {
        return mvc.perform(post("/api/design/models")
                        .header("X-User", "alice")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", groups)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body)))
                .andReturn();
    }

    private ObjectNode modelBody(String key, String type,
                                 Integer expectedVersion) {
        ObjectNode body = mapper.createObjectNode();
        body.put("key", key);
        body.put("name", key);
        body.put("type", type);
        body.put("workspaceKey", "default");
        body.put("appKey", "loanApp");
        if (expectedVersion != null) {
            body.put("expectedVersion", expectedVersion);
        }
        return body;
    }

    private JsonNode getModel(String key, String type)
            throws Exception {
        MvcResult result = mvc.perform(
                        get("/api/design/models/" + key)
                                .param("type", type)
                                .header("X-User", "alice")
                                .header("X-Tenant", "default")
                                .header("X-Groups", DESIGNER))
                .andReturn();
        assertThat(result.getResponse().getStatus())
                .isEqualTo(200);
        return mapper.readTree(
                result.getResponse().getContentAsString());
    }

    private static void assertParameterDefaultRefusal(
            MvcResult result) throws Exception {
        String text = result.getResponse().getContentAsString();
        assertThat(result.getResponse().getStatus())
                .as("body=%s", text).isEqualTo(400);
        assertThat(text).contains("REPORT_PARAMETER_DEFAULT");
        assertThat(text).doesNotContain("abc-sai");
    }

    @Test
    void directRegistrySaveRefusesMistypedDefaultNoVersionBump()
            throws Exception {
        String key = "reportGuardRep";
        ObjectNode create = modelBody(key, "report", null);
        create.put("content", mapper.writeValueAsString(
                definition(key, "NUMBER", "12.5")));
        MvcResult created = postModel("default", DESIGNER, create);
        assertThat(created.getResponse().getStatus())
                .as("body=%s",
                        created.getResponse().getContentAsString())
                .isEqualTo(200);
        assertThat(mapper.readTree(created.getResponse()
                .getContentAsString()).path("version").asInt())
                .isEqualTo(1);

        // The vòng 8 repro: same definition, default "abc-sai".
        ObjectNode bad = modelBody(key, "report", 1);
        bad.put("content", mapper.writeValueAsString(
                definition(key, "NUMBER", "abc-sai")));
        assertParameterDefaultRefusal(
                postModel("default", DESIGNER, bad));

        JsonNode after = getModel(key, "report");
        assertThat(after.path("version").asInt()).isEqualTo(1);
        assertThat(after.path("content").asText())
                .contains("12.5").doesNotContain("abc-sai");
    }

    @Test
    void createWithMistypedDefaultPersistsNothing()
            throws Exception {
        String key = "reportGuardBad";
        ObjectNode bad = modelBody(key, "report", null);
        bad.put("content", mapper.writeValueAsString(
                definition(key, "DATE", "2026-02-31")));
        MvcResult result = postModel("default", DESIGNER, bad);
        assertThat(result.getResponse().getStatus())
                .isEqualTo(400);
        assertThat(result.getResponse().getContentAsString())
                .contains("REPORT_PARAMETER_DEFAULT");

        MvcResult missing = mvc.perform(
                        get("/api/design/models/" + key)
                                .param("type", "report")
                                .header("X-User", "alice")
                                .header("X-Tenant", "default")
                                .header("X-Groups", DESIGNER))
                .andReturn();
        assertThat(missing.getResponse().getStatus())
                .isEqualTo(404);
    }

    @Test
    void enumAndShapeBypassesRefuse() throws Exception {
        String key = "reportGuardEnum";
        ObjectNode def = definition(key, "ENUM", "abc-sai");
        ObjectNode option = ((ObjectNode) def.path("parameters")
                .get(0)).putArray("options").addObject();
        option.put("value", "open");
        option.put("label", "Mở");
        ObjectNode enumBody = modelBody(key, "report", null);
        enumBody.put("content", mapper.writeValueAsString(def));
        assertParameterDefaultRefusal(
                postModel("default", DESIGNER, enumBody));

        // definition object instead of content string: the
        // registry would silently drop it and bump the version.
        ObjectNode objectBody = modelBody(
                "reportGuardObject", "report", null);
        objectBody.set("definition",
                definition("reportGuardObject", "NUMBER",
                        "abc-sai"));
        assertParameterDefaultRefusal(
                postModel("default", DESIGNER, objectBody));

        // Non-string content carrying the same bad definition.
        ObjectNode contentObject = modelBody(
                "reportGuardContentObj", "report", null);
        contentObject.set("content",
                definition("reportGuardContentObj", "NUMBER",
                        "abc-sai"));
        assertParameterDefaultRefusal(
                postModel("default", DESIGNER, contentObject));

        // Unreadable report content refuses instead of storing
        // an invalid definition as a new version.
        ObjectNode garbage = modelBody(
                "reportGuardGarbage", "report", null);
        garbage.put("content", "{not-json");
        MvcResult garbageResult =
                postModel("default", DESIGNER, garbage);
        assertThat(garbageResult.getResponse().getStatus())
                .isEqualTo(400);
        assertThat(garbageResult.getResponse()
                .getContentAsString())
                .contains("DESIGN_INVALID")
                .doesNotContain("not-json");
    }

    @Test
    void otherModelTypesAndIncompleteDraftStillSave()
            throws Exception {
        // Only report definitions are judged: the same content
        // on a form model is the form module's business.
        ObjectNode form = modelBody("reportGuardForm", "form",
                null);
        form.put("content", mapper.writeValueAsString(
                definition("reportGuardForm", "NUMBER",
                        "abc-sai")));
        MvcResult formResult =
                postModel("default", DESIGNER, form);
        assertThat(formResult.getResponse().getStatus())
                .as("body=%s", formResult.getResponse()
                        .getContentAsString())
                .isEqualTo(200);

        // Placeholder report (create-then-open) and a draft with
        // no parameters yet still save.
        MvcResult placeholder = postModel("default", DESIGNER,
                modelBody("reportGuardPlaceholder", "report",
                        null));
        assertThat(placeholder.getResponse().getStatus())
                .isEqualTo(200);
        ObjectNode draft = modelBody("reportGuardDraft",
                "report", null);
        draft.put("content", "{\"key\":\"reportGuardDraft\"}");
        MvcResult draftResult =
                postModel("default", DESIGNER, draft);
        assertThat(draftResult.getResponse().getStatus())
                .as("body=%s", draftResult.getResponse()
                        .getContentAsString())
                .isEqualTo(200);
    }

    @Test
    void snapshotDeploySeamRefusesMistypedDefault() {
        ObjectNode snapshot = definition("reportGuardSnap",
                "NUMBER", "abc-sai");
        assertThatThrownBy(() -> packages.deployModelSnapshot(
                "default", "report", "reportGuardSnap",
                snapshot, "alice"))
                .isInstanceOf(DesignException.class)
                .satisfies(e -> assertThat(
                        ((DesignException) e).getErrorCode())
                        .isEqualTo("REPORT_PARAMETER_DEFAULT"))
                .hasMessageNotContaining("abc-sai");
    }

    @Test
    void packageImportRefusesBeforeAnyMutation()
            throws Exception {
        String tenant = "guard-" + UUID.randomUUID()
                .toString().substring(0, 8);
        byte[] zip = reportPackageZip();
        MvcResult result = mvc.perform(
                        multipart("/api/design/apps/package/import")
                                .file(new MockMultipartFile("file",
                                        "guardApp.zip",
                                        "application/zip", zip))
                                .param("overwrite", "false")
                                .header("X-User", "admin")
                                .header("X-Tenant", tenant)
                                .header("X-Groups", ADMIN))
                .andReturn();
        assertParameterDefaultRefusal(result);

        MvcResult models = mvc.perform(get("/api/design/models")
                        .header("X-User", "admin")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", ADMIN))
                .andReturn();
        assertThat(models.getResponse().getStatus())
                .isEqualTo(200);
        assertThat(mapper.readTree(models.getResponse()
                .getContentAsString()).size()).isEqualTo(0);
        MvcResult apps = mvc.perform(get("/api/design/apps")
                        .header("X-User", "admin")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", ADMIN))
                .andReturn();
        assertThat(mapper.readTree(apps.getResponse()
                .getContentAsString()).size()).isEqualTo(0);
    }

    private byte[] reportPackageZip() throws Exception {
        String key = "guardImportRep";
        byte[] snapshot = mapper.writeValueAsBytes(
                definition(key, "NUMBER", "abc-sai"));
        ObjectNode manifest = mapper.createObjectNode();
        manifest.put("format", "app-package");
        manifest.put("formatVersion", 1);
        manifest.put("appKey", "guardApp");
        manifest.put("appName", "Guard App");
        manifest.put("workspaceKey", "guardWs");
        manifest.put("workspaceName", "Guard WS");
        ObjectNode entry = manifest.putArray("models").addObject();
        entry.put("id", "report/" + key);
        entry.put("type", "report");
        entry.put("key", key);
        entry.put("refKey", key);
        entry.put("name", "Guard Import Report");
        entry.put("registryVersion", 1);
        entry.put("path", "models/report/" + key + ".json");
        entry.put("sha256", HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256")
                        .digest(snapshot)));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes,
                StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(mapper.writeValueAsBytes(manifest));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(
                    "models/report/" + key + ".json"));
            zip.write(snapshot);
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }
}
