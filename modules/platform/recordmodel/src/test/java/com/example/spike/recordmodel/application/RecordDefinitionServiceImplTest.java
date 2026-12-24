package com.example.spike.recordmodel.application;

import static com.example.spike.recordmodel.application.RecordModelTestFixtures.definition;
import static com.example.spike.recordmodel.application.RecordModelTestFixtures.dictionary;
import static com.example.spike.recordmodel.application.RecordModelTestFixtures.field;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import com.example.spike.recordmodel.api.ErrorCodes;
import com.example.spike.recordmodel.api.InstanceCountPort;
import com.example.spike.recordmodel.api.RecordModelException;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.api.RecordTypeDefinition.DefinitionStatus;
import org.junit.jupiter.api.Test;

class RecordDefinitionServiceImplTest {

    private final RecordModelTestFixtures.InMemoryRepository repository =
            new RecordModelTestFixtures.InMemoryRepository();
    private final AtomicLong instanceCount = new AtomicLong(0);
    private boolean countUnavailable;

    private RecordDefinitionServiceImpl service() {
        InstanceCountPort counter = (tenant, typeKey) -> {
            if (countUnavailable) {
                throw new RecordModelException(
                        ErrorCodes.INSTANCE_COUNT_UNAVAILABLE, 503, "không đếm được");
            }
            return instanceCount.get();
        };
        return new RecordDefinitionServiceImpl(repository,
                RecordDefinitionValidator.withoutExpressionEngine(),
                new RecordModelTestFixtures.FakeDictionaryService().add(dictionary()),
                counter);
    }

    private RecordTypeDefinition orderV1() {
        return definition("order",
                field("code", "string").required().unique().build(),
                field("total", "decimal").build());
    }

    @Test
    void draftPublishFreezeAndVersionLifecycle() {
        RecordDefinitionServiceImpl service = service();
        RecordTypeDefinition draft = service.saveDraft("tenant-a", "alice", orderV1());
        assertEquals(1, draft.version());
        assertEquals(DefinitionStatus.DRAFT, draft.status());

        RecordTypeDefinition published = service.publish("tenant-a", "alice", "order");
        assertEquals(DefinitionStatus.PUBLISHED, published.status());
        assertEquals(64, published.contentHash().length());
        assertTrue(service.draft("tenant-a", "order").isEmpty());

        // Sửa draft mới không đổi bản published v1.
        service.saveDraft("tenant-a", "alice", definition("order",
                field("code", "string").required().unique().build(),
                field("total", "decimal").build(),
                field("note", "string").build()));
        assertEquals(2, service.draft("tenant-a", "order").orElseThrow().version());
        assertEquals(2, service.published("tenant-a", "order")
                .orElseThrow().safeFields().size());

        RecordTypeDefinition v2 = service.publish("tenant-a", "alice", "order");
        assertEquals(2, v2.version());
        assertNotEquals(published.contentHash(), v2.contentHash());
        List<RecordTypeDefinition> versions = service.versions("tenant-a", "order");
        assertEquals(2, versions.size());
        assertEquals(DefinitionStatus.RETIRED, versions.get(0).status());
        assertEquals(DefinitionStatus.PUBLISHED, versions.get(1).status());
        assertEquals(published.contentHash(),
                service.publishedVersion("tenant-a", "order", 1)
                        .orElseThrow().contentHash());
    }

    @Test
    void breakingPublishRefusedWhenInstancesExistAllowedWhenNone() {
        RecordDefinitionServiceImpl service = service();
        service.saveDraft("tenant-a", "alice", orderV1());
        service.publish("tenant-a", "alice", "order");

        // Xoá trường total = breaking.
        service.saveDraft("tenant-a", "alice", definition("order",
                field("code", "string").required().unique().build()));
        instanceCount.set(42);
        RecordModelException refused = assertThrows(RecordModelException.class,
                () -> service.publish("tenant-a", "alice", "order"));
        assertEquals(ErrorCodes.DEFINITION_BREAKING_CHANGE, refused.errorCode());
        assertEquals(409, refused.status());
        assertTrue(refused.getMessage().contains("42"));
        assertTrue(refused.details().stream().anyMatch(d -> d.contains("total")));
        // Draft vẫn còn để sửa tiếp, bản published không đổi.
        assertTrue(service.draft("tenant-a", "order").isPresent());
        assertEquals(1, service.published("tenant-a", "order").orElseThrow().version());

        instanceCount.set(0);
        assertEquals(2, service.publish("tenant-a", "alice", "order").version());
    }

    @Test
    void breakingPublishRefusedWhenInstanceCountUnknown() {
        RecordDefinitionServiceImpl service = service();
        service.saveDraft("tenant-a", "alice", orderV1());
        service.publish("tenant-a", "alice", "order");
        service.saveDraft("tenant-a", "alice", definition("order",
                field("code", "string").required().unique().build()));
        countUnavailable = true;
        RecordModelException refused = assertThrows(RecordModelException.class,
                () -> service.publish("tenant-a", "alice", "order"));
        assertEquals(ErrorCodes.INSTANCE_COUNT_UNAVAILABLE, refused.errorCode());
        // Validate báo instanceCount -1 kèm cảnh báo, không giả vờ là 0.
        assertEquals(-1, service.validate("tenant-a", "order").instanceCount());
    }

    @Test
    void additivePublishAllowedWithInstances() {
        RecordDefinitionServiceImpl service = service();
        service.saveDraft("tenant-a", "alice", orderV1());
        service.publish("tenant-a", "alice", "order");
        instanceCount.set(1000);
        service.saveDraft("tenant-a", "alice", definition("order",
                field("code", "string").required().unique().build(),
                field("total", "decimal").build(),
                field("note", "string").build()));
        assertEquals(2, service.publish("tenant-a", "alice", "order").version());
    }

    @Test
    void invalidDefinitionCannotPublishAndDetailsAreListed() {
        RecordDefinitionServiceImpl service = service();
        service.saveDraft("tenant-a", "alice", definition("order",
                field("status", "string").build()));
        RecordModelException refused = assertThrows(RecordModelException.class,
                () -> service.publish("tenant-a", "alice", "order"));
        assertEquals(ErrorCodes.DEFINITION_INVALID, refused.errorCode());
        assertTrue(refused.details().stream()
                .anyMatch(d -> d.contains("trùng trường hệ thống")));
    }

    @Test
    void emptyActorAndTenantMismatchAreRefused() {
        RecordDefinitionServiceImpl service = service();
        assertEquals(403, assertThrows(RecordModelException.class,
                () -> service.saveDraft("tenant-a", " ", orderV1())).status());
        assertEquals(403, assertThrows(RecordModelException.class,
                () -> service.saveDraft("", "alice", orderV1())).status());
        RecordTypeDefinition otherTenant = definition("tenant-b", "order",
                List.of("sales"), field("code", "string").build());
        assertThrows(RecordModelException.class,
                () -> service.saveDraft("tenant-a", "alice", otherTenant));
    }

    @Test
    void tamperedFrozenDefinitionIsDetectedOnRead() {
        RecordDefinitionServiceImpl service = service();
        service.saveDraft("tenant-a", "alice", orderV1());
        RecordTypeDefinition published = service.publish("tenant-a", "alice", "order");
        RecordTypeDefinition tampered = new RecordTypeDefinition(
                published.tenantId(), published.typeKey(), published.version(),
                published.status(), published.dictionaryKey(),
                List.of(field("code", "string").build()),
                published.safeAllowedGroups(), published.initialStatus(),
                published.contentHash(), published.safeLabels());
        repository.tamperPublished("tenant-a", "order", tampered);
        RecordModelException error = assertThrows(RecordModelException.class,
                () -> service.published("tenant-a", "order"));
        assertTrue(error.getMessage().contains("content hash"));
    }

    @Test
    void tenantIsolationOnRead() {
        RecordDefinitionServiceImpl service = service();
        service.saveDraft("tenant-a", "alice", orderV1());
        service.publish("tenant-a", "alice", "order");
        assertEquals(Optional.empty(), service.published("tenant-b", "order"));
        assertEquals(List.of(), service.versions("tenant-b", "order"));
    }
}
