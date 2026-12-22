package com.example.spike;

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
 * FP-PAGE-SVC-BOUND-PARAM: page datatable serviceRegistry với parameters
 * bind template ({@code province: {{$temp.province}}}) — FE gửi
 * {@code p_province=hn} đã resolve, operation phải nhận giá trị đã
 * resolve (không nhận template thô), literal đi kèm giữ nguyên, và
 * post-filter {@code p_} không lọc trùng khi operation đã lọc (row trả
 * về có thể không còn field {@code province}). Giá trị lạ/field lạ
 * fail-closed, cross-tenant 404, form service không hồi quy.
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-form-files-svcbound")
class PageServiceBoundParamTest {

    private static final String TENANT = "svcbound-tenant";
    private static final String OTHER = "svcbound-other";

    @Autowired private WebApplicationContext context;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(B builder, String tenant) {
        return builder.header("X-User", "svcbound")
                .header("X-Tenant", tenant)
                .header("X-Groups", "access-forms,access-design,access-modeling-write");
    }

    private void seed() throws Exception {
        // hn: row KHÔNG có field province (operation đã lọc phía service);
        // hue: row có province; echo-me: echo input để chứng minh giá trị
        // operation nhận; giá trị khác: rỗng (operation lọc thật).
        // kind literal phải tới operation nguyên vẹn mới trả hn.
        String script = "#province == 'hn' && #kind == 'district' "
                + "? {'items': {{'code':'cg','name':'Cau Giay'},"
                + " {'code':'dd','name':'Dong Da'}}} "
                + ": #province == 'pre-hn' "
                + "? {'items': {{'code':'cg','name':'Cau Giay'},"
                + " {'code':'dd','name':'Dong Da'}}} "
                + ": #province == 'hue' "
                + "? {'items': {{'code':'hu','name':'Huong Thuy','province':'hue'},"
                + " {'code':'ph','name':'Phu Loc','province':'hue'}}} "
                + ": #province == 'echo-me' "
                + "? {'items': {{'code':'echo','name':#province,'province':#province}}} "
                + ": #province == null "
                + "? {'items': {{'code':'cg','name':'Cau Giay'},"
                + " {'code':'dd','name':'Dong Da'},"
                + " {'code':'hu','name':'Huong Thuy','province':'hue'},"
                + " {'code':'ph','name':'Phu Loc','province':'hue'}}} "
                + ": {'items': {}}";
        mockMvc.perform(as(post("/api/service-registry/definitions"), TENANT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"svcboundDistricts","name":"Districts SVC bound",
                                 "type":"SCRIPT","tenantId":"%s","version":0,
                                 "auth":{"type":"NONE"},"allowedGroups":[],
                                 "operations":{"search":{"key":"search","type":"search",
                                  "headers":{},
                                  "inputParameters":[
                                    {"name":"province","type":"string","required":false},
                                    {"name":"kind","type":"string","required":false}],
                                  "outputParameters":[],"errorParameters":[],
                                  "script":"%s"}}}
                                """.formatted(TENANT, script)))
                .andExpect(status().is2xxSuccessful());
        mockMvc.perform(as(post("/api/pages"), TENANT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"svcboundPage","name":"SVC bound page","components":[
                                  {"id":"svcTpl","type":"datatable","label":"SVC template",
                                   "datasource":{"type":"serviceRegistry",
                                     "serviceKey":"svcboundDistricts",
                                     "operationKey":"search",
                                     "parameters":{"province":"{{$temp.province}}",
                                                   "kind":"district"}},
                                   "columns":[{"field":"name","label":"Ten"}]},
                                  {"id":"svcEmbedded","type":"datatable","label":"SVC embedded",
                                   "datasource":{"type":"serviceRegistry",
                                     "serviceKey":"svcboundDistricts",
                                     "operationKey":"search",
                                     "parameters":{"province":"pre-{{$temp.province}}"}},
                                   "columns":[{"field":"name","label":"Ten"}]},
                                  {"id":"svcLiteral","type":"datatable","label":"SVC literal",
                                   "datasource":{"type":"serviceRegistry",
                                     "serviceKey":"svcboundDistricts",
                                     "operationKey":"search",
                                     "parameters":{"province":"hn","kind":"district"}},
                                   "columns":[{"field":"name","label":"Ten"}]}]}
                                """))
                .andExpect(status().is2xxSuccessful());
    }

    @Test
    void serviceBoundParamResolvedBeforeOperationWithoutDuplicatePostFilter()
            throws Exception {
        seed();
        // Finding gốc: p_province=hn phải tới operation đã resolve; row hn
        // không có field province nên post-filter trùng sẽ làm rỗng oan.
        mockMvc.perform(as(get("/api/pages/svcboundPage/data")
                        .param("componentId", "svcTpl").param("p_province", "hn"), TENANT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].code").value("cg"))
                .andExpect(jsonPath("$.items[1].code").value("dd"));
        mockMvc.perform(as(get("/api/pages/svcboundPage/data")
                        .param("componentId", "svcTpl").param("p_province", "hue"), TENANT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].code").value("hu"))
                .andExpect(jsonPath("$.items[1].code").value("ph"));
        // Template nhúng trong chuỗi: FE resolve cả chuỗi rồi gửi p_.
        mockMvc.perform(as(get("/api/pages/svcboundPage/data")
                        .param("componentId", "svcEmbedded")
                        .param("p_province", "pre-hn"), TENANT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        // Echo chứng minh operation nhận giá trị đã resolve, không template thô.
        mockMvc.perform(as(get("/api/pages/svcboundPage/data")
                        .param("componentId", "svcTpl")
                        .param("p_province", "echo-me"), TENANT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].name").value("echo-me"));
        // Không p_: template không được forward thô; parameter bị bỏ,
        // operation tự quyết (ở đây trả toàn bộ như MD/DO page chưa lọc).
        mockMvc.perform(as(get("/api/pages/svcboundPage/data")
                        .param("componentId", "svcTpl"), TENANT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(4));
        // Fail-closed: giá trị lạ operation lọc rỗng; field lạ post-filter 0.
        mockMvc.perform(as(get("/api/pages/svcboundPage/data")
                        .param("componentId", "svcTpl").param("p_province", "xx"), TENANT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
        mockMvc.perform(as(get("/api/pages/svcboundPage/data")
                        .param("componentId", "svcTpl").param("p_province", "hn")
                        .param("p_unknownField", "hn"), TENANT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
        // Literal giữ nguyên: không p_ và p_ trùng literal đều đúng dù row
        // không có province; p_ lệch literal vẫn fail-closed 0.
        mockMvc.perform(as(get("/api/pages/svcboundPage/data")
                        .param("componentId", "svcLiteral"), TENANT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        mockMvc.perform(as(get("/api/pages/svcboundPage/data")
                        .param("componentId", "svcLiteral")
                        .param("p_province", "hn"), TENANT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        mockMvc.perform(as(get("/api/pages/svcboundPage/data")
                        .param("componentId", "svcLiteral")
                        .param("p_province", "hue"), TENANT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
        // Form service parameters đã resolve không hồi quy.
        mockMvc.perform(as(post("/api/forms/datasources/service-registry"), TENANT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"serviceKey":"svcboundDistricts","operationKey":"search",
                                 "parameters":{"province":"hn","kind":"district"},
                                 "labelField":"name","valueField":"code"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].value").value("cg"));
        // Cross-tenant: page của tenant khác 404.
        mockMvc.perform(as(get("/api/pages/svcboundPage/data")
                        .param("componentId", "svcTpl").param("p_province", "hn"), OTHER))
                .andExpect(status().isNotFound());
    }
}
