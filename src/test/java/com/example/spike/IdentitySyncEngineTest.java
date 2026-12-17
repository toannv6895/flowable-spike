package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.example.spike.identity.application.BffSessionService;
import com.example.spike.identity.directory.DirectoryModel.DirectoryGroup;
import com.example.spike.identity.directory.DirectoryModel.DirectoryRole;
import com.example.spike.identity.directory.DirectoryModel.DirectorySnapshot;
import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;
import com.example.spike.identity.directory.DirectoryProperties;
import com.example.spike.identity.directory.IdentityDirectoryProvider;
import com.example.spike.identity.sync.CanonicalMembershipService;
import com.example.spike.identity.sync.IdentitySyncEngine;
import com.example.spike.identity.sync.IdentitySyncRun;
import com.example.spike.identity.sync.IdentitySyncState;
import com.example.spike.identity.sync.IdentitySyncStateRepository;
import com.example.spike.org.infrastructure.persistence.UserProfileRepository;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Generic sync engine with a fake adapter: canonical group/role/
 * membership apply (nested flatten), anomaly abort, partial snapshot
 * never tombstones, deprovision revokes session + unassigns tasks,
 * lock skip, retry.
 */
@SpringBootTest
class IdentitySyncEngineTest {
    @Autowired IdentitySyncEngine engine;
    @Autowired CanonicalMembershipService membership;
    @Autowired UserProfileRepository profiles;
    @Autowired IdentitySyncStateRepository states;
    @Autowired BffSessionService sessions;
    @Autowired TaskService taskService;
    @Autowired DirectoryProperties properties;

    private String tenant() {
        return "sync-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private DirectoryUser user(String tenant, String id, boolean active,
                               List<String> groups, List<String> roles) {
        return new DirectoryUser(id, "ext-" + id, id, id + "@example.com",
                null, null, active, null, groups, tenant, roles);
    }

    private IdentityDirectoryProvider fake(String source,
                                           AtomicReference<DirectorySnapshot> snapshot,
                                           AtomicInteger failures) {
        return new IdentityDirectoryProvider() {
            public String source() { return source; }
            public List<DirectoryUser> listUsers(String t) {
                return snapshot.get().users();
            }
            public List<DirectoryGroup> listGroups(String t) {
                return snapshot.get().groups();
            }
            @Override
            public DirectorySnapshot snapshot(String t, String watermark,
                                              boolean full) {
                if (failures.getAndDecrement() > 0) {
                    throw new RuntimeException("idp 429");
                }
                return snapshot.get();
            }
        };
    }

    @Test
    void applyCanonicalNestedRolesAndMembership() {
        String tenant = tenant();
        var snapshot = new AtomicReference<>(new DirectorySnapshot(
                List.of(user(tenant, "an", true, List.of(), List.of("loan-admin")),
                        user(tenant, "boss", true, List.of(), List.of())),
                List.of(new DirectoryGroup("approvers", "g1", "Approvers",
                                List.of("managers"), tenant),
                        new DirectoryGroup("managers", "g2", "Managers",
                                List.of("boss"), tenant)),
                List.of(new DirectoryRole("loan-admin", "r1", "Loan Admin",
                        List.of("an"), tenant)),
                true, "wm-1"));
        var provider = fake("fake-idp", snapshot, new AtomicInteger(0));
        IdentitySyncRun run = engine.runProvider(provider, tenant,
                IdentitySyncEngine.TRIGGER_MANUAL,
                IdentitySyncEngine.MODE_FULL, false);
        assertEquals(IdentitySyncRun.SUCCESS, run.getStatus(), run.getError());
        assertEquals(2, run.getUsersSeen());
        // nested managers flattened into approvers
        assertTrue(membership.groupsForUser(tenant, "boss").contains("approvers"));
        assertTrue(membership.groupsForUser(tenant, "boss").contains("managers"));
        assertTrue(membership.rolesForUser(tenant, "an").contains("loan-admin"));
        assertFalse(membership.groupsForUser(tenant, "an").contains("loan-admin"));
        assertEquals("wm-1", states.findByTenantIdAndSource(tenant, "fake-idp")
                .orElseThrow().getWatermark());
        // idempotent re-apply
        IdentitySyncRun again = engine.runProvider(provider, tenant,
                IdentitySyncEngine.TRIGGER_MANUAL,
                IdentitySyncEngine.MODE_FULL, false);
        assertEquals(IdentitySyncRun.SUCCESS, again.getStatus());
        assertEquals(run.getMembersSeen(), again.getMembersSeen());
    }

    @Test
    void anomalyAbortsAndPartialNeverTombstones() {
        String tenant = tenant();
        List<DirectoryUser> four = List.of(
                user(tenant, "u1", true, List.of("approvers"), List.of()),
                user(tenant, "u2", true, List.of(), List.of()),
                user(tenant, "u3", true, List.of(), List.of()),
                user(tenant, "u4", true, List.of(), List.of()));
        var snapshot = new AtomicReference<>(new DirectorySnapshot(four,
                List.of(new DirectoryGroup("approvers", "g1", "Approvers",
                        List.of("u1"), tenant)),
                List.of(), true, null));
        var provider = fake("fake-idp", snapshot, new AtomicInteger(0));
        assertEquals(IdentitySyncRun.SUCCESS, engine.runProvider(provider,
                tenant, "manual", "full", false).getStatus());

        // complete snapshot drops 4 -> 1 active: anomaly, nothing applied
        snapshot.set(new DirectorySnapshot(
                List.of(user(tenant, "u1", true, List.of(), List.of())),
                List.of(), List.of(), true, null));
        IdentitySyncRun anomaly = engine.runProvider(provider, tenant,
                "manual", "full", false);
        assertEquals(IdentitySyncRun.ANOMALY_ABORTED, anomaly.getStatus());
        assertTrue(profiles.findByTenantIdAndUserId(tenant, "u2")
                .orElseThrow().isActive());
        assertTrue(membership.groupsForUser(tenant, "u1").contains("approvers"));

        // partial/incremental snapshot: missing users stay active
        snapshot.set(new DirectorySnapshot(
                List.of(user(tenant, "u1", true, List.of("approvers"), List.of())),
                List.of(new DirectoryGroup("approvers", "g1", "Approvers",
                        List.of("u1"), tenant)),
                List.of(), false, "wm-2"));
        IdentitySyncRun partial = engine.runProvider(provider, tenant,
                "manual", "incremental", false);
        assertEquals(IdentitySyncRun.SUCCESS, partial.getStatus());
        assertEquals(0, partial.getTombstoned());
        assertTrue(profiles.findByTenantIdAndUserId(tenant, "u2")
                .orElseThrow().isActive());
    }

    @Test
    void deltaPartialKeepsOtherMembershipAndAppliesDeletions() {
        String tenant = tenant();
        var snapshot = new AtomicReference<>(new DirectorySnapshot(
                List.of(user(tenant, "an", true, List.of(), List.of()),
                        user(tenant, "boss", true, List.of(), List.of()),
                        user(tenant, "gone", true, List.of(), List.of())),
                List.of(new DirectoryGroup("approvers", "g1", "Approvers",
                                List.of("an"), tenant),
                        new DirectoryGroup("managers", "g2", "Managers",
                                List.of("boss"), tenant)),
                List.of(), true, "wm-1"));
        var provider = fake("fake-idp", snapshot, new AtomicInteger(0));
        assertEquals(IdentitySyncRun.SUCCESS, engine.runProvider(provider,
                tenant, "manual", "full", false).getStatus());
        // Delta: only approvers changed (now empty), gone user + managers
        // group deleted explicitly. Boss membership in managers must be
        // removed by the group deletion, an removed from approvers, and
        // no other state wiped.
        snapshot.set(new DirectorySnapshot(
                List.of(user(tenant, "an", true, List.of(), List.of())),
                List.of(new DirectoryGroup("approvers", "g1", "Approvers",
                        List.of(), tenant)),
                List.of(), false, "wm-2",
                List.of("ext-gone"), List.of("g2")));
        IdentitySyncRun run = engine.runProvider(provider, tenant,
                "manual", "incremental", false);
        assertEquals(IdentitySyncRun.SUCCESS, run.getStatus(), run.getError());
        assertFalse(profiles.findByTenantIdAndUserId(tenant, "gone")
                .orElseThrow().isActive());
        assertTrue(profiles.findByTenantIdAndUserId(tenant, "boss")
                .orElseThrow().isActive(), "missing in delta stays active");
        assertFalse(membership.groupsForUser(tenant, "an").contains("approvers"));
        assertFalse(membership.groupsForUser(tenant, "boss").contains("managers"));
        assertEquals("wm-2", states.findByTenantIdAndSource(tenant, "fake-idp")
                .orElseThrow().getWatermark());
    }

    @Test
    void deltaUserSideGroupsKeepOtherMembers() {
        String tenant = tenant();
        var snapshot = new AtomicReference<>(new DirectorySnapshot(
                List.of(user(tenant, "an", true, List.of(), List.of()),
                        user(tenant, "boss", true, List.of(), List.of())),
                List.of(new DirectoryGroup("approvers", "g1", "Approvers",
                        List.of("an", "boss"), tenant)),
                List.of(), true, "wm-1"));
        var provider = fake("fake-idp", snapshot, new AtomicInteger(0));
        assertEquals(IdentitySyncRun.SUCCESS, engine.runProvider(provider,
                tenant, "manual", "full", false).getStatus());
        // Delta with only a changed user carrying user-side groups and
        // no group-side input: approvers must keep boss (the delta user
        // list is not the group's full membership), and the new
        // user-side group is added additively.
        snapshot.set(new DirectorySnapshot(
                List.of(user(tenant, "an", true,
                        List.of("approvers", "reviewers"), List.of())),
                List.of(), List.of(), false, "wm-2"));
        IdentitySyncRun run = engine.runProvider(provider, tenant,
                "manual", "incremental", false);
        assertEquals(IdentitySyncRun.SUCCESS, run.getStatus(), run.getError());
        assertTrue(membership.groupsForUser(tenant, "boss").contains("approvers"),
                "other member kept on user-side-only delta");
        assertTrue(membership.groupsForUser(tenant, "an").contains("approvers"));
        assertTrue(membership.groupsForUser(tenant, "an").contains("reviewers"));
    }

    @Test
    void deprovisionRevokesSessionAndUnassignsTask() {
        String tenant = tenant();
        var snapshot = new AtomicReference<>(new DirectorySnapshot(
                List.of(user(tenant, "leaver", true, List.of("approvers"), List.of()),
                        user(tenant, "stayer", true, List.of(), List.of())),
                List.of(new DirectoryGroup("approvers", "g1", "Approvers",
                        List.of("leaver"), tenant)),
                List.of(), true, null));
        var provider = fake("fake-idp", snapshot, new AtomicInteger(0));
        assertEquals(IdentitySyncRun.SUCCESS, engine.runProvider(provider,
                tenant, "manual", "full", false).getStatus());
        var created = sessions.create("leaver", tenant, List.of("approvers"),
                "Leaver", null, null, "oidc");
        Task task = taskService.newTask();
        task.setName("sync deprovision test");
        task.setAssignee("leaver");
        task.setTenantId(tenant);
        taskService.saveTask(task);
        try {
            snapshot.set(new DirectorySnapshot(
                    List.of(user(tenant, "leaver", false, List.of(), List.of()),
                            user(tenant, "stayer", true, List.of(), List.of())),
                    List.of(new DirectoryGroup("approvers", "g1", "Approvers",
                            List.of(), tenant)),
                    List.of(), true, null));
            IdentitySyncRun run = engine.runProvider(provider, tenant,
                    "event", "incremental", false);
            assertEquals(IdentitySyncRun.SUCCESS, run.getStatus(), run.getError());
            assertEquals(1, run.getDeprovisioned());
            assertTrue(sessions.find(created.sessionId()).isEmpty());
            Task after = taskService.createTaskQuery().taskId(task.getId())
                    .singleResult();
            assertEquals(null, after.getAssignee());
            assertFalse(membership.groupsForUser(tenant, "leaver")
                    .contains("approvers"));
            assertTrue(run.getWarnings() != null
                    && run.getWarnings().contains("DEPROVISION"));
        } finally {
            taskService.deleteTask(task.getId(), true);
        }
    }

    @Test
    void lockSkipAndRetry() {
        String tenant = tenant();
        var snapshot = new AtomicReference<>(DirectorySnapshot.full(
                List.of(user(tenant, "an", true, List.of(), List.of())),
                List.of()));
        // retry: fail twice, succeed on third attempt
        properties.getSync().setRetryBackoffMs(1);
        var flaky = fake("fake-idp", snapshot, new AtomicInteger(2));
        assertEquals(IdentitySyncRun.SUCCESS, engine.runProvider(flaky,
                tenant, "manual", "full", false).getStatus());
        // lock held by someone else -> skipped, no apply
        IdentitySyncState state = states
                .findByTenantIdAndSource(tenant, "fake-idp").orElseThrow();
        state.setLockOwner("other-node");
        state.setLockExpiresAt(Instant.now().plusSeconds(300));
        states.save(state);
        IdentitySyncRun skipped = engine.runProvider(flaky, tenant,
                "scheduled", "incremental", false);
        assertEquals(IdentitySyncRun.SKIPPED_LOCKED, skipped.getStatus());
        state.setLockOwner(null);
        state.setLockExpiresAt(null);
        states.save(state);
    }
}
