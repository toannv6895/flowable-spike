package com.example.spike.recordmodel.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.TypeKinds;
import com.example.spike.expression.api.ExprType;
import com.example.spike.expression.api.ExpressionAst;
import com.example.spike.expression.api.ExpressionException;
import com.example.spike.expression.api.ExpressionParser;
import com.example.spike.expression.api.ExpressionSource;
import com.example.spike.expression.api.TypeChecker;
import com.example.spike.recordmodel.api.CompatibilityReport;
import com.example.spike.recordmodel.api.DefinitionIssue;
import com.example.spike.recordmodel.api.DefinitionValidator;
import com.example.spike.recordmodel.api.ErrorCodes;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldSensitivity;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordModelException;
import com.example.spike.recordmodel.api.RecordConstraint;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.api.StateTransition;
import com.example.spike.recordmodel.domain.CompatibilityClassifier;
import com.example.spike.recordmodel.domain.FieldTypes;
import com.example.spike.recordmodel.domain.RecordSchemaView;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Validator định nghĩa loại bản ghi (gd1-design.md §2): ERROR chặn
 * publish, WARNING đi kèm draft/validate. Trần cứng và ngân sách chỉ
 * mục/slot nêu con số cụ thể trong thông điệp để người thiết kế sửa
 * được ngay (cổng E1/E6).
 *
 * <p>Biểu thức mới phải parse + type-check sạch mới publish được;
 * biểu thức legacy (chuyển từ định nghĩa cũ) chỉ cảnh báo liệt kê
 * tường minh. Khi máy biểu thức (lát A) chưa có bean, biểu thức mới
 * bị chặn fail-closed thay vì publish chưa kiểm chứng (cổng E2).
 */
@Component
public class RecordDefinitionValidator implements DefinitionValidator {

    public static final int MAX_FIELDS = 100;
    public static final int MAX_INDEXED_NON_PROMOTED = 8;
    // 3 = tên + phone + email của loại khách hàng/liên hệ (CRM
    // lát B); trigram đắt khi ghi nên vẫn trần cứng theo loại.
    public static final int MAX_SEARCHABLE = 3;

    private static final Pattern TYPE_KEY_PATTERN =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_-]{0,99}$");
    private static final Pattern FIELD_NAME_PATTERN =
            Pattern.compile("^[A-Za-z_][A-Za-z0-9_]{0,99}$");
    private static final Pattern STATUS_PATTERN =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,49}$");
    private static final Set<String> SYSTEM_FIELDS = Set.of(
            "id", "status", "tenantid", "typekey", "typeversion", "parentid",
            "lineno", "businesskey", "externalid", "rowversion", "createdat",
            "createdby", "updatedat", "updatedby", "deletedat", "deletedby",
            "source");

    private final ExpressionParser parser;
    private final TypeChecker typeChecker;
    private final Function<String, Optional<RecordTypeDefinition>> definitionLookup;
    private final CompatibilityClassifier classifier = new CompatibilityClassifier();

    @Autowired
    public RecordDefinitionValidator(ObjectProvider<ExpressionParser> parser,
                                     ObjectProvider<TypeChecker> typeChecker,
                                     RecordDefinitionRepository repository) {
        this(parser.getIfAvailable(), typeChecker.getIfAvailable(),
                key -> lookup(repository, key));
    }

    /** Constructor cho test/logic thuần: lookup rỗng = không kiểm loại đích tồn tại. */
    public RecordDefinitionValidator(ExpressionParser parser,
                                     TypeChecker typeChecker,
                                     Function<String, Optional<RecordTypeDefinition>> lookup) {
        this.parser = parser;
        this.typeChecker = typeChecker;
        this.definitionLookup = lookup;
    }

    /** Validator không máy biểu thức: biểu thức mới bị chặn fail-closed. */
    public static RecordDefinitionValidator withoutExpressionEngine() {
        return new RecordDefinitionValidator(
                (ExpressionParser) null, (TypeChecker) null, null);
    }

    private static Optional<RecordTypeDefinition> lookup(
            RecordDefinitionRepository repository, String tenantAndKey) {
        int sep = tenantAndKey.indexOf('\n');
        String tenant = tenantAndKey.substring(0, sep);
        String key = tenantAndKey.substring(sep + 1);
        Optional<RecordTypeDefinition> published = repository.findPublished(tenant, key);
        return published.isPresent() ? published : repository.findDraft(tenant, key);
    }

    private Optional<RecordTypeDefinition> lookupTarget(
            RecordTypeDefinition definition, String targetTypeKey) {
        if (definitionLookup == null) {
            return Optional.empty();
        }
        String tenant = definition.tenantId() == null ? "" : definition.tenantId();
        return definitionLookup.apply(tenant + "\n" + targetTypeKey);
    }

    @Override
    public CompatibilityReport compatibility(RecordTypeDefinition next,
                                             RecordTypeDefinition previousPublished,
                                             long instanceCount) {
        return classifier.classify(next, previousPublished, instanceCount);
    }

    @Override
    public List<DefinitionIssue> validate(RecordTypeDefinition definition,
                                          DataDictionaryDefinition dictionary) {
        List<DefinitionIssue> issues = new ArrayList<>();
        if (definition == null) {
            issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                    "Định nghĩa loại bản ghi không được trống"));
            return issues;
        }
        validateHeader(definition, dictionary, issues);
        List<FieldDef> fields = definition.safeFields();
        if (fields.isEmpty()) {
            issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                    "Loại bản ghi phải khai ít nhất 1 trường"));
        }
        if (fields.size() > MAX_FIELDS) {
            issues.add(error(null, ErrorCodes.FIELD_LIMIT_EXCEEDED,
                    "Loại bản ghi có " + fields.size() + " trường, trần là "
                            + MAX_FIELDS + " trường"));
        }
        Set<String> names = new HashSet<>();
        Set<Integer> orders = new HashSet<>();
        for (FieldDef field : fields) {
            if (field == null) {
                issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                        "Danh sách trường chứa phần tử trống"));
                continue;
            }
            validateFieldName(field, names, issues);
            if (field.order() != null) {
                if (field.order() < 0) {
                    issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                            "Trường " + field.name() + " có thứ tự âm"));
                } else if (!orders.add(field.order())) {
                    issues.add(warning(field.name(), ErrorCodes.DEFINITION_INVALID,
                            "Trường " + field.name() + " trùng thứ tự hiển thị "
                                    + field.order() + " với trường khác"));
                }
            }
            validateLabels(field.name(), field.safeLabels(), issues);
        }
        for (FieldDef field : fields) {
            if (field != null && field.name() != null) {
                validateField(definition, dictionary, field, issues);
            }
        }
        validateTaint(definition, issues);
        validateBudgets(definition, dictionary, issues);
        validateComputedCycles(definition, issues);
        return issues;
    }

    private void validateHeader(RecordTypeDefinition definition,
                                DataDictionaryDefinition dictionary,
                                List<DefinitionIssue> issues) {
        if (definition.typeKey() == null
                || !TYPE_KEY_PATTERN.matcher(definition.typeKey()).matches()) {
            issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                    "typeKey phải bắt đầu bằng chữ, chỉ gồm chữ/số/_/- và tối đa 100 ký tự"));
        }
        if (definition.initialStatus() == null || definition.initialStatus().isBlank()) {
            issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                    "Phải khai trạng thái khởi tạo (initialStatus) cho bản ghi mới"));
        } else if (!STATUS_PATTERN.matcher(definition.initialStatus().trim()).matches()) {
            issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                    "initialStatus chỉ gồm chữ/số/_ và tối đa 50 ký tự"));
        }
        if (definition.dictionaryKey() != null && !definition.dictionaryKey().isBlank()
                && dictionary == null) {
            issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                    "Không tìm thấy dictionary " + definition.dictionaryKey()
                            + " trong tenant này"));
        }
        Set<String> groups = new HashSet<>();
        for (String group : definition.safeAllowedGroups()) {
            if (group == null || group.isBlank()) {
                issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                        "allowedGroups chứa nhóm trống"));
            } else if (!groups.add(group.trim())) {
                issues.add(warning(null, ErrorCodes.DEFINITION_INVALID,
                        "allowedGroups trùng nhóm " + group.trim()));
            }
        }
        if (definition.safeAllowedGroups().isEmpty()) {
            issues.add(warning(null, ErrorCodes.DEFINITION_INVALID,
                    "allowedGroups rỗng: chỉ admin tenant truy cập được loại này (fail-closed)"));
        }
        validateLabels(null, definition.safeLabels(), issues);
        validateTransitions(definition, dictionary, issues);
        validateConstraints(definition, dictionary, issues);
        Set<String> locked = new HashSet<>();
        for (String status : definition.safeLockedStatuses()) {
            if (status == null
                    || !STATUS_PATTERN.matcher(status.trim()).matches()) {
                issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                        "lockedStatuses có trạng thái không hợp lệ: "
                                + status));
            } else if (!locked.add(status.trim())) {
                issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                        "lockedStatuses trùng trạng thái " + status));
            }
        }
    }

    /** Máy trạng thái GĐ2: cạnh khai tường minh, không cạnh tự vòng. */
    private void validateTransitions(RecordTypeDefinition definition,
                                     DataDictionaryDefinition dictionary,
                                     List<DefinitionIssue> issues) {
        Set<String> names = new HashSet<>();
        for (StateTransition t : definition.safeTransitions()) {
            if (t == null) {
                issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                        "transitions chứa cạnh trống"));
                continue;
            }
            if (t.name() == null
                    || !FIELD_NAME_PATTERN.matcher(t.name()).matches()) {
                issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                        "Tên transition phải bắt đầu bằng chữ/_ , chỉ gồm "
                                + "chữ/số/_ và tối đa 100 ký tự: " + t.name()));
            } else if (!names.add(t.name())) {
                issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                        "Trùng tên transition " + t.name()));
            }
            if (t.safeFromStatuses().isEmpty()) {
                issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                        "Transition " + t.name()
                                + " phải khai ít nhất 1 trạng thái nguồn"));
            }
            Set<String> from = new HashSet<>();
            for (String status : t.safeFromStatuses()) {
                if (status == null
                        || !STATUS_PATTERN.matcher(status.trim()).matches()) {
                    issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                            "Transition " + t.name()
                                    + " có trạng thái nguồn không hợp lệ: "
                                    + status));
                } else if (!from.add(status.trim())) {
                    issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                            "Transition " + t.name()
                                    + " trùng trạng thái nguồn " + status));
                }
            }
            if (t.toStatus() == null
                    || !STATUS_PATTERN.matcher(t.toStatus().trim()).matches()) {
                issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                        "Transition " + t.name()
                                + " có trạng thái đích không hợp lệ: "
                                + t.toStatus()));
            } else if (from.contains(t.toStatus().trim())
                    && from.size() == 1) {
                issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                        "Transition " + t.name() + " tự vòng "
                                + t.toStatus() + " -> " + t.toStatus()
                                + ": cạnh phải đổi trạng thái"));
            }
            Set<String> callerGroups = new HashSet<>();
            for (String group : t.safeCallerGroups()) {
                if (group == null || group.isBlank()) {
                    issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                            "Transition " + t.name()
                                    + " có callerGroups chứa nhóm trống"));
                } else if (!callerGroups.add(group.trim())) {
                    issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                            "Transition " + t.name()
                                    + " trùng callerGroups " + group.trim()));
                }
            }
            validateLabels(t.name(), t.safeLabels(), issues);
            if (t.guardExpression() != null
                    && !t.guardExpression().isBlank()) {
                checkGuard(definition, dictionary, t, issues);
            }
        }
    }

    private void checkGuard(RecordTypeDefinition definition,
                            DataDictionaryDefinition dictionary,
                            StateTransition t,
                            List<DefinitionIssue> issues) {
        if (parser == null || typeChecker == null) {
            issues.add(error(null, ErrorCodes.EXPRESSION_TYPE_ERROR,
                    "Guard của transition " + t.name()
                            + " chưa type-check được vì máy biểu thức chưa "
                            + "sẵn sàng: không publish guard chưa kiểm chứng"));
            return;
        }
        try {
            ExpressionAst ast = parser.parse(t.guardExpression());
            ExprType actual = typeChecker.check(ast,
                    new RecordSchemaView(definition, dictionary,
                            key -> lookupTarget(definition, key), true));
            // Fail-closed (F-04): UNKNOWN nghĩa là chưa chứng minh
            // được guard là boolean (vd loại đích reference/dòng con
            // không tra được) — chặn publish, không cho qua.
            if (actual != ExprType.BOOLEAN) {
                issues.add(error(null, ErrorCodes.EXPRESSION_TYPE_ERROR,
                        "Guard của transition " + t.name() + " cho kiểu "
                                + actual + " nhưng cần BOOLEAN chứng minh"
                                + " được; kiểu chưa xác định bị chặn"
                                + " fail-closed"));
            }
        } catch (ExpressionException e) {
            issues.add(error(null, ErrorCodes.EXPRESSION_TYPE_ERROR,
                    "Guard của transition " + t.name()
                            + " không hợp lệ: " + e.getMessage()));
        }
    }

    /** Ràng buộc khai báo: hình dạng + trường/trạng thái phải có thật. */
    private void validateConstraints(RecordTypeDefinition definition,
                                     DataDictionaryDefinition dictionary,
                                     List<DefinitionIssue> issues) {
        Set<String> names = new HashSet<>();
        for (RecordConstraint c : definition.safeConstraints()) {
            if (c == null) {
                issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                        "constraints chứa ràng buộc trống"));
                continue;
            }
            if (c.name() == null
                    || !FIELD_NAME_PATTERN.matcher(c.name()).matches()) {
                issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                        "Tên ràng buộc không hợp lệ: " + c.name()));
            } else if (!names.add(c.name())) {
                issues.add(error(null, ErrorCodes.DEFINITION_INVALID,
                        "Trùng tên ràng buộc " + c.name()));
            }
            validateLabels(c.name(), c.safeMessages(), issues);
            switch (c.kind() == null ? "" : c.kind()) {
                case RecordConstraint.EXPRESSION -> {
                    if (c.expression() == null
                            || c.expression().isBlank()) {
                        issues.add(error(null,
                                ErrorCodes.DEFINITION_INVALID,
                                "Ràng buộc " + c.name()
                                        + " phải khai expression"));
                    } else {
                        checkConstraintExpression(definition,
                                dictionary, c, issues);
                    }
                }
                case RecordConstraint.NO_OVERLAP,
                        RecordConstraint.UNIQUE_WHEN -> {
                    if (c.safeGroupFields().isEmpty()) {
                        issues.add(error(null,
                                ErrorCodes.DEFINITION_INVALID,
                                "Ràng buộc " + c.name()
                                        + " phải khai groupFields"));
                    }
                    for (String field : c.safeGroupFields()) {
                        if (definition.field(field) == null) {
                            issues.add(error(null,
                                    ErrorCodes.DEFINITION_INVALID,
                                    "Ràng buộc " + c.name()
                                            + " trỏ trường không tồn tại: "
                                            + field));
                        }
                    }
                    if (c.safeStatuses().isEmpty()) {
                        issues.add(error(null,
                                ErrorCodes.DEFINITION_INVALID,
                                "Ràng buộc " + c.name()
                                        + " phải khai statuses"));
                    }
                    for (String status : c.safeStatuses()) {
                        if (status == null || !STATUS_PATTERN
                                .matcher(status.trim()).matches()) {
                            issues.add(error(null,
                                    ErrorCodes.DEFINITION_INVALID,
                                    "Ràng buộc " + c.name()
                                            + " có trạng thái không hợp lệ: "
                                            + status));
                        }
                    }
                    if (RecordConstraint.NO_OVERLAP.equals(c.kind())) {
                        for (String field : List.of(
                                String.valueOf(c.startField()),
                                String.valueOf(c.endField()))) {
                            FieldDef def = definition.field(field);
                            if (def == null || FieldTypes.category(def,
                                    dictionary)
                                    != FieldTypes.Category.DATE) {
                                issues.add(error(null,
                                        ErrorCodes.DEFINITION_INVALID,
                                        "Ràng buộc " + c.name()
                                                + " cần startField/endField"
                                                + " là trường ngày: "
                                                + field));
                            }
                        }
                    }
                }
                default -> issues.add(error(null,
                        ErrorCodes.DEFINITION_INVALID,
                        "Ràng buộc " + c.name() + " có kind không hỗ trợ: "
                                + c.kind()
                                + " (expression/noOverlap/uniqueWhen)"));
            }
        }
    }

    private void checkConstraintExpression(
            RecordTypeDefinition definition,
            DataDictionaryDefinition dictionary,
            RecordConstraint c, List<DefinitionIssue> issues) {
        if (parser == null || typeChecker == null) {
            issues.add(error(null, ErrorCodes.EXPRESSION_TYPE_ERROR,
                    "Ràng buộc " + c.name()
                            + " chưa type-check được vì máy biểu thức"
                            + " chưa sẵn sàng"));
            return;
        }
        try {
            ExpressionAst ast = parser.parse(c.expression());
            ExprType actual = typeChecker.check(ast,
                    new RecordSchemaView(definition, dictionary,
                            key -> lookupTarget(definition, key), true));
            if (actual != ExprType.BOOLEAN) {
                issues.add(error(null, ErrorCodes.EXPRESSION_TYPE_ERROR,
                        "Ràng buộc " + c.name() + " cho kiểu " + actual
                                + " nhưng cần BOOLEAN chứng minh được"));
            }
        } catch (ExpressionException e) {
            issues.add(error(null, ErrorCodes.EXPRESSION_TYPE_ERROR,
                    "Ràng buộc " + c.name() + " không hợp lệ: "
                            + e.getMessage()));
        }
    }

    private void validateFieldName(FieldDef field, Set<String> names,
                                   List<DefinitionIssue> issues) {
        String name = field.name();
        if (name == null || !FIELD_NAME_PATTERN.matcher(name).matches()) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Tên trường phải bắt đầu bằng chữ/_ , chỉ gồm chữ/số/_ và tối đa 100 ký tự: "
                            + name));
            return;
        }
        if (SYSTEM_FIELDS.contains(name.toLowerCase())) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Tên trường " + name + " trùng trường hệ thống, không khai lại được"));
        }
        if (!names.add(name)) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Trùng tên trường " + name));
        }
    }

    private void validateLabels(String field, Map<String, String> labels,
                                List<DefinitionIssue> issues) {
        for (String locale : labels.keySet()) {
            if (!"vi".equals(locale) && !"en".equals(locale)) {
                issues.add(warning(field, ErrorCodes.DEFINITION_INVALID,
                        "Nhãn locale " + locale + " chưa được hỗ trợ (chỉ vi/en)"));
            }
        }
    }

    private void validateField(RecordTypeDefinition definition,
                               DataDictionaryDefinition dictionary,
                               FieldDef field, List<DefinitionIssue> issues) {
        FieldTypes.Category category = FieldTypes.category(field, dictionary);
        switch (field.effectiveKind()) {
            case SCALAR -> validateScalar(definition, dictionary, field, category, issues);
            case REFERENCE -> validateReference(definition, field, false, issues);
            case RELATION -> validateReference(definition, field, true, issues);
            case CHILD_COLLECTION -> validateChild(definition, field, issues);
        }
        validateFlagCombinations(field, category, issues);
        validateConstraints(field, category, issues);
        validateExpressions(definition, dictionary, field, category, issues);
        validateMovementRollup(definition, dictionary, field, category,
                issues);
    }

    private void validateScalar(RecordTypeDefinition definition,
                                DataDictionaryDefinition dictionary,
                                FieldDef field, FieldTypes.Category category,
                                List<DefinitionIssue> issues) {
        if (field.typeRef() == null || field.typeRef().isBlank()) {
            issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                    "Trường " + field.name() + " phải khai typeRef"));
            return;
        }
        if (category == FieldTypes.Category.UNKNOWN) {
            issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                    "Trường " + field.name() + " tham chiếu kiểu không tồn tại: "
                            + field.typeRef()
                            + (definition.dictionaryKey() == null
                            ? " (loại bản ghi chưa khai dictionaryKey)" : "")));
        }
        if (field.reference() != null || field.child() != null) {
            issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                    "Trường vô hướng " + field.name()
                            + " không được khai reference/child"));
        }
    }

    private void validateReference(RecordTypeDefinition definition, FieldDef field,
                                   boolean relation, List<DefinitionIssue> issues) {
        String kindLabel = relation ? "quan hệ" : "reference";
        if (field.reference() == null
                || field.reference().targetTypeKey() == null
                || field.reference().targetTypeKey().isBlank()) {
            issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                    "Trường " + kindLabel + " " + field.name()
                            + " phải khai loại đích (targetTypeKey)"));
            return;
        }
        String target = field.reference().targetTypeKey().trim();
        if (!TYPE_KEY_PATTERN.matcher(target).matches()) {
            issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                    "Loại đích của trường " + field.name() + " không hợp lệ: " + target));
            return;
        }
        if (field.typeRef() != null && !field.typeRef().isBlank()) {
            issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                    "Trường " + kindLabel + " " + field.name()
                            + " không khai typeRef vô hướng"));
        }
        if (field.child() != null) {
            issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                    "Trường " + kindLabel + " " + field.name() + " không khai child"));
        }
        requireTargetExists(definition, field, target, issues);
    }

    private void validateChild(RecordTypeDefinition definition, FieldDef field,
                               List<DefinitionIssue> issues) {
        if (field.child() == null || field.child().childTypeKey() == null
                || field.child().childTypeKey().isBlank()) {
            issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                    "Trường dòng con " + field.name()
                            + " phải khai loại dòng con (childTypeKey)"));
            return;
        }
        String childType = field.child().childTypeKey().trim();
        if (childType.equals(definition.typeKey())) {
            issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                    "Dòng con " + field.name()
                            + " trỏ vào chính loại này: cây đệ quy chưa hỗ trợ ở GĐ1"));
        }
        if (field.typeRef() != null && !field.typeRef().isBlank()) {
            issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                    "Trường dòng con " + field.name() + " không khai typeRef vô hướng"));
        }
        if (field.reference() != null) {
            issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                    "Trường dòng con " + field.name() + " không khai reference"));
        }
        Optional<RecordTypeDefinition> childDef = childType.equals(definition.typeKey())
                ? Optional.empty()
                : requireTargetExists(definition, field, childType, issues);
        String orderBy = field.child().orderBy();
        if (orderBy != null && !orderBy.isBlank()) {
            if (!FIELD_NAME_PATTERN.matcher(orderBy.trim()).matches()) {
                issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                        "orderBy của dòng con " + field.name()
                                + " phải là tên trường của loại dòng con"));
            } else if (childDef.isPresent()
                    && childDef.get().field(orderBy.trim()) == null) {
                issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                        "orderBy của dòng con " + field.name() + " trỏ trường "
                                + orderBy.trim() + " không có trong loại " + childType));
            }
        }
    }

    /**
     * Loại đích phải tồn tại (draft hoặc published) trong cùng tenant.
     * Kho định nghĩa chưa sẵn sàng (profile không phải PostgreSQL) thì
     * cảnh báo chưa kiểm tra được thay vì kết luận sai là không tồn tại.
     */
    private Optional<RecordTypeDefinition> requireTargetExists(
            RecordTypeDefinition definition, FieldDef field, String targetTypeKey,
            List<DefinitionIssue> issues) {
        if (definitionLookup == null) {
            return Optional.empty();
        }
        try {
            Optional<RecordTypeDefinition> target =
                    lookupTarget(definition, targetTypeKey);
            if (target.isEmpty()) {
                issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                        "Trường " + field.name() + " trỏ tới loại " + targetTypeKey
                                + " không tồn tại trong tenant này"));
            }
            return target;
        } catch (RecordModelException e) {
            if (ErrorCodes.REQUIRES_POSTGRES.equals(e.errorCode())) {
                issues.add(warning(field.name(), ErrorCodes.DEFINITION_INVALID,
                        "Chưa kiểm tra được loại đích " + targetTypeKey
                                + " của trường " + field.name()
                                + " (kho định nghĩa cần PostgreSQL)"));
                return Optional.empty();
            }
            throw e;
        }
    }

    /**
     * QA GĐ4 F9: computed suy diễn từ trường sensitive (taint)
     * không được projectable — giá trị suy diễn vào payload sự
     * kiện/chiếu là rò trường ẩn. Writer kiểm lại lúc ghi.
     */
    private void validateTaint(RecordTypeDefinition definition,
                               List<DefinitionIssue> issues) {
        Set<String> tainted = FieldSensitivity.taintedFieldNames(
                definition.safeFields());
        for (FieldDef field : definition.safeFields()) {
            if (field != null && field.projectable()
                    && field.computed()
                    && tainted.contains(field.name())) {
                issues.add(error(field.name(),
                        ErrorCodes.DEFINITION_INVALID,
                        "Trường computed " + field.name()
                                + " suy diễn từ trường nhạy cảm "
                                + "(taint) không được projectable: "
                                + "giá trị suy diễn không chiếu ra "
                                + "sự kiện/projection"));
            }
        }
    }

    private void validateFlagCombinations(FieldDef field,
                                          FieldTypes.Category category,
                                          List<DefinitionIssue> issues) {
        String name = field.name();
        FieldKind kind = field.effectiveKind();
        boolean indexable = category == FieldTypes.Category.TEXT
                || category == FieldTypes.Category.NUMERIC
                || category == FieldTypes.Category.BOOLEAN
                || category == FieldTypes.Category.DATE
                || category == FieldTypes.Category.ENUM
                || category == FieldTypes.Category.REFERENCE;
        if (kind == FieldKind.CHILD_COLLECTION || kind == FieldKind.RELATION) {
            if (field.required() || field.unique() || field.indexed()
                    || field.searchable() || field.aggregatable()
                    || field.projectable()) {
                issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                        "Trường " + name + " (" + kind
                                + ") không khai required/unique/indexed/searchable/aggregatable/projectable"));
            }
            if (field.computed() || field.hasDefault()) {
                issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                        "Trường " + name + " (" + kind
                                + ") không khai biểu thức mặc định/computed"));
            }
        }
        if (kind == FieldKind.REFERENCE) {
            if (field.searchable() || field.aggregatable()) {
                issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                        "Trường reference " + name
                                + " không khai searchable/aggregatable"));
            }
            if (field.computed() || field.hasDefault()) {
                issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                        "Trường reference " + name
                                + " không khai biểu thức mặc định/computed ở GĐ1"));
            }
        }
        if (kind == FieldKind.SCALAR && !indexable
                && (field.unique() || field.indexed() || field.searchable()
                || field.aggregatable())) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Trường " + name + " kiểu " + field.typeRef()
                            + " không khai unique/indexed/searchable/aggregatable được"));
        }
        if (field.aggregatable() && category != FieldTypes.Category.NUMERIC) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Trường " + name + " chỉ tổng hợp (aggregatable) được khi là trường số"));
        }
        if (field.searchable() && category != FieldTypes.Category.TEXT
                && category != FieldTypes.Category.ENUM) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Trường " + name
                            + " chỉ tìm chuỗi con (searchable) được khi là trường chữ/enum"));
        }
        if (field.computed() && field.hasDefault()) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Trường " + name + " không khai cả mặc định và computed"));
        }
        if (field.computed() && field.required()) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Trường computed " + name + " không khai required: giá trị do hệ thống tính"));
        }
        if (field.required() && field.requiredWhen() != null
                && field.requiredWhen().source() != null
                && !field.requiredWhen().source().isBlank()) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Trường " + name
                            + " không khai cả required và requiredWhen: chọn một cơ chế bắt buộc"));
        }
        if (field.sensitive() && field.projectable()) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Trường nhạy cảm " + name
                            + " không được projectable: dữ liệu nhạy cảm không chiếu ra change log/projection"));
        }
        if (field.sensitive() && field.searchable()) {
            // CRM lát B: phone/email nhạy cảm được searchable; tìm
            // chuỗi con chỉ chạy khi grant cho đọc đồng nhất trường
            // này (cổng GĐ5), thiếu quyền thì lỗi không-queryable
            // thống nhất, không oracle. Không projectable (trên)
            // nên không vào projection/search_text/sự kiện.
            issues.add(warning(name, ErrorCodes.DEFINITION_INVALID,
                    "Trường nhạy cảm " + name
                            + " searchable: chỉ actor được cấp đọc trường này mới tìm được"));
        }
        if (field.sensitive() && (field.indexed() || field.aggregatable() || field.unique())) {
            issues.add(warning(name, ErrorCodes.DEFINITION_INVALID,
                    "Trường nhạy cảm " + name
                            + " có indexed/aggregatable/unique: lọc/tổng hợp trên trường này phải qua sàn phân quyền GĐ1"));
        }
    }

    private void validateConstraints(FieldDef field, FieldTypes.Category category,
                                     List<DefinitionIssue> issues) {
        String name = field.name();
        if (field.pattern() != null && !field.pattern().isBlank()) {
            if (category != FieldTypes.Category.TEXT
                    && category != FieldTypes.Category.ENUM) {
                issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                        "Pattern chỉ áp dụng trường chữ/enum, trường " + name
                                + " không phải"));
            } else {
                try {
                    Pattern.compile(field.pattern());
                } catch (PatternSyntaxException e) {
                    issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                            "Pattern của trường " + name + " không hợp lệ: "
                                    + e.getDescription()));
                }
                if (category == FieldTypes.Category.ENUM) {
                    issues.add(warning(name, ErrorCodes.DEFINITION_INVALID,
                            "Trường enum " + name
                                    + " đã giới hạn bởi danh sách giá trị, pattern là thừa"));
                }
            }
        }
        boolean hasMin = field.minValue() != null && !field.minValue().isBlank();
        boolean hasMax = field.maxValue() != null && !field.maxValue().isBlank();
        if (!hasMin && !hasMax) {
            return;
        }
        if (category == FieldTypes.Category.NUMERIC) {
            BigDecimal min = hasMin ? parseBound(field, "minValue", field.minValue(), issues) : null;
            BigDecimal max = hasMax ? parseBound(field, "maxValue", field.maxValue(), issues) : null;
            if (min != null && max != null && min.compareTo(max) > 0) {
                issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                        "Trường " + name + " có minValue lớn hơn maxValue"));
            }
        } else if (category == FieldTypes.Category.DATE) {
            LocalDate min = hasMin ? parseDateBound(field, "minValue", field.minValue(), issues) : null;
            LocalDate max = hasMax ? parseDateBound(field, "maxValue", field.maxValue(), issues) : null;
            if (min != null && max != null && min.isAfter(max)) {
                issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                        "Trường " + name + " có minValue sau maxValue"));
            }
        } else {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "minValue/maxValue chỉ áp dụng trường số/ngày, trường " + name
                            + " không phải"));
        }
    }

    private BigDecimal parseBound(FieldDef field, String bound, String value,
                                  List<DefinitionIssue> issues) {
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException e) {
            issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                    bound + " của trường " + field.name()
                            + " phải là số thập phân dạng chuỗi: " + value));
            return null;
        }
    }

    private LocalDate parseDateBound(FieldDef field, String bound, String value,
                                     List<DefinitionIssue> issues) {
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException e) {
            issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                    bound + " của trường " + field.name()
                            + " phải là ngày ISO (yyyy-MM-dd): " + value));
            return null;
        }
    }


    /**
     * GĐ3: mỗi trường số đúng một nguồn sự thật — movement (tổng
     * biến động), rollup (tập nguồn), computed (biểu thức), thường
     * (CRUD) loại trừ lẫn nhau; validator ép khi publish.
     */
    private void validateMovementRollup(RecordTypeDefinition definition,
                                        DataDictionaryDefinition dictionary,
                                        FieldDef field,
                                        FieldTypes.Category category,
                                        List<DefinitionIssue> issues) {
        if (!field.hasMovement() && !field.hasRollup()) {
            return;
        }
        String name = field.name();
        if (field.hasMovement() && field.hasRollup()) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Trường " + name
                            + " không khai cả biến động và rollup: một "
                            + "trường một nguồn sự thật, đối soát chéo "
                            + "dùng hai trường riêng"));
            return;
        }
        if (field.effectiveKind() != FieldKind.SCALAR
                || category != FieldTypes.Category.NUMERIC) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Trường " + (field.hasMovement() ? "biến động" : "rollup")
                            + " " + name + " phải là trường số vô hướng"));
        }
        if (field.computed() || field.hasDefault()) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Trường " + name
                            + " không khai computed/mặc định: giá trị do "
                            + "hệ thống duy trì, mở đầu khác 0 đi qua "
                            + "biến động OPENING"));
        }
        if (field.required() || field.unique()) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Trường " + name
                            + " không khai required/unique: giá trị do "
                            + "hệ thống duy trì"));
        }
        if (field.hasMovement()) {
            validateMovementDef(definition, dictionary, field, issues);
        } else {
            validateRollupDef(definition, dictionary, field, issues);
        }
    }

    private void validateMovementDef(RecordTypeDefinition definition,
                                     DataDictionaryDefinition dictionary,
                                     FieldDef field,
                                     List<DefinitionIssue> issues) {
        FieldDef.MovementDef movement = field.movement();
        String name = field.name();
        if (movement.scale() == null || movement.scale() < 0
                || movement.scale() > 10) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Trường biến động " + name
                            + " phải khai scale 0..10 (số chữ số thập "
                            + "phân tối đa của delta/số dư)"));
        }
        BigDecimal min = movement.minBalance() == null ? null
                : parseBound(field, "minBalance", movement.minBalance(),
                        issues);
        BigDecimal max = movement.maxBalance() == null ? null
                : parseBound(field, "maxBalance", movement.maxBalance(),
                        issues);
        if (min != null && min.compareTo(BigDecimal.ZERO) > 0) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "minBalance của trường " + name
                            + " phải <= 0: số dư khởi tạo 0 phải hợp lệ"));
        }
        if (max != null && max.compareTo(BigDecimal.ZERO) < 0) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "maxBalance của trường " + name
                            + " phải >= 0: số dư khởi tạo 0 phải hợp lệ"));
        }
        if (min != null && max != null && min.compareTo(max) > 0) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Trường " + name + " có minBalance lớn hơn maxBalance"));
        }
        if (movement.reversalGuard() != null
                && !"enforce".equals(movement.reversalGuard())
                && !"enforceWithOverride".equals(
                        movement.reversalGuard())) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "reversalGuard của trường " + name
                            + " chỉ nhận enforce/enforceWithOverride"));
        }
        if (movement.guard() != null && !movement.guard().isBlank()) {
            checkBooleanExpression(definition, dictionary, field,
                    "guard số dư", movement.guard(), issues);
            checkGuardScope(definition, field, movement.guard(), issues);
        }
    }

    private void validateRollupDef(RecordTypeDefinition definition,
                                   DataDictionaryDefinition dictionary,
                                   FieldDef field,
                                   List<DefinitionIssue> issues) {
        FieldDef.RollupDef rollup = field.rollup();
        String name = field.name();
        String kind = rollup.sourceKind();
        if (!"inverseReference".equals(kind)
                && !"childCollection".equals(kind)
                && !"relation".equals(kind)) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Rollup " + name + " có sourceKind không hỗ trợ: "
                            + kind + " (inverseReference/childCollection/"
                            + "relation, một cấp quan hệ)"));
            return;
        }
        if (rollup.sourceTypeKey() == null
                || rollup.sourceTypeKey().isBlank()) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Rollup " + name + " phải khai sourceTypeKey"));
            return;
        }
        String function = rollup.effectiveFunction();
        if (!Set.of("count", "sum", "avg", "min", "max")
                .contains(function)) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Rollup " + name + " có hàm không hỗ trợ: " + function
                            + " (count/sum/avg/min/max)"));
        }
        if (!"count".equals(function)
                && (rollup.sourceField() == null
                        || rollup.sourceField().isBlank())) {
            issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                    "Rollup " + name + " hàm " + function
                            + " phải khai sourceField"));
        }
        switch (kind) {
            case "inverseReference" -> {
                if (rollup.referenceField() == null
                        || rollup.referenceField().isBlank()) {
                    issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                            "Rollup " + name
                                    + " nguồn inverseReference phải khai "
                                    + "referenceField của bản ghi nguồn"));
                }
            }
            case "childCollection" -> {
                FieldDef child = definition.field(rollup.childField());
                if (child == null
                        || child.effectiveKind()
                                != FieldKind.CHILD_COLLECTION
                        || child.child() == null
                        || !rollup.sourceTypeKey().equals(
                                child.child().childTypeKey())) {
                    issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                            "Rollup " + name
                                    + " nguồn childCollection phải trỏ tập "
                                    + "dòng con " + rollup.childField()
                                    + " của chính loại này với loại con "
                                    + rollup.sourceTypeKey()));
                }
            }
            case "relation" -> {
                FieldDef relation = definition.field(rollup.relationKey());
                if (relation == null
                        || relation.effectiveKind() != FieldKind.RELATION) {
                    issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                            "Rollup " + name
                                    + " nguồn relation phải trỏ trường quan "
                                    + "hệ " + rollup.relationKey()
                                    + " của chính loại này"));
                }
            }
            default -> {
            }
        }
        Optional<RecordTypeDefinition> source = requireTargetExists(
                definition, field, rollup.sourceTypeKey(), issues);
        if (source.isPresent()) {
            validateRollupSourceField(field, source.get(), issues);
        }
        if (rollup.filter() != null && !rollup.filter().isBlank()) {
            if (rollup.filter().contains("$now")) {
                issues.add(error(name, ErrorCodes.DEFINITION_INVALID,
                        "Filter rollup " + name
                                + " không dùng $now: đóng góp không tự đổi "
                                + "theo đồng hồ, vật chất hoá trạng thái "
                                + "rồi lọc trên trạng thái"));
            }
            // Filter kiểm theo schema loại nguồn; chưa tra được nguồn
            // thì parse vẫn phải sạch, type-check hoãn có cảnh báo.
            RecordTypeDefinition schemaDef = source.orElse(definition);
            checkBooleanExpression(schemaDef, dictionary, field,
                    "filter rollup", rollup.filter(), issues);
            if (source.isPresent()) {
                for (List<String> path : filterFieldRefs(rollup.filter())) {
                    FieldDef sourceField = source.get().field(path.get(0));
                    if (sourceField != null
                            && (sourceField.hasMovement()
                                    || sourceField.hasRollup())) {
                        issues.add(error(name,
                                ErrorCodes.DEFINITION_INVALID,
                                "Filter rollup " + name + " đọc trường "
                                        + path.get(0)
                                        + " là biến động/rollup của nguồn: "
                                        + "cascade duy trì không hỗ trợ ở "
                                        + "GĐ3"));
                    }
                }
            }
        }
    }

    private void validateRollupSourceField(
            FieldDef field, RecordTypeDefinition source,
            List<DefinitionIssue> issues) {
        FieldDef.RollupDef rollup = field.rollup();
        if ("inverseReference".equals(rollup.sourceKind())
                && rollup.referenceField() != null) {
            FieldDef reference = source.field(rollup.referenceField());
            if (reference == null
                    || reference.effectiveKind() != FieldKind.REFERENCE) {
                issues.add(error(field.name(),
                        ErrorCodes.DEFINITION_INVALID,
                        "Rollup " + field.name() + ": trường "
                                + rollup.referenceField() + " của loại "
                                + rollup.sourceTypeKey()
                                + " không phải reference trỏ về cha"));
            }
        }
        if (rollup.sourceField() == null
                || "count".equals(rollup.effectiveFunction())) {
            return;
        }
        FieldDef sourceField = source.field(rollup.sourceField());
        if (sourceField == null) {
            issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                    "Rollup " + field.name() + ": loại nguồn "
                            + rollup.sourceTypeKey() + " không có trường "
                            + rollup.sourceField()));
            return;
        }
        if (sourceField.hasMovement() || sourceField.hasRollup()) {
            issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                    "Rollup " + field.name() + " không tổng hợp trên trường "
                            + rollup.sourceField()
                            + " là biến động/rollup của nguồn (một cấp, "
                            + "không cascade ở GĐ3)"));
        }
    }

    private List<List<String>> filterFieldRefs(String filter) {
        ExpressionAst ast = tryParse(
                com.example.spike.expression.api.ExpressionSource.of(
                        filter, 2));
        if (ast == null) {
            return List.of();
        }
        List<List<String>> refs = new ArrayList<>(fieldRefs(ast));
        collectSourceRefs(ast, refs);
        return refs;
    }

    private void collectSourceRefs(ExpressionAst ast,
                                   List<List<String>> refs) {
        if (ast == null) {
            return;
        }
        switch (ast) {
            case ExpressionAst.ContextRef ref -> {
                if ("$source".equals(ref.name()) && ref.path() != null
                        && !ref.path().isEmpty()) {
                    refs.add(ref.path());
                }
            }
            case ExpressionAst.Unary unary ->
                    collectSourceRefs(unary.operand(), refs);
            case ExpressionAst.Binary binary -> {
                collectSourceRefs(binary.left(), refs);
                collectSourceRefs(binary.right(), refs);
            }
            case ExpressionAst.Conditional conditional -> {
                collectSourceRefs(conditional.condition(), refs);
                collectSourceRefs(conditional.whenTrue(), refs);
                collectSourceRefs(conditional.whenFalse(), refs);
            }
            case ExpressionAst.Call call -> {
                if (call.args() != null) {
                    call.args().forEach(
                            arg -> collectSourceRefs(arg, refs));
                }
            }
            default -> {
            }
        }
    }

    /**
     * Phạm vi guard số dư (QA F4): guard chỉ đọc trường scalar của
     * chính đích đã khoá ({@code $target.*}/{@code $record.*}/trường
     * trần một đoạn) + {@code $balanceBefore/$balanceAfter/$delta}.
     * Traversal qua reference ({@code $target.customer.creditLimit})
     * đọc bản ghi ngoài tập tiền-khoá — hạn mức đổi giữa chừng làm
     * guard đúng trên dữ liệu cũ; tổng hợp trên tập con không khoá
     * và {@code $input} (rỗng ở tầng store) cùng lớp. Cấm tại
     * publish thay vì để runtime fail-closed khó hiểu hoặc qua im
     * lặng trên tập rỗng.
     */
    private void checkGuardScope(RecordTypeDefinition definition,
                                 FieldDef field, String guard,
                                 List<DefinitionIssue> issues) {
        ExpressionAst ast = tryParse(
                com.example.spike.expression.api.ExpressionSource.of(
                        guard, 2));
        if (ast == null) {
            return;
        }
        List<String> violations = new ArrayList<>();
        collectGuardViolations(ast, violations);
        for (String violation : violations) {
            issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                    "Guard số dư trường " + field.name() + " đọc "
                            + violation + " ngoài đích đã khoá: guard"
                            + " chỉ thấy trường của đích +"
                            + " $balanceBefore/$balanceAfter/$delta;"
                            + " đưa giá trị cần kiểm về trường của đích"
                            + " hoặc biên cứng min/maxBalance"));
        }
    }

    private void collectGuardViolations(ExpressionAst ast,
                                        List<String> violations) {
        if (ast == null) {
            return;
        }
        switch (ast) {
            case ExpressionAst.FieldRef ref -> {
                if (ref.path() != null && ref.path().size() > 1) {
                    violations.add(String.join(".", ref.path()));
                }
            }
            case ExpressionAst.ContextRef ref -> {
                if ("$input".equals(ref.name())) {
                    violations.add("$input");
                } else if (("$target".equals(ref.name())
                        || "$record".equals(ref.name()))
                        && ref.path() != null && ref.path().size() > 1) {
                    violations.add(ref.name() + "."
                            + String.join(".", ref.path()));
                }
            }
            case ExpressionAst.Aggregate aggregate ->
                    violations.add("tổng hợp " + aggregate.function()
                            + "(" + aggregate.collection() + ")");
            case ExpressionAst.Unary unary ->
                    collectGuardViolations(unary.operand(), violations);
            case ExpressionAst.Binary binary -> {
                collectGuardViolations(binary.left(), violations);
                collectGuardViolations(binary.right(), violations);
            }
            case ExpressionAst.Conditional conditional -> {
                collectGuardViolations(conditional.condition(),
                        violations);
                collectGuardViolations(conditional.whenTrue(),
                        violations);
                collectGuardViolations(conditional.whenFalse(),
                        violations);
            }
            case ExpressionAst.Call call -> {
                if (call.args() != null) {
                    call.args().forEach(arg ->
                            collectGuardViolations(arg, violations));
                }
            }
            default -> {
            }
        }
    }

    /** Guard/filter phải parse + type-check ra BOOLEAN, fail-closed. */
    private void checkBooleanExpression(RecordTypeDefinition schemaDef,
                                        DataDictionaryDefinition dictionary,
                                        FieldDef field, String label,
                                        String expression,
                                        List<DefinitionIssue> issues) {
        if (parser == null || typeChecker == null) {
            issues.add(error(field.name(), ErrorCodes.EXPRESSION_TYPE_ERROR,
                    label + " của trường " + field.name()
                            + " chưa type-check được vì máy biểu thức chưa "
                            + "sẵn sàng: không publish chưa kiểm chứng"));
            return;
        }
        try {
            ExpressionAst ast = parser.parse(expression);
            ExprType actual = typeChecker.check(ast,
                    new RecordSchemaView(schemaDef, dictionary,
                            key -> lookupTarget(schemaDef, key), true));
            if (actual != ExprType.BOOLEAN) {
                issues.add(error(field.name(),
                        ErrorCodes.EXPRESSION_TYPE_ERROR,
                        label + " của trường " + field.name()
                                + " cho kiểu " + actual
                                + " nhưng cần BOOLEAN chứng minh được"));
            }
        } catch (ExpressionException e) {
            issues.add(error(field.name(), ErrorCodes.EXPRESSION_TYPE_ERROR,
                    label + " của trường " + field.name()
                            + " không hợp lệ: " + e.getMessage()));
        }
    }

    private void validateBudgets(RecordTypeDefinition definition,
                                 DataDictionaryDefinition dictionary,
                                 List<DefinitionIssue> issues) {
        long indexedNonPromoted = definition.safeFields().stream()
                .filter(f -> f != null && f.indexed() && !f.promoted())
                .count();
        if (indexedNonPromoted > MAX_INDEXED_NON_PROMOTED) {
            issues.add(error(null, ErrorCodes.INDEX_BUDGET_EXCEEDED,
                    "Có " + indexedNonPromoted
                            + " trường indexed không promotion, trần là "
                            + MAX_INDEXED_NON_PROMOTED
                            + ": bỏ indexed hoặc chuyển sang aggregatable/unique (promotion)"));
        }
        long movementFields = definition.safeFields().stream()
                .filter(f -> f != null && f.hasMovement()).count();
        if (movementFields > 8) {
            issues.add(error(null, ErrorCodes.FIELD_LIMIT_EXCEEDED,
                    "Có " + movementFields
                            + " trường biến động, trần là 8 trường/loại"));
        }
        long rollupFields = definition.safeFields().stream()
                .filter(f -> f != null && f.hasRollup()).count();
        if (rollupFields > 8) {
            issues.add(error(null, ErrorCodes.FIELD_LIMIT_EXCEEDED,
                    "Có " + rollupFields
                            + " trường rollup, trần là 8 trường/loại"));
        }
        long searchable = definition.safeFields().stream()
                .filter(f -> f != null && f.searchable())
                .count();
        if (searchable > MAX_SEARCHABLE) {
            issues.add(error(null, ErrorCodes.INDEX_BUDGET_EXCEEDED,
                    "Có " + searchable + " trường searchable, trần là "
                            + MAX_SEARCHABLE
                            + " (chỉ mục trigram là chỉ mục đắt nhất khi ghi)"));
        }
        Map<FieldTypes.SlotKind, List<String>> slots = new EnumMap<>(FieldTypes.SlotKind.class);
        for (FieldDef field : definition.safeFields()) {
            if (field == null || !field.promoted()) {
                continue;
            }
            FieldTypes.SlotKind slot = FieldTypes.slotKind(field, dictionary);
            if (slot == null) {
                issues.add(error(field.name(), ErrorCodes.PROMOTION_SLOT_EXCEEDED,
                        "Trường " + field.name()
                                + " khai aggregatable/unique nhưng kiểu không promotion lên slot được"));
            } else {
                slots.computeIfAbsent(slot, k -> new ArrayList<>()).add(field.name());
            }
        }
        slots.forEach((slot, names) -> {
            int limit = FieldTypes.slotLimit(slot);
            if (names.size() > limit) {
                issues.add(error(null, ErrorCodes.PROMOTION_SLOT_EXCEEDED,
                        "Có " + names.size() + " trường promotion slot " + slot
                                + " (" + String.join(", ", names) + "), trần là " + limit
                                + ": bỏ aggregatable/unique ở trường ít dùng nhất"));
            }
        });
    }

    private void validateExpressions(RecordTypeDefinition definition,
                                     DataDictionaryDefinition dictionary,
                                     FieldDef field, FieldTypes.Category category,
                                     List<DefinitionIssue> issues) {
        checkExpression(definition, dictionary, field, "mặc định",
                field.defaultExpression(), FieldTypes.exprType(category), issues);
        checkExpression(definition, dictionary, field, "computed",
                field.computedExpression(), FieldTypes.exprType(category), issues);
        checkExpression(definition, dictionary, field, "requiredWhen",
                field.requiredWhen(), ExprType.BOOLEAN, issues);
        if (field.computed() && (field.unique() || field.indexed() || field.aggregatable())) {
            // Computed qua reference một cấp không vật chất hoá được nên
            // không index/unique/aggregatable (gd1-design.md §2, §3.3).
            ExpressionAst ast = tryParse(field.computedExpression());
            if (ast == null) {
                if (!field.computedExpression().legacy()) {
                    issues.add(error(field.name(), ErrorCodes.EXPRESSION_TYPE_ERROR,
                            "Chưa kiểm chứng được computed của trường " + field.name()
                                    + " có vật chất hoá được không nên chưa cho indexed/unique/aggregatable"));
                }
            } else if (referencesThroughReference(definition, ast)) {
                issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                        "Computed của trường " + field.name()
                                + " đi qua reference một cấp nên không khai indexed/unique/aggregatable được"));
            }
        }
    }

    private void checkExpression(RecordTypeDefinition definition,
                                 DataDictionaryDefinition dictionary,
                                 FieldDef field, String label,
                                 ExpressionSource expression, ExprType expected,
                                 List<DefinitionIssue> issues) {
        if (expression == null) {
            return;
        }
        if (expression.source() == null || expression.source().isBlank()) {
            issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                    "Biểu thức " + label + " của trường " + field.name() + " đang trống"));
            return;
        }
        if (expression.semanticsVersion() != 1 && expression.semanticsVersion() != 2) {
            issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                    "Biểu thức " + label + " của trường " + field.name()
                            + " có phiên bản ngữ nghĩa không hỗ trợ: "
                            + expression.semanticsVersion()));
            return;
        }
        if (parser == null || typeChecker == null) {
            if (expression.legacy()) {
                issues.add(warning(field.name(), ErrorCodes.EXPRESSION_TYPE_ERROR,
                        "Biểu thức legacy " + label + " của trường " + field.name()
                                + " chưa type-check được (máy biểu thức chưa sẵn sàng)"));
            } else {
                issues.add(error(field.name(), ErrorCodes.EXPRESSION_TYPE_ERROR,
                        "Biểu thức " + label + " của trường " + field.name()
                                + " chưa type-check được vì máy biểu thức chưa sẵn sàng: "
                                + "không publish biểu thức mới chưa kiểm chứng"));
            }
            return;
        }
        ExpressionAst ast;
        try {
            ast = parser.parse(expression.source());
        } catch (ExpressionException e) {
            issues.add(expressionIssue(field, label, expression,
                    "không parse được: " + e.getMessage()));
            return;
        }
        if (referencesSelf(field, label, ast)) {
            issues.add(error(field.name(), ErrorCodes.DEFINITION_INVALID,
                    "Biểu thức " + label + " của trường " + field.name()
                            + " tham chiếu chính trường đó"));
            return;
        }
        ExprType actual;
        try {
            actual = typeChecker.check(ast,
                    new RecordSchemaView(definition, dictionary,
                            key -> lookupTarget(definition, key)));
        } catch (ExpressionException e) {
            issues.add(expressionIssue(field, label, expression,
                    "không type-check được: " + e.getMessage()));
            return;
        }
        if (actual == ExprType.NULL) {
            issues.add(warning(field.name(), ErrorCodes.EXPRESSION_TYPE_ERROR,
                    "Biểu thức " + label + " của trường " + field.name()
                            + " luôn cho null"));
        } else if (expected != ExprType.UNKNOWN && actual != ExprType.UNKNOWN
                && !typeMatches(expected, actual)) {
            issues.add(expressionIssue(field, label, expression,
                    "cho kiểu " + actual + " nhưng trường cần " + expected));
        }
    }

    private boolean typeMatches(ExprType expected, ExprType actual) {
        if (expected == actual) {
            return true;
        }
        // Enum và chuỗi dùng chung biểu diễn; ngày/giờ chấp nhận lẫn nhau
        // ở mức định nghĩa, evaluator chịu trách nhiệm giá trị cụ thể.
        return (expected == ExprType.ENUM && actual == ExprType.STRING)
                || (expected == ExprType.STRING && actual == ExprType.ENUM)
                || (expected == ExprType.DATE && actual == ExprType.DATETIME)
                || (expected == ExprType.DATETIME && actual == ExprType.DATE);
    }

    private DefinitionIssue expressionIssue(FieldDef field, String label,
                                            ExpressionSource expression, String problem) {
        String message = "Biểu thức " + label + " của trường " + field.name()
                + " " + problem;
        return expression.legacy()
                ? warning(field.name(), ErrorCodes.EXPRESSION_TYPE_ERROR,
                        message + " (legacy: cảnh báo, không chặn chạy)")
                : error(field.name(), ErrorCodes.EXPRESSION_TYPE_ERROR, message);
    }

    private ExpressionAst tryParse(ExpressionSource expression) {
        if (parser == null || expression == null || expression.source() == null) {
            return null;
        }
        try {
            return parser.parse(expression.source());
        } catch (ExpressionException e) {
            return null;
        }
    }

    private boolean referencesSelf(FieldDef field, String label, ExpressionAst ast) {
        // requiredWhen được phép đọc chính trường đó (vd kiểm giá trị hiện tại).
        if ("requiredWhen".equals(label)) {
            return false;
        }
        return fieldRefs(ast).stream()
                .anyMatch(path -> !path.isEmpty() && path.get(0).equals(field.name()));
    }

    private boolean referencesThroughReference(RecordTypeDefinition definition,
                                               ExpressionAst ast) {
        for (List<String> path : fieldRefs(ast)) {
            if (path.size() > 1) {
                FieldDef first = definition.field(path.get(0));
                if (first != null && first.effectiveKind() == FieldKind.REFERENCE) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Chu trình computed A → B → A không tính được theo thứ tự nào. */
    private void validateComputedCycles(RecordTypeDefinition definition,
                                        List<DefinitionIssue> issues) {
        Map<String, Set<String>> graph = new HashMap<>();
        for (FieldDef field : definition.safeFields()) {
            if (field == null || !field.computed()) {
                continue;
            }
            ExpressionAst ast = tryParse(field.computedExpression());
            if (ast == null) {
                continue;
            }
            Set<String> deps = new HashSet<>();
            for (List<String> path : fieldRefs(ast)) {
                if (path.size() == 1) {
                    FieldDef dep = definition.field(path.get(0));
                    if (dep != null && dep.computed()
                            && !path.get(0).equals(field.name())) {
                        deps.add(path.get(0));
                    }
                }
            }
            graph.put(field.name(), deps);
        }
        Set<String> visiting = new HashSet<>();
        Set<String> done = new HashSet<>();
        for (String node : graph.keySet()) {
            if (hasCycle(node, graph, visiting, done)) {
                issues.add(error(node, ErrorCodes.DEFINITION_INVALID,
                        "Biểu thức computed của trường " + node
                                + " tạo chu trình phụ thuộc với trường computed khác"));
                return;
            }
        }
    }

    private boolean hasCycle(String node, Map<String, Set<String>> graph,
                             Set<String> visiting, Set<String> done) {
        if (done.contains(node)) {
            return false;
        }
        if (!visiting.add(node)) {
            return true;
        }
        for (String dep : graph.getOrDefault(node, Set.of())) {
            if (hasCycle(dep, graph, visiting, done)) {
                return true;
            }
        }
        visiting.remove(node);
        done.add(node);
        return false;
    }

    /** Mọi đường tham chiếu trường trong AST, gồm trong tổng hợp/lọc. */
    static List<List<String>> fieldRefs(ExpressionAst ast) {
        List<List<String>> refs = new ArrayList<>();
        collectRefs(ast, refs);
        return refs;
    }

    private static void collectRefs(ExpressionAst ast, List<List<String>> refs) {
        if (ast == null) {
            return;
        }
        switch (ast) {
            case ExpressionAst.FieldRef ref -> refs.add(
                    ref.path() == null ? List.of() : ref.path());
            case ExpressionAst.ContextRef ref -> {
                if ("record".equals(ref.name()) || "$record".equals(ref.name())) {
                    refs.add(ref.path() == null ? List.of() : ref.path());
                }
            }
            case ExpressionAst.Unary unary -> collectRefs(unary.operand(), refs);
            case ExpressionAst.Binary binary -> {
                collectRefs(binary.left(), refs);
                collectRefs(binary.right(), refs);
            }
            case ExpressionAst.Conditional conditional -> {
                collectRefs(conditional.condition(), refs);
                collectRefs(conditional.whenTrue(), refs);
                collectRefs(conditional.whenFalse(), refs);
            }
            case ExpressionAst.Call call -> {
                if (call.args() != null) {
                    call.args().forEach(arg -> collectRefs(arg, refs));
                }
            }
            case ExpressionAst.Aggregate ignored -> {
                // Trong tổng hợp, tham chiếu là trường của phần tử dòng
                // con, không phải trường cấp một của loại này: không thu
                // thập để tránh báo tự tham chiếu/chu trình sai.
            }
            case ExpressionAst.Literal ignored -> {
            }
        }
    }

    private static DefinitionIssue error(String field, String code, String message) {
        return new DefinitionIssue(DefinitionIssue.Severity.ERROR, field, code, message);
    }

    private static DefinitionIssue warning(String field, String code, String message) {
        return new DefinitionIssue(DefinitionIssue.Severity.WARNING, field, code, message);
    }
}
