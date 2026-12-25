package com.example.spike.allocation.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.example.spike.allocation.api.AllocationApi.AmountCommand;
import com.example.spike.allocation.api.AllocationApi.CreateMatchDocument;
import com.example.spike.allocation.api.AllocationApi.CreateMatchLink;
import com.example.spike.allocation.api.AllocationApi.CreatePool;
import com.example.spike.allocation.api.AllocationApi.EventView;
import com.example.spike.allocation.api.AllocationApi.MatchDocumentView;
import com.example.spike.allocation.api.AllocationApi.MatchGroupView;
import com.example.spike.allocation.api.AllocationApi.MatchLinkView;
import com.example.spike.allocation.api.AllocationApi.PoolView;
import com.example.spike.allocation.api.AllocationApi.ReservationView;
import com.example.spike.allocation.api.AllocationApi.ReserveCommand;
import com.example.spike.allocation.api.AllocationApi.SweepResult;
import com.example.spike.recordstore.api.ActorContext;

/**
 * Cổng use-case allocation. Mọi lệnh ghi mang actor tường minh
 * (tenant+user, không system-bypass) và idempotency key tuỳ chọn:
 * cùng key + cùng payload trả kết quả cũ, cùng key khác payload 409.
 */
public interface AllocationService {

    PoolView createPool(ActorContext actor, CreatePool command);

    List<PoolView> pools(ActorContext actor);

    PoolView pool(ActorContext actor, String poolKey);

    PoolView setCapacity(ActorContext actor, String poolKey,
                         BigDecimal capacity, Long expectedVersion);

    ReservationView reserve(ActorContext actor, ReserveCommand command,
                            String idempotencyKey);

    List<ReservationView> reservations(ActorContext actor, String poolKey,
                                       String status, int limit);

    ReservationView reservation(ActorContext actor, UUID id);

    ReservationView consume(ActorContext actor, UUID id,
                            AmountCommand command, String idempotencyKey);

    ReservationView release(ActorContext actor, UUID id,
                            AmountCommand command, String idempotencyKey);

    /** Hết hạn các hold quá hạn rồi thăng waitlist theo priority. */
    SweepResult expireSweep(ActorContext actor);

    MatchDocumentView createMatchDocument(ActorContext actor,
                                          CreateMatchDocument command);

    List<MatchDocumentView> matchDocuments(ActorContext actor,
                                           String groupKey, int limit);

    MatchLinkView createMatchLink(ActorContext actor,
                                  CreateMatchLink command,
                                  String idempotencyKey);

    MatchLinkView reverseMatchLink(ActorContext actor, UUID id,
                                   String reason, String idempotencyKey);

    MatchGroupView matchGroup(ActorContext actor, String groupKey,
                              BigDecimal tolerance);

    List<EventView> events(ActorContext actor, String entityId, int limit);
}
