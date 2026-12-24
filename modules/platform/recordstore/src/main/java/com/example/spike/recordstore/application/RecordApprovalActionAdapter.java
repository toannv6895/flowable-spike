package com.example.spike.recordstore.application;

import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataActionResult;
import com.example.spike.recordstore.api.RecordApprovalActions;

/** Nối cổng duyệt vào executor hành động khai báo hiện có. */
@Component
public class RecordApprovalActionAdapter
        implements RecordApprovalActions {

    private final DataActionDefinitionService actions;

    public RecordApprovalActionAdapter(
            DataActionDefinitionService actions) {
        this.actions = actions;
    }

    @Override
    public DataActionResult execute(ActorContext actor,
                                    String actionKey, UUID targetId,
                                    String idempotencyKey) {
        return actions.execute(actor, actionKey,
                new DataActionDefinitionService.ExecuteRequest(
                        targetId, null, Map.of(), null),
                idempotencyKey);
    }
}
