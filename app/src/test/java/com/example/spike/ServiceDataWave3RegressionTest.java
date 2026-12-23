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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Regression W3-SVC-1 / W3-DATA-1 / W3-SVC-2: Design management endpoints
 * are fail-closed and writes land in the identity tenant, not a tenantId
 * supplied in the request body.
 */
@SpringBootTest
class ServiceDataWave3RegressionTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String SERVICE_JSON = """
            {"key":"w3RegSvc","name":"W3","type":"REST","tenantId":"victim-tenant","version":0,
             "baseUrl":"http://127.0.0.1:9","auth":{"type":"NONE"},"allowedGroups":[],
             "operations":{"health":{"key":"health","type":"lookup","method":"GET",
               "pathTemplate":"/health","headers":{},"inputParameters":[],
               "outputParameters":[],"errorParameters":[]}}}
            """;

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void serviceManagementRequiresDesignAndForcesIdentityTenant() throws Exception {
        mockMvc.perform(post("/api/service-registry/definitions")
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users")
                        .contentType(MediaType.APPLICATION_JSON).content(SERVICE_JSON))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("SERVICE_FORBIDDEN"));
        mockMvc.perform(get("/api/service-registry/definitions")
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/service-registry/logs")
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users"))
                .andExpect(status().isForbidden());

        // Designer in tenant default: body tenantId victim-tenant is ignored.
        String body = mockMvc.perform(post("/api/service-registry/definitions")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, "access-design")
                        .contentType(MediaType.APPLICATION_JSON).content(SERVICE_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value("default"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("victim-tenant");

        mockMvc.perform(delete("/api/service-registry/definitions/w3RegSvc")
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/service-registry/definitions/w3RegSvc")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, "access-design"))
                .andExpect(status().isNoContent());
    }

    @Test
    void dataManagementRequiresDesign() throws Exception {
        mockMvc.perform(post("/api/data-objects/definitions")
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"w3RegObj\",\"name\":\"x\",\"tenantId\":\"victim-tenant\",\"version\":0,\"dictionaryKey\":\"customerDictionary\",\"typeName\":\"Customer\",\"storageType\":\"INTERNAL\",\"allowedGroups\":[],\"fieldMappings\":[]}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("DATA_OBJECT_FORBIDDEN"));
        mockMvc.perform(get("/api/data-objects/audit")
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/master-data/import?mode=replace")
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"w3RegMaster\",\"name\":\"x\",\"tenantId\":\"victim-tenant\",\"version\":0,\"items\":[]}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MASTER_DATA_FORBIDDEN"));
        mockMvc.perform(get("/api/data-dictionary/definitions")
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("DICTIONARY_FORBIDDEN"));
    }

    @Test
    void openApiImportErrorDoesNotLeakParserDetail() throws Exception {
        String body = mockMvc.perform(post("/api/service-registry/import/openapi?key=w3Bad")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, "access-design")
                        .contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("OPENAPI_INVALID"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("Unexpected character");
    }
}
