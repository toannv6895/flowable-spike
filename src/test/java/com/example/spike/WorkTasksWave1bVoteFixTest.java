package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import com.example.spike.identity.sync.CanonicalGroup;
import com.example.spike.identity.sync.CanonicalGroupRepository;
import com.example.spike.identity.sync.GroupMember;
import com.example.spike.identity.sync.GroupMemberRepository;
import com.example.spike.org.infrastructure.persistence.UserProfile;
import com.example.spike.org.infrastructure.persistence.UserProfileRepository;
import com.example.spike.work.application.WorkTaskService;
import com.example.spike.work.domain.WorkException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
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
 * Wave-1b dev round 1 (work-tasks vote): ghost assignee/delegate/
 * watcher in an empty-directory tenant is 400 (runtime-1);
 * self-granted admin via header grants nothing, directory admin
 * still works (adv-1); delegatee complete records the same
 * assignee-change history as explicit resolve (adv-3);
 * cross-tenant comment/document is 404 whatever the body, and
 * messages carry no raw task id (adv-4); concurrent claim has
 * exactly one winner and clean 409 losers (adv-2).
 */
@SpringBootTest
class WorkTasksWave1bVoteFixTest {
    @Autowired private WebApplicationContext context;
    @Autowired private UserProfileRepository users;
    @Autowired private CanonicalGroupRepository groups;
    @Autowired private GroupMemberRepository members;
    @Autowired private WorkTaskService workTasks;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "army-work-tasks-dev-vote-"
            + System.nanoTime();
    private MockMvc mvc;

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        for (String userId : new String[] {"alice", "bob", "boss"}) {
            UserProfile profile = new UserProfile();
            profile.setTenantId(tenant);
            profile.setUserId(userId);
            profile.setDisplayName(userId);
            profile.setActive(true);
            users.save(profile);
        }
        // boss is a directory admin; alice is not.
        CanonicalGroup admin = new CanonicalGroup();
        admin.setTenantId(tenant);
        admin.setKind(CanonicalGroup.KIND_GROUP);
        admin.setGroupKey("admin");
        admin.setDisplayName("Admin");
        admin.setActive(true);
        groups.save(admin);
        GroupMember row = new GroupMember();
        row.setTenantId(tenant);
        row.setKind(CanonicalGroup.KIND_GROUP);
        row.setGroupKey("admin");
        row.setUserId("boss");
        row.setSource("test");
        members.save(row);
    }

    private record Resp(int status, JsonNode body) {
    }

    private Resp call(AbstractMockHttpServletRequestBuilder b,
            String user, String tenantId, String groupHeader,
            String body) throws Exception {
        var request = b.header("X-User", user)
                .header("X-Tenant", tenantId)
                .header("X-Groups", groupHeader)
                .contentType(MediaType.APPLICATION_JSON);
        if (body != null) {
            request.content(body);
        }
        var result = mvc.perform(request).andReturn().getResponse();
        String text = result.getContentAsString();
        return new Resp(result.getStatus(),
                text.isBlank() ? mapper.createObjectNode()
                        : mapper.readTree(text));
    }

    private String createTask(String name, String assignee)
            throws Exception {
        Resp created = call(post("/api/work/tasks"), "alice", tenant,
                "access-forms",
                "{\"name\":\"" + name + "\",\"assignee\":\""
                        + assignee + "\",\"description\":\"SECRET-DESC\"}");
        assertThat(created.status()).isEqualTo(200);
        return created.body().path("taskId").asText();
    }

    @Test
    void ghostAssigneeDelegateWatcherBlockedInEmptyDirectory()
            throws Exception {
        String empty = "army-work-tasks-dev-empty-" + System.nanoTime();
        Resp ghost = call(post("/api/work/tasks"), "alice", empty,
                "access-forms",
                "{\"name\":\"army-work-tasks-dev-ghost\","
                        + "\"assignee\":\"no-such-user-xyz\"}");
        assertThat(ghost.status()).isEqualTo(400);

        String id = createTask("army-work-tasks-dev-ghost-target",
                "alice");
        Resp delegate = call(post("/api/work/tasks/" + id + "/actions"),
                "alice", tenant, "access-forms",
                "{\"action\":\"delegate\","
                        + "\"assignee\":\"ghost-delegate-xyz\"}");
        assertThat(delegate.status()).isEqualTo(400);
        Resp watcher = call(post("/api/work/tasks/" + id + "/watchers"),
                "alice", tenant, "access-forms",
                "{\"userId\":\"ghost-watcher-xyz\"}");
        assertThat(watcher.status()).isEqualTo(400);
    }

    @Test
    void selfGrantedAdminHeaderGrantsNothing() throws Exception {
        String id = createTask("army-work-tasks-dev-admin", "alice");
        // bob declares admin in the header: detail stays redacted
        // and rename is refused.
        Resp detail = call(get("/api/work/tasks/" + id), "bob", tenant,
                "access-forms,admin", null);
        assertThat(detail.status()).isEqualTo(200);
        assertThat(detail.body().path("task").path("description")
                .isNull()).isTrue();
        assertThat(detail.body().path("people").path("assignee")
                .isNull()).isTrue();
        Resp rename = call(post("/api/work/tasks/" + id + "/actions"),
                "bob", tenant, "access-forms,admin",
                "{\"action\":\"rename\",\"name\":\"hijacked\"}");
        assertThat(rename.status()).isEqualTo(403);
        // Directory admin (boss) keeps the bypass.
        Resp bossDetail = call(get("/api/work/tasks/" + id), "boss",
                tenant, "access-forms", null);
        assertThat(bossDetail.body().path("task").path("description")
                .asText()).isEqualTo("SECRET-DESC");
    }

    @Test
    void delegateeCompleteRecordsResolveHistory() throws Exception {
        String id = createTask("army-work-tasks-dev-delegate-hist",
                "alice");
        Resp delegated = call(post("/api/work/tasks/" + id + "/actions"),
                "alice", tenant, "access-forms",
                "{\"action\":\"delegate\",\"assignee\":\"bob\"}");
        assertThat(delegated.status()).isEqualTo(200);
        Resp done = call(post("/api/work/tasks/" + id + "/actions"),
                "bob", tenant, "access-forms",
                "{\"action\":\"complete\"}");
        assertThat(done.status()).isEqualTo(200);
        assertThat(done.body().path("resolved").asBoolean()).isTrue();
        Resp detail = call(get("/api/work/tasks/" + id), "alice",
                tenant, "access-forms", null);
        boolean backToAlice = false;
        for (JsonNode entry : detail.body().path("history")) {
            if ("USER_TASK_ASSIGNEE_CHANGED".equals(
                    entry.path("type").asText())
                    && "alice".equals(entry.path("detail").asText())
                    && "bob".equals(entry.path("userId").asText())) {
                backToAlice = true;
            }
        }
        assertThat(backToAlice).isTrue();
    }

    @Test
    void crossTenantSubresourcesAre404WhateverTheBody()
            throws Exception {
        String id = createTask("army-work-tasks-dev-xtenant", "alice");
        String other = "army-work-tasks-dev-other-" + System.nanoTime();
        Resp blankComment = call(
                post("/api/work/tasks/" + id + "/comments"), "alice",
                other, "access-forms", "{\"message\":\"\"}");
        assertThat(blankComment.status()).isEqualTo(404);
        assertThat(blankComment.body().toString()).doesNotContain(id);
        Resp noNameDoc = call(
                post("/api/work/tasks/" + id + "/documents"), "alice",
                other, "access-forms", "{}");
        assertThat(noNameDoc.status()).isEqualTo(404);
        assertThat(noNameDoc.body().toString()).doesNotContain(id);
        Resp detail = call(get("/api/work/tasks/" + id), "alice",
                other, "access-forms", null);
        assertThat(detail.status()).isEqualTo(404);
        assertThat(detail.body().toString()).doesNotContain(id);
    }

    @Test
    void concurrentClaimOneWinnerClean409Losers() throws Exception {
        for (int round = 0; round < 3; round++) {
            String id = workTasks.createAdHocTask(tenant, "alice",
                    Set.of("access-forms"),
                    java.util.Map.of("name",
                            "army-work-tasks-dev-race-" + round))
                    .get("taskId").toString();
            List<Callable<Integer>> claims = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                String user = "racer-" + round + "-" + i;
                claims.add(() -> {
                    try {
                        workTasks.claim(tenant, user,
                                Set.of("access-forms"), id);
                        return 200;
                    } catch (WorkException e) {
                        return e.getStatus();
                    }
                });
            }
            List<Integer> statuses = new ArrayList<>();
            try (var pool = Executors.newFixedThreadPool(10)) {
                for (var future : pool.invokeAll(claims)) {
                    statuses.add(future.get());
                }
            }
            assertThat(statuses.stream().filter(s -> s == 200).count())
                    .isEqualTo(1);
            assertThat(statuses.stream().filter(s -> s == 409).count())
                    .isEqualTo(9);
        }
    }
}
