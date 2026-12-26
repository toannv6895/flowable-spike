package com.example.spike.recordstore.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.AggregateQuery;
import com.example.spike.recordstore.api.PrintRenderView;
import com.example.spike.recordstore.api.PrintTemplateDefinition;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;

/**
 * Regression D3 (review 2026-12-26): bản in đọc dòng con bằng MỘT
 * trang giới hạn {@code MAX_PRINT_CHILD_ROWS} rồi cộng tổng từ đúng
 * trang đó — đơn hơn trần in thầm lặng thiếu dòng và tổng tiền nhỏ
 * hơn thực tế. Phải paginate hết dòng trong trần và vượt trần thì
 * lỗi rõ, không in sai tiền.
 */
class RecordPrintServiceChildRowsTest {

    private static final ActorContext VIEWER = new ActorContext(
            "default", "viewer-1", Set.of("staff"),
            ActorContext.Source.API);
    private static final UUID ORDER_ID = UUID.randomUUID();

    private static FieldDef field(String name) {
        return new FieldDef(name, "decimal", FieldKind.SCALAR, false,
                false, false, true, true, null, null, null,
                null, null, null, null, null,
                Map.of("vi", name, "en", name), null, true, false,
                null, null);
    }

    /** Loại cha có một tập dòng con "lines" trên loại "orderLine". */
    private static RecordTypeDefinition orderTypeDef() {
        FieldDef lines = new FieldDef("lines", "child",
                FieldKind.CHILD_COLLECTION, false, false, false, false,
                false, null, null, null, null, null, null, null,
                new com.example.spike.recordmodel.api.FieldDef.ChildDef(
                        "orderLine", "lineNo"),
                Map.of("vi", "lines", "en", "lines"), null, true,
                false, null, null);
        return new RecordTypeDefinition("default", "order", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                List.of(field("total"), lines),
                List.of("staff"), "draft", null,
                Map.of("vi", "Đơn", "en", "Order"), List.of());
    }

    private static RecordTypeDefinition lineTypeDef() {
        return new RecordTypeDefinition("default", "orderLine", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                List.of(field("amount")),
                List.of("staff"), "draft", null,
                Map.of("vi", "Dòng", "en", "Line"), List.of());
    }

    private static RecordView line(int index, String amount) {
        return new RecordView(UUID.nameUUIDFromBytes(
                        ("line-" + index).getBytes(java.nio.charset
                                .StandardCharsets.UTF_8)),
                "default", "orderLine", 1, ORDER_ID, index, null, null,
                "open", Map.of("amount", amount), 1, Instant.now(),
                "viewer-1", Instant.now(), "viewer-1", null);
    }

    /**
     * Store giả: {@code childCount} dòng con, chia trang theo đúng
     * hợp đồng keyset cursor của {@link RecordStore#children}
     * (limit cắt tại store, nextCursor khi còn dòng).
     */
    private static final class PagedStore implements RecordStore {
        final int childCount;
        int childrenCalls;

        PagedStore(int childCount) {
            this.childCount = childCount;
        }

        @Override
        public Optional<RecordTypeDefinition> definition(
                ActorContext actor, String typeKey) {
            if ("order".equals(typeKey)) {
                return Optional.of(orderTypeDef());
            }
            return "orderLine".equals(typeKey)
                    ? Optional.of(lineTypeDef()) : Optional.empty();
        }

        @Override
        public Optional<RecordView> get(ActorContext actor,
                                        String typeKey, UUID id) {
            return Optional.of(new RecordView(id, "default", typeKey,
                    1, null, null, "ORD-1", null, "open",
                    Map.of("total", "0"), 1, Instant.now(),
                    "viewer-1", Instant.now(), "viewer-1", null));
        }

        @Override
        public RecordPage children(ActorContext actor, UUID parentId,
                                   String childField,
                                   RecordQuery query) {
            childrenCalls++;
            int limit = Math.min(Math.max(query.limit(), 1), 200);
            int from = query.cursor() == null ? 0
                    : Integer.parseInt(query.cursor());
            int to = Math.min(from + limit, childCount);
            List<RecordView> items = new ArrayList<>();
            for (int i = from; i < to; i++) {
                items.add(line(i, "10.01"));
            }
            String next = to < childCount ? String.valueOf(to) : null;
            return new RecordPage(items, next, childCount);
        }

        @Override
        public RecordPage query(ActorContext actor, String typeKey,
                                RecordQuery query) {
            return new RecordPage(List.of(), null, 0);
        }

        @Override
        public AggregateQuery.AggregateResult aggregate(
                ActorContext actor, String typeKey,
                AggregateQuery query) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RecordView create(ActorContext actor,
                                 RecordCommands.CreateRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RecordView update(ActorContext actor,
                                 RecordCommands.UpdateRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RecordView delete(ActorContext actor,
                                 RecordCommands.DeleteRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RecordView restore(ActorContext actor,
                                  RecordCommands.RestoreRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RecordView transition(ActorContext actor,
                                     RecordCommands
                                             .TransitionRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<RecordView> getForUpdate(ActorContext actor,
                                                 String typeKey,
                                                 UUID id) {
            return get(actor, typeKey, id);
        }

        @Override
        public List<UUID> relations(ActorContext actor, UUID fromId,
                                    String relationKey) {
            return List.of();
        }

        @Override
        public void replaceRelations(ActorContext actor, UUID fromId,
                                     String relationKey,
                                     List<UUID> toIds) {
        }

        @Override
        public List<com.example.spike.recordstore.api.ChangeLogEntry>
                history(ActorContext actor, UUID recordId, int limit) {
            return List.of();
        }
    }

    private static RecordPrintService serviceWith(RecordStore store) {
        PrintTemplateDefinition published =
                new PrintTemplateDefinition("default", "order_print",
                        1, PrintTemplateDefinition.Status.PUBLISHED,
                        Map.of("vi", "In đơn"), "order", "Đơn hàng",
                        List.of(), "lines", List.of("amount"),
                        List.of("amount"), "hash");
        RecordPrintService.PrintTemplateRepository repo =
                new RecordPrintService.PrintTemplateRepository() {
                    @Override
                    public Optional<PrintTemplateDefinition> findDraft(
                            String t, String k) {
                        return Optional.empty();
                    }

                    @Override
                    public Optional<PrintTemplateDefinition>
                            findPublished(String t, String k) {
                        return Optional.of(published);
                    }

                    @Override
                    public List<PrintTemplateDefinition> findCurrent(
                            String t) {
                        return List.of(published);
                    }

                    @Override
                    public int maxVersion(String t, String k) {
                        return 1;
                    }

                    @Override
                    public PrintTemplateDefinition upsertDraft(
                            PrintTemplateDefinition def,
                            String actorId, Instant now) {
                        return def;
                    }

                    @Override
                    public boolean markPublished(
                            PrintTemplateDefinition def,
                            String actorId, Instant now) {
                        return true;
                    }
                };
        return new RecordPrintService(repo, store);
    }

    @Test
    void printsAllChildRowsBeyondOnePageAndExactTotal() {
        // 250 dòng > trần page-size của store (200 qua MAX_LIMIT)
        // nhưng <= MAX_PRINT_CHILD_ROWS: phải in đủ 250 dòng và tổng
        // đúng 250 * 10.01, không cắt ở trang đầu.
        PagedStore store = new PagedStore(250);
        PrintRenderView view = serviceWith(store).render(VIEWER,
                "order_print", "order", ORDER_ID);
        assertEquals(250, view.childRows().size());
        assertEquals(1, view.totals().size());
        assertEquals(0, new BigDecimal("2502.50").compareTo(
                new BigDecimal(view.totals().get(0).value())));
        assertTrue(store.childrenCalls >= 2,
                "phải đọc quá một trang dòng con");
    }

    @Test
    void exceedsCapFailsLoudlyInsteadOfPrintingWrongTotals() {
        // 600 dòng > MAX_PRINT_CHILD_ROWS (500): không được in thầm
        // lặng 500 dòng với tổng thiếu — phải lỗi governor rõ ràng.
        PagedStore store = new PagedStore(600);
        RecordStoreException error = assertThrows(
                RecordStoreException.class,
                () -> serviceWith(store).render(VIEWER, "order_print",
                        "order", ORDER_ID));
        assertTrue(error.getMessage().contains("500"),
                error.getMessage());
    }
}
