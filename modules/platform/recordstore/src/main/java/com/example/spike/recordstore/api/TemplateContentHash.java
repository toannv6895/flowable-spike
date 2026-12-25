package com.example.spike.recordstore.api;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;
import java.util.TreeMap;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Hash canonical của định nghĩa JSON đóng gói: khoá object sắp xếp,
 * trường biến động khi lưu (version/tenant/thời gian/trạng thái
 * publish) bị loại ở mọi cấp. Dùng để phân biệt hạng mục template
 * chưa tuỳ biến (nâng cấp được) với hạng mục đã sửa sau khi cài
 * (giữ nguyên), nhất quán giữa installer và các adapter publish.
 */
public final class TemplateContentHash {

    private static final Set<String> VOLATILE_FIELDS = Set.of(
            "version", "tenantId", "deployedAt", "updatedAt",
            "createdAt", "contentHash", "expectedVersion",
            "seedHash", "seedManaged", "status");

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private TemplateContentHash() {
    }

    public static String of(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return of(MAPPER.readTree(json));
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static String of(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        StringBuilder canonical = new StringBuilder();
        write(node, canonical);
        try {
            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(
                    canonical.toString()
                            .getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void write(JsonNode node, StringBuilder out) {
        if (node == null || node.isNull()) {
            out.append("null");
        } else if (node.isObject()) {
            TreeMap<String, JsonNode> sorted = new TreeMap<>();
            node.properties().forEach(entry -> {
                // Null tường minh = thiếu field (snapshot module sở
                // hữu serialize đủ field null), không tính vào hash.
                if (!VOLATILE_FIELDS.contains(entry.getKey())
                        && !entry.getValue().isNull()) {
                    sorted.put(entry.getKey(), entry.getValue());
                }
            });
            out.append('{');
            boolean first = true;
            for (var entry : sorted.entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                out.append(MAPPER.writeValueAsString(entry.getKey()))
                        .append(':');
                write(entry.getValue(), out);
            }
            out.append('}');
        } else if (node.isArray()) {
            out.append('[');
            boolean first = true;
            for (JsonNode child : node) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                write(child, out);
            }
            out.append(']');
        } else if (node.isNumber()) {
            out.append(node.decimalValue().stripTrailingZeros()
                    .toPlainString());
        } else if (node.isBoolean()) {
            out.append(node.booleanValue());
        } else {
            out.append(MAPPER.writeValueAsString(node.asText()));
        }
    }
}
