package com.example.spike.recordstore.api;

import java.util.List;
import java.util.Map;

/**
 * Tóm tắt một gói template đóng sẵn (GĐ6 đội D, hợp đồng §3.5).
 * Gói là dữ liệu trong resources, không code miền: class này chỉ
 * mang siêu dữ liệu hiển thị + số lượng thành phần, không khái
 * niệm nghiệp vụ nào của gói.
 */
public record RecordTemplateSummary(String templateKey, int version,
                                    Map<String, String> labels,
                                    Map<String, String> descriptions,
                                    Map<String, String> domainLabels,
                                    int typeCount, int actionCount,
                                    int grantCount, int reportCount,
                                    int printTemplateCount,
                                    int sampleRowCount,
                                    int screenCount,
                                    List<String> typeKeys,
                                    List<String> dependsOn) {

    public RecordTemplateSummary {
        labels = labels == null ? Map.of() : Map.copyOf(labels);
        descriptions = descriptions == null ? Map.of()
                : Map.copyOf(descriptions);
        domainLabels = domainLabels == null ? Map.of()
                : Map.copyOf(domainLabels);
        typeKeys = typeKeys == null ? List.of() : List.copyOf(typeKeys);
        dependsOn = dependsOn == null ? List.of()
                : List.copyOf(dependsOn);
    }
}
