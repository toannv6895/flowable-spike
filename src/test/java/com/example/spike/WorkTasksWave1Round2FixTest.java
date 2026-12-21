package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.example.spike.action.application.ActionDefinitionService;
import com.example.spike.action.domain.ActionConstants;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Wave-1 dev round 2 regressions (regression-qa-ui-1 +
 * regression-adversarial-1): first Work load on a fresh tenant
 * fires menu + quick-menu in parallel; action seeding must be
 * idempotent under that race instead of one caller getting a 500
 * unique violation on ACTION_DEFINITION(tenant, key, version).
 */
@SpringBootTest
class WorkTasksWave1Round2FixTest {
    @Autowired private WebApplicationContext context;
    @Autowired private ActionDefinitionService definitions;

    @Test
    void concurrentFirstLoadSeedsActionsOnceWithout500()
            throws Exception {
        String tenant = "army-work-tasks-dev2-" + System.nanoTime();
        int callers = 16;
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<List<String>>> futures = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return definitions.listModels(tenant).stream()
                        .map(ActionDefinitionService.ActionModel::key)
                        .toList();
            }));
        }
        start.countDown();
        for (Future<List<String>> future : futures) {
            assertThat(future.get(60, TimeUnit.SECONDS))
                    .contains(ActionConstants.SEED_CREATE_KEY,
                            ActionConstants.SEED_CANCEL_KEY);
        }
        pool.shutdownNow();

        // Seeded exactly once: one version per seed key.
        assertThat(definitions.modelVersion(tenant,
                ActionConstants.SEED_CREATE_KEY)).isEqualTo(1);
        assertThat(definitions.modelVersion(tenant,
                ActionConstants.SEED_CANCEL_KEY)).isEqualTo(1);

        // Both Work channels answer 200 on the same fresh tenant
        // shape the UI loads first (menu + quick-menu).
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context)
                .build();
        for (String channel : new String[] {"menu", "quick-menu"}) {
            mvc.perform(get("/api/work/actions")
                            .param("channel", channel)
                            .header("X-User", "olivia")
                            .header("X-Tenant", tenant)
                            .header("X-Groups", "access-forms"))
                    .andExpect(status().isOk());
        }
    }
}
