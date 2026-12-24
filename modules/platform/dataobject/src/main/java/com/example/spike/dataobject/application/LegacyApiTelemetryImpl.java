package com.example.spike.dataobject.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import com.example.spike.dataobject.api.LegacyApiTelemetry;
import org.springframework.stereotype.Service;

/**
 * Bộ đếm telemetry API cũ trong bộ nhớ. Ghi đếm không bao giờ được
 * làm hỏng thao tác nghiệp vụ: mọi lỗi nội bộ bị nuốt tại đây.
 */
@Service
public class LegacyApiTelemetryImpl implements LegacyApiTelemetry {

    private final ConcurrentHashMap<CounterKey, AtomicLong> counters =
            new ConcurrentHashMap<>();
    private final AtomicLong systemActorCalls = new AtomicLong();
    private volatile Instant since = Instant.now();

    public void record(String tenantId, String operation, String consumer,
                       String ownerState, String outcome) {
        try {
            counters.computeIfAbsent(
                    new CounterKey(tenantId, operation, consumer, ownerState, outcome),
                    key -> new AtomicLong()).incrementAndGet();
        } catch (RuntimeException ignored) {
            // telemetry không chặn nghiệp vụ
        }
    }

    public void recordSystemActorCall() {
        systemActorCalls.incrementAndGet();
    }

    @Override
    public Snapshot snapshot() {
        Map<CounterKey, Long> copy = counters.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(
                        Map.Entry::getKey, entry -> entry.getValue().get()));
        long total = copy.values().stream().mapToLong(Long::longValue).sum();
        return new Snapshot(since, total, systemActorCalls.get(), copy);
    }

    @Override
    public void reset() {
        counters.clear();
        systemActorCalls.set(0);
        since = Instant.now();
    }

    /**
     * Phân loại consumer từ ngăn xếp gọi: khung đầu tiên ngoài nội bộ
     * dataobject quyết định. REST đi qua controller, form/design/hub
     * gọi service thẳng, dataObjectTask là engine. Không đổi API cũ
     * để gắn nhãn consumer — cái giá là phân loại theo tên lớp, đủ
     * cho kiểm kê P3.1, không dùng cho phân quyền.
     */
    public static String currentConsumer() {
        try {
            List<String> frames = StackWalker.getInstance().walk(stream -> stream
                    .map(StackWalker.StackFrame::getClassName)
                    .limit(40)
                    .toList());
            return classify(frames);
        } catch (RuntimeException e) {
            return "unknown";
        }
    }

    /** Lời gọi định nghĩa từ nội bộ dataobject không phải consumer
     *  API cũ bên ngoài; tách riêng để không thổi phồng kiểm kê. */
    public static boolean callerIsDataObjectInternal() {
        try {
            return StackWalker.getInstance().walk(stream -> stream
                    .map(StackWalker.StackFrame::getClassName)
                    .limit(40)
                    .anyMatch(name -> name.contains("DataObjectInstanceServiceImpl")
                            || name.contains("DataObjectRecordAdapter")
                            || name.contains("DataObjectMigrationServiceImpl")));
        } catch (RuntimeException e) {
            return false;
        }
    }

    static String classify(List<String> classNames) {
        for (String className : classNames) {
            if (className.contains("LegacyApiTelemetryImpl")
                    || className.contains("DataObjectInstanceServiceImpl")
                    || className.contains("DataObjectDefinitionServiceImpl")
                    || className.contains("DataObjectRecordAdapter")
                    || className.contains("CutoverStateService")) {
                continue;
            }
            if (className.endsWith("DataObjectController")) {
                return "rest";
            }
            if (className.contains(".dataobject.engine.")) {
                return "engine-task";
            }
            if (className.contains(".form.")) {
                return "form";
            }
            if (className.contains(".design.")) {
                return "design";
            }
            if (className.contains(".hub.")) {
                return "hub";
            }
            if (className.contains("Test")) {
                return "test";
            }
            if (className.startsWith("com.example.spike.")) {
                String[] parts = className.split("\\.");
                return parts.length > 3 ? "internal:" + parts[3] : "internal";
            }
            return "unknown";
        }
        return "unknown";
    }
}
