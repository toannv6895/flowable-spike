package com.example.spike.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.example.spike.content.application.DocumentRenderService;
import com.example.spike.content.application.GenerateDocumentService;
import com.example.spike.content.api.ContentException;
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
 * DOC-09 template model + Generate Document: versioned deploy with
 * variations, Design permission gates, tenant isolation, real .docx/PDF
 * rendering (content read back), variation selection by
 * country/language, missing variable failure, generated file in the
 * scope folder, delete blocked while referenced.
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-content-files")
class TemplateGenerateTest {

    private static final String DESIGNER =
            "access-forms,access-design,access-modeling-write";
    private static final String READER = "access-forms,access-design";
    private static final String WORK_USER = "access-forms";

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private DocumentRenderService renderer;
    @Autowired
    private GenerateDocumentService generate;
    @Autowired
    private org.flowable.engine.RepositoryService repositoryService;
    @Autowired
    private org.flowable.engine.RuntimeService runtimeService;
    @Autowired
    private org.flowable.cmmn.api.CmmnRepositoryService cmmnRepositoryService;
    @Autowired
    private org.flowable.cmmn.api.CmmnRuntimeService cmmnRuntimeService;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant = "tpl-" + System.nanoTime();
    private final String otherTenant = "tpl-other-" + System.nanoTime();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String groups) {
        return as(builder, groups, tenant);
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String groups,
            String tenantId) {
        return builder.header("X-User", "olivia").header("X-Tenant", tenantId)
                .header("X-Groups", groups);
    }

    private String docxBase64(String... paragraphs) {
        return Base64.getEncoder().encodeToString(
                renderer.buildDocx(List.of(paragraphs)));
    }

    private JsonNode deploy(String key, String body) throws Exception {
        String response = mvc.perform(as(
                        put("/api/platform-api/template-models/" + key), DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(response);
    }

    @Test
    void deployVersionsVariationsAndPermissionGates() throws Exception {
        String body = """
                {"name":"Loan letter","templateType":"document","variations":[
                  {"fileName":"letter.docx","contentBase64":"%s"},
                  {"fileName":"letter-vi.docx","language":"vi",
                   "contentBase64":"%s"}]}
                """.formatted(
                docxBase64("Dear ${customerName}"),
                docxBase64("Kính gửi ${customerName}"));
        JsonNode v1 = deploy("loanLetter", body);
        assertThat(v1.get("version").asInt()).isEqualTo(1);
        assertThat(v1.get("templateType").asString()).isEqualTo("document");
        assertThat(v1.get("variationContentType").asString()).isEqualTo("word");
        assertThat(v1.get("variations").size()).isEqualTo(2);
        String resourceId = v1.get("variations").get(0)
                .get("templateFileResourceId").asString();

        // Redeploy keeping the stored resource: new version, same file.
        JsonNode v2 = deploy("loanLetter", """
                {"name":"Loan letter v2","templateType":"document","variations":[
                  {"fileName":"letter.docx","templateFileResourceId":"%s"}]}
                """.formatted(resourceId));
        assertThat(v2.get("version").asInt()).isEqualTo(2);

        // Seed template exists per tenant.
        String list = mvc.perform(as(get("/api/platform-api/template-models"),
                        READER))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(list).contains("acceptanceLetter").contains("loanLetter");

        // Work user cannot read Design templates; reader cannot write.
        mvc.perform(as(get("/api/platform-api/template-models"), WORK_USER))
                .andExpect(status().isForbidden());
        mvc.perform(as(put("/api/platform-api/template-models/x"), READER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());
        // Other tenant sees 404 for this tenant's template.
        mvc.perform(as(get("/api/platform-api/template-models/loanLetter"),
                        DESIGNER, otherTenant))
                .andExpect(status().isNotFound());
        // Broken docx fails at deploy.
        mvc.perform(as(put("/api/platform-api/template-models/broken"),
                        DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Broken","templateType":"document",
                                 "variations":[{"fileName":"b.docx",
                                   "contentBase64":"%s"}]}
                                """.formatted(Base64.getEncoder().encodeToString(
                                        "not a docx".getBytes(
                                                StandardCharsets.UTF_8)))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void generateDocxPdfAndTextIntoScopeFolder() throws Exception {
        deploy("offerLetter", """
                {"name":"Offer","templateType":"document","variations":[
                  {"fileName":"offer.docx","contentBase64":"%s"},
                  {"fileName":"offer-vi.docx","language":"vi",
                   "contentBase64":"%s"}]}
                """.formatted(
                docxBase64("Offer for ${customer.name}",
                        "Amount: ${amount}", "{{#if note}}",
                        "Note: ${note}", "{{/if}}"),
                docxBase64("Đề nghị cho ${customer.name}",
                        "Số tiền: ${amount}")));
        Map<String, Object> variables = Map.of(
                "customer", Map.of("name", "Nguyễn Văn A"),
                "amount", 5000);

        // Word output, default variation, no scope -> Personal folder.
        Map<String, Object> word = generate.generate(
                new GenerateDocumentService.GenerateCommand(
                        tenant, "offerLetter", "word", "Offer ${amount}",
                        null, null, null, null, variables));
        assertThat(word.get("name")).isEqualTo("Offer 5000.docx");
        byte[] docx = download((String) word.get("id"));
        String text = renderer.docxText(docx);
        assertThat(text).contains("Offer for Nguyễn Văn A")
                .contains("Amount: 5000")
                .doesNotContain("${").doesNotContain("Note:");

        // PDF output, vi variation: real PDF, Vietnamese text readable.
        Map<String, Object> pdf = generate.generate(
                new GenerateDocumentService.GenerateCommand(
                        tenant, "offerLetter", "pdf", null,
                        null, "vi", null, null, variables));
        assertThat(pdf.get("name")).isEqualTo("Offer.pdf");
        byte[] pdfBytes = download((String) pdf.get("id"));
        assertThat(new String(pdfBytes, 0, 5, StandardCharsets.US_ASCII))
                .isEqualTo("%PDF-");
        try (PDDocument document = Loader.loadPDF(pdfBytes)) {
            String pdfText = new PDFTextStripper().getText(document);
            assertThat(pdfText).contains("Nguyễn Văn A").contains("5000")
                    .contains("Đề nghị").contains("Số tiền");
        }

        // Missing variable fails clearly, naming the variable.
        assertThatThrownBy(() -> generate.generate(
                new GenerateDocumentService.GenerateCommand(
                        tenant, "offerLetter", "word", null, null, null,
                        null, null, Map.of("amount", 1))))
                .isInstanceOf(ContentException.class)
                .hasMessageContaining("customer.name");
        // Unknown template is 404.
        assertThatThrownBy(() -> generate.generate(
                new GenerateDocumentService.GenerateCommand(
                        tenant, "noSuchTemplate", "word", null, null, null,
                        null, null, variables)))
                .isInstanceOf(ContentException.class)
                .hasMessageContaining("noSuchTemplate");

        // Delete blocked while generated documents reference the template.
        mvc.perform(as(delete("/api/platform-api/template-models/offerLetter"),
                        DESIGNER))
                .andExpect(status().isConflict());
    }

    @Test
    void textTemplateAndSeedAcceptanceLetter() throws Exception {
        deploy("plainNote", """
                {"name":"Note","templateType":"text","variations":[
                  {"fileName":"note.txt","contentBase64":"%s"}]}
                """.formatted(Base64.getEncoder().encodeToString(
                "Hello ${name}".getBytes(StandardCharsets.UTF_8))));
        Map<String, Object> text = generate.generate(
                new GenerateDocumentService.GenerateCommand(
                        tenant, "plainNote", null, null, null, null,
                        null, null, Map.of("name", "Olivia")));
        assertThat(text.get("name")).isEqualTo("Note.txt");
        assertThat(new String(download((String) text.get("id")),
                StandardCharsets.UTF_8)).isEqualTo("Hello Olivia");

        Map<String, Object> seed = generate.generate(
                new GenerateDocumentService.GenerateCommand(
                        tenant, "acceptanceLetter", "word", null, null, null,
                        null, null, Map.of(
                                "customerName", "Loan A",
                                "applicationId", "APP-1",
                                "amount", 1000,
                                "senderName", "Bank")));
        String seedText = renderer.docxText(
                download((String) seed.get("id")));
        assertThat(seedText).contains("Dear Loan A")
                .contains("APP-1").doesNotContain("${");
    }

    @Test
    void bpmnAndCmmnGenerateIntoScopeFolders() throws Exception {
        String suffix = String.valueOf(System.nanoTime());
        String bpmnKey = "genLetter" + suffix;
        String bpmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             xmlns:sr="http://orchestrate.example/sr"
                             targetNamespace="http://example.com/spike">
                  <process id="%s" name="Gen" isExecutable="true">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="gen"/>
                    <serviceTask id="gen" name="Create letter"
                        flowable:delegateExpression="${lifecycleAutomationTask}">
                      <extensionElements>
                        <sr:reference automationKind="generateDocument"
                          documentTemplateKey="acceptanceLetter"
                          documentOutputFormat="pdf"
                          documentOutputVariable="letter"
                          documentName="Acceptance ${applicationId}"/>
                      </extensionElements>
                    </serviceTask>
                    <sequenceFlow id="f2" sourceRef="gen" targetRef="hold"/>
                    <userTask id="hold" name="Hold" flowable:assignee="olivia"/>
                    <sequenceFlow id="f3" sourceRef="hold" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(bpmnKey);
        repositoryService.createDeployment().tenantId(tenant)
                .addString(bpmnKey + ".bpmn20.xml", bpmn).deploy();
        var process = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(bpmnKey).tenantId(tenant)
                .variable("customerName", "Loan B")
                .variable("applicationId", "APP-2")
                .variable("amount", 2000)
                .variable("senderName", "Bank")
                .start();
        @SuppressWarnings("unchecked")
        Map<String, Object> letter = (Map<String, Object>) runtimeService
                .getVariable(process.getId(), "letter");
        assertThat(letter.get("name")).isEqualTo("Acceptance APP-2.pdf");
        assertThat(letter.get("scopeType")).isEqualTo("bpmn");
        assertThat(letter.get("scopeId")).isEqualTo(process.getId());
        byte[] pdf = download((String) letter.get("id"));
        try (PDDocument document = Loader.loadPDF(pdf)) {
            assertThat(new PDFTextStripper().getText(document))
                    .contains("Dear Loan B");
        }
        // Visible in the process scope folder through the Documents API.
        String folder = mvc.perform(as(get(
                        "/api/platform-api/folder-items/bpmn/" + process.getId()),
                        DESIGNER))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(folder).contains("Acceptance APP-2.pdf");

        String cmmnKey = "genCase" + suffix;
        String cmmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:flowable="http://flowable.org/cmmn"
                             xmlns:sr="http://orchestrate.example/sr"
                             targetNamespace="http://example.com/spike">
                  <case id="%s" name="Gen Case">
                    <casePlanModel id="plan" name="Plan" autoComplete="false">
                      <planItem id="pi_gen" definitionRef="gen"/>
                      <planItem id="pi_hold" definitionRef="hold"/>
                      <task id="gen" name="Create letter" flowable:type="java"
                            flowable:delegateExpression="${lifecycleAutomationTask}">
                        <extensionElements>
                          <sr:reference automationKind="generateDocument"
                            documentTemplateKey="acceptanceLetter"
                            documentOutputFormat="word"/>
                        </extensionElements>
                      </task>
                      <humanTask id="hold" name="Hold"
                                 flowable:assignee="olivia"/>
                    </casePlanModel>
                  </case>
                </definitions>
                """.formatted(cmmnKey);
        cmmnRepositoryService.createDeployment().tenantId(tenant)
                .addString(cmmnKey + ".cmmn.xml", cmmn).deploy();
        var caseInstance = cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey(cmmnKey).tenantId(tenant)
                .variable("customerName", "Loan C")
                .variable("applicationId", "APP-3")
                .variable("amount", 3000)
                .variable("senderName", "Bank")
                .start();
        @SuppressWarnings("unchecked")
        Map<String, Object> caseLetter = (Map<String, Object>)
                cmmnRuntimeService.getVariable(caseInstance.getId(),
                        "generatedDocument");
        assertThat(caseLetter.get("scopeType")).isEqualTo("cmmn");
        assertThat(renderer.docxText(download((String) caseLetter.get("id"))))
                .contains("Dear Loan C");
    }

    private byte[] download(String itemId) throws Exception {
        return mvc.perform(as(get("/api/content-api/content-service"
                        + "/content-items/" + itemId + "/data"), DESIGNER))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
    }
}
