package com.example.spike.recordmodel.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.example.spike.expression.api.ExpressionSource;
import com.example.spike.recordmodel.api.CompatibilityReport;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.RecordTypeDefinition;

/**
 * Bảng phân loại thay đổi định nghĩa (probe P5.3, cổng E5): mỗi thay
 * đổi so với version published trước được xếp additive (publish thẳng)
 * hoặc breaking (publish bị từ chối khi loại đã có instance). Thay đổi
 * không nằm trong bảng thì mặc định breaking — fail-closed, bổ sung
 * bảng + test rồi mới mở, không quyết định tại chỗ trong code khác.
 *
 * <p>Giới hạn đã biết: thu hẹp {@code enumValues} trong dictionary
 * không phân loại được ở đây vì hợp đồng chỉ nhận hai định nghĩa bản
 * ghi, không nhận hai version dictionary; dictionary versioning là
 * đường riêng và việc này ghi ở báo cáo lát C để integrator/E xử lý.
 */
public final class CompatibilityClassifier {

    public CompatibilityReport classify(RecordTypeDefinition next,
                                        RecordTypeDefinition previous,
                                        long instanceCount) {
        List<String> additive = new ArrayList<>();
        List<String> breaking = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        if (previous == null) {
            additive.add("Tạo mới loại bản ghi " + next.typeKey());
            return report(additive, breaking, warnings, instanceCount);
        }
        if (!Objects.equals(next.typeKey(), previous.typeKey())
                || !Objects.equals(next.tenantId(), previous.tenantId())) {
            breaking.add("Đổi tenant/typeKey của định nghĩa không phải thay đổi version");
            return report(additive, breaking, warnings, instanceCount);
        }
        if (!Objects.equals(blankToNull(next.dictionaryKey()),
                blankToNull(previous.dictionaryKey()))) {
            breaking.add("Đổi dictionaryKey từ " + previous.dictionaryKey()
                    + " sang " + next.dictionaryKey()
                    + ": mọi typeRef bị hiểu lại theo từ vựng khác");
        }
        if (!Objects.equals(blankToNull(next.initialStatus()),
                blankToNull(previous.initialStatus()))) {
            additive.add("Đổi trạng thái khởi tạo từ " + previous.initialStatus()
                    + " sang " + next.initialStatus());
            warnings.add("Trạng thái khởi tạo mới chỉ áp dụng bản ghi tạo sau publish");
        }
        classifyAllowedGroups(next, previous, additive, warnings);

        Map<String, FieldDef> before = byName(previous);
        Map<String, FieldDef> after = byName(next);
        for (FieldDef oldField : previous.safeFields()) {
            if (oldField == null || oldField.name() == null) {
                continue;
            }
            FieldDef newField = after.get(oldField.name());
            if (newField == null) {
                breaking.add("Xoá trường " + oldField.name()
                        + ": dữ liệu cũ còn giá trị nhưng bị ẩn khỏi view");
            } else {
                classifyField(oldField, newField, additive, breaking, warnings);
            }
        }
        for (FieldDef newField : next.safeFields()) {
            if (newField == null || newField.name() == null
                    || before.containsKey(newField.name())) {
                continue;
            }
            classifyAddedField(newField, additive, breaking, warnings);
        }
        return report(additive, breaking, warnings, instanceCount);
    }

    private void classifyAddedField(FieldDef field, List<String> additive,
                                    List<String> breaking, List<String> warnings) {
        if (field.required() && !field.hasDefault() && !field.computed()) {
            breaking.add("Thêm trường bắt buộc " + field.name()
                    + " không có giá trị mặc định: bản ghi cũ thiếu trường này");
            return;
        }
        if (field.unique() && field.hasDefault()) {
            breaking.add("Thêm trường duy nhất " + field.name()
                    + " kèm giá trị mặc định: bản ghi cũ sẽ trùng giá trị mặc định");
            return;
        }
        additive.add("Thêm trường " + field.name()
                + (field.required() ? " (bắt buộc, có mặc định/computed)" : " (tuỳ chọn)"));
        if (field.unique()) {
            warnings.add("Trường duy nhất mới " + field.name()
                    + ": bản ghi cũ để trống, unique chỉ ép dữ liệu có giá trị");
        }
    }

    private void classifyField(FieldDef oldF, FieldDef newF,
                               List<String> additive, List<String> breaking,
                               List<String> warnings) {
        String name = newF.name();
        if (oldF.effectiveKind() != newF.effectiveKind()) {
            breaking.add("Trường " + name + " đổi loại từ " + oldF.effectiveKind()
                    + " sang " + newF.effectiveKind());
            return;
        }
        classifyTypeRef(oldF, newF, additive, breaking);
        if (!oldF.required() && newF.required()) {
            if (newF.hasDefault() || newF.computed()) {
                additive.add("Trường " + name + " thành bắt buộc nhưng có mặc định/computed");
                warnings.add("Bản ghi cũ thiếu " + name
                        + " sẽ đọc ra giá trị mặc định/computed");
            } else {
                breaking.add("Trường " + name
                        + " siết thành bắt buộc không có mặc định: bản ghi cũ có thể đang trống");
            }
        } else if (oldF.required() && !newF.required()) {
            additive.add("Trường " + name + " nới từ bắt buộc thành tuỳ chọn");
        }
        if (!oldF.unique() && newF.unique()) {
            breaking.add("Trường " + name
                    + " thêm ràng buộc duy nhất: dữ liệu cũ có thể đã trùng, cần đếm bẩn trước");
        } else if (oldF.unique() && !newF.unique()) {
            additive.add("Trường " + name + " bỏ ràng buộc duy nhất");
        }
        classifyIndexFlags(oldF, newF, additive, warnings);
        classifyExpressions(oldF, newF, additive, breaking, warnings);
        classifyConstraints(oldF, newF, additive, breaking);
        classifyReferenceAndChild(oldF, newF, additive, breaking);
        classifyMovementRollup(oldF, newF, additive, breaking, warnings);
        if (oldF.projectable() != newF.projectable()) {
            additive.add("Trường " + name + (newF.projectable()
                    ? " bắt đầu được chiếu ra ngoài (projectable)" : " ngừng chiếu ra ngoài"));
            if (newF.projectable()) {
                warnings.add("Trường " + name
                        + " sẽ xuất hiện trong change log/projection từ publish này");
            }
        }
        if (oldF.sensitive() != newF.sensitive()) {
            additive.add("Trường " + name + (newF.sensitive()
                    ? " được đánh dấu nhạy cảm" : " bỏ đánh dấu nhạy cảm"));
        }
        if (!Objects.equals(oldF.safeLabels(), newF.safeLabels())
                || !Objects.equals(oldF.order(), newF.order())) {
            additive.add("Trường " + name + " đổi nhãn/thứ tự hiển thị");
        }
    }


    /**
     * GĐ3: đổi scale/biên/guard/hàm/nguồn khi đã có dữ liệu là
     * breaking (lịch sử biến động/rollup không mồ côi, snapshot biên
     * trên hàng state không lệch định nghĩa). Classifier không biết
     * đã có dòng movement hay chưa nên phân loại bảo thủ: mọi thay
     * đổi định nghĩa movement/rollup ngoài nới biên/tăng scale đều
     * breaking; thêm trường mới là additive (backfill/OPENING là
     * việc tường minh sau publish).
     */
    private void classifyMovementRollup(FieldDef oldF, FieldDef newF,
                                        List<String> additive,
                                        List<String> breaking,
                                        List<String> warnings) {
        String name = newF.name();
        if (oldF.hasMovement() != newF.hasMovement()
                || oldF.hasRollup() != newF.hasRollup()) {
            breaking.add("Trường " + name
                    + " đổi nguồn sự thật (thường/biến động/rollup): "
                    + "lịch sử và vật chất hoá cũ không chuyển đổi "
                    + "im lặng được, cần migration tường minh");
            return;
        }
        if (oldF.hasMovement()
                && !oldF.movement().equals(newF.movement())) {
            FieldDef.MovementDef oldM = oldF.movement();
            FieldDef.MovementDef newM = newF.movement();
            boolean onlyWidening = java.util.Objects.equals(
                    oldM.guard(), newM.guard())
                    && java.util.Objects.equals(oldM.allowGuardOverride(),
                            newM.allowGuardOverride())
                    && java.util.Objects.equals(oldM.reversalGuard(),
                            newM.reversalGuard())
                    && newM.effectiveScale() >= oldM.effectiveScale()
                    && boundWidened(oldM.minBalance(), newM.minBalance(),
                            true)
                    && boundWidened(oldM.maxBalance(), newM.maxBalance(),
                            false);
            if (onlyWidening) {
                additive.add("Trường biến động " + name
                        + " nới biên/tăng scale");
            } else {
                breaking.add("Trường biến động " + name
                        + " đổi scale/biên/guard: số dư và lịch sử hiện "
                        + "có có thể ngoài định nghĩa mới");
            }
        }
        if (oldF.hasRollup() && !oldF.rollup().equals(newF.rollup())) {
            breaking.add("Trường rollup " + name
                    + " đổi hàm/nguồn/filter: đường đúng là trường "
                    + "rollup mới + backfill + đối soát lệch 0");
            warnings.add("Giá trị rollup " + name
                    + " hiện tại không tính lại im lặng theo định "
                    + "nghĩa mới");
        }
    }

    private boolean boundWidened(String oldValue, String newValue,
                                 boolean isMin) {
        if (java.util.Objects.equals(oldValue, newValue)) {
            return true;
        }
        if (newValue == null) {
            return true;
        }
        if (oldValue == null) {
            return false;
        }
        try {
            java.math.BigDecimal oldBound =
                    new java.math.BigDecimal(oldValue.trim());
            java.math.BigDecimal newBound =
                    new java.math.BigDecimal(newValue.trim());
            return isMin ? newBound.compareTo(oldBound) <= 0
                    : newBound.compareTo(oldBound) >= 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private void classifyTypeRef(FieldDef oldF, FieldDef newF,
                                 List<String> additive, List<String> breaking) {
        String oldType = blankToNull(oldF.typeRef());
        String newType = blankToNull(newF.typeRef());
        if (Objects.equals(oldType, newType)) {
            return;
        }
        if (isWidening(oldType, newType)) {
            additive.add("Trường " + newF.name() + " mở rộng kiểu " + oldType
                    + " → " + newType);
        } else {
            breaking.add("Trường " + newF.name() + " đổi kiểu " + oldType
                    + " → " + newType + ": giá trị cũ có thể không hợp kiểu mới");
        }
    }

    /** Mở rộng số không mất giá trị; mọi đổi kiểu khác là breaking. */
    private boolean isWidening(String oldType, String newType) {
        if (oldType == null || newType == null) {
            return false;
        }
        return switch (oldType + "->" + newType) {
            case "integer->long", "integer->decimal", "long->decimal" -> true;
            default -> false;
        };
    }

    private void classifyIndexFlags(FieldDef oldF, FieldDef newF,
                                    List<String> additive, List<String> warnings) {
        String name = newF.name();
        if (!oldF.indexed() && newF.indexed()) {
            additive.add("Trường " + name + " thêm chỉ mục");
            warnings.add("Chỉ mục của " + name
                    + " xây nền sau publish; truy vấn đúng kết quả nhưng chưa hứa tốc độ khi chưa ready");
        } else if (oldF.indexed() && !newF.indexed()) {
            additive.add("Trường " + name + " bỏ chỉ mục");
        }
        if (!oldF.searchable() && newF.searchable()) {
            additive.add("Trường " + name + " thêm tìm chuỗi con (trigram)");
            warnings.add("Chỉ mục trigram của " + name + " xây nền sau publish");
        } else if (oldF.searchable() && !newF.searchable()) {
            additive.add("Trường " + name + " bỏ tìm chuỗi con");
        }
        if (!oldF.aggregatable() && newF.aggregatable()) {
            additive.add("Trường " + name + " thêm tổng hợp (promotion slot)");
            warnings.add("Promotion của " + name
                    + " cần backfill nền; aggregate chưa hứa tốc độ khi chưa xong");
        } else if (oldF.aggregatable() && !newF.aggregatable()) {
            additive.add("Trường " + name + " bỏ tổng hợp");
            warnings.add("Slot promotion của " + name
                    + " chỉ thu hồi sau khi backfill-null xong");
        }
    }

    private void classifyExpressions(FieldDef oldF, FieldDef newF,
                                     List<String> additive, List<String> breaking,
                                     List<String> warnings) {
        String name = newF.name();
        if (!sameExpression(oldF.computedExpression(), newF.computedExpression())) {
            breaking.add("Trường " + name
                    + " đổi biểu thức computed: giá trị lịch sử tính lại theo công thức mới");
        }
        if (!sameExpression(oldF.defaultExpression(), newF.defaultExpression())) {
            additive.add("Trường " + name + " đổi giá trị mặc định");
            warnings.add("Mặc định mới của " + name + " chỉ áp dụng bản ghi tạo sau publish");
        }
        if (!sameExpression(oldF.requiredWhen(), newF.requiredWhen())) {
            if (newF.requiredWhen() == null) {
                additive.add("Trường " + name + " bỏ điều kiện bắt buộc (requiredWhen)");
            } else {
                breaking.add("Trường " + name
                        + " thêm/đổi điều kiện bắt buộc (requiredWhen): bản ghi cũ có thể vi phạm");
            }
        }
    }

    private void classifyConstraints(FieldDef oldF, FieldDef newF,
                                     List<String> additive, List<String> breaking) {
        String name = newF.name();
        String oldPattern = blankToNull(oldF.pattern());
        String newPattern = blankToNull(newF.pattern());
        if (!Objects.equals(oldPattern, newPattern)) {
            if (newPattern == null) {
                additive.add("Trường " + name + " bỏ pattern ràng buộc");
            } else {
                // Không chứng minh được pattern mới lỏng hơn pattern cũ
                // nói chung, nên mọi thêm/đổi pattern đều là siết.
                breaking.add("Trường " + name
                        + " thêm/đổi pattern: dữ liệu cũ có thể không khớp pattern mới");
            }
        }
        classifyBound(name, "minValue", oldF.minValue(), newF.minValue(), true,
                additive, breaking);
        classifyBound(name, "maxValue", oldF.maxValue(), newF.maxValue(), false,
                additive, breaking);
    }

    private void classifyBound(String name, String bound, String oldValue,
                               String newValue, boolean isMin,
                               List<String> additive, List<String> breaking) {
        String oldV = blankToNull(oldValue);
        String newV = blankToNull(newValue);
        if (Objects.equals(oldV, newV)) {
            return;
        }
        if (newV == null) {
            additive.add("Trường " + name + " bỏ giới hạn " + bound);
            return;
        }
        if (oldV == null) {
            breaking.add("Trường " + name + " thêm giới hạn " + bound + "=" + newV
                    + ": dữ liệu cũ có thể nằm ngoài");
            return;
        }
        BigDecimal oldNumber = parseDecimal(oldV);
        BigDecimal newNumber = parseDecimal(newV);
        if (oldNumber == null || newNumber == null) {
            // Giới hạn ngày/chuỗi không so được bằng số: fail-closed.
            breaking.add("Trường " + name + " đổi giới hạn " + bound
                    + " từ " + oldV + " sang " + newV);
            return;
        }
        int cmp = newNumber.compareTo(oldNumber);
        boolean tightening = isMin ? cmp > 0 : cmp < 0;
        if (tightening) {
            breaking.add("Trường " + name + " siết giới hạn " + bound
                    + " từ " + oldV + " sang " + newV);
        } else if (cmp != 0) {
            additive.add("Trường " + name + " nới giới hạn " + bound
                    + " từ " + oldV + " sang " + newV);
        }
    }

    private void classifyReferenceAndChild(FieldDef oldF, FieldDef newF,
                                           List<String> additive, List<String> breaking) {
        String name = newF.name();
        String oldTarget = oldF.reference() == null ? null : oldF.reference().targetTypeKey();
        String newTarget = newF.reference() == null ? null : newF.reference().targetTypeKey();
        if (!Objects.equals(blankToNull(oldTarget), blankToNull(newTarget))) {
            breaking.add("Trường " + name + " đổi loại đích reference từ "
                    + oldTarget + " sang " + newTarget);
        }
        if (oldF.effectiveOnDelete() != newF.effectiveOnDelete()) {
            breaking.add("Trường " + name + " đổi hành vi khi xoá đích từ "
                    + oldF.effectiveOnDelete() + " sang " + newF.effectiveOnDelete()
                    + ": ngữ nghĩa xoá dữ liệu liên quan thay đổi");
        }
        String oldChild = oldF.child() == null ? null : oldF.child().childTypeKey();
        String newChild = newF.child() == null ? null : newF.child().childTypeKey();
        if (!Objects.equals(blankToNull(oldChild), blankToNull(newChild))) {
            breaking.add("Trường " + name + " đổi loại dòng con từ "
                    + oldChild + " sang " + newChild);
        }
        String oldOrder = oldF.child() == null ? null : oldF.child().orderBy();
        String newOrder = newF.child() == null ? null : newF.child().orderBy();
        if (!Objects.equals(blankToNull(oldOrder), blankToNull(newOrder))
                && Objects.equals(blankToNull(oldChild), blankToNull(newChild))) {
            additive.add("Trường " + name + " đổi thứ tự sắp xếp dòng con");
        }
    }

    private void classifyAllowedGroups(RecordTypeDefinition next,
                                       RecordTypeDefinition previous,
                                       List<String> additive, List<String> warnings) {
        Set<String> before = new HashSet<>(previous.safeAllowedGroups());
        Set<String> after = new HashSet<>(next.safeAllowedGroups());
        if (before.equals(after)) {
            return;
        }
        // Đổi quyền không phải thay đổi dữ liệu: chặn publish khi có
        // instance sẽ ngăn admin siết quyền đúng lúc cần siết nhất.
        additive.add("Đổi nhóm được phép truy cập loại bản ghi");
        Set<String> removed = new HashSet<>(before);
        removed.removeAll(after);
        if (!removed.isEmpty()) {
            warnings.add("Nhóm mất quyền truy cập sau publish: " + removed);
        }
        Set<String> added = new HashSet<>(after);
        added.removeAll(before);
        if (!added.isEmpty()) {
            warnings.add("Nhóm được cấp quyền truy cập sau publish: " + added);
        }
        if (after.isEmpty()) {
            warnings.add("allowedGroups rỗng: chỉ admin tenant truy cập được (fail-closed)");
        }
    }

    private boolean sameExpression(ExpressionSource a, ExpressionSource b) {
        String sourceA = a == null ? null : blankToNull(a.source());
        String sourceB = b == null ? null : blankToNull(b.source());
        if (!Objects.equals(sourceA, sourceB)) {
            return false;
        }
        if (sourceA == null) {
            return true;
        }
        // Cùng chuỗi nhưng khác phiên bản ngữ nghĩa là đổi kết quả tiềm ẩn.
        return a.semanticsVersion() == b.semanticsVersion();
    }

    private Map<String, FieldDef> byName(RecordTypeDefinition definition) {
        Map<String, FieldDef> map = new LinkedHashMap<>();
        for (FieldDef field : definition.safeFields()) {
            if (field != null && field.name() != null) {
                map.putIfAbsent(field.name(), field);
            }
        }
        return map;
    }

    private CompatibilityReport report(List<String> additive, List<String> breaking,
                                       List<String> warnings, long instanceCount) {
        return new CompatibilityReport(breaking.isEmpty(), additive, breaking,
                warnings, instanceCount);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static BigDecimal parseDecimal(String value) {
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
