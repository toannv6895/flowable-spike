package com.example.spike.recordstore.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.example.spike.recordstore.api.DataAccessPolicy;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.FieldAccess;
import com.example.spike.recordstore.api.Operation;
import tools.jackson.databind.ObjectMapper;

/**
 * JSON chuẩn hoá + {@code content_hash} SHA-256 của chính sách khi
 * publish đóng băng (cùng kỷ luật CanonicalDefinition GĐ1): khoá
 * sắp xếp, grant sắp xếp theo (typeKey, subjectKind, subjectKey),
 * thao tác/hành động sắp xếp bỏ trùng, predicate chuẩn hoá qua AST
 * đã parse rồi ghi lại dạng canonical (khoảng trắng/thứ tự khoá
 * trong JSON gốc không phải nội dung). Hash không gồm
 * tenant/version/status.
 */
public final class CanonicalDataPolicy {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private CanonicalDataPolicy() {
    }

    public static String canonicalJson(DataAccessPolicy policy) {
        Map<String, Object> root = new TreeMap<>();
        root.put("policyKey", trim(policy.policyKey()));
        List<DataGrant> grants = new ArrayList<>(policy.safeGrants());
        grants.sort(Comparator
                .comparing((DataGrant g) -> nullSafe(g.typeKey()))
                .thenComparing(g -> g.subjectKind() == null
                        ? "" : g.subjectKind().name())
                .thenComparing(g -> nullSafe(g.subjectKey())));
        List<Object> nodes = new ArrayList<>();
        for (DataGrant grant : grants) {
            nodes.add(grantNode(grant));
        }
        root.put("grants", nodes);
        try {
            return MAPPER.writeValueAsString(root);
        } catch (RuntimeException e) {
            throw new IllegalStateException(
                    "Không chuẩn hoá được chính sách", e);
        }
    }

    public static String contentHash(DataAccessPolicy policy) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(
                    canonicalJson(policy)
                            .getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 không khả dụng", e);
        }
    }

    private static Map<String, Object> grantNode(DataGrant grant) {
        Map<String, Object> node = new TreeMap<>();
        node.put("subjectKind", grant.subjectKind() == null
                ? null : grant.subjectKind().name());
        node.put("subjectKey", trim(grant.subjectKey()));
        node.put("typeKey", trim(grant.typeKey()));
        node.put("operations", grant.operations().stream()
                .map(Operation::name).sorted().toList());
        node.put("rowPredicate", canonicalPredicate(grant.rowPredicate()));
        node.put("fieldDefault", grant.fieldDefault().name());
        Map<String, String> overrides = new TreeMap<>();
        grant.fieldOverrides().forEach((field, access) ->
                overrides.put(field, access == null
                        ? FieldAccess.HIDDEN.name() : access.name()));
        node.put("fieldOverrides", overrides);
        node.put("actions", grant.actions().stream().sorted().toList());
        // Nguồn managed là nội dung: đổi nguồn là đổi hash đóng băng.
        node.put("source", trim(grant.source()));
        return node;
    }

    /** Predicate ghi lại từ AST: cùng nội dung = cùng chuỗi. */
    static Object canonicalPredicate(String json) {
        RowPredicate predicate = new RowPredicateParser().parse(json);
        return predicateNode(predicate);
    }

    private static Object predicateNode(RowPredicate predicate) {
        Map<String, Object> node = new TreeMap<>();
        if (predicate instanceof RowPredicate.True) {
            node.put("op", "true");
        } else if (predicate instanceof RowPredicate.And and) {
            node.put("op", "and");
            node.put("args", and.args().stream()
                    .map(CanonicalDataPolicy::predicateNode).toList());
        } else if (predicate instanceof RowPredicate.Or or) {
            node.put("op", "or");
            node.put("args", or.args().stream()
                    .map(CanonicalDataPolicy::predicateNode).toList());
        } else if (predicate instanceof RowPredicate.Not not) {
            node.put("op", "not");
            node.put("args", List.of(predicateNode(not.arg())));
        } else if (predicate instanceof RowPredicate.Cmp cmp) {
            node.put("op", "cmp");
            node.put("field", cmp.field());
            node.put("cmp", cmpName(cmp.cmp()));
            if (cmp.subjectAttr() != null) {
                node.put("subjectAttr", cmp.subjectAttr());
            } else if (cmp.literal() != null) {
                node.put("value", literalNode(cmp.literal()));
            }
        }
        return node;
    }

    private static Object literalNode(Object literal) {
        if (literal instanceof List<?> list) {
            return list.stream()
                    .map(CanonicalDataPolicy::literalNode).toList();
        }
        if (literal instanceof java.math.BigDecimal decimal) {
            // Giữ dạng chữ thập phân: scale là nội dung như GĐ1.
            return decimal.toPlainString();
        }
        return literal;
    }

    private static String cmpName(RowPredicate.CmpOp op) {
        return switch (op) {
            case EQ -> "eq";
            case NE -> "ne";
            case LT -> "lt";
            case LE -> "le";
            case GT -> "gt";
            case GE -> "ge";
            case IN -> "in";
            case IS_NULL -> "isNull";
            case IS_NOT_NULL -> "isNotNull";
            case STARTS_WITH -> "startsWith";
            case CONTAINS -> "contains";
            case ENDS_WITH -> "endsWith";
            case LIKE -> "like";
            case MATCHES -> "matches";
        };
    }

    private static String trim(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value;
    }
}
