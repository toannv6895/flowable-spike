package com.example.spike.dashboard;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.junit.jupiter.api.BeforeEach;

@SpringBootTest
class DashboardApiTest {
    MockMvc mvc;
    @Autowired WebApplicationContext context;
    @BeforeEach void setup() { mvc = MockMvcBuilders.webAppContextSetup(context).build(); }

    @Test
    void crudShareIsolationAndWidgetData() throws Exception {
        String body = """
            {"key":"bang-cua-toi","name":"Bảng của tôi","sharedGroups":["approvers"],"widgets":[
              {"id":"w1","type":"kpi","title":"Case","source":"cases","span":4},
              {"id":"w2","type":"chart","title":"Theo định nghĩa","source":"cases","span":8,"labelField":"definitionKey"},
              {"id":"w3","type":"datatable","title":"Task","source":"tasks","span":12,
               "columns":[{"field":"name","label":"Tên"}]}]}
            """;
        String created = mvc.perform(post("/api/dashboards")
                .header("X-User", "olivia").header("X-Tenant", "default").header("X-Groups", "access-forms")
                .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        // Shared group member sees it; other user and other tenant do not.
        mvc.perform(get("/api/dashboards").header("X-User", "manager1")
                .header("X-Tenant", "default").header("X-Groups", "approvers"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].name").exists());
        mvc.perform(get("/api/dashboards/bang-cua-toi/widgets/w1/data")
                .header("X-User", "stranger").header("X-Tenant", "default").header("X-Groups", "access-forms"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/dashboards/bang-cua-toi/widgets/w1/data")
                .header("X-User", "olivia").header("X-Tenant", "other").header("X-Groups", "access-forms"))
            .andExpect(status().isNotFound());
        // Widget data: KPI aggregate + datatable rows.
        mvc.perform(get("/api/dashboards/bang-cua-toi/widgets/w1/data")
                .header("X-User", "olivia").header("X-Tenant", "default").header("X-Groups", "access-forms"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.value").exists());
        mvc.perform(get("/api/dashboards/bang-cua-toi/widgets/w3/data")
                .header("X-User", "olivia").header("X-Tenant", "default").header("X-Groups", "access-forms"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").exists());
        // Non-owner cannot update; duplicate + delete by owner work.
        mvc.perform(put("/api/dashboards/bang-cua-toi").header("X-User", "manager1")
                .header("X-Tenant", "default").header("X-Groups", "approvers")
                .contentType(MediaType.APPLICATION_JSON).content("{\"favorite\":true}"))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/dashboards/bang-cua-toi/duplicate")
                .header("X-User", "olivia").header("X-Tenant", "default").header("X-Groups", "access-forms"))
            .andExpect(status().isOk());
        mvc.perform(delete("/api/dashboards/bang-cua-toi")
                .header("X-User", "olivia").header("X-Tenant", "default").header("X-Groups", "access-forms"))
            .andExpect(status().isNoContent());
    }
}
