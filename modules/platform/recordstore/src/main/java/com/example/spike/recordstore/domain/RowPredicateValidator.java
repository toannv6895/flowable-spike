package com.example.spike.recordstore.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.FieldSensitivity;
import com.example.spike.recordmodel.api.RecordTypeDefinition;

/**
 * Kiểm tĩnh predicate khi publish chính sách (gd5-design.md §3):
 * trường tồn tại và so sánh được (scalar/reference một cấp, kiểu
 * lưu trữ nhận diện được), thuộc tính chủ thể trong allowlist và
 * đúng dạng tập/vô hướng, hằng ép được theo kiểu trường, boolean
 * không so thứ tự. cmp chuỗi (startsWith/contains/endsWith/like/
 * matches) chỉ cho trường text/reference/trường hệ thống, hằng
 * chuỗi không rỗng, pattern like/matches qua guard
 * {@link RowPredicateTextPattern} (regex ≤128, compile, chặn
 * backreference/lookaround/nested quantifier). Governor nút/sâu/
 * chuỗi đã chặn ở parser.
 *
 * <p>Trường sensitive/taint trong predicate: cấm khi grant có
 * SEARCH hoặc EXPORT (chiếu/xuất trường nhạy cảm hoặc oracle qua
 * tập hàng xuất ra); đường nóng READ/UPDATE được phép vì hàng
 * trong phạm vi đã qua cổng và có audit ở bề mặt.
 */
public final class RowPredicateValidator {

    private RowPredicateValidator() {
    }

    /**
     * @param sensitiveForbidden true khi grant chứa SEARCH/EXPORT
     * @return danh sách issue tiếng Việt, rỗng = hợp lệ
     */
    public static List<String> validate(RowPredicate predicate,
                                        RecordTypeDefinition definition,
                                        boolean sensitiveForbidden) {
        List<String> issues = new ArrayList<>();
        Set<String> tainted = FieldSensitivity.taintedFieldNames(
                definition.safeFields());
        walk(predicate, definition, tainted, sensitiveForbidden, issues);
        return issues;
    }

    private static void walk(RowPredicate node,
                             RecordTypeDefinition definition,
                             Set<String> tainted,
                             boolean sensitiveForbidden,
                             List<String> issues) {
        if (node instanceof RowPredicate.And and) {
            and.args().forEach(arg -> walk(arg, definition, tainted,
                    sensitiveForbidden, issues));
        } else if (node instanceof RowPredicate.Or or) {
            or.args().forEach(arg -> walk(arg, definition, tainted,
                    sensitiveForbidden, issues));
        } else if (node instanceof RowPredicate.Not not) {
            walk(not.arg(), definition, tainted, sensitiveForbidden,
                    issues);
        } else if (node instanceof RowPredicate.Cmp cmp) {
            cmp(cmp, definition, tainted, sensitiveForbidden, issues);
        }
    }

    private static void cmp(RowPredicate.Cmp cmp,
                            RecordTypeDefinition definition,
                            Set<String> tainted,
                            boolean sensitiveForbidden,
                            List<String> issues) {
        if (SystemPredicateFields.isSystem(cmp.field())) {
            // Trường hệ thống trong rowMap (id/status/createdBy/...):
            // chuỗi, so eq/ne/in/isNull và cmp chuỗi như trường text.
            if (cmp.subjectAttr() != null) {
                subjectAttrShape(cmp, issues);
            } else if (RowPredicateTextPattern.isTextOp(cmp.cmp())) {
                textLiteral(cmp, issues);
            }
            return;
        }
        FieldDef field = definition.field(cmp.field());
        if (field == null) {
            issues.add("Predicate trỏ trường không tồn tại: "
                    + cmp.field());
            return;
        }
        if (!cmp.field().matches("[A-Za-z_][A-Za-z0-9_]*")) {
            issues.add("Tên trường predicate không hợp lệ: "
                    + cmp.field());
            return;
        }
        if (field.effectiveKind() == FieldKind.CHILD_COLLECTION
                || field.effectiveKind() == FieldKind.RELATION) {
            issues.add("Trường " + cmp.field()
                    + " là tập con/quan hệ, không dùng trong predicate");
            return;
        }
        if (FieldTypes.storageKind(field) == FieldTypes.StorageKind.OTHER) {
            issues.add("Trường " + cmp.field()
                    + " kiểu không nhận diện được, không so sánh được");
            return;
        }
        if (sensitiveForbidden && tainted.contains(cmp.field())) {
            issues.add("Trường nhạy cảm " + cmp.field()
                    + " không được vào predicate của grant search/export");
        }
        boolean textOp = RowPredicateTextPattern.isTextOp(cmp.cmp());
        if (textOp && FieldTypes.storageKind(field)
                != FieldTypes.StorageKind.TEXT) {
            issues.add("cmp chuỗi chỉ cho trường chuỗi/reference, trường "
                    + cmp.field() + " không phải");
        }
        boolean ordered = cmp.cmp() == RowPredicate.CmpOp.LT
                || cmp.cmp() == RowPredicate.CmpOp.LE
                || cmp.cmp() == RowPredicate.CmpOp.GT
                || cmp.cmp() == RowPredicate.CmpOp.GE;
        if (ordered && FieldTypes.storageKind(field)
                == FieldTypes.StorageKind.BOOLEAN) {
            issues.add("Trường boolean " + cmp.field()
                    + " không so sánh thứ tự");
        }
        if (cmp.subjectAttr() != null) {
            subjectAttr(cmp, field, issues);
        } else if (textOp) {
            textLiteral(cmp, issues);
        } else if (cmp.literal() instanceof List<?> list) {
            for (Object item : list) {
                if (!PredicateValues.coercible(field, item)) {
                    issues.add("Hằng trong IN không khớp kiểu trường "
                            + cmp.field());
                    break;
                }
            }
        } else if (cmp.literal() != null
                && !PredicateValues.coercible(field, cmp.literal())) {
            issues.add("Hằng không khớp kiểu trường " + cmp.field());
        }
    }

    /** Hằng của cmp chuỗi: chuỗi không rỗng, pattern qua guard. */
    private static void textLiteral(RowPredicate.Cmp cmp,
                                    List<String> issues) {
        if (!(cmp.literal() instanceof String text)) {
            issues.add("Hằng cmp chuỗi của trường " + cmp.field()
                    + " phải là chuỗi");
            return;
        }
        String issue = RowPredicateTextPattern.validate(cmp.cmp(), text);
        if (issue != null) {
            issues.add(issue + " (trường " + cmp.field() + ")");
        }
    }

    /** Allowlist + dạng tập/vô hướng của thuộc tính chủ thể. */
    private static void subjectAttrShape(RowPredicate.Cmp cmp,
                                         List<String> issues) {
        String attr = cmp.subjectAttr();
        if (!SubjectAttributeResolver.ALLOWLIST.contains(attr)) {
            issues.add("Thuộc tính chủ thể ngoài allowlist: " + attr);
            return;
        }
        boolean setAttr = SubjectAttributeResolver.SET_ATTRIBUTES
                .contains(attr);
        if (setAttr && cmp.cmp() != RowPredicate.CmpOp.IN) {
            issues.add("Thuộc tính tập " + attr + " chỉ dùng với in");
        }
        if (!setAttr && cmp.cmp() == RowPredicate.CmpOp.IN) {
            issues.add("Thuộc tính vô hướng " + attr
                    + " không dùng với in (cần hằng danh sách)");
        }
    }

    private static void subjectAttr(RowPredicate.Cmp cmp, FieldDef field,
                                    List<String> issues) {
        subjectAttrShape(cmp, issues);
        if (FieldTypes.storageKind(field)
                != FieldTypes.StorageKind.TEXT) {
            issues.add("So với thuộc tính chủ thể chỉ cho trường chuỗi/"
                    + "reference, trường " + cmp.field() + " không phải");
        }
    }
}
