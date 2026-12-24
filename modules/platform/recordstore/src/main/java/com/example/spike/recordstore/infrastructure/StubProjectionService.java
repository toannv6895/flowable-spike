package com.example.spike.recordstore.infrastructure;

import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.ProjectionApi;
import com.example.spike.recordstore.api.RecordStoreException;

/** Profile không phải postgres: chiếu cần PostgreSQL như kho bản ghi. */
@Service
@Profile("!postgres")
public class StubProjectionService implements ProjectionApi {

    private RecordStoreException unavailable() {
        return new RecordStoreException(ErrorCodes.REQUIRES_POSTGRES,
                "Lớp chiếu cần PostgreSQL, profile hiện tại không hỗ trợ");
    }

    @Override
    public SearchResult search(ActorContext actor, SearchQuery query) {
        throw unavailable();
    }

    @Override
    public HistoryResult history(ActorContext actor, String typeKey,
                                 UUID recordId, int limit) {
        throw unavailable();
    }

    @Override
    public Status status(ActorContext actor) {
        throw unavailable();
    }

    @Override
    public AdminResult rebuild(ActorContext actor) {
        throw unavailable();
    }

    @Override
    public AdminResult desensitize(ActorContext actor) {
        throw unavailable();
    }

    @Override
    public AdminResult skipFailure(ActorContext actor, String eventId) {
        throw unavailable();
    }
}
