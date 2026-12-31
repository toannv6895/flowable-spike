package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
 * p0e workflow elements: richText config + expanded sanitizer allowlist,
 * queryBuilder canonical AST allowlist, wizard config, permissionGroups
 * gate and sensitive audit masking.
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-form-files-p0e")
class P0WorkflowElementsTest {

    private static final String FORM = """
            {"key":"p0eForm","name":"P0E","components":[
              {"id":"wz","type":"wizard","label":{"vi":"Các bước","en":"Steps"},
               "wizard":{"orientation":"horizontal","allowJump":true,
                         "showProgress":true,"validateOnNext":true},
               "steps":[
                 {"label":{"vi":"Nội dung","en":"Content"},
                  "description":{"vi":"Soạn nội dung","en":"Write content"},
                  "components":[
                    {"id":"rt","type":"richText","variable":"note","required":true,
                     "label":{"vi":"Ghi chú","en":"Note"},
                     "richText":{"toolbar":["bold","heading2","blockquote","link"],
                                 "maxLength":50,"minHeight":120,"sensitive":true}}]},
                 {"label":{"vi":"Điều kiện","en":"Filter"},"components":[
                    {"id":"qb","type":"queryBuilder","variable":"filter",
                     "required":true,"label":{"vi":"Điều kiện","en":"Filter"},
                     "queryBuilder":{"maxDepth":3,"maxRules":10,"allowGroups":true,
                       "sensitive":true,
                       "fields":[
                         {"name":"status","label":{"vi":"Trạng thái","en":"Status"},
                          "type":"select","options":[
                            {"label":"Mở","value":"open"},
                            {"label":"Đóng","value":"closed"}]},
                         {"name":"amount","label":{"vi":"Số tiền","en":"Amount"},
                          "type":"number"}]}}]}]},
              {"id":"secret","type":"richText","variable":"secretNote",
               "label":{"vi":"Nội bộ","en":"Internal"},
               "permissionGroups":["p0e-approvers"]}],
             "outcomes":[{"value":"save","primary":true},
                         {"value":"reject","ignoreValidation":true}]}
            """;

    @Autowired private WebApplicationContext context;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(
            B builder, String groups) {
        return builder.header("X-User", "tester").header("X-Tenant", "default")
                .header("X-Groups", groups);
    }

    private void deploy() throws Exception {
        mockMvc.perform(as(delete("/api/forms/p0eForm"), "access-forms,access-modeling-write"));
        mockMvc.perform(as(post("/api/forms/p0eForm/validate"), "access-forms,access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON).content(FORM))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("valid"));
        mockMvc.perform(as(post("/api/forms"), "access-forms,access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON).content(FORM))
                .andExpect(status().isOk());
    }

    @Test
    void richQueryWizardSubmitCanonicalAndMasked() throws Exception {
        deploy();
        String body = mockMvc.perform(as(post("/api/forms/p0eForm/submit"),
                        "access-forms,p0e-approvers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":{
                                  "note":"<h2>Tiêu đề</h2><blockquote onclick=\\"x()\\">Trích</blockquote><script>alert(1)</script>",
                                  "filter":{"combinator":"and","rules":[
                                    {"field":"status","operator":"=","value":"open"},
                                    {"combinator":"or","rules":[
                                      {"field":"amount","operator":">=","value":"100"}]}]},
                                  "secretNote":"<p>nội bộ</p>"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variables.note").value(
                        "<h2>Tiêu đề</h2><blockquote>Trích</blockquote>"))
                .andExpect(jsonPath("$.variables.filter.rules[0].value")
                        .value("open"))
                // Number strings are coerced to numbers in the stored AST.
                .andExpect(jsonPath("$.variables.filter.rules[1].rules[0].value")
                        .value(100))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("script");

        // Sensitive richText/queryBuilder values are masked in the audit view.
        mockMvc.perform(as(get("/api/forms/p0eForm/submissions"),
                        "access-forms,p0e-approvers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].variables.note").value("••••••"))
                .andExpect(jsonPath("$[0].variables.filter").value("••••••"));
    }

    @Test
    void queryAstAllowlistAndRichCapAndPermissionAreFailClosed()
            throws Exception {
        deploy();
        // Unknown field in AST -> invalidQuery.
        mockMvc.perform(as(post("/api/forms/p0eForm/submit"), "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":{
                                  "note":"<p>x</p>",
                                  "filter":{"combinator":"and","rules":[
                                    {"field":"salary","operator":"=","value":1}]}}}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='invalidQuery')]")
                        .isNotEmpty());
        // Operator not allowed for the field type -> invalidQuery, even
        // under an ignoreValidation outcome (stored AST is compiled later).
        mockMvc.perform(as(post("/api/forms/p0eForm/submit"), "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"reject","variables":{
                                  "filter":{"combinator":"and","rules":[
                                    {"field":"amount","operator":"contains",
                                     "value":"1"}]}}}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='invalidQuery')]")
                        .isNotEmpty());
        // Select value outside options -> invalidQuery.
        mockMvc.perform(as(post("/api/forms/p0eForm/submit"), "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":{
                                  "note":"<p>x</p>",
                                  "filter":{"combinator":"and","rules":[
                                    {"field":"status","operator":"=",
                                     "value":"nope"}]}}}
                                """))
                .andExpect(status().isUnprocessableEntity());
        // Empty AST counts as empty for a required queryBuilder.
        mockMvc.perform(as(post("/api/forms/p0eForm/submit"), "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":{
                                  "note":"<p>x</p>",
                                  "filter":{"combinator":"and","rules":[]}}}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath(
                        "$.problems[?(@.problemId=='required' && @.variable=='filter')]")
                        .isNotEmpty());
        // Rich text over maxLength (plain text) -> tooLong.
        mockMvc.perform(as(post("/api/forms/p0eForm/submit"), "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\",\"variables\":{"
                                + "\"note\":\"<p>" + "a".repeat(60) + "</p>\","
                                + "\"filter\":{\"combinator\":\"and\",\"rules\":["
                                + "{\"field\":\"status\",\"operator\":\"=\","
                                + "\"value\":\"open\"}]}}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='tooLong')]")
                        .isNotEmpty());
        // permissionGroups: submitting the protected richText without the
        // group is rejected; omitting it is fine (required suppressed).
        mockMvc.perform(as(post("/api/forms/p0eForm/submit"), "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":{
                                  "note":"<p>x</p>","secretNote":"<p>leak</p>",
                                  "filter":{"combinator":"and","rules":[
                                    {"field":"status","operator":"=",
                                     "value":"open"}]}}}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath(
                        "$.problems[?(@.problemId=='componentPermissionDenied')]")
                        .isNotEmpty());
    }

    @Test
    void invalidConfigsAreRejectedAtValidate() throws Exception {
        String bad = FORM.replace("\"bold\",\"heading2\"",
                "\"bold\",\"fontSize\"");
        mockMvc.perform(as(post("/api/forms/p0eForm/validate"), "access-forms,access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON).content(bad))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus")
                        .value(org.hamcrest.Matchers.not("valid")));
        String badQuery = FORM.replace("\"type\":\"number\"",
                "\"type\":\"number\",\"operators\":[\"contains\"]");
        mockMvc.perform(as(post("/api/forms/p0eForm/validate"), "access-forms,access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON).content(badQuery))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus")
                        .value(org.hamcrest.Matchers.not("valid")));
        String badWizard = FORM.replace("\"horizontal\"", "\"diagonal\"");
        mockMvc.perform(as(post("/api/forms/p0eForm/validate"), "access-forms,access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON).content(badWizard))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus")
                        .value(org.hamcrest.Matchers.not("valid")));
    }
}
