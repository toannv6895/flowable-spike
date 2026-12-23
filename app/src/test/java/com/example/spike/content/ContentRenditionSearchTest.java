package com.example.spike.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import javax.imageio.ImageIO;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.example.spike.content.application.DocumentRenderService;
import com.example.spike.content.infrastructure.persistence.ContentRenditionEntity;
import com.example.spike.content.infrastructure.persistence.ContentRenditionRepository;
import com.example.spike.content.infrastructure.storage.ContentFileStorage;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * DOC-08 rendition (lazy thumbnail/PDF, cache per version row, clean
 * 404s, delete cleanup, permission/tenant) + DOC-10 search
 * (query/content-items filters, latest-only, paging/sort, no leaking
 * other users' Personal files or other tenants).
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-rendition-files")
class ContentRenditionSearchTest {

    private static final byte[] FAKE_PDF =
            "%PDF-1.4\nnot a real pdf".getBytes(StandardCharsets.UTF_8);

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ContentRenditionRepository renditionRepository;
    @Autowired
    private ContentFileStorage storage;
    @Autowired
    private DocumentRenderService renderService;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant = "rendition-" + System.nanoTime();
    private final String otherTenant = "rendition-other-" + System.nanoTime();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String user) {
        return as(builder, user, tenant);
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String user,
            String tenantId) {
        return builder.header("X-User", user).header("X-Tenant", tenantId)
                .header("X-Groups", "access-forms");
    }

    private String personalId(String user) throws Exception {
        String body = mvc.perform(as(get("/api/platform-api/folder-items"), user))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).get("content").get(0).get("id").asString();
    }

    /** Strict Documents upload into the caller's Personal folder. */
    private JsonNode uploadPersonal(String user, String name, String mime,
                                    byte[] bytes) throws Exception {
        String body = mvc.perform(as(multipart("/api/platform-api/folder-items")
                        .file(new MockMultipartFile("file", name, mime, bytes))
                        .param("name", name)
                        .param("parentFolderId", personalId(user)), user))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body);
    }

    /** Form-file upload (legacy allowlist: docx/txt/csv allowed). */
    private JsonNode uploadForm(String user, String name, String mime,
                                byte[] bytes, String... params) throws Exception {
        MockMultipartHttpServletRequestBuilder builder =
                multipart("/api/forms/files")
                        .file(new MockMultipartFile("file", name, mime, bytes));
        for (int i = 0; i + 1 < params.length; i += 2) {
            builder.param(params[i], params[i + 1]);
        }
        String body = mvc.perform(as(builder, user))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body);
    }

    private byte[] thumbnail(String user, String id) throws Exception {
        return mvc.perform(as(get("/api/platform-api/content-items/" + id
                        + "/thumbnail"), user))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andReturn().getResponse().getContentAsByteArray();
    }

    private byte[] pdfRendition(String user, String id) throws Exception {
        return mvc.perform(as(get("/api/platform-api/content-items/" + id
                        + "/pdf"), user))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andReturn().getResponse().getContentAsByteArray();
    }

    private JsonNode search(String user, String body) throws Exception {
        return search(user, tenant, body);
    }

    private JsonNode search(String user, String tenantId, String body)
            throws Exception {
        String result = mvc.perform(as(post("/api/content-api/query/content-items"),
                        user, tenantId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(result);
    }

    private List<String> names(JsonNode searchResult) {
        List<String> names = new ArrayList<>();
        searchResult.get("items").forEach(
                item -> names.add(item.get("name").asString()));
        return names;
    }

    private byte[] imageBytes(int width, int height, Color color,
                              String format, boolean noise) throws Exception {
        BufferedImage image = new BufferedImage(width, height,
                BufferedImage.TYPE_INT_RGB);
        Random random = new Random(42);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, noise
                        ? random.nextInt(0xFFFFFF) : color.getRGB());
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, format, out);
        return out.toByteArray();
    }

    private void assertPngThumbnail(byte[] bytes) throws Exception {
        assertThat(bytes).startsWith((byte) 0x89, (byte) 'P', (byte) 'N',
                (byte) 'G');
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
        assertThat(image).isNotNull();
        assertThat(Math.max(image.getWidth(), image.getHeight()))
                .isLessThanOrEqualTo(320);
    }

    private String pdfText(byte[] pdf) throws Exception {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        }
    }

    // --- DOC-08 ------------------------------------------------------------

    @Test
    void imageThumbnailResizesAndCaches() throws Exception {
        byte[] png = imageBytes(800, 600, null, "png", true);
        JsonNode item = uploadPersonal("olivia", "photo.png", "image/png", png);
        String id = item.get("id").asString();
        assertThat(item.get("thumbnailRenditionAvailable").asBoolean()).isTrue();
        assertThat(item.get("pdfRenditionAvailable").asBoolean()).isFalse();
        assertThat(item.get("thumbnailUrl").asString())
                .isEqualTo("/api/platform-api/content-items/" + id + "/thumbnail");
        assertThat(item.get("pdfUrl").isNull()).isTrue();
        assertThat(item.get("previewUrl").asString())
                .isEqualTo(item.get("downloadUrl").asString());

        byte[] first = thumbnail("olivia", id);
        assertPngThumbnail(first);
        assertThat(first.length).isLessThan(png.length);
        BufferedImage thumb = ImageIO.read(new ByteArrayInputStream(first));
        assertThat(thumb.getWidth()).isEqualTo(320);
        assertThat(thumb.getHeight()).isEqualTo(240);

        ContentRenditionEntity cached = renditionRepository
                .findByTenantIdAndContentItemIdAndKind(tenant, id, "thumbnail")
                .orElseThrow();
        assertThat(cached.getMimeType()).isEqualTo("image/png");
        assertThat(cached.getSize()).isEqualTo(first.length);

        // Cache hit: same bytes, row untouched (no regeneration).
        byte[] second = thumbnail("olivia", id);
        assertThat(second).isEqualTo(first);
        ContentRenditionEntity after = renditionRepository
                .findByTenantIdAndContentItemIdAndKind(tenant, id, "thumbnail")
                .orElseThrow();
        assertThat(after.getCreatedAt()).isEqualTo(cached.getCreatedAt());
        assertThat(after.getStorageName()).isEqualTo(cached.getStorageName());

        // JPEG source thumbnails to PNG too.
        byte[] jpg = imageBytes(640, 480, Color.BLUE, "jpg", false);
        JsonNode jpgItem = uploadPersonal("olivia", "scan.jpg",
                "image/jpeg", jpg);
        assertPngThumbnail(thumbnail("olivia", jpgItem.get("id").asString()));
    }

    @Test
    void pdfThumbnailAndPdfRendition404ForPdfOriginal() throws Exception {
        byte[] pdf = renderService.textToPdf(List.of("Hello rendition"));
        JsonNode item = uploadPersonal("olivia", "letter.pdf",
                "application/pdf", pdf);
        String id = item.get("id").asString();
        // Observed: pdfUrl of a PDF original is the original data.
        assertThat(item.get("pdfRenditionAvailable").asBoolean()).isFalse();
        assertThat(item.get("pdfUrl").asString())
                .isEqualTo(item.get("downloadUrl").asString());
        assertThat(item.get("previewUrl").asString())
                .isEqualTo(item.get("downloadUrl").asString());

        assertPngThumbnail(thumbnail("olivia", id));
        mvc.perform(as(get("/api/platform-api/content-items/" + id + "/pdf"),
                        "olivia"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId")
                        .value("renditionNotAvailable"));

        // Corrupt PDF (magic bytes only): clean 404, never 500.
        JsonNode fake = uploadPersonal("olivia", "fake.pdf",
                "application/pdf", FAKE_PDF);
        mvc.perform(as(get("/api/platform-api/content-items/"
                        + fake.get("id").asString() + "/thumbnail"), "olivia"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId")
                        .value("renditionNotAvailable"));
    }

    @Test
    void docxAndTextPdfRenditionAndThumbnail() throws Exception {
        byte[] docx = renderService.buildDocx(
                List.of("Acceptance letter body", "Second paragraph"));
        JsonNode docxItem = uploadForm("olivia", "letter.docx",
                "application/vnd.openxmlformats-officedocument"
                        + ".wordprocessingml.document", docx);
        String docxId = docxItem.get("fileId").asString();

        byte[] pdf = pdfRendition("olivia", docxId);
        assertThat(new String(pdf, 0, 4, StandardCharsets.UTF_8))
                .isEqualTo("%PDF");
        assertThat(pdfText(pdf)).contains("Acceptance letter body");
        // Observed: thumbnail also works for a generated docx.
        assertPngThumbnail(thumbnail("olivia", docxId));
        // PDF rendition is cached as its own kind.
        assertThat(renditionRepository.findByTenantIdAndContentItemIdAndKind(
                tenant, docxId, "pdf")).isPresent();
        assertThat(pdfRendition("olivia", docxId)).isEqualTo(pdf);

        JsonNode txtItem = uploadForm("olivia", "note.txt", "text/plain",
                "plain note content".getBytes(StandardCharsets.UTF_8));
        String txtId = txtItem.get("fileId").asString();
        assertThat(pdfText(pdfRendition("olivia", txtId)))
                .contains("plain note content");
        assertPngThumbnail(thumbnail("olivia", txtId));

        // Item view exposes the rendition URLs for docx/text.
        String view = mvc.perform(as(get(
                        "/api/content-api/content-service/content-items/"
                                + docxId), "olivia"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode docxView = mapper.readTree(view);
        assertThat(docxView.get("pdfRenditionAvailable").asBoolean()).isTrue();
        assertThat(docxView.get("pdfUrl").asString())
                .isEqualTo("/api/platform-api/content-items/" + docxId + "/pdf");
        assertThat(docxView.get("previewUrl").asString())
                .isEqualTo(docxView.get("pdfUrl").asString());
    }

    @Test
    void nonConvertibleAndFolder404() throws Exception {
        JsonNode csv = uploadForm("olivia", "data.csv", "text/csv",
                "a,b\n1,2".getBytes(StandardCharsets.UTF_8));
        String csvId = csv.get("fileId").asString();
        mvc.perform(as(get("/api/platform-api/content-items/" + csvId
                        + "/thumbnail"), "olivia"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId")
                        .value("renditionNotAvailable"));
        mvc.perform(as(get("/api/platform-api/content-items/" + csvId
                        + "/pdf"), "olivia"))
                .andExpect(status().isNotFound());

        mvc.perform(as(get("/api/platform-api/content-items/"
                        + personalId("olivia") + "/thumbnail"), "olivia"))
                .andExpect(status().isNotFound());
    }

    @Test
    void newVersionThumbnailRegeneratesPerVersionRow() throws Exception {
        JsonNode v1 = uploadPersonal("olivia", "color.png", "image/png",
                imageBytes(400, 300, Color.RED, "png", false));
        String v1Id = v1.get("id").asString();
        byte[] thumbV1 = thumbnail("olivia", v1Id);

        String body = mvc.perform(as(multipart(
                        "/api/platform-api/content-items/" + v1Id
                                + "/new-version")
                        .file(new MockMultipartFile("fileContent", "color.png",
                                "image/png",
                                imageBytes(400, 300, Color.BLUE, "png", false))),
                        "olivia"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String v2Id = mapper.readTree(body).get("id").asString();
        assertThat(v2Id).isNotEqualTo(v1Id);

        byte[] thumbV2 = thumbnail("olivia", v2Id);
        assertThat(thumbV2).isNotEqualTo(thumbV1);
        // Old version keeps its own cached thumbnail.
        assertThat(thumbnail("olivia", v1Id)).isEqualTo(thumbV1);
    }

    @Test
    void deleteItemAndChainRemovesRenditions() throws Exception {
        JsonNode item = uploadPersonal("olivia", "gone.png", "image/png",
                imageBytes(400, 300, Color.GREEN, "png", false));
        String v1Id = item.get("id").asString();
        thumbnail("olivia", v1Id);
        String body = mvc.perform(as(multipart(
                        "/api/platform-api/content-items/" + v1Id
                                + "/new-version")
                        .file(new MockMultipartFile("fileContent", "gone.png",
                                "image/png",
                                imageBytes(400, 300, Color.YELLOW, "png",
                                        false))), "olivia"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String v2Id = mapper.readTree(body).get("id").asString();
        thumbnail("olivia", v2Id);
        List<ContentRenditionEntity> before = renditionRepository
                .findByTenantIdAndContentItemIdIn(tenant, List.of(v1Id, v2Id));
        assertThat(before).hasSize(2);
        List<String> storageNames = before.stream()
                .map(ContentRenditionEntity::getStorageName).toList();
        for (String storageName : storageNames) {
            assertThat(storage.open(storageName)).isPresent();
        }

        // Deleting the latest version deletes the chain + renditions.
        mvc.perform(as(delete("/api/content-api/content-service/content-items/"
                        + v2Id), "olivia"))
                .andExpect(status().isNoContent());
        assertThat(renditionRepository.findByTenantIdAndContentItemIdIn(
                tenant, List.of(v1Id, v2Id))).isEmpty();
        for (String storageName : storageNames) {
            assertThat(storage.open(storageName)).isEmpty();
        }
        mvc.perform(as(get("/api/platform-api/content-items/" + v2Id
                        + "/thumbnail"), "olivia"))
                .andExpect(status().isNotFound());
    }

    @Test
    void renditionPermissionAndTenantIsolation() throws Exception {
        JsonNode secret = uploadPersonal("mallory", "secret.png", "image/png",
                imageBytes(100, 80, Color.RED, "png", false));
        String secretId = secret.get("id").asString();
        // Another user's Personal file: 403, like download.
        mvc.perform(as(get("/api/platform-api/content-items/" + secretId
                        + "/thumbnail"), "olivia"))
                .andExpect(status().isForbidden());
        // Other tenant: 404.
        mvc.perform(as(get("/api/platform-api/content-items/" + secretId
                        + "/thumbnail"), "mallory", otherTenant))
                .andExpect(status().isNotFound());
        // Owner works.
        assertPngThumbnail(thumbnail("mallory", secretId));

        // Form-origin file: other tenant user is view-only, thumbnail OK.
        JsonNode formPng = uploadForm("olivia", "form.png", "image/png",
                imageBytes(100, 80, Color.BLUE, "png", false));
        assertPngThumbnail(thumbnail("mallory",
                formPng.get("fileId").asString()));
    }

    // --- DOC-10 ------------------------------------------------------------

    @Test
    void searchFilters() throws Exception {
        JsonNode contract = uploadForm("olivia", "zz-contract.pdf",
                "application/pdf",
                renderService.textToPdf(List.of("contract")),
                "definitionKey", "contract",
                "metadataProperties",
                "{\"counterparty\":\"ACME_100%\",\"amount\":42}");
        String contractId = contract.get("fileId").asString();
        String definitionId = contract.get("definitionId").asString();
        uploadForm("olivia", "zz-other.pdf", "application/pdf",
                renderService.textToPdf(List.of("other")),
                "definitionKey", "general",
                "metadataProperties",
                "{\"counterparty\":\"ACMEX100Y\"}");
        uploadForm("mallory", "zz-note.txt", "text/plain",
                "note".getBytes(StandardCharsets.UTF_8));

        // nameLike, case-insensitive substring.
        assertThat(names(search("olivia", "{\"nameLike\":\"ZZ-CONTRACT\"}")))
                .containsExactly("zz-contract.pdf");
        // definitionKey and definitionId.
        assertThat(names(search("olivia",
                "{\"definitionKey\":\"contract\"}")))
                .containsExactly("zz-contract.pdf");
        assertThat(names(search("olivia",
                "{\"definitionId\":\"" + definitionId + "\"}")))
                .containsExactly("zz-contract.pdf");
        assertThat(search("olivia",
                "{\"definitionKey\":\"no-such-model\"}")
                .get("total").asInt()).isZero();
        // mimeType.
        assertThat(names(search("olivia",
                "{\"nameLike\":\"zz-\",\"mimeType\":\"text/plain\"}")))
                .containsExactly("zz-note.txt");
        // metadata key+value; LIKE wildcards in the value stay literal.
        assertThat(names(search("olivia",
                "{\"metadataKey\":\"counterparty\","
                        + "\"metadataValue\":\"ACME_100%\"}")))
                .containsExactly("zz-contract.pdf");
        // Numeric metadata value matches its string form.
        assertThat(names(search("olivia",
                "{\"metadataKey\":\"amount\",\"metadataValue\":\"42\"}")))
                .containsExactly("zz-contract.pdf");
        // Key alone = key exists.
        assertThat(names(search("olivia",
                "{\"metadataKey\":\"counterparty\","
                        + "\"sort\":\"name\",\"order\":\"asc\"}")))
                .containsExactly("zz-contract.pdf", "zz-other.pdf");
        // createdBy.
        assertThat(names(search("olivia",
                "{\"nameLike\":\"zz-\",\"createdBy\":\"mallory\"}")))
                .containsExactly("zz-note.txt");
        // Date ranges (inclusive instants).
        String past = Instant.now().minusSeconds(3600).toString();
        String future = Instant.now().plusSeconds(3600).toString();
        assertThat(search("olivia", "{\"nameLike\":\"zz-contract\","
                + "\"createdFrom\":\"" + past + "\",\"createdTo\":\""
                + future + "\",\"modifiedFrom\":\"" + past
                + "\",\"modifiedTo\":\"" + future + "\"}")
                .get("total").asInt()).isEqualTo(1);
        assertThat(search("olivia", "{\"nameLike\":\"zz-contract\","
                + "\"createdFrom\":\"" + future + "\"}")
                .get("total").asInt()).isZero();
        assertThat(search("olivia", "{\"nameLike\":\"zz-contract\","
                + "\"modifiedTo\":\"" + past + "\"}")
                .get("total").asInt()).isZero();
        // Scope: form files sit in the creator's Personal (user) scope.
        assertThat(names(search("olivia",
                "{\"scopeType\":\"user\",\"scopeId\":\"olivia\","
                        + "\"nameLike\":\"zz-\"}")))
                .containsExactlyInAnyOrder("zz-contract.pdf", "zz-other.pdf");
        // Search items carry the rendition fields too.
        JsonNode item = search("olivia", "{\"nameLike\":\"zz-contract\"}")
                .get("items").get(0);
        assertThat(item.get("id").asString()).isEqualTo(contractId);
        assertThat(item.get("thumbnailUrl").asString())
                .endsWith("/thumbnail");

        // Invalid input is 400, not 500.
        mvc.perform(as(post("/api/content-api/query/content-items"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sort\":\"size\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(as(post("/api/content-api/query/content-items"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"metadataValue\":\"x\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(as(post("/api/content-api/query/content-items"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"createdFrom\":\"yesterday\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void searchLatestOnlyPagingSortAndNoLeaks() throws Exception {
        // Latest version only: v1 must not appear after new-version.
        JsonNode v1 = uploadPersonal("olivia", "zz-page-a.pdf",
                "application/pdf",
                renderService.textToPdf(List.of("a v1")));
        String v1Id = v1.get("id").asString();
        String body = mvc.perform(as(multipart(
                        "/api/platform-api/content-items/" + v1Id
                                + "/new-version")
                        .file(new MockMultipartFile("fileContent",
                                "zz-page-a.pdf", "application/pdf",
                                renderService.textToPdf(List.of("a v2")))),
                        "olivia"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String v2Id = mapper.readTree(body).get("id").asString();
        uploadPersonal("olivia", "zz-page-b.pdf", "application/pdf",
                renderService.textToPdf(List.of("b")));
        uploadPersonal("olivia", "zz-page-c.pdf", "application/pdf",
                renderService.textToPdf(List.of("c")));
        // Another user's Personal file + a form-origin file.
        uploadPersonal("mallory", "zz-secret.pdf", "application/pdf",
                renderService.textToPdf(List.of("secret")));
        uploadForm("mallory", "zz-form.txt", "text/plain",
                "form".getBytes(StandardCharsets.UTF_8));

        JsonNode page0 = search("olivia",
                "{\"nameLike\":\"zz-page\",\"sort\":\"name\","
                        + "\"order\":\"asc\",\"page\":0,\"size\":2}");
        assertThat(page0.get("total").asInt()).isEqualTo(3);
        assertThat(page0.get("page").asInt()).isZero();
        assertThat(page0.get("size").asInt()).isEqualTo(2);
        assertThat(names(page0))
                .containsExactly("zz-page-a.pdf", "zz-page-b.pdf");
        assertThat(page0.get("items").get(0).get("id").asString())
                .isEqualTo(v2Id);
        assertThat(page0.get("items").get(0).get("version").asInt())
                .isEqualTo(2);

        JsonNode page1 = search("olivia",
                "{\"nameLike\":\"zz-page\",\"sort\":\"name\","
                        + "\"order\":\"asc\",\"page\":1,\"size\":2}");
        assertThat(names(page1)).containsExactly("zz-page-c.pdf");
        assertThat(page1.get("total").asInt()).isEqualTo(3);

        // Sort desc + createdAt sort both work.
        assertThat(names(search("olivia",
                "{\"nameLike\":\"zz-page\",\"sort\":\"name,desc\"}")))
                .containsExactly("zz-page-c.pdf", "zz-page-b.pdf",
                        "zz-page-a.pdf");
        assertThat(search("olivia",
                "{\"nameLike\":\"zz-page\",\"sort\":\"createdAt\","
                        + "\"order\":\"asc\"}").get("total").asInt())
                .isEqualTo(3);

        // No leak: mallory's Personal file is invisible to olivia,
        // including in total; form-origin file is viewable (existing rule).
        JsonNode secretSearch = search("olivia",
                "{\"nameLike\":\"zz-secret\"}");
        assertThat(secretSearch.get("total").asInt()).isZero();
        assertThat(secretSearch.get("items")).isEmpty();
        assertThat(names(search("mallory", "{\"nameLike\":\"zz-secret\"}")))
                .containsExactly("zz-secret.pdf");
        assertThat(names(search("olivia", "{\"nameLike\":\"zz-form\"}")))
                .containsExactly("zz-form.txt");
        // Folders never appear.
        assertThat(search("olivia", "{\"nameLike\":\"Personal\"}")
                .get("total").asInt()).isZero();

        // Tenant isolation.
        assertThat(search("olivia", otherTenant,
                "{\"nameLike\":\"zz-page\"}").get("total").asInt()).isZero();
    }
}
