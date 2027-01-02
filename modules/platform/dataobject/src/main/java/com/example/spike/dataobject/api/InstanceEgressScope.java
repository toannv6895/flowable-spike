package com.example.spike.dataobject.api;

import java.util.function.Supplier;

/**
 * Đánh dấu đường trả dữ liệu instance ra ngoài (REST instance API,
 * datasource provider) để service mask trường sensitive/taint cho
 * caller không phải {@code data-steward} (QA Q2 vòng 3: nguyên tắc
 * sensitive = chỉ steward xem trên mọi bề mặt).
 *
 * <p>Caller nội bộ phía server (grid bounded scan, batch edit merge
 * write-back, form lookup, process task) không mở scope này nên vẫn
 * nhận dữ liệu thô để tính toán/ghi lại — mask ở tầng service cho
 * mọi caller sẽ làm hỏng write-back (mergedData chứa {@code ***}).
 * Bề mặt nội bộ đó tự mask ở egress của nó (grid schema/row, form
 * lookup remove masked) như QA retest2 đã PASS.
 *
 * <p>Scope theo thread, khôi phục trạng thái cũ trong finally;
 * lồng nhau được (depth counter).
 */
public final class InstanceEgressScope {

    private static final ThreadLocal<Integer> DEPTH =
            ThreadLocal.withInitial(() -> 0);

    private InstanceEgressScope() {
    }

    public static boolean active() {
        return DEPTH.get() > 0;
    }

    /** Chạy {@code body} trong scope egress-mask. */
    public static <T> T masked(Supplier<T> body) {
        DEPTH.set(DEPTH.get() + 1);
        try {
            return body.get();
        } finally {
            int depth = DEPTH.get() - 1;
            if (depth <= 0) {
                DEPTH.remove();
            } else {
                DEPTH.set(depth);
            }
        }
    }
}
