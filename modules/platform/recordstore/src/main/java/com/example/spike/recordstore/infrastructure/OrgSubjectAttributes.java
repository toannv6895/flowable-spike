package com.example.spike.recordstore.infrastructure;

import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.example.spike.org.api.OrgDirectory;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.SubjectAttributes;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Thuộc tính chủ thể thật cho data policy GĐ5, nối từ org/identity
 * thay cho provider rỗng: {@code orgUnit} là mã đơn vị của hồ sơ
 * org (đơn vị phải còn active), {@code managerId} là quản lý hiệu
 * lực (kể cả override còn hạn), {@code region}/{@code employeeId}
 * lấy từ thuộc tính mở rộng SCIM của hồ sơ identity
 * ({@code employeeNumber} là tên thay thế của employeeId).
 *
 * <p>Đặt ở recordstore (chủ cổng data policy) vì security ->
 * recordstore tạo cycle qua recordmodel/datadictionary; org
 * không phụ thuộc module nào nên recordstore -> org an toàn.
 *
 * <p>Fail-closed tuyệt đối: không hồ sơ, hồ sơ inactive, đơn vị
 * inactive/không tồn tại, thiếu thuộc tính, JSON hỏng hay org lỗi
 * đều cho thuộc tính vắng mặt — predicate hàng so sánh với thuộc
 * tính vắng thành false, không bao giờ mở hàng. Tenant luôn lấy từ
 * actor, không tra chéo tenant.
 */
public class OrgSubjectAttributes implements SubjectAttributes {

    private static final Logger LOG =
            LoggerFactory.getLogger(OrgSubjectAttributes.class);

    private final OrgDirectory org;
    private final ObjectMapper mapper = new ObjectMapper();

    public OrgSubjectAttributes(OrgDirectory org) {
        this.org = org;
    }

    @Override
    public Map<String, Object> attributes(ActorContext actor) {
        if (actor == null || org == null) {
            return Map.of();
        }
        try {
            var profile = org.profileByUserId(
                    actor.tenantId(), actor.userId());
            if (profile == null || !profile.active()) {
                return Map.of();
            }
            Map<String, Object> out = new LinkedHashMap<>();
            putIfPresent(out, "managerId",
                    profile.effectiveManagerUserId());
            if (profile.orgUnitId() != null) {
                var unit = org.unitById(actor.tenantId(),
                        profile.orgUnitId());
                if (unit != null && unit.active()) {
                    putIfPresent(out, "orgUnit", unit.code());
                }
            }
            Map<String, String> extension =
                    extensionAttributes(profile.scimExtensionJson());
            putIfPresent(out, "region", extension.get("region"));
            // Overlay tổ chức (trường employeeId trên hồ sơ org,
            // gán được từ UI) thắng thuộc tính SCIM extension.
            String employeeId = profile.employeeId();
            if (employeeId == null || employeeId.isBlank()) {
                employeeId = extension.get("employeeId");
            }
            if (employeeId == null) {
                employeeId = extension.get("employeeNumber");
            }
            putIfPresent(out, "employeeId", employeeId);
            if (!out.containsKey("orgUnit")) {
                putIfPresent(out, "orgUnit", extension.get("orgUnit"));
            }
            if (!out.containsKey("managerId")) {
                putIfPresent(out, "managerId",
                        extension.get("managerId"));
            }
            return Map.copyOf(out);
        } catch (RuntimeException e) {
            LOG.warn("Subject attributes lookup failed tenant={}",
                    actor.tenantId(), e);
            return Map.of();
        }
    }

    private static void putIfPresent(Map<String, Object> out,
                                     String key, String value) {
        if (value != null && !value.isBlank()) {
            out.put(key, value.trim());
        }
    }

    /**
     * Thuộc tính lá của SCIM extension JSON: chấp nhận cả dạng
     * phẳng {@code {"region":"HN"}} lẫn dạng theo schema
     * {@code {"urn:...:extension":{...}}} như ScimService lưu.
     * Chỉ nhận giá trị chuỗi; JSON hỏng cho map rỗng.
     */
    private Map<String, String> extensionAttributes(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            JsonNode root = mapper.readTree(json);
            Map<String, String> out = new LinkedHashMap<>();
            collectLeaves(root, out);
            if (root.isObject()) {
                for (JsonNode schema : root) {
                    collectLeaves(schema, out);
                }
            }
            return out;
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    private static void collectLeaves(JsonNode node,
                                      Map<String, String> out) {
        if (node == null || !node.isObject()) {
            return;
        }
        node.properties().forEach(entry -> {
            JsonNode value = entry.getValue();
            if (value != null && value.isString()
                    && !value.asString().isBlank()) {
                out.putIfAbsent(entry.getKey(),
                        value.asString().trim());
            }
        });
    }
}
