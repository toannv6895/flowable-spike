package com.example.spike;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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

/** Admin Identity/IdP config: permission, secret-ref, anti-lockout. */
@SpringBootTest
class IdentityAdminHttpTest {
    @Autowired
    private WebApplicationContext context;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private String settings(String mode, String secretRef) {
        return """
                {"mode":"%s","preset":"cognito",
                 "issuerUri":"https://cognito-idp.example.com/pool",
                 "clientId":"client-1","clientSecretRef":"%s",
                 "redirectUri":"http://localhost:8080/api/identity/callback",
                 "postLogoutRedirectUri":"http://localhost:5173/",
                 "scopes":"openid profile email",
                 "defaultTenant":"default",
                 "opaqueTokenIntrospection":false}
                """.formatted(mode, secretRef);
    }

    @Test
    void adminConfigFlow() throws Exception {
        mockMvc.perform(get("/api/identity/admin/provider")
                        .header("X-Tenant", "idp-admin-test")
                        .header("X-User", "bob")
                        .header("X-Groups", "approvers"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/identity/admin/provider")
                        .header("X-Tenant", "idp-admin-test")
                        .header("X-User", "root")
                        .header("X-Groups", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("env"))
                .andExpect(jsonPath("$.presets[?(@=='cognito')]")
                        .exists());

        // Plain secret rejected, never stored/returned.
        mockMvc.perform(put("/api/identity/admin/provider")
                        .header("X-Tenant", "idp-admin-test")
                        .header("X-User", "root")
                        .header("X-Groups", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(settings("oidc", "plain-secret")))
                .andExpect(status().isUnprocessableEntity());

        mockMvc.perform(put("/api/identity/admin/provider")
                        .header("X-Tenant", "idp-admin-test")
                        .header("X-User", "root")
                        .header("X-Groups", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(settings("oidc",
                                "secret://idp-client-secret")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.draft.preset").value("cognito"))
                .andExpect(jsonPath("$.draft.clientSecretRef")
                        .value("secret://idp-client-secret"));

        // Invalid oidc candidate: activate rejected, active unchanged.
        mockMvc.perform(post("/api/identity/admin/provider/activate")
                        .header("X-Tenant", "idp-admin-test")
                        .header("X-User", "root")
                        .header("X-Groups", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"mode":"oidc","preset":"wso2",
                                 "opaqueTokenIntrospection":false}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode")
                        .value("IDENTITY_CONFIG_TEST_FAILED"));

        // Dev-header activation + rollback to env, audit recorded.
        mockMvc.perform(post("/api/identity/admin/provider/activate")
                        .header("X-Tenant", "idp-admin-test")
                        .header("X-User", "root")
                        .header("X-Groups", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(settings("dev-header",
                                "secret://idp-client-secret")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("db"))
                .andExpect(jsonPath("$.active.mode")
                        .value("dev-header"));

        mockMvc.perform(post("/api/identity/admin/provider/rollback")
                        .header("X-Tenant", "idp-admin-test")
                        .header("X-User", "root")
                        .header("X-Groups", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("env"));

        mockMvc.perform(get("/api/identity/admin/provider/audit")
                        .header("X-Tenant", "idp-admin-test")
                        .header("X-User", "root")
                        .header("X-Groups", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.action=='ACTIVATE')]")
                        .exists())
                .andExpect(jsonPath("$[?(@.action=='ROLLBACK_ENV')]")
                        .exists());
    }
}
