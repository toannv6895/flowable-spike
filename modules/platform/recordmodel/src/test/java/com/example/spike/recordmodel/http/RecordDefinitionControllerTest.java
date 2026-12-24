package com.example.spike.recordmodel.http;

import static com.example.spike.recordmodel.application.RecordModelTestFixtures.definition;
import static com.example.spike.recordmodel.application.RecordModelTestFixtures.dictionary;
import static com.example.spike.recordmodel.application.RecordModelTestFixtures.field;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import com.example.spike.recordmodel.api.ErrorCodes;
import com.example.spike.recordmodel.api.LegacyInstanceSample;
import com.example.spike.recordmodel.api.RecordModelException;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.application.RecordDefinitionServiceImpl;
import com.example.spike.recordmodel.application.RecordDefinitionValidator;
import com.example.spike.recordmodel.application.RecordModelTestFixtures;
import com.example.spike.recordmodel.application.LegacyDirtyDataAnalyzer;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.StandardEnvironment;

import com.example.spike.kernel.context.CurrentUserContext;

class RecordDefinitionControllerTest {

    private final RecordDefinitionController controller = new RecordDefinitionController(
            new RecordDefinitionServiceImpl(
                    new RecordModelTestFixtures.InMemoryRepository(),
                    RecordDefinitionValidator.withoutExpressionEngine(),
                    new RecordModelTestFixtures.FakeDictionaryService().add(dictionary()),
                    (tenant, typeKey) -> 0),
            new LegacyDirtyDataAnalyzer(),
            new CurrentUserContext(),
            devEnvironment());

    private static StandardEnvironment devEnvironment() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.setActiveProfiles("dev");
        return environment;
    }

    private RecordTypeDefinition salesOrder() {
        return definition("tenant-a", "order", List.of("sales"),
                field("code", "string").required().build());
    }

    @Test
    void emptyPrincipalIsForbiddenNotSystem() {
        RecordModelException error = assertThrows(RecordModelException.class,
                () -> controller.list(null, "tenant-a", "admin"));
        assertEquals(ErrorCodes.DEFINITION_FORBIDDEN, error.errorCode());
        assertEquals(403, error.status());
        assertThrows(RecordModelException.class,
                () -> controller.list("alice", null, "admin"));
    }

    @Test
    void failClosedAllowedGroupsAndUniformNotFound() {
        // Loại mới allowedGroups rỗng: chỉ admin tạo được.
        RecordTypeDefinition adminOnly = definition("tenant-a", "secret", List.of(),
                field("code", "string").build());
        assertEquals(403, assertThrows(RecordModelException.class,
                () -> controller.createDraft("bob", "tenant-a", "sales", adminOnly))
                .status());
        controller.createDraft("root", "tenant-a", "admin", adminOnly);
        // Ngoài quyền đọc = 404 như không tồn tại.
        assertEquals(404, assertThrows(RecordModelException.class,
                () -> controller.get("secret", "bob", "tenant-a", "sales")).status());
        assertEquals(404, assertThrows(RecordModelException.class,
                () -> controller.get("missing", "bob", "tenant-a", "sales")).status());
        // Danh sách lọc theo quyền.
        assertEquals(0, controller.list("bob", "tenant-a", "sales").size());
        assertEquals(1, controller.list("root", "tenant-a", "admin").size());
    }

    @Test
    void groupMemberCanWorkOutsiderCannotPublish() {
        controller.createDraft("alice", "tenant-a", "sales", salesOrder());
        assertEquals("order",
                controller.get("order", "alice", "tenant-a", "sales").typeKey());
        assertEquals(404, assertThrows(RecordModelException.class,
                () -> controller.publish("order", "mallory", "tenant-a", "ops"))
                .status());
        // F-G5-03: thành viên allowedGroups không publish được;
        // quyền thiết kế tách quyền dữ liệu (designer/admin).
        assertEquals(403, assertThrows(RecordModelException.class,
                () -> controller.publish("order", "alice", "tenant-a", "sales"))
                .status());
        assertEquals(1, controller.publish("order", "alice", "tenant-a",
                "sales,designer").version());
        assertEquals(1, controller.versions("order", "alice", "tenant-a", "sales")
                .size());
    }

    @Test
    void onlyAdminChangesAllowedGroupsOfExistingType() {
        controller.createDraft("alice", "tenant-a", "sales", salesOrder());
        RecordTypeDefinition widened = definition("tenant-a", "order",
                List.of("sales", "ops"), field("code", "string").required().build());
        assertEquals(403, assertThrows(RecordModelException.class,
                () -> controller.updateDraft("order", "alice", "tenant-a", "sales",
                        widened)).status());
        controller.updateDraft("order", "root", "tenant-a", "admin", widened);
    }

    @Test
    void dirtyCheckThroughHttpSurface() {
        controller.createDraft("alice", "tenant-a", "sales", salesOrder());
        var report = controller.dirtyCheck("order", "alice", "tenant-a", "sales",
                new RecordDefinitionController.DirtyCheckRequest(List.of(
                        new LegacyInstanceSample("1", null, null,
                                java.util.Map.of("code", 123)),
                        new LegacyInstanceSample("2", null, null,
                                java.util.Map.of("code", "SO-2"))),
                        java.util.Map.of()));
        assertEquals(2, report.totalInstances());
        assertEquals(1, report.dirtyInstances());
    }
}
