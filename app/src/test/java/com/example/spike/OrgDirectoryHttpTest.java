package com.example.spike;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
 * HTTP tests for the org directory: seeded loan org, CRUD with cycle and
 * tenant guards, tree, resolve rules and the approval check.
 */
@SpringBootTest
class OrgDirectoryHttpTest {

    private static final String TENANT = "X-Tenant";
    private static final String TENANT_ID = "X-Tenant-Id";

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        // P0 DL-P0-03/11: empty groups are no longer admin/system, so
        // the CRUD tests declare an identity-admin group explicitly.
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .defaultRequest(get("/").header("X-User", "org-admin").header("X-Groups", "admin"))
                .build();
    }

    @Test
    void seededLoanOrgTreeResolveAndApproval() throws Exception {
        mockMvc.perform(get("/api/org/tree").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.code=='branch')].managerUserId").value(
                        org.hamcrest.Matchers.hasItem("director1")))
                .andExpect(jsonPath("$[?(@.code=='branch')].children[?(@.code=='credit')]"
                        + ".users[?(@.userId=='officer1')].primaryPositionCode")
                        .value(org.hamcrest.Matchers.hasItem("officer")));

        mockMvc.perform(get("/api/org/positions/manager").header(TENANT_ID, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.level").value(2))
                .andExpect(jsonPath("$.authorityLimit").value(500000000))
                .andExpect(jsonPath("$.holderUserIds[0]").value("manager1"));

        mockMvc.perform(get("/api/org/users/officer1").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.managerUserId").value("manager1"))
                .andExpect(jsonPath("$.orgUnitCode").value("credit"))
                .andExpect(jsonPath("$.authorityLimit").value(100000000));

        // Seed delegate manager1 -> director1 is active: routing lands on
        // the delegate, with the original target in the audit trace.
        mockMvc.perform(get("/api/org/resolve").header(TENANT, "default")
                        .param("rule", "assigneeManager").param("userId", "officer1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("director1"))
                .andExpect(jsonPath("$.originalUserId").value("manager1"))
                .andExpect(jsonPath("$.delegateApplied").value(true))
                .andExpect(jsonPath("$.fallback").value(false))
                .andExpect(jsonPath("$.audit").value(containsString("delegates to director1")));

        mockMvc.perform(get("/api/org/resolve").header(TENANT, "default")
                        .param("rule", "orgUnitManager").param("userId", "officer1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.originalUserId").value("manager1"));

        mockMvc.perform(get("/api/org/resolve").header(TENANT, "default")
                        .param("rule", "position").param("positionCode", "director"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("director1"))
                .andExpect(jsonPath("$.level").value(3));

        // Authority: 300M needs manager level; initiator excluded, delegate applied.
        mockMvc.perform(get("/api/org/resolve").header(TENANT, "default")
                        .param("rule", "authority").param("userId", "officer1")
                        .param("amount", "300000000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("director1"))
                .andExpect(jsonPath("$.originalUserId").value("manager1"))
                .andExpect(jsonPath("$.level").value(2))
                .andExpect(jsonPath("$.limit").value(500000000));

        // Without an initiator the officer position itself covers 50M.
        mockMvc.perform(get("/api/org/resolve").header(TENANT, "default")
                        .param("rule", "authority").param("amount", "50000000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("officer1"))
                .andExpect(jsonPath("$.fallback").value(false));

        // Above every limit: fallback to the highest authority, flagged.
        mockMvc.perform(get("/api/org/resolve").header(TENANT, "default")
                        .param("rule", "authority").param("userId", "officer1")
                        .param("amount", "9000000000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("director1"))
                .andExpect(jsonPath("$.fallback").value(true))
                .andExpect(jsonPath("$.audit").value(containsString("exceeds every")));

        mockMvc.perform(get("/api/org/resolve").header(TENANT, "default")
                        .param("rule", "bogus").param("userId", "officer1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("ORG_INVALID_RULE"));

        // Approval: manager within limit, chain and delegation reported.
        mockMvc.perform(post("/api/org/approval/check").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"approverId":"manager1","initiatorId":"officer1",
                                 "amount":300000000}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(true))
                .andExpect(jsonPath("$.requiredLevel").value(2))
                .andExpect(jsonPath("$.limit").value(500000000))
                .andExpect(jsonPath("$.managerChain[0]").value("manager1"))
                .andExpect(jsonPath("$.managerChain[1]").value("director1"))
                .andExpect(jsonPath("$.reasons").value(
                        org.hamcrest.Matchers.hasItem(containsString("DELEGATED"))));

        // Segregation of duties.
        mockMvc.perform(post("/api/org/approval/check").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"approverId":"officer1","initiatorId":"officer1","amount":1000}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(false))
                .andExpect(jsonPath("$.reasons").value(org.hamcrest.Matchers.hasItem(
                        containsString("SEGREGATION_OF_DUTIES"))));

        // Over the officer limit: denied with a suggested approver.
        mockMvc.perform(post("/api/org/approval/check").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"approverId":"officer1","initiatorId":"manager1",
                                 "amount":300000000}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(false))
                .andExpect(jsonPath("$.limit").value(100000000))
                .andExpect(jsonPath("$.requiredLevel").value(2))
                .andExpect(jsonPath("$.suggestedApproverId").value("director1"))
                .andExpect(jsonPath("$.reasons").value(org.hamcrest.Matchers.hasItem(
                        containsString("LIMIT_EXCEEDED"))));
    }

    @Test
    void crudCycleTenantAndDelegateWindowGuards() throws Exception {
        String t = "org-http-test";
        mockMvc.perform(post("/api/org/units").header(TENANT_ID, t)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"hq\",\"name\":\"HQ\",\"type\":\"BRANCH\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("hq"));
        mockMvc.perform(post("/api/org/units").header(TENANT, t)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"ops\",\"name\":\"Ops\",\"parentCode\":\"hq\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.parentCode").value("hq"));

        // Duplicate code and tenant isolation.
        mockMvc.perform(post("/api/org/units").header(TENANT, t)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"hq\",\"name\":\"HQ again\"}"))
                .andExpect(status().isConflict());
        mockMvc.perform(get("/api/org/units/hq").header(TENANT, "org-other-tenant"))
                .andExpect(status().isNotFound());

        // Unit parent cycle: hq under its own child ops.
        mockMvc.perform(put("/api/org/units/hq").header(TENANT, t)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentCode\":\"ops\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("ORG_CYCLE"));

        mockMvc.perform(post("/api/org/positions").header(TENANT, t)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"lead","name":"Lead","orgUnitCode":"ops","level":2,
                                 "authorityLimit":1000}
                                """))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/org/users").header(TENANT, t)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"userId":"boss","displayName":"Boss","orgUnitCode":"hq"}
                                """))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/org/users").header(TENANT, t)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"userId":"lead1","displayName":"Lead 1","orgUnitCode":"ops",
                                 "managerUserId":"boss","positionCodes":["lead"]}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.primaryPositionCode").value("lead"))
                .andExpect(jsonPath("$.authorityLimit").value(1000));
        mockMvc.perform(post("/api/org/users").header(TENANT, t)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"sub1\",\"managerUserId\":\"lead1\"}"))
                .andExpect(status().isCreated());

        // Manager cycle: boss reporting to sub1 closes boss->sub1->lead1->boss.
        mockMvc.perform(patch("/api/org/users/boss").header(TENANT, t)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"managerUserId\":\"sub1\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("ORG_CYCLE"));
        // Unknown manager / position references are 400, not 500.
        mockMvc.perform(post("/api/org/users").header(TENANT, t)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"x1\",\"managerUserId\":\"ghost\"}"))
                .andExpect(status().isBadRequest());

        // Delete guards: unit with users, position with holders, manager user.
        mockMvc.perform(delete("/api/org/units/ops").header(TENANT, t))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("ORG_IN_USE"));
        mockMvc.perform(delete("/api/org/positions/lead").header(TENANT, t))
                .andExpect(status().isConflict());
        mockMvc.perform(delete("/api/org/users/lead1").header(TENANT, t))
                .andExpect(status().isConflict());

        // Delegate windows: past and future rules are not active now and do
        // not affect routing; a current rule does. Overlapping current rule
        // for the same delegator conflicts.
        mockMvc.perform(post("/api/org/delegates").header(TENANT, t)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"delegatorUserId":"lead1","delegateUserId":"boss",
                                 "startsAt":"2020-01-01T00:00:00Z","endsAt":"2020-01-31T00:00:00Z"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.activeNow").value(false));
        mockMvc.perform(get("/api/org/resolve").header(TENANT, t)
                        .param("rule", "assigneeManager").param("userId", "sub1"))
                .andExpect(jsonPath("$.userId").value("lead1"))
                .andExpect(jsonPath("$.delegateApplied").value(false));

        String currentDelegate = mockMvc.perform(post("/api/org/delegates").header(TENANT, t)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"delegatorUserId":"lead1","delegateUserId":"boss",
                                 "scope":"ALL","reason":"leave",
                                 "startsAt":"%s","endsAt":"%s"}
                                """.formatted(java.time.Instant.now().minusSeconds(3600),
                                java.time.Instant.now().plusSeconds(86400))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.activeNow").value(true))
                .andReturn().getResponse().getContentAsString();
        mockMvc.perform(get("/api/org/resolve").header(TENANT, t)
                        .param("rule", "assigneeManager").param("userId", "sub1"))
                .andExpect(jsonPath("$.userId").value("boss"))
                .andExpect(jsonPath("$.delegateApplied").value(true));
        mockMvc.perform(post("/api/org/delegates").header(TENANT, t)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"delegatorUserId\":\"lead1\",\"delegateUserId\":\"sub1\"}"))
                .andExpect(status().isConflict());
        // Self-delegation and inverted window are invalid.
        mockMvc.perform(post("/api/org/delegates").header(TENANT, t)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"delegatorUserId\":\"boss\",\"delegateUserId\":\"boss\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/org/delegates").header(TENANT, t)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"delegatorUserId":"boss","delegateUserId":"lead1",
                                 "startsAt":"2030-01-02","endsAt":"2030-01-01"}
                                """))
                .andExpect(status().isBadRequest());

        // Removing the current delegate restores direct routing; leaf user
        // delete then works.
        long delegateId = new tools.jackson.databind.ObjectMapper()
                .readTree(currentDelegate).get("id").asLong();
        mockMvc.perform(delete("/api/org/delegates/" + delegateId).header(TENANT, t))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/org/resolve").header(TENANT, t)
                        .param("rule", "assigneeManager").param("userId", "sub1"))
                .andExpect(jsonPath("$.userId").value("lead1"));
        mockMvc.perform(delete("/api/org/users/sub1").header(TENANT, t))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/org/users/sub1").header(TENANT, t))
                .andExpect(status().isNotFound());
    }
}
