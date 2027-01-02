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

    /**
     * Trường client sửa tường minh trong một write hướng người dùng
     * không qua egress REST (grid batch/master-detail: payload ghi là
     * bản merge raw + changes, nên chỉ {@code changedFields} mới là
     * chạm tường minh). {@code null} = không có guarded write.
     */
    private static final ThreadLocal<java.util.Set<String>> GUARDED =
            new ThreadLocal<>();

    private InstanceEgressScope() {
    }

    public static boolean active() {
        return DEPTH.get() > 0;
    }

    /**
     * Chạy một write hướng người dùng (batch/master-detail) với tập
     * trường client sửa tường minh: service chặn non-steward đặt giá
     * trị khác {@code ***} vào trường sensitive/taint trong tập này
     * (QA Q2 vòng 4, blind-write), trường merge nguyên trạng từ bản
     * lưu không bị coi là chạm.
     */
    public static <T> T guardedWrite(java.util.Set<String> changedFields,
                                     Supplier<T> body) {
        java.util.Set<String> previous = GUARDED.get();
        GUARDED.set(changedFields == null ? java.util.Set.of()
                : java.util.Set.copyOf(changedFields));
        try {
            return body.get();
        } finally {
            if (previous == null) {
                GUARDED.remove();
            } else {
                GUARDED.set(previous);
            }
        }
    }

    /** Trường sửa tường minh của guarded write hiện tại, hoặc
     *  {@code null} khi không có guarded write nào đang mở. */
    public static java.util.Set<String> guardedChangedFields() {
        return GUARDED.get();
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
