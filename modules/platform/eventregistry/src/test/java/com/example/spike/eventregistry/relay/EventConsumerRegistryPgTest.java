package com.example.spike.eventregistry.relay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.spike.kernel.error.ApiException;

/**
 * Đăng ký người tiêu thụ tối thiểu trên PostgreSQL thật
 * (integrator GĐ4): đăng ký/sửa version/tắt theo tenant, trần
 * governor 32/loại sự kiện, khai không hợp lệ bị chặn. Bỏ qua
 * khi PG_TEST_URL chưa đặt.
 */
class EventConsumerRegistryPgTest {

    private static EventConsumerRegistry registry;

    @BeforeAll
    static void setup() throws Exception {
        String url = System.getenv("PG_TEST_URL");
        assumeTrue(url != null && !url.isBlank(),
                "PG_TEST_URL not set; real-PostgreSQL test skipped");
        PGSimpleDataSource adminDs = new PGSimpleDataSource();
        adminDs.setUrl(url);
        adminDs.setUser(System.getenv().getOrDefault("PG_TEST_USER",
                "postgres"));
        adminDs.setPassword(System.getenv().getOrDefault(
                "PG_TEST_PASSWORD", ""));
        try (Connection conn = adminDs.getConnection();
             Statement st = conn.createStatement()) {
            st.execute("DROP SCHEMA IF EXISTS gd4r_test CASCADE");
            st.execute("CREATE SCHEMA gd4r_test");
        }
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(url);
        ds.setUser(adminDs.getUser());
        ds.setPassword(adminDs.getPassword());
        ds.setCurrentSchema("gd4r_test");
        Path migrations = Path.of("../../../app/src/main/resources/db/"
                + "migration");
        try (Connection conn = ds.getConnection();
             Statement st = conn.createStatement()) {
            for (String file : List.of("V39__event_outbox.sql",
                    "V40__event_delivery_relay.sql")) {
                st.execute(Files.readString(migrations.resolve(file)));
            }
        }
        registry = new EventConsumerRegistry(new JdbcTemplate(ds));
    }

    @Test
    void registerUpdateDisableTenantScoped() {
        var first = registry.register("tenant-a",
                "automation:notify", "automation",
                List.of("record.created", "record.transitioned"),
                null, "perAggregate", "admin-1");
        assertEquals(1, first.version());
        assertTrue(first.enabled());
        var updated = registry.register("tenant-a",
                "automation:notify", "automation",
                List.of("record.created"), "note", "none",
                "admin-1");
        assertEquals(2, updated.version());
        assertEquals(List.of("record.created"), updated.eventTypes());
        assertEquals("note", updated.aggregateTypeKey());
        assertEquals(0, registry.list("tenant-b").size());
        registry.disable("tenant-a", "automation:notify", "admin-1");
        assertFalse(registry.list("tenant-a").get(0).enabled());
        ApiException missing = assertThrows(ApiException.class,
                () -> registry.disable("tenant-b",
                        "automation:notify", "admin-2"));
        assertEquals(404, missing.getStatus());
    }

    @Test
    void governorAndValidation() {
        for (int i = 0; i < EventConsumerRegistry.MAX_PER_EVENT_TYPE;
             i++) {
            registry.register("tenant-cap", "automation:c" + i,
                    "automation", List.of("record.updated"), null,
                    "perAggregate", "admin-1");
        }
        ApiException cap = assertThrows(ApiException.class,
                () -> registry.register("tenant-cap",
                        "automation:one-more", "automation",
                        List.of("record.updated"), null,
                        "perAggregate", "admin-1"));
        assertEquals(EventConsumerRegistry.CONSUMER_LIMIT_EXCEEDED,
                cap.getErrorCode());
        assertThrows(ApiException.class,
                () -> registry.register("tenant-cap",
                        "automation:bad", "unknownKind",
                        List.of("record.updated"), null,
                        "perAggregate", "admin-1"));
        assertThrows(ApiException.class,
                () -> registry.register("tenant-cap",
                        "automation:bad2", "automation",
                        List.of("record.unknown"), null,
                        "perAggregate", "admin-1"));
    }
}
