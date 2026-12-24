package com.example.spike.recordstore.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Định nghĩa hành động khai báo một version (core generic GĐ2-A,
 * gd2-design.md §3 cụm A). Draft sửa tự do; publish đóng băng bất
 * biến + {@code contentHash} SHA-256 trên JSON chuẩn hoá, bản
 * published cũ chuyển {@code RETIRED}. Execute không ghim version
 * dùng bản published hiện hành; ghim version dùng đúng bản đã
 * publish đó chừng nào hành động còn bản hiện hành (retire gỡ bản
 * hiện hành là công tắc tắt mọi lần thi hành mới).
 *
 * <p>{@code callerGroups} rỗng = chỉ admin tenant gọi được
 * (fail-closed, ADR-0003 giao nhau với sàn loại GĐ1 ở executor).
 * {@code targetTypeKey} là loại đích chính (null = hành động
 * không đích, bước tự khai đích). {@code inputs} khai đầu vào:
 * đầu vào lạ bị từ chối, không bỏ qua im lặng. Bước dùng chung
 * hình dạng {@link DataActionCommand.Step} của executor — một
 * hình dạng duy nhất, không bản sao định nghĩa/executor lệch nhau.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DataActionDefinition(String tenantId, String actionKey,
                                   int version, Status status,
                                   Map<String, String> labels,
                                   List<String> callerGroups,
                                   String targetTypeKey,
                                   List<InputDef> inputs,
                                   List<DataActionCommand.Step> steps,
                                   String contentHash) {

    public enum Status { DRAFT, PUBLISHED, RETIRED }

    /**
     * Draft soạn qua API không phải khai version/status/tenant:
     * server gán khi lưu (version kế tiếp, DRAFT, tenant của actor).
     */
    @JsonCreator
    public DataActionDefinition(
            @JsonProperty("tenantId") String tenantId,
            @JsonProperty("actionKey") String actionKey,
            @JsonProperty("version") Integer version,
            @JsonProperty("status") Status status,
            @JsonProperty("labels") Map<String, String> labels,
            @JsonProperty("callerGroups") List<String> callerGroups,
            @JsonProperty("targetTypeKey") String targetTypeKey,
            @JsonProperty("inputs") List<InputDef> inputs,
            @JsonProperty("steps") List<DataActionCommand.Step> steps,
            @JsonProperty("contentHash") String contentHash) {
        this(tenantId, actionKey, version == null ? 0 : version,
                status == null ? Status.DRAFT : status, labels,
                callerGroups, targetTypeKey, inputs, steps, contentHash);
    }

    /** Đầu vào khai báo: tên + bắt buộc; giá trị kiểm ở executor/bước. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record InputDef(String name, boolean required) {
    }

    @JsonIgnore
    public Map<String, String> safeLabels() {
        return labels == null ? Map.of() : labels;
    }

    /** Rỗng = chỉ admin tenant (fail-closed). */
    @JsonIgnore
    public List<String> safeCallerGroups() {
        return callerGroups == null ? List.of() : callerGroups;
    }

    @JsonIgnore
    public List<InputDef> safeInputs() {
        return inputs == null ? List.of() : inputs;
    }

    @JsonIgnore
    public List<DataActionCommand.Step> safeSteps() {
        return steps == null ? List.of() : steps;
    }
}
