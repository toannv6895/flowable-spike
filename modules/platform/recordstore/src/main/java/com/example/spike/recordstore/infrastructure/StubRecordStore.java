package com.example.spike.recordstore.infrastructure;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.AggregateQuery;
import com.example.spike.recordstore.api.ChangeLogEntry;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.MovementApi;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;

/**
 * Profile không phải postgres (H2 dev): app boot nguyên trạng, mọi
 * thao tác bản ghi trả lỗi rõ thay vì giả lập JSONB trên H2 với hành
 * vi truy vấn khác (gd1-design §3, D6).
 */
@Service
@Profile("!postgres")
public class StubRecordStore implements RecordStore {

    private RecordStoreException unavailable() {
        return new RecordStoreException(ErrorCodes.REQUIRES_POSTGRES,
                "Kho bản ghi cần PostgreSQL, profile hiện tại không hỗ trợ");
    }

    @Override
    public Optional<RecordTypeDefinition> definition(ActorContext actor,
                                                     String typeKey) {
        throw unavailable();
    }

    @Override
    public RecordView create(ActorContext actor,
                             RecordCommands.CreateRecordCommand command) {
        throw unavailable();
    }

    @Override
    public RecordCommands.CreateOutcome createOutcome(
            ActorContext actor,
            RecordCommands.CreateRecordCommand command) {
        throw unavailable();
    }

    @Override
    public RecordView update(ActorContext actor,
                             RecordCommands.UpdateRecordCommand command) {
        throw unavailable();
    }

    @Override
    public RecordView delete(ActorContext actor,
                             RecordCommands.DeleteRecordCommand command) {
        throw unavailable();
    }

    @Override
    public RecordView restore(ActorContext actor,
                              RecordCommands.RestoreRecordCommand command) {
        throw unavailable();
    }

    @Override
    public RecordView transition(ActorContext actor,
                                 RecordCommands.TransitionRecordCommand command) {
        throw unavailable();
    }

    @Override
    public Optional<RecordView> get(ActorContext actor, String typeKey,
                                    UUID id) {
        throw unavailable();
    }

    @Override
    public Optional<RecordView> getForUpdate(ActorContext actor,
                                             String typeKey, UUID id) {
        throw unavailable();
    }

    @Override
    public List<RecordView> lockAll(ActorContext actor,
                                    Collection<UUID> ids) {
        throw unavailable();
    }

    @Override
    public RecordPage query(ActorContext actor, String typeKey,
                            RecordQuery query) {
        throw unavailable();
    }

    @Override
    public AggregateQuery.AggregateResult aggregate(ActorContext actor,
                                                    String typeKey,
                                                    AggregateQuery query) {
        throw unavailable();
    }

    @Override
    public RecordPage children(ActorContext actor, UUID parentId,
                               String childField, RecordQuery query) {
        throw unavailable();
    }

    @Override
    public List<UUID> relations(ActorContext actor, UUID fromId,
                                String relationKey) {
        throw unavailable();
    }

    @Override
    public void replaceRelations(ActorContext actor, UUID fromId,
                                 String relationKey, List<UUID> toIds) {
        throw unavailable();
    }

    @Override
    public List<ChangeLogEntry> history(ActorContext actor, UUID recordId,
                                        int limit) {
        throw unavailable();
    }

    @Override
    public List<MovementApi.MovementResult> appendMovements(
            ActorContext actor,
            List<MovementApi.AppendCommand> commands) {
        throw unavailable();
    }

    @Override
    public List<MovementApi.MovementResult> reverseMovementsOf(
            ActorContext actor, MovementApi.ReverseCommand command) {
        throw unavailable();
    }

    @Override
    public MovementApi.MovementResult reverseMovement(
            ActorContext actor, UUID movementId, String reason,
            boolean guardOverride) {
        throw unavailable();
    }

    @Override
    public List<MovementApi.MovementEntry> movements(
            ActorContext actor, String typeKey, UUID targetId,
            String fieldKey, Long beforeSeq, int limit) {
        throw unavailable();
    }

    @Override
    public List<MovementApi.BalanceView> balances(
            ActorContext actor, String typeKey, UUID targetId) {
        throw unavailable();
    }

    @Override
    public MovementApi.ReconciliationRun reconcile(
            ActorContext actor, MovementApi.ScopeKind scopeKind,
            String typeKey, String fieldKey) {
        throw unavailable();
    }

    @Override
    public MovementApi.Finding repairFinding(
            ActorContext actor, UUID findingId,
            MovementApi.RepairResolution resolution, String reason) {
        throw unavailable();
    }

    @Override
    public MovementApi.RollupExplanation rollupSources(
            ActorContext actor, String typeKey, UUID targetId,
            String fieldKey, int limit) {
        throw unavailable();
    }

    @Override
    public Optional<RecordView> findByBusinessKey(
            ActorContext actor, String typeKey, String businessKey) {
        throw unavailable();
    }

    @Override
    public RecordView createOrGetByBusinessKey(
            ActorContext actor, MovementApi.CreateOrGetCommand command) {
        throw unavailable();
    }
}
