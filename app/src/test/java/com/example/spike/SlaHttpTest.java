package com.example.spike;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** HTTP-layer tests for the SLA API: validation, permission, tenant isolation. */
@SpringBootTest
class SlaHttpTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private SlaInstanceRepository instanceRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void createAndGetDefinitionWithAccessSlasPermission() throws Exception {
        mockMvc.perform(post("/api/sla/definitions")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, "access-slas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"httpSla","name":"HTTP SLA","slaType":"completion",
                                 "businessCalendarType":"working_week","businessCalendarValue":"sunday",
                                 "completionDueDateValue":"4","completionDueDateTimeUnit":"hour",
                                 "initializationDefinitions":[],"assignmentDefinitions":[],
                                 "escalationDefinitions":[],"completionDefinitions":[]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value("httpSla"))
                .andExpect(jsonPath("$.version").isNumber());

        mockMvc.perform(get("/api/sla/definitions/httpSla")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, "access-slas"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.businessCalendarValue").value("sunday"));

        // Tenant isolation: another tenant cannot see it.
        mockMvc.perform(get("/api/sla/definitions/httpSla")
                        .header(USER, "olivia").header(TENANT, "other").header(GROUPS, "access-slas"))
                .andExpect(status().isNotFound());
    }

    @Test
    void managementEndpointsRequireAccessSlas() throws Exception {
        mockMvc.perform(get("/api/sla/definitions")
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("SLA_FORBIDDEN"));
    }

    @Test
    void validateReportsProblemIdsAndWrongTypesDoNot500() throws Exception {
        mockMvc.perform(post("/api/sla/definitions/bad/validate")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, "access-slas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"bad","name":"Bad","slaType":"both",
                                 "businessCalendarType":"working_week","businessCalendarValue":"xyz",
                                 "completionDueDateValue":"4","completionDueDateTimeUnit":"week",
                                 "escalationDefinitions":[{"stepId":"e1","escalationType":"completion",
                                   "escalationRelativeType":"before","action":{"type":"priority"},
                                   "actionConfig":{}}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"))
                .andExpect(jsonPath("$.validations[?(@.problemId=='invalidSlaType')]").isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='invalidBusinessCalendarValue')]").isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='missingEscalationTimeValue')]").isNotEmpty())
                .andExpect(jsonPath("$.validations[?(@.problemId=='invalidAction')]").isNotEmpty());
    }

    @Test
    void validateMissingCompletionConfig() throws Exception {
        mockMvc.perform(post("/api/sla/definitions/x/validate")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, "access-slas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"x\",\"name\":\"X\",\"slaType\":\"completion\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validations[?(@.problemId=='missingCompletionTimeConfig')]").isNotEmpty());
    }

    @Test
    void holidayCalendarCrudAndCsvImport() throws Exception {
        mockMvc.perform(post("/api/sla/holiday-calendars/vn-holidays/import")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, "access-slas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"format":"csv","content":"name,month,day,year,recurring,offStart,offEnd\\nTet,1,1,,true,,\\nHalf day,12,24,2026,false,12:00,17:00"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value("vn-holidays"))
                .andExpect(jsonPath("$.holidays.length()").value(2))
                .andExpect(jsonPath("$.holidays[1].offStart").value("12:00"));

        mockMvc.perform(get("/api/sla/holiday-calendars/vn-holidays")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, "access-slas"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.holidays[0].name").value("Tet"));
    }

    @Test
    void instanceOperationsAreTenantIsolated() throws Exception {
        SlaInstanceEntity instance = new SlaInstanceEntity();
        instance.setTenantId("default");
        instance.setDefinitionKey("tenantIsolationSla");
        instance.setDefinitionVersion(1);
        instance.setDefinitionSnapshot("{}");
        instance.setScopeType("TASK");
        instance.setScopeId("tenant-isolation-scope");
        instance.setState("ACTIVE");
        instance.setTimezone("Asia/Ho_Chi_Minh");
        instance.setCreatedAt(Instant.now());
        instance.setReactionDue(Instant.now().plusSeconds(3600));
        Long id = instanceRepository.save(instance).getId();

        // Another tenant gets 404 (not the instance) on every instance endpoint.
        mockMvc.perform(post("/api/sla/instances/" + id + "/start-progress")
                        .header(USER, "mallory").header(TENANT, "other").header(GROUPS, "access-slas"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/sla/instances/" + id + "/suspend")
                        .header(USER, "mallory").header(TENANT, "other").header(GROUPS, "access-slas")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/sla/instances/" + id + "/resume")
                        .header(USER, "mallory").header(TENANT, "other").header(GROUPS, "access-slas"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/sla/audit-instances/" + id + "/events")
                        .header(USER, "mallory").header(TENANT, "other").header(GROUPS, "access-slas"))
                .andExpect(status().isNotFound());

        // The owning tenant can still read its audit events.
        mockMvc.perform(get("/api/sla/audit-instances/" + id + "/events")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, "access-slas"))
                .andExpect(status().isOk());
    }

    @Test
    void instancesListEndpoint() throws Exception {
        mockMvc.perform(get("/api/sla/instances")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, "access-slas"))
                .andExpect(status().isOk());
    }

    /** Regression W2-GEN-1 / W3-SLA-1: instances list is fail-closed. */
    @Test
    void instancesListRequiresAccessSlas() throws Exception {
        mockMvc.perform(get("/api/sla/instances")
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("SLA_FORBIDDEN"));
        mockMvc.perform(get("/api/sla/instances")
                        .header(USER, "mallory").header(TENANT, "default")
                        .header(GROUPS, "__oidc_no_groups__"))
                .andExpect(status().isForbidden());
    }
}
