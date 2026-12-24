package com.example.spike.recordmodel.api;

import java.util.List;

/**
 * Phân loại thay đổi định nghĩa so với version published trước.
 * Breaking khi loại đã có instance thì publish bị từ chối kèm danh
 * sách này + số instance; migration định nghĩa tường minh là việc
 * sau GĐ1, không hứa ngầm (gd1-design.md §2, cổng E5).
 *
 * <p>{@code instanceCount} = -1 nghĩa là chưa đếm được (kho bản ghi
 * chưa sẵn sàng); publish breaking khi đó bị từ chối fail-closed chứ
 * không coi như 0 instance.
 */
public record CompatibilityReport(boolean compatible,
                                  List<String> additiveChanges,
                                  List<String> breakingChanges,
                                  List<String> warnings,
                                  long instanceCount) {

    public CompatibilityReport {
        additiveChanges = additiveChanges == null ? List.of() : List.copyOf(additiveChanges);
        breakingChanges = breakingChanges == null ? List.of() : List.copyOf(breakingChanges);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }
}
