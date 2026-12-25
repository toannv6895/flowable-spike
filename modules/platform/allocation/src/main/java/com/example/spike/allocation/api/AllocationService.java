package com.example.spike.allocation.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.example.spike.allocation.api.AllocationApi.AmountCommand;
import com.example.spike.allocation.api.AllocationApi.ConsumeWithMovementCommand;
import com.example.spike.allocation.api.AllocationApi.CreateMatchDocument;
import com.example.spike.allocation.api.AllocationApi.CreateMatchLink;
import com.example.spike.allocation.api.AllocationApi.CreatePool;
import com.example.spike.allocation.api.AllocationApi.EventView;
import com.example.spike.allocation.api.AllocationApi.MatchDocumentView;
import com.example.spike.allocation.api.AllocationApi.MatchGroupView;
import com.example.spike.allocation.api.AllocationApi.MatchLinkView;
import com.example.spike.allocation.api.AllocationApi.PoolView;
import com.example.spike.allocation.api.AllocationApi.ReservationView;
import com.example.spike.allocation.api.AllocationApi.ReserveAcrossCommand;
import com.example.spike.allocation.api.AllocationApi.ReserveAcrossResult;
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

    /**
     * Giữ xuyên pool theo sortAt tăng dần (FIFO/FEFO ở template),
     * nguyên tử một giao dịch, chống phân bổ vượt khi đua.
     */
    ReserveAcrossResult reserveAcross(ActorContext actor,
                                      ReserveAcrossCommand command,
                                      String idempotencyKey);

    List<ReservationView> reservations(ActorContext actor, String poolKey,
                                       String status, int limit);

    ReservationView reservation(ActorContext actor, UUID id);

    ReservationView consume(ActorContext actor, UUID id,
                            AmountCommand command, String idempotencyKey);

    /**
     * Tiêu thụ giữ chỗ + ghi biến động số dư cùng giao dịch:
     * hoặc cả hai, hoặc không gì.
     */
    ReservationView consumeWithMovement(
            ActorContext actor, UUID id,
            ConsumeWithMovementCommand command, String idempotencyKey);

    ReservationView release(ActorContext actor, UUID id,
                            AmountCommand command, String idempotencyKey);

    /** Hết hạn các hold quá hạn rồi thăng waitlist theo priority. */
    SweepResult expireSweep(ActorContext actor);

    MatchDocumentView createMatchDocument(
            ActorContext actor, CreateMatchDocument command);

    List<MatchDocumentView> matchDocuments(ActorContext actor,
                                           String groupKey, int limit);

    MatchLinkView createMatchLink(ActorContext actor,
                                  CreateMatchLink command,
                                  String idempotencyKey);

    MatchLinkView reverseMatchLink(ActorContext actor, UUID id,
                                   String reason, String idempotencyKey);

    MatchGroupView matchGroup(ActorContext actor, String groupKey,
                              BigDecimal tolerance);

    /**
     * Nhóm cấn trừ với tolerance tách lượng/tiền: lệch một trong hai
     * vượt tolerance tương ứng là VARIANCE (chặn thanh toán ở
     * template bằng trạng thái này).
     */
    MatchGroupView matchGroup(ActorContext actor, String groupKey,
                              BigDecimal amountTolerance,
                              BigDecimal quantityTolerance);

    List<EventView> events(ActorContext actor, String entityId, int limit);
}
