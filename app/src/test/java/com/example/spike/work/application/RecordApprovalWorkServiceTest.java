package com.example.spike.work.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.example.spike.identity.api.GroupMembers;
import com.example.spike.notification.api.InAppNotifications;
import com.example.spike.org.api.OrgDirectory;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.AggregateQuery;
import com.example.spike.recordstore.api.ChangeLogEntry;
import com.example.spike.recordstore.api.RecordApprovalActions;
import com.example.spike.recordstore.api.RecordApprovalBinding;
import com.example.spike.recordstore.api.RecordApprovalBindings;
import com.example.spike.recordstore.api.RecordApprovals;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.recordmodel.api.RecordTypeDefinition;

/**
 * D2: danh sách chờ duyệt phải lấy hết bản ghi pending, không chỉ
 * batch đầu sau khi lọc trong bộ nhớ. Store giả mô phỏng trần trang
 * của JdbcRecordStore (limit clamp 200, nextCursor keyset, totalCount
 * theo cùng predicate) để chứng minh pushdown + đi trang.
 */
class RecordApprovalWorkServiceTest {

    private static final String TENANT = "default";
    private static final int PENDING_COUNT = 250;
    /** Trần trang của store thật (QueryCompiler.MAX_LIMIT). */
    private static final int PAGE_CAP = 200;

    private final List<RecordView> all = new ArrayList<>();
    private final List<RecordQuery> queries = new ArrayList<>();
    private RecordApprovalWorkService service;
    private TaskService taskService;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        for (int i = 0; i < PENDING_COUNT; i++) {
            all.add(view("rec-" + i, "PENDING"));
        }
        // Bản ghi ngoài trạng thái chờ nằm xen kẽ để bộ lọc đẩy
        // xuống phải loại thật, không đếm trang là đủ.
        all.add(view("done-1", "APPROVED"));
        all.add(view("done-2", "REJECTED"));
        all.sort(Comparator.comparing(RecordView::id));

        SingleConnectionDataSource ds = new SingleConnectionDataSource(
                "jdbc:h2:mem:approval-sync-d2;DB_CLOSE_DELAY=-1", true);
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("DROP TABLE IF EXISTS record_approval_task");

        taskService = mock(TaskService.class);
        when(taskService.newTask()).thenAnswer(inv -> {
            Task task = mock(Task.class);
            when(task.getId()).thenReturn(UUID.randomUUID().toString());
            return task;
        });
        RecordStore store = new PagedFakeStore();
        RecordApprovalBindings bindings = mock(
                RecordApprovalBindings.class);
        when(bindings.list(TENANT)).thenReturn(List.of(binding()));
        when(bindings.find(TENANT, "leave_d2"))
                .thenReturn(Optional.of(binding()));
        RecordApprovals approvals = mock(RecordApprovals.class);
        when(approvals.sweep(anyString())).thenReturn(List.of());
        GroupMembers groupMembers = mock(GroupMembers.class);
        when(groupMembers.members(anyString(), anyString(),
                anyString())).thenReturn(List.of("dana"));
        service = new RecordApprovalWorkService(taskService, jdbc,
                store, bindings, mock(RecordApprovalActions.class),
                mock(InAppNotifications.class), mock(OrgDirectory.class),
                groupMembers, approvals);
        service.afterPropertiesSet();
    }

    private RecordApprovalBinding binding() {
        return new RecordApprovalBinding("leave_d2",
                Map.of("vi", "Đơn phép"), "leave",
                List.of("PENDING"), List.of("manager"), null, null,
                null, "approve", "reject", "cancel",
                List.of("APPROVED"), List.of("REJECTED"),
                List.of("CANCELLED"), 48, 4, "code",
                List.of("code"), true);
    }

    private static RecordView view(String businessKey,
            String status) {
        return new RecordView(UUID.nameUUIDFromBytes(
                businessKey.getBytes()), TENANT, "leave", 1, null,
                null, businessKey, null, status,
                Map.of("code", businessKey), 1,
                Instant.parse("2026-12-01T00:00:00Z"), "staff-1",
                Instant.parse("2026-12-01T00:00:00Z"), "staff-1",
                null);
    }

    @Test
    void syncTenantCreatesTasksForEveryPendingRecordBeyondOnePage() {
        service.syncTenant(TENANT, true);

        // Regression D2: bản cũ quét tối đa một trang (clamp 200) rồi
        // lọc trong bộ nhớ → thiếu 50 đơn pending ở trang kế.
        verify(taskService, times(PENDING_COUNT)).saveTask(any());
        Integer open = jdbc.queryForObject("SELECT COUNT(*) FROM "
                + "record_approval_task WHERE state = 'OPEN'",
                Integer.class);
        assertEquals(PENDING_COUNT, open);
    }

    @Test
    void syncTenantPushesStatusFilterIntoTheQuery() {
        service.syncTenant(TENANT, true);

        assertTrue(queries.size() >= 2,
                "250 pending với trần trang " + PAGE_CAP
                        + " cần ít nhất 2 trang; thấy "
                        + queries.size());
        for (RecordQuery q : queries) {
            assertNotNull(q.filter(),
                    "lọc pending phải đẩy xuống RecordQuery, không"
                            + " đọc hết rồi lọc trong bộ nhớ");
            RecordQuery.FilterNode.Comparison cmp =
                    assertInstanceOf(
                            RecordQuery.FilterNode.Comparison.class,
                            q.filter());
            assertEquals("status", cmp.field());
            assertEquals(RecordQuery.FilterOp.IN, cmp.op());
            assertEquals(List.of("PENDING"), cmp.value());
            // Mỗi lần gọi vẫn trong trần page-size của store để
            // cursor keyset phát huy (không dựa limit lớn).
            assertTrue(q.limit() > 0 && q.limit() <= PAGE_CAP,
                    "limit từng trang phải <= " + PAGE_CAP);
        }
        // Bản ghi ngoài pending không được giao tạo việc.
        verify(taskService, times(PENDING_COUNT)).saveTask(any());
    }

    /** Store giả mô phỏng hành vi phân trang của JdbcRecordStore. */
    private final class PagedFakeStore implements RecordStore {

        @Override
        public Optional<RecordTypeDefinition> definition(
                ActorContext actor, String typeKey) {
            return Optional.empty();
        }

        @Override
        public RecordView create(ActorContext actor,
                RecordCommands.CreateRecordCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RecordView update(ActorContext actor,
                RecordCommands.UpdateRecordCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RecordView delete(ActorContext actor,
                RecordCommands.DeleteRecordCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RecordView restore(ActorContext actor,
                RecordCommands.RestoreRecordCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RecordView transition(ActorContext actor,
                RecordCommands.TransitionRecordCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<RecordView> get(ActorContext actor,
                String typeKey, UUID id) {
            return all.stream().filter(r -> r.id().equals(id))
                    .findFirst();
        }

        @Override
        public Optional<RecordView> getForUpdate(ActorContext actor,
                String typeKey, UUID id) {
            return get(actor, typeKey, id);
        }

        @Override
        public RecordPage query(ActorContext actor, String typeKey,
                RecordQuery query) {
            queries.add(query);
            int limit = Math.min(Math.max(query.limit(), 1), PAGE_CAP);
            List<RecordView> matched = new ArrayList<>();
            for (RecordView r : all) {
                if (!matches(query.filter(), r)) {
                    continue;
                }
                // Cursor keyset của store thật là khoá sắp xếp + id;
                // fake dùng id vì dữ liệu đã sort theo id.
                if (query.cursor() != null && r.id().toString()
                        .compareTo(query.cursor()) <= 0) {
                    continue;
                }
                matched.add(r);
            }
            List<RecordView> page = List.copyOf(matched.subList(0,
                    Math.min(limit, matched.size())));
            boolean more = matched.size() > page.size();
            String nextCursor = (page.size() == limit && more)
                    ? page.get(page.size() - 1).id().toString()
                    : null;
            return new RecordPage(page, nextCursor, matched.size());
        }

        @Override
        public AggregateQuery.AggregateResult aggregate(
                ActorContext actor, String typeKey,
                AggregateQuery query) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RecordPage children(ActorContext actor, UUID parentId,
                String childField, RecordQuery query) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<UUID> relations(ActorContext actor, UUID fromId,
                String relationKey) {
            return List.of();
        }

        @Override
        public void replaceRelations(ActorContext actor, UUID fromId,
                String relationKey, List<UUID> toIds) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ChangeLogEntry> history(ActorContext actor,
                UUID recordId, int limit) {
            return List.of();
        }

        private boolean matches(RecordQuery.FilterNode node,
                RecordView r) {
            if (node == null) {
                return true;
            }
            if (node instanceof RecordQuery.FilterNode.Comparison c) {
                if (!"status".equals(c.field())) {
                    return false;
                }
                return switch (c.op()) {
                    case EQ -> r.status().equals(String.valueOf(
                            c.value()));
                    case IN -> ((List<?>) c.value()).contains(
                            r.status());
                    default -> false;
                };
            }
            if (node instanceof RecordQuery.FilterNode.And a) {
                return a.children().stream()
                        .allMatch(n -> matches(n, r));
            }
            return false;
        }
    }
}
