package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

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
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * W5-DES04-ZIP-UNDEPLOY regression (assurance lane): DES-04 zip
 * export/import with {id,key} resolution and EVT-05 undeploy/audit/
 * idempotency, probed against section 7 invariants (validate equals
 * deployable, response equals effect once with audit, save equals
 * read-back, fail-closed on every verb, no silent overwrite).
 */
@SpringBootTest
class AppPackageZipUndeployTest {

    private static final String ADMIN =
            "access-modeling-write,access-forms,access-design";
    private static final String READER = "access-design,access-forms";
    private static final String VIEWER = "viewers";

    @Autowired private WebApplicationContext context;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private String tenant(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(
            B builder, String user, String tenant, String groups) {
        return builder.header("X-User", user).header("X-Tenant", tenant)
                .header("X-Groups", groups);
    }

    private MvcResult call(AbstractMockHttpServletRequestBuilder builder,
            String user, String tenant, String groups, String body)
            throws Exception {
        var request = as(builder, user, tenant, groups);
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON)
                    .content(body);
        }
        return mvc.perform(request).andReturn();
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
            String tenant, String body) throws Exception {
        MvcResult result = call(builder, "admin", tenant, ADMIN, body);
        assertThat(result.getResponse().getStatus())
                .as("body=%s", result.getResponse().getContentAsString())
                .isEqualTo(200);
        String text = result.getResponse().getContentAsString();
        return text.isBlank() ? mapper.createObjectNode()
                : mapper.readTree(text);
    }

    private int statusOf(AbstractMockHttpServletRequestBuilder builder,
            String user, String tenant, String groups, String body)
            throws Exception {
        return call(builder, user, tenant, groups, body)
                .getResponse().getStatus();
    }

    /**
     * Workspace ws + app appOne with a page and a service model, a
     * Workspace App mounting, deployed as package v1.
     */
    private String fixture(String prefix) throws Exception {
        String tenant = tenant(prefix);
        ok(post("/api/design/workspaces"), tenant,
                "{\"key\":\"ws\",\"name\":\"WS\"}");
        ok(post("/api/design/apps"), tenant,
                "{\"key\":\"appOne\",\"name\":\"App One\","
                        + "\"workspaceKey\":\"ws\"}");
        ok(post("/api/pages"), tenant,
                "{\"key\":\"pageOne\",\"name\":\"pageOne\",\"components\":"
                        + "[{\"id\":\"t\",\"type\":\"datatable\","
                        + "\"label\":\"T\",\"datasource\":{\"type\":"
                        + "\"static\",\"options\":[{\"name\":\"row-a\"}]},"
                        + "\"columns\":[{\"field\":\"name\","
                        + "\"label\":\"Name\"}]}]}");
        ok(post("/api/design/models"), tenant,
                "{\"key\":\"pageOne\",\"name\":\"Page One\","
                        + "\"type\":\"page\",\"expectedVersion\":1,"
                        + "\"workspaceKey\":\"ws\",\"appKey\":\"appOne\","
                        + "\"refKey\":\"pageOne\"}");
        ok(post("/api/service-registry/definitions"), tenant,
                "{\"key\":\"svcOne\",\"name\":\"Svc One\",\"type\":\"REST\","
                        + "\"tenantId\":\"ignored\",\"version\":0,"
                        + "\"baseUrl\":\"http://127.0.0.1:9\","
                        + "\"auth\":{\"type\":\"NONE\"},"
                        + "\"allowedGroups\":[],\"operations\":{\"health\":"
                        + "{\"key\":\"health\",\"type\":\"lookup\","
                        + "\"method\":\"GET\",\"pathTemplate\":\"/health\","
                        + "\"headers\":{},\"inputParameters\":[],"
                        + "\"outputParameters\":[],"
                        + "\"errorParameters\":[]}}}");
        ok(post("/api/design/models"), tenant,
                "{\"key\":\"svcOne\",\"name\":\"Svc One\","
                        + "\"type\":\"service\",\"workspaceKey\":\"ws\","
                        + "\"appKey\":\"appOne\",\"refKey\":\"svcOne\"}");
        ok(put("/api/design/apps/appOne/workspace-app"), tenant,
                "{\"enabled\":true,\"urlSegment\":\"app-one\","
                        + "\"icon\":\"appstore\",\"theme\":\"default\","
                        + "\"order\":10,\"pages\":[{\"pageKey\":\"pageOne\","
                        + "\"urlSegment\":\"one\",\"order\":10}]}");
        JsonNode deployed = ok(
                post("/api/design/apps/appOne/package/deploy"), tenant,
                "{\"workspaceKey\":\"ws\"}");
        assertThat(deployed.path("status").asText()).isEqualTo("DEPLOYED");
        assertThat(deployed.path("version").asInt()).isEqualTo(1);
        return tenant;
    }

    private byte[] exportZip(String tenant, String query)
            throws Exception {
        MvcResult result = call(
                get("/api/design/apps/appOne/package/export" + query),
                "admin", tenant, ADMIN, null);
        assertThat(result.getResponse().getStatus())
                .as("body=%s", result.getResponse().getContentAsString())
                .isEqualTo(200);
        assertThat(result.getResponse().getContentType())
                .contains("application/zip");
        assertThat(result.getResponse()
                .getHeader("Content-Disposition")).contains(".zip");
        return result.getResponse().getContentAsByteArray();
    }

    private MvcResult importZip(String tenant, byte[] zip,
            boolean overwrite, String groups) throws Exception {
        var request = multipart("/api/design/apps/package/import")
                .file(new MockMultipartFile("file", "appOne.zip",
                        "application/zip", zip))
                .param("overwrite", String.valueOf(overwrite));
        return mvc.perform(as(request, "admin", tenant, groups))
                .andReturn();
    }

    private JsonNode importOk(String tenant, byte[] zip,
            boolean overwrite) throws Exception {
        MvcResult result = importZip(tenant, zip, overwrite, ADMIN);
        assertThat(result.getResponse().getStatus())
                .as("body=%s", result.getResponse().getContentAsString())
                .isEqualTo(200);
        return mapper.readTree(
                result.getResponse().getContentAsString());
    }

    private Map<String, byte[]> unzip(byte[] zip) throws Exception {
        Map<String, byte[]> files = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                files.put(entry.getName(), in.readAllBytes());
            }
        }
        return files;
    }

    private byte[] rezip(Map<String, byte[]> files) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, byte[]> file : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(file.getKey()));
                zip.write(file.getValue());
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private String sha256(byte[] content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest
                .getInstance("SHA-256").digest(content));
    }

    /** Rewrites one model snapshot and fixes its manifest checksum. */
    private byte[] withModelSnapshot(byte[] zip, String path,
            java.util.function.Consumer<ObjectNode> edit)
            throws Exception {
        Map<String, byte[]> files = unzip(zip);
        ObjectNode snapshot = (ObjectNode) mapper
                .readTree(files.get(path));
        edit.accept(snapshot);
        byte[] content = mapper.writeValueAsBytes(snapshot);
        files.put(path, content);
        ObjectNode manifest = (ObjectNode) mapper
                .readTree(files.get("manifest.json"));
        for (JsonNode model : manifest.path("models")) {
            if (path.equals(model.path("path").asText())) {
                ((ObjectNode) model).put("sha256", sha256(content));
            }
        }
        files.put("manifest.json", mapper.writeValueAsBytes(manifest));
        return rezip(files);
    }

    private java.util.List<JsonNode> packageAudit(String tenant)
            throws Exception {
        MvcResult result = call(
                get("/api/audit/search?category=CONFIG&size=100"),
                "admin", tenant, ADMIN + ",access-hub", null);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode items = mapper.readTree(
                result.getResponse().getContentAsString()).path("items");
        java.util.List<JsonNode> pkg = new java.util.ArrayList<>();
        for (JsonNode item : items) {
            if (item.path("action").asText().startsWith("app-package.")) {
                pkg.add(item);
            }
        }
        return pkg;
    }

    private long auditCount(String tenant, String action, String outcome)
            throws Exception {
        return packageAudit(tenant).stream()
                .filter(item -> action.equals(item.path("action").asText()))
                .filter(item -> outcome.equalsIgnoreCase(
                        item.path("outcome").asText(
                                item.path("status").asText())))
                .count();
    }

    // DES-04: export -> import into a fresh tenant restores app,
    // models, definitions and mounting; tenant identity is rewritten.
    @Test
    void exportImportRoundTripFreshTenant() throws Exception {
        String source = fixture("zip-src");
        byte[] zip = exportZip(source, "");
        Map<String, byte[]> files = unzip(zip);
        assertThat(files.keySet()).contains("manifest.json",
                "models/page/pageOne.json", "models/service/svcOne.json",
                "workspace-app.json");
        JsonNode manifest = mapper.readTree(files.get("manifest.json"));
        assertThat(manifest.path("format").asText())
                .isEqualTo("app-package");
        assertThat(manifest.path("formatVersion").asInt()).isEqualTo(1);
        assertThat(manifest.path("appKey").asText()).isEqualTo("appOne");
        assertThat(manifest.path("packageVersion").asInt()).isEqualTo(1);
        // No tenant identity travels in the archive.
        for (byte[] content : files.values()) {
            assertThat(new String(content, StandardCharsets.UTF_8))
                    .doesNotContain(source);
        }
        assertThat(auditCount(source, "app-package.export", "SUCCESS"))
                .isEqualTo(1);

        String target = tenant("zip-dst");
        JsonNode imported = importOk(target, zip, false);
        assertThat(imported.path("status").asText()).isEqualTo("DEPLOYED");
        assertThat(imported.path("action").asText()).isEqualTo("IMPORT");
        assertThat(imported.path("version").asInt()).isEqualTo(1);
        assertThat(imported.path("sourceVersion").asInt()).isEqualTo(1);

        JsonNode models = ok(get("/api/design/models"
                + "?workspaceKey=ws&appKey=appOne"), target, null);
        assertThat(models.toString()).contains("pageOne", "svcOne");
        // Definitions read back in the target tenant only.
        JsonNode page = ok(get("/api/pages/pageOne"), target, null);
        assertThat(page.path("key").asText()).isEqualTo("pageOne");
        JsonNode service = ok(
                get("/api/service-registry/definitions/svcOne"), target,
                null);
        assertThat(service.path("tenantId").asText()).isEqualTo(target);
        JsonNode config = ok(
                get("/api/design/apps/appOne/workspace-app"), target,
                null);
        assertThat(config.path("urlSegment").asText())
                .isEqualTo("app-one");
        assertThat(config.path("enabled").asBoolean()).isTrue();
        JsonNode status = ok(
                get("/api/design/apps/appOne/package/status"), target,
                null);
        assertThat(status.path("status").asText()).isEqualTo("DEPLOYED");
        assertThat(auditCount(target, "app-package.import", "SUCCESS"))
                .isEqualTo(1);
    }

    // EVT-05: undeploy withdraws the mounting, is idempotent, audits
    // once; rollback redeploys; export pins to DEPLOYED versions.
    @Test
    void undeployIdempotentAuditAndRollbackRestores() throws Exception {
        String tenant = fixture("zip-undeploy");
        assertThat(exportZip(tenant, "?version=1").length).isPositive();
        assertThat(statusOf(
                get("/api/design/apps/appOne/package/export?version=99"),
                "admin", tenant, ADMIN, null)).isEqualTo(404);

        JsonNode undeployed = ok(
                post("/api/design/apps/appOne/package/undeploy"), tenant,
                "{\"workspaceKey\":\"ws\"}");
        assertThat(undeployed.path("status").asText())
                .isEqualTo("UNDEPLOYED");
        assertThat(undeployed.path("action").asText())
                .isEqualTo("UNDEPLOY");
        assertThat(undeployed.path("version").asInt()).isEqualTo(2);
        assertThat(undeployed.path("sourceVersion").asInt()).isEqualTo(1);
        JsonNode config = ok(
                get("/api/design/apps/appOne/workspace-app"), tenant,
                null);
        assertThat(config.path("enabled").asBoolean()).isFalse();
        JsonNode status = ok(
                get("/api/design/apps/appOne/package/status"), tenant,
                null);
        assertThat(status.path("status").asText())
                .isEqualTo("UNDEPLOYED");

        int versionsBefore = ok(
                get("/api/design/apps/appOne/package/versions"), tenant,
                null).size();
        JsonNode again = ok(
                post("/api/design/apps/appOne/package/undeploy"), tenant,
                "{\"workspaceKey\":\"ws\"}");
        assertThat(again.path("version").asInt()).isEqualTo(2);
        assertThat(again.path("idempotent").asBoolean()).isTrue();
        assertThat(ok(get("/api/design/apps/appOne/package/versions"),
                tenant, null).size()).isEqualTo(versionsBefore);
        assertThat(auditCount(tenant, "app-package.undeploy", "SUCCESS"))
                .isEqualTo(1);
        // The UNDEPLOYED version itself is not exportable.
        assertThat(statusOf(
                get("/api/design/apps/appOne/package/export?version=2"),
                "admin", tenant, ADMIN, null)).isEqualTo(409);

        JsonNode rolled = ok(
                post("/api/design/apps/appOne/package/rollback"), tenant,
                "{\"workspaceKey\":\"ws\"}");
        assertThat(rolled.path("status").asText()).isEqualTo("DEPLOYED");
        assertThat(rolled.path("sourceVersion").asInt()).isEqualTo(1);
        assertThat(ok(get("/api/design/apps/appOne/workspace-app"),
                tenant, null).path("urlSegment").asText())
                .isEqualTo("app-one");
    }

    // Fail-closed on every verb: tenant isolation + permission gates,
    // and undeploy of a never-deployed app is a 409, not a success.
    @Test
    void tenantAndPermissionFailClosed() throws Exception {
        String tenant = fixture("zip-gates");
        byte[] zip = exportZip(tenant, "");
        String other = tenant("zip-other");
        assertThat(statusOf(
                get("/api/design/apps/appOne/package/export"),
                "admin", other, ADMIN, null)).isEqualTo(404);
        assertThat(statusOf(
                post("/api/design/apps/appOne/package/undeploy"),
                "admin", other, ADMIN, "{\"workspaceKey\":\"ws\"}"))
                .isEqualTo(404);
        // Fail-closed (2026-12-23): an unassigned reader may not
        // even export; the owner grants VIEW explicitly, and only
        // then export works while import/undeploy stay 403.
        assertThat(statusOf(
                get("/api/design/apps/appOne/package/export"),
                "reader", tenant, READER, null)).isEqualTo(403);
        ok(post("/api/design/governance/apps/appOne/roles"), tenant,
                "{\"key\":\"viewer\",\"permissions\":[\"view\"]}");
        ok(post("/api/design/governance/apps/appOne/roles/assignments"),
                tenant,
                "{\"roleKey\":\"viewer\",\"subjectType\":\"user\","
                + "\"subjectKey\":\"reader\"}");
        // Reader may export (VIEW) but not import or undeploy.
        assertThat(statusOf(
                get("/api/design/apps/appOne/package/export"),
                "reader", tenant, READER, null)).isEqualTo(200);
        assertThat(importZip(tenant, zip, true, READER).getResponse()
                .getStatus()).isEqualTo(403);
        assertThat(statusOf(
                post("/api/design/apps/appOne/package/undeploy"),
                "reader", tenant, READER, "{\"workspaceKey\":\"ws\"}"))
                .isEqualTo(403);
        // No design access at all: export is 403, nothing leaks.
        assertThat(statusOf(
                get("/api/design/apps/appOne/package/export"),
                "viewer", tenant, VIEWER, null)).isEqualTo(403);
        // State untouched by every rejected verb above.
        assertThat(ok(get("/api/design/apps/appOne/package/status"),
                tenant, null).path("status").asText())
                .isEqualTo("DEPLOYED");

        String fresh = tenant("zip-never");
        ok(post("/api/design/workspaces"), fresh,
                "{\"key\":\"ws\",\"name\":\"WS\"}");
        ok(post("/api/design/apps"), fresh,
                "{\"key\":\"appOne\",\"name\":\"App One\","
                        + "\"workspaceKey\":\"ws\"}");
        assertThat(statusOf(
                post("/api/design/apps/appOne/package/undeploy"),
                "admin", fresh, ADMIN, "{\"workspaceKey\":\"ws\"}"))
                .isEqualTo(409);
        // Export of an app with no models fails closed, no partial zip.
        assertThat(statusOf(
                get("/api/design/apps/appOne/package/export"),
                "admin", fresh, ADMIN, null)).isEqualTo(422);
    }

    // No silent overwrite: existing app needs overwrite=true; a model
    // owned by another app is a conflict, never moved.
    @Test
    void importOverwriteAndModelConflict() throws Exception {
        String source = fixture("zip-ow-src");
        byte[] zip = exportZip(source, "");

        MvcResult refused = importZip(source, zip, false, ADMIN);
        assertThat(refused.getResponse().getStatus()).isEqualTo(409);
        assertThat(refused.getResponse().getContentAsString())
                .contains("DESIGN_PACKAGE_ARCHIVE_CONFLICT");
        assertThat(ok(get("/api/design/apps/appOne/package/versions"),
                source, null).size()).isEqualTo(1);

        JsonNode overwritten = importOk(source, zip, true);
        assertThat(overwritten.path("status").asText())
                .isEqualTo("DEPLOYED");
        assertThat(overwritten.path("version").asInt()).isEqualTo(2);

        String conflict = tenant("zip-conflict");
        ok(post("/api/design/workspaces"), conflict,
                "{\"key\":\"ws\",\"name\":\"WS\"}");
        ok(post("/api/design/apps"), conflict,
                "{\"key\":\"appOther\",\"name\":\"Other\","
                        + "\"workspaceKey\":\"ws\"}");
        ok(post("/api/design/models"), conflict,
                "{\"key\":\"pageOne\",\"name\":\"Page One\","
                        + "\"type\":\"page\",\"workspaceKey\":\"ws\","
                        + "\"appKey\":\"appOther\",\"refKey\":\"pageOne\"}");
        MvcResult blocked = importZip(conflict, zip, true, ADMIN);
        assertThat(blocked.getResponse().getStatus()).isEqualTo(409);
        // Nothing was created or moved by the rejected import.
        assertThat(statusOf(get("/api/design/apps/appOne"),
                "admin", conflict, ADMIN, null)).isEqualTo(404);
        JsonNode models = ok(get("/api/design/models?appKey=appOther"),
                conflict, null);
        assertThat(models.toString()).contains("pageOne");
    }

    // Archive validation: zip-slip, unknown/duplicate entries,
    // tampered checksum, unsupported formatVersion, unknown model
    // type, snapshot key mismatch, zip bomb, not-a-zip. Every defect
    // rejects the whole import and creates nothing.
    @Test
    void archiveValidationFailClosed() throws Exception {
        String source = fixture("zip-valid-src");
        byte[] zip = exportZip(source, "");

        Map<String, byte[]> slip = unzip(zip);
        slip.put("../evil.json", "{}".getBytes(StandardCharsets.UTF_8));
        assertImportRejected(rezip(slip), 422);

        Map<String, byte[]> unknown = unzip(zip);
        unknown.put("extra.json", "{}".getBytes(StandardCharsets.UTF_8));
        assertImportRejected(rezip(unknown), 422);

        Map<String, byte[]> tampered = unzip(zip);
        tampered.put("models/page/pageOne.json",
                "{\"key\":\"pageOne\",\"name\":\"tampered\"}"
                        .getBytes(StandardCharsets.UTF_8));
        assertImportRejected(rezip(tampered), 422);

        Map<String, byte[]> future = unzip(zip);
        ObjectNode futureManifest = (ObjectNode) mapper
                .readTree(future.get("manifest.json"));
        futureManifest.put("formatVersion", 2);
        future.put("manifest.json",
                mapper.writeValueAsBytes(futureManifest));
        MvcResult futureResult = assertImportRejected(rezip(future), 422);
        assertThat(futureResult.getResponse().getContentAsString())
                .contains("UNSUPPORTED_VERSION");

        Map<String, byte[]> badType = unzip(zip);
        ObjectNode badTypeManifest = (ObjectNode) mapper
                .readTree(badType.get("manifest.json"));
        ((ObjectNode) badTypeManifest.path("models").get(0))
                .put("type", "not-a-type");
        badType.put("manifest.json",
                mapper.writeValueAsBytes(badTypeManifest));
        assertImportRejected(rezip(badType), 422);

        byte[] keyMismatch = withModelSnapshot(zip,
                "models/service/svcOne.json",
                snapshot -> snapshot.put("key", "svcOther"));
        assertImportRejected(keyMismatch, 422);

        // Zip bomb: one entry expanding past the per-entry quota.
        Map<String, byte[]> bomb = unzip(zip);
        bomb.put("models/page/pageOne.json", new byte[6 * 1024 * 1024]);
        assertImportRejected(rezip(bomb), 413);

        assertImportRejected("not a zip".getBytes(StandardCharsets.UTF_8),
                422);
        assertImportRejected(new byte[0], 422);
    }

    private MvcResult assertImportRejected(byte[] zip, int expected)
            throws Exception {
        String target = tenant("zip-reject");
        MvcResult result = importZip(target, zip, true, ADMIN);
        assertThat(result.getResponse().getStatus())
                .as("body=%s", result.getResponse().getContentAsString())
                .isEqualTo(expected);
        // Fail-closed: the rejected import created no app.
        assertThat(statusOf(get("/api/design/apps/appOne"),
                "admin", target, ADMIN, null)).isEqualTo(404);
        return result;
    }

    // A crafted archive claiming another tenant in a definition must
    // land in the caller's tenant, never the claimed one.
    @Test
    void importRewritesSnapshotTenant() throws Exception {
        String source = fixture("zip-tenant-src");
        byte[] zip = exportZip(source, "");
        String victim = tenant("zip-victim");
        byte[] crafted = withModelSnapshot(zip,
                "models/service/svcOne.json",
                snapshot -> snapshot.put("tenantId", victim));
        String target = tenant("zip-tenant-dst");
        JsonNode imported = importOk(target, crafted, false);
        assertThat(imported.path("status").asText()).isEqualTo("DEPLOYED");
        JsonNode service = ok(
                get("/api/service-registry/definitions/svcOne"), target,
                null);
        assertThat(service.path("tenantId").asText()).isEqualTo(target);
        assertThat(statusOf(
                get("/api/service-registry/definitions/svcOne"),
                "admin", victim, ADMIN, null)).isEqualTo(404);
    }

    // Import whose mounting references a missing page fails after
    // models deploy: stored FAILED (never DEPLOYED), mounting absent,
    // audit FAILURE, catalog keeps the models for fix-and-redeploy.
    // Response equals effect (7.2).
    @Test
    void importFailureStoredFailedMountingAbsent() throws Exception {
        String source = fixture("zip-fail-src");
        byte[] zip = exportZip(source, "");
        Map<String, byte[]> files = unzip(zip);
        ObjectNode config = (ObjectNode) mapper
                .readTree(files.get("workspace-app.json"));
        ((ObjectNode) config.path("pages").get(0))
                .put("pageKey", "ghostPage");
        files.put("workspace-app.json",
                mapper.writeValueAsBytes(config));

        String target = tenant("zip-fail-dst");
        JsonNode result = importOk(target, rezip(files), false);
        assertThat(result.path("status").asText()).isNotEqualTo("DEPLOYED");
        assertThat(result.path("action").asText()).isEqualTo("IMPORT");
        JsonNode status = ok(
                get("/api/design/apps/appOne/package/status"), target,
                null);
        assertThat(status.path("status").asText())
                .isEqualTo(result.path("status").asText());
        JsonNode models = ok(get("/api/design/models?appKey=appOne"),
                target, null);
        assertThat(models.toString()).contains("pageOne", "svcOne");
        JsonNode appConfig = ok(
                get("/api/design/apps/appOne/workspace-app"), target,
                null);
        assertThat(appConfig.path("enabled").asBoolean()).isFalse();
        assertThat(auditCount(target, "app-package.import", "FAILURE"))
                .isEqualTo(1);
        assertThat(auditCount(target, "app-package.import", "SUCCESS"))
                .isZero();
    }
}
