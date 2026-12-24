package com.example.spike.recordstore.api;

import java.util.List;
import java.util.Map;

/**
 * Mẫu in một bản ghi (GĐ6 đội B, gd6-design §3.4): tiêu đề, bảng
 * trường chọn, một bảng dòng con, tổng trên dòng con. Dựng bằng
 * chọn trường, không soạn thảo tự do ở v1; PDF phía server không
 * thuộc v1 — frontend dựng trang in, in bằng trình duyệt.
 * Vòng đời draft → publish đóng băng version + contentHash.
 */
public record PrintTemplateDefinition(String tenantId, String templateKey,
                                      int version, Status status,
                                      Map<String, String> labels,
                                      String typeKey, String title,
                                      List<String> fields,
                                      String childField,
                                      List<String> childFields,
                                      List<String> totalFields,
                                      String contentHash) {

    public enum Status { DRAFT, PUBLISHED, RETIRED }

    public PrintTemplateDefinition {
        labels = labels == null ? Map.of() : Map.copyOf(labels);
        fields = fields == null ? List.of() : List.copyOf(fields);
        childFields = childFields == null ? List.of()
                : List.copyOf(childFields);
        totalFields = totalFields == null ? List.of()
                : List.copyOf(totalFields);
        status = status == null ? Status.DRAFT : status;
    }
}
