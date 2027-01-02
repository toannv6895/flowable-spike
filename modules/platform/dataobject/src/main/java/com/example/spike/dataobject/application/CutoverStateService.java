package com.example.spike.dataobject.application;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

import com.example.spike.dataobject.api.DataObjectMigrationService.CutoverState;
import com.example.spike.dataobject.infrastructure.persistence.CutoverFlagEntity;
import com.example.spike.dataobject.infrastructure.persistence.CutoverFlagRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cờ sở hữu ghi + hàng rào ghi (fence) theo (tenant, definition).
 *
 * <p>Hàng rào hai lớp: trạng thái trong DB chặn mọi lời ghi mới khi
 * đang MIGRATING/ROLLING_BACK ở mọi node; khoá đọc/ghi trong JVM
 * chặn đua "ghi phía cũ đang bay" với lần lật cờ trong cùng tiến
 * trình (ghi giữ khoá đọc suốt thao tác, lật cờ giữ khoá ghi).
 * Nhiều node ghi đồng thời trong cửa sổ chuyển đổi vẫn cần cửa sổ
 * bảo trì ngắn như thiết kế đã ghi — khoá JVM không thay được điều
 * đó, và báo cáo lát E nói rõ giới hạn này.
 */
@Service
public class CutoverStateService {

    private final CutoverFlagRepository flagRepository;
    private final ConcurrentHashMap<String, ReentrantReadWriteLock> locks =
            new ConcurrentHashMap<>();

    public CutoverStateService(CutoverFlagRepository flagRepository) {
        this.flagRepository = flagRepository;
    }

    public CutoverState state(String tenantId, String definitionKey) {
        try {
            return flagRepository.findFlag(tenantId, definitionKey)
                    .map(flag -> CutoverState.valueOf(flag.getState()))
                    .orElse(CutoverState.LEGACY);
        } catch (RuntimeException e) {
            // Bảng cờ chưa có (postgres trước migration V33 của
            // integrator) thì chưa definition nào cắt chuyển được,
            // LEGACY là sự thật duy nhất có thể. Lỗi DB khác thì ném.
            if (isMissingFlagTable(e)) {
                return CutoverState.LEGACY;
            }
            throw e;
        }
    }

    /** True when a cutover flag row exists (explicit state, not default). */
    public boolean hasFlag(String tenantId, String definitionKey) {
        try {
            return flagRepository.findFlag(tenantId, definitionKey).isPresent();
        } catch (RuntimeException e) {
            if (isMissingFlagTable(e)) {
                return false;
            }
            throw e;
        }
    }

    private boolean isMissingFlagTable(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message != null && message.contains("do_cutover_flag")
                    && (message.contains("does not exist")
                    || message.contains("not found")
                    || message.contains("Table"))) {
                return true;
            }
        }
        return false;
    }

    /** Chạy một thao tác ghi dưới khoá đọc của definition. */
    public <T> T withWriteFence(String tenantId, String definitionKey,
                                Supplier<T> operation) {
        ReentrantReadWriteLock lock = lockFor(tenantId, definitionKey);
        lock.readLock().lock();
        try {
            return operation.get();
        } finally {
            lock.readLock().unlock();
        }
    }

    public void withWriteFence(String tenantId, String definitionKey,
                               Runnable operation) {
        withWriteFence(tenantId, definitionKey, () -> {
            operation.run();
            return null;
        });
    }

    /**
     * Lật cờ dưới khoá ghi + khoá hàng DB. Trả trạng thái trước đó;
     * caller kiểm tra chuyển đổi hợp lệ trước khi gọi.
     */
    @Transactional
    public CutoverState transition(String tenantId, String definitionKey,
                                   CutoverState next, String actorId) {
        ReentrantReadWriteLock lock = lockFor(tenantId, definitionKey);
        lock.writeLock().lock();
        try {
            CutoverFlagEntity flag = flagRepository
                    .findFlagForUpdate(tenantId, definitionKey)
                    .orElseGet(() -> flagRepository.save(
                            new CutoverFlagEntity(tenantId, definitionKey,
                                    CutoverState.LEGACY.name())));
            CutoverState previous = CutoverState.valueOf(flag.getState());
            flag.transition(next.name(), actorId);
            flagRepository.save(flag);
            return previous;
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** Ghi checksum/đếm của lần cắt chuyển thành công vào cờ. */
    @Transactional
    public void markCutover(String tenantId, String definitionKey,
                            String checksum, long count, String actorId) {
        flagRepository.findFlagForUpdate(tenantId, definitionKey)
                .ifPresent(flag -> {
                    flag.markCutover(checksum, count, actorId);
                    flagRepository.save(flag);
                });
    }

    private ReentrantReadWriteLock lockFor(String tenantId, String definitionKey) {
        return locks.computeIfAbsent(tenantId + "\n" + definitionKey,
                key -> new ReentrantReadWriteLock());
    }
}
