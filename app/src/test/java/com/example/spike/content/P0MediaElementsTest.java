package com.example.spike.content;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * P0 media elements (upload/PDF/image, 2026-12-24): server magic-byte
 * checks cover every binary type on the legacy allowlist, txt/csv cannot
 * disguise binary payloads, media schema fields are shape-validated at
 * deploy, and a form file stays invisible to another tenant on download.
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-p0-media-files")
class P0MediaElementsTest {

    private static final byte[] GIF =
            "GIF89a....".getBytes(StandardCharsets.UTF_8);
    private static final byte[] ZIP =
            new byte[]{'P', 'K', 0x03, 0x04, 1, 2, 3, 4};
    private static final byte[] OLE = new byte[]{
            (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0,
            (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1, 9};
    private static final byte[] HTML =
            "<html><script>1</script></html>".getBytes(StandardCharsets.UTF_8);
    private static final byte[] BINARY_TXT = new byte[]{'a', 0, 'b'};

    @Autowired
    private WebApplicationContext context;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant = "p0media-" + System.nanoTime();
    private final String otherTenant = "p0media-other-" + System.nanoTime();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String tenantId) {
        return builder.header("X-User", "uploader")
                .header("X-Tenant", tenantId)
                .header("X-Groups", "access-forms,access-modeling-write");
    }

    private void uploadExpect(String name, String mime, byte[] bytes,
                              int expected) throws Exception {
        mvc.perform(as(multipart("/api/forms/files").file(
                        new MockMultipartFile("file", name, mime, bytes)),
                tenant))
                .andExpect(status().is(expected));
    }

    @Test
    void magicBytesCoverBinaryAllowlist() throws Exception {
        // Valid signatures accepted.
        uploadExpect("a.gif", "image/gif", GIF, 200);
        uploadExpect("a.docx",
                "application/vnd.openxmlformats-officedocument"
                        + ".wordprocessingml.document", ZIP, 200);
        uploadExpect("a.xlsx",
                "application/vnd.openxmlformats-officedocument"
                        + ".spreadsheetml.sheet", ZIP, 200);
        uploadExpect("a.doc", "application/msword", OLE, 200);
        uploadExpect("a.txt", "text/plain",
                "plain".getBytes(StandardCharsets.UTF_8), 200);
        // Spoofed content rejected whatever the declared MIME says.
        uploadExpect("evil.gif", "image/gif", HTML, 400);
        uploadExpect("evil.docx", "application/octet-stream", HTML, 400);
        uploadExpect("evil.xlsx", "application/octet-stream", HTML, 400);
        uploadExpect("evil.doc", "application/msword", HTML, 400);
        uploadExpect("evil.txt", "text/plain", BINARY_TXT, 400);
        uploadExpect("evil.csv", "text/csv", BINARY_TXT, 400);
    }

    @Test
    void mediaSchemaShapeValidated() throws Exception {
        String valid = "{\"key\":\"mediaForm\",\"name\":\"x\",\"components\":["
                + "{\"id\":\"p\",\"type\":\"pdfViewer\",\"label\":\"PDF\","
                + "\"src\":\"/docs/a.pdf\",\"pdfToolbar\":false,\"pdfInitialPage\":2},"
                + "{\"id\":\"i\",\"type\":\"image\",\"label\":\"Img\","
                + "\"src\":\"/img/a.png\",\"imageFit\":\"contain\","
                + "\"previewable\":false,\"height\":200},"
                + "{\"id\":\"g\",\"type\":\"imageGallery\",\"label\":\"Gal\","
                + "\"imageFit\":\"cover\"}],"
                + "\"outcomes\":[{\"value\":\"save\",\"primary\":true}]}";
        mvc.perform(as(post("/api/forms/mediaForm/validate"), tenant)
                        .contentType(MediaType.APPLICATION_JSON).content(valid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("valid"));

        String[] bad = {
                "{\"id\":\"p\",\"type\":\"pdfViewer\",\"label\":\"PDF\","
                        + "\"pdfInitialPage\":0}",
                "{\"id\":\"p\",\"type\":\"pdfViewer\",\"label\":\"PDF\","
                        + "\"pdfToolbar\":\"yes\"}",
                "{\"id\":\"i\",\"type\":\"image\",\"label\":\"Img\","
                        + "\"src\":\"javascript:alert(1)\"}",
                "{\"id\":\"i\",\"type\":\"image\",\"label\":\"Img\","
                        + "\"src\":\"/a.png\",\"imageFit\":\"stretch\"}",
                "{\"id\":\"g\",\"type\":\"imageGallery\",\"label\":\"Gal\","
                        + "\"previewable\":\"no\"}",
        };
        for (String component : bad) {
            String form = "{\"key\":\"badMedia\",\"name\":\"x\",\"components\":["
                    + component
                    + "],\"outcomes\":[{\"value\":\"save\",\"primary\":true}]}";
            mvc.perform(as(post("/api/forms/badMedia/validate"), tenant)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(form))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.validationStatus").value("error"));
        }
    }

    @Test
    void downloadInvisibleToOtherTenant() throws Exception {
        String body = mvc.perform(as(multipart("/api/forms/files").file(
                        new MockMultipartFile("file", "a.gif", "image/gif",
                                GIF)), tenant))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String fileId = mapper.readTree(body).get("fileId").asString();
        mvc.perform(as(get("/api/forms/files/" + fileId), tenant))
                .andExpect(status().isOk());
        mvc.perform(as(get("/api/forms/files/" + fileId), otherTenant))
                .andExpect(status().isNotFound());
    }
}
