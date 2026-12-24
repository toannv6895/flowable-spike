package com.example.spike.recordstore.application;

import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataActionCommand;
import com.example.spike.recordstore.api.DataActionExecutor;
import com.example.spike.recordstore.api.DataActionResult;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordStoreException;

/** Profile không phải postgres: executor cần PostgreSQL thật. */
@Service
@Profile("!postgres")
public class StubDataActionExecutor implements DataActionExecutor {

    private RecordStoreException unavailable() {
        return new RecordStoreException(ErrorCodes.REQUIRES_POSTGRES,
                "Executor hành động cần PostgreSQL, profile hiện tại "
                        + "không hỗ trợ");
    }

    @Override
    public DataActionResult execute(ActorContext actor,
                                    DataActionCommand command) {
        throw unavailable();
    }

    @Override
    public DataActionResult dryRun(ActorContext actor,
                                   DataActionCommand command) {
        throw unavailable();
    }

    @Override
    public Optional<DataActionResult> execution(ActorContext actor,
                                                UUID executionId) {
        throw unavailable();
    }
}
