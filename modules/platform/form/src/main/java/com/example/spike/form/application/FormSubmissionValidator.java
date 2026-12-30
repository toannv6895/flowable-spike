package com.example.spike.form.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.form.api.ComponentTypes;
import com.example.spike.form.api.FormFields;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.domain.ValidationActionTypes;
import com.example.spike.form.api.ValidationProblem;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

/**
 * Server-side submission validation against a form definition: outcome must
 * exist, visible fields honour {@code required}/{@code requiredWhen} and basic
 * type checks (number/boolean/date/string/array), hidden fields
 * ({@code visibleWhen} false) are neither required nor kept in the cleaned
 * variables, and unknown variables are dropped. Display components
 * (heading/label/divider/image/badge/progress/alert/actionButton/chart/
 * validationPanel, the list/viewer/layout types taskList/processList/
 * caseList/documentGallery/pdfViewer/queryTable/blankSpace/textDisplay/
 * textList/iframe/masterDetail and the action/table types button/link/
 * list/createInstanceButton/userEventListenerButton/expressionButton/
 * serviceButton/dataObjectTable/serviceModelTable/attachmentList/
 * imageGallery) submit nothing; masterDetail detail
 * children are display templates and never enter the payload either.
 * {@code groupOfPeople} binds an array of non-blank <b>group-id</b> strings
 * (the renderer picks groups, not users);
 * {@code person}/{@code dataObjectSelect}/{@code serviceModelSelect} bind
 * a single non-blank string (user id / selected record value),
 * {@code userPicker} a non-blank string or an array of them, honouring
 * {@code required}/{@code ignored}/{@code disabled} like every binding.
 * Choice components (select/radio/checkboxGroup/multiSelect) with static
 * options only accept values from those options. Picker/record existence
 * (W2-FORMPAGE-RUNTIME1-EXIST) is checked server-side through
 * {@link PickerExistenceLookup} in the caller's tenant: person/userPicker/
 * groupOfPeople values must be existing users/groups (assignmentTarget
 * keys must exist in the assignment options), dataObjectSelect/
 * serviceModelSelect and dynamic-datasource choice values must belong to
 * the datasource items. A value from another tenant is reported exactly
 * like a missing one ({@code pickerValueNotFound}); a value whose source
 * cannot be verified (external datasource unreachable, no lookup wired)
 * fails closed ({@code pickerValueUnverifiable}) instead of being
 * accepted on trust. Disabled fields keep their prefilled value without
 * an existence check (the user cannot edit it), as does an
 * {@code ignoreValidation} outcome. A {@code hidden} component's value always
 * comes from its {@code defaultValue} (the client value is discarded);
 * any other component submitted without a value gets its
 * {@code defaultValue} applied server-side ({{expr}} templates resolved),
 * including fields inside subform rows. A formKey-referenced subform has
 * no nested schema to validate against, so a submitted value for it is
 * rejected instead of being stored as raw JSON.
 * Container children
 * (panel/tabs/wizard/accordion/modal) bind flat. {@code ignored} components
 * are neither required nor kept (not in the payload, not stored);
 * {@code disabled} / {@code enabledWhen} false components are never
 * required but a submitted value is kept (type-checked). {@code richText}
 * HTML is sanitized server-side on every submit. An outcome with
 * {@code ignoreValidation} skips required/type checks (hidden/ignored/
 * unknown variables are still dropped, richText is still sanitized).
 * Numeric/boolean strings are coerced.
 *
 * <p>Configured {@code validations[]} rules (pattern/min/max/minLength/
 * maxLength/email/url/custom) are enforced here on the coerced value, with
 * the rule's custom {@code message} when present; empty values skip the
 * rules ({@code required} governs emptiness) and pattern matching is a
 * full match with the input capped at
 * {@link ValidationActionTypes#MAX_PATTERN_INPUT_LENGTH} characters.
 * {@code computed} components are always recomputed server-side with
 * {@link SafeExpressionEvaluator} and override whatever the client sent
 * (the client value is never trusted). Division by zero / a non-numeric
 * (e.g. empty) operand yields an empty result, matching the frontend,
 * instead of a 422 on a field the user cannot edit; any other computation
 * failure is a {@code computedFailed} problem (422), except under
 * {@code ignoreValidation}, where the variable is dropped instead.
 * {@code richText} whose sanitized HTML carries no text counts as empty
 * (required fails, otherwise stored as ""); {@code signature} must be a
 * PNG data URI within a size cap.
 */
@Component
public class FormSubmissionValidator {

    /**
     * @param attachmentFileIds fileIds referenced by file fields in the
     *        cleaned variables; the caller marks them submitted after a
     *        successful submission (DOC-06 newOnly delete policy)
     */
    public record Result(String outcome, boolean ignoreValidation,
                         ObjectNode variables, List<ValidationProblem> problems,
                         List<String> attachmentFileIds) {
    }

    /** Per-validate state threaded through the component walk. */
    private static final class State {
        private final AttachmentSubmissionValidator.Context attachmentContext;
        private final List<String> attachmentFileIds = new ArrayList<>();
        /** Biến đã lưu của lần nộp trước cùng scope (append-only/stamp). */
        private final JsonNode previousVariables;
        /** Ngữ nghĩa biểu thức của định nghĩa (1 cũ, 2 mặc định mới). */
        private final int semanticsVersion;

        private State(AttachmentSubmissionValidator.Context attachmentContext) {
            this(attachmentContext, null, 1);
        }

        private State(AttachmentSubmissionValidator.Context attachmentContext,
                      JsonNode previousVariables) {
            this(attachmentContext, previousVariables, 1);
        }

        private State(AttachmentSubmissionValidator.Context attachmentContext,
                      JsonNode previousVariables, int semanticsVersion) {
            this.attachmentContext = attachmentContext;
            this.previousVariables = previousVariables;
            this.semanticsVersion = semanticsVersion;
        }
    }

    private final ConditionEvaluator conditionEvaluator;
    private final RichTextSanitizer richTextSanitizer;
    private final AttachmentSubmissionValidator attachmentValidator;
    private final PickerExistenceLookup existenceLookup;
    private final SafeExpressionEvaluator safeExpressions = new SafeExpressionEvaluator();
    private final QueryBuilderValidator queryBuilderValidator =
            new QueryBuilderValidator();
    private final ElementConfigValidator elementConfigValidator =
            new ElementConfigValidator();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @org.springframework.beans.factory.annotation.Autowired
    public FormSubmissionValidator(ConditionEvaluator conditionEvaluator,
                                   RichTextSanitizer richTextSanitizer,
                                   AttachmentSubmissionValidator attachmentValidator,
                                   org.springframework.beans.factory.ObjectProvider<
                                           PickerExistenceLookup> existenceLookup) {
        this(conditionEvaluator, richTextSanitizer, attachmentValidator,
                existenceLookup == null ? null : existenceLookup.getIfAvailable());
    }

    public FormSubmissionValidator(ConditionEvaluator conditionEvaluator,
                                   RichTextSanitizer richTextSanitizer,
                                   AttachmentSubmissionValidator attachmentValidator,
                                   PickerExistenceLookup existenceLookup) {
        this.conditionEvaluator = conditionEvaluator;
        this.richTextSanitizer = richTextSanitizer;
        this.attachmentValidator = attachmentValidator;
        this.existenceLookup = existenceLookup;
    }

    /**
     * Without the content store: attachment count rules still apply.
     * Without an existence lookup picker/record values fail closed
     * ({@code pickerValueUnverifiable}) rather than passing on trust.
     */
    public FormSubmissionValidator(ConditionEvaluator conditionEvaluator,
                                   RichTextSanitizer richTextSanitizer) {
        this(conditionEvaluator, richTextSanitizer,
                new AttachmentSubmissionValidator(null),
                (PickerExistenceLookup) null);
    }

    /** With an existence lookup but without the content store. */
    public FormSubmissionValidator(ConditionEvaluator conditionEvaluator,
                                   RichTextSanitizer richTextSanitizer,
                                   PickerExistenceLookup existenceLookup) {
        this(conditionEvaluator, richTextSanitizer,
                new AttachmentSubmissionValidator(null), existenceLookup);
    }

    public Result validate(JsonNode definition, String outcome, JsonNode variablesNode) {
        return validate(definition, outcome, variablesNode, (String) null);
    }

    /** Actor feeds {@code flw.currentUser} conditions during validation. */
    public Result validate(JsonNode definition, String outcome, JsonNode variablesNode, String actor) {
        return validate(definition, outcome, variablesNode,
                new AttachmentSubmissionValidator.Context(
                        com.example.spike.form.api.FormDefaults.DEFAULT_TENANT,
                        actor, actor == null || actor.isBlank(), null, null));
    }

    /**
     * Full validation with the DOC-06 attachment context (tenant, actor,
     * submit scope) used to resolve submitted fileIds server-side.
     */
    public Result validate(JsonNode definition, String outcome, JsonNode variablesNode,
                           AttachmentSubmissionValidator.Context attachmentContext) {
        return validate(definition, outcome, variablesNode,
                attachmentContext, null);
    }

    /**
     * Như trên, kèm biến đã lưu của lần nộp trước cùng scope để
     * chatThread append-only và approvalChecklist giữ dấu người tích.
     * Không có bản đã lưu (nộp lần đầu/không scope) thì giá trị các
     * element này là dữ liệu form tự khai, chỉ đóng dấu actor hiện tại.
     */
    public Result validate(JsonNode definition, String outcome, JsonNode variablesNode,
                           AttachmentSubmissionValidator.Context attachmentContext,
                           JsonNode previousVariables) {
        String actor = attachmentContext == null ? null : attachmentContext.actor();
        List<ValidationProblem> problems = new ArrayList<>();
        JsonNode outcomeNode = findOutcome(definition, outcome, problems);
        boolean ignoreValidation = outcomeNode != null
                && outcomeNode.path(FormFields.IGNORE_VALIDATION).asBoolean(false);

        ObjectNode submitted;
        if (variablesNode == null || variablesNode.isNull()) {
            submitted = objectMapper.createObjectNode();
        } else if (variablesNode.isObject()) {
            submitted = (ObjectNode) variablesNode;
        } else {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_VARIABLES,
                    "variables must be a JSON object"));
            submitted = objectMapper.createObjectNode();
        }

        Map<String, Object> context = toContext(submitted);
        // Biến khai báo nhưng vắng mặt trong payload là null tường minh:
        // ngữ nghĩa v2 null lan truyền (computed trống) thay vì lỗi
        // trường không tồn tại, khớp scope phía frontend.
        collectDeclaredVariables(definition.get(FormFields.COMPONENTS))
                .forEach(variable -> context.putIfAbsent(variable, null));
        if (outcomeNode != null) {
            JsonNode visibleWhen = outcomeNode.get(FormFields.VISIBLE_WHEN);
            JsonNode enabledWhen = outcomeNode.get(FormFields.ENABLED_WHEN);
            boolean available = (visibleWhen == null || visibleWhen.isNull()
                    || conditionEvaluator.evaluate(visibleWhen, context, actor))
                    && (enabledWhen == null || enabledWhen.isNull()
                    || conditionEvaluator.evaluate(enabledWhen, context, actor));
            if (!available) {
                problems.add(ValidationProblem.of(ProblemIds.OUTCOME_NOT_AVAILABLE,
                        "Outcome " + outcome + " is not available for the submitted variables"));
            }
        }
        boolean ignorePayload = outcomeNode != null
                && outcomeNode.path(FormFields.IGNORE_PAYLOAD).asBoolean(false);
        ObjectNode cleaned = objectMapper.createObjectNode();
        State state = new State(attachmentContext, previousVariables,
                FormExpressions.semanticsVersion(definition));
        JsonNode components = definition.get(FormFields.COMPONENTS);
        if (components != null && components.isArray()) {
            cleanComponents(components, submitted, context, cleaned, problems, ignoreValidation,
                    false, "", actor, state, previousVariables);
        }
        return new Result(outcome, ignoreValidation,
                ignorePayload ? objectMapper.createObjectNode() : cleaned, problems,
                ignorePayload ? List.of() : List.copyOf(state.attachmentFileIds));
    }

    private JsonNode findOutcome(JsonNode definition, String outcome, List<ValidationProblem> problems) {
        if (outcome == null || outcome.isBlank()) {
            problems.add(ValidationProblem.of(ProblemIds.MISSING_OUTCOME, "outcome is required"));
            return null;
        }
        JsonNode outcomes = definition.get(FormFields.OUTCOMES);
        if (outcomes == null || !outcomes.isArray() || outcomes.isEmpty()) {
            // Finding form-page-qa-adversarial-4: a form with no outcomes
            // accepts no outcome at submit, instead of silently taking any.
            problems.add(ValidationProblem.of(ProblemIds.UNKNOWN_OUTCOME,
                    "Outcome " + outcome + " is not defined for this form"));
            return null;
        }
        for (JsonNode candidate : outcomes) {
            if (outcome.equals(text(candidate, FormFields.VALUE))) {
                return candidate;
            }
        }
        problems.add(ValidationProblem.of(ProblemIds.UNKNOWN_OUTCOME,
                "Outcome " + outcome + " is not defined for this form"));
        return null;
    }

    private void cleanComponents(JsonNode components, ObjectNode submitted, Map<String, Object> context,
                                 ObjectNode cleaned, List<ValidationProblem> problems,
                                 boolean ignoreValidation, boolean suppressRequired,
                                 String pathPrefix, String actor, State state,
                                 JsonNode previousScope) {
        for (JsonNode component : components) {
            String variable = text(component, FormFields.VARIABLE);
            String type = text(component, FormFields.TYPE);
            // Display components (incl. taskList/processList/caseList/
            // documentGallery/pdfViewer/queryTable/blankSpace/textDisplay/
            // textList/iframe/masterDetail) submit nothing: never
            // required, never kept as a variable. A display variable present
            // in the payload is dropped here like any unknown variable.
            if (ComponentTypes.isDisplay(type)) {
                continue;
            }
            // Ignored components never enter the payload or stored variables
            // and are never required; an ignored container drops its subtree.
            if (component.path(FormFields.IGNORED).asBoolean(false)) {
                continue;
            }
            boolean enabled = isEnabled(component, context, actor);
            // Containers bind nothing themselves; their children validate
            // flat against the same payload, honouring each child's own
            // visibleWhen/requiredWhen. A hidden container hides its whole
            // subtree; a disabled container suppresses required inside it.
            if (ComponentTypes.isContainer(type)) {
                if (ComponentTypes.SPLITTER.equals(type)
                        && !FormP0GridValidator.groupsAllow(component,
                                state.attachmentContext == null
                                        ? java.util.Set.of()
                                        : state.attachmentContext.groups(),
                                state.attachmentContext != null
                                        && state.attachmentContext.system())) {
                    continue;
                }
                if (ComponentTypes.WIZARD.equals(type)
                        && permissionDenied(component, state)) {
                    // Hidden by permissionGroups: required is suppressed,
                    // but a submitted child value is rejected fail-closed.
                    for (String childVariable : descendantVariables(component)) {
                        JsonNode childValue = submitted.get(childVariable);
                        if (childValue != null && !isEmptyValue(childValue)) {
                            problems.add(ValidationProblem.ofVariable(
                                    ProblemIds.COMPONENT_PERMISSION_DENIED,
                                    pathPrefix + childVariable,
                                    "Variable " + pathPrefix + childVariable
                                            + " is protected by permissionGroups"));
                        }
                    }
                    continue;
                }
                if (isVisible(component, context, actor)) {
                    cleanContainer(component, type, submitted, context, cleaned, problems,
                            ignoreValidation, suppressRequired || !enabled, pathPrefix, actor,
                            state, previousScope);
                }
                continue;
            }
            if (variable == null || type == null) {
                continue;
            }
            if (!isVisible(component, context, actor)) {
                continue;
            }
            if ((ComponentTypes.RICH_TEXT.equals(type)
                    || ComponentTypes.QUERY_BUILDER.equals(type))
                    && permissionDenied(component, state)) {
                JsonNode deniedValue = submitted.get(variable);
                if (deniedValue != null && !isEmptyValue(deniedValue)
                        && !(ComponentTypes.QUERY_BUILDER.equals(type)
                                && queryBuilderValidator.isEmptyAst(deniedValue))) {
                    problems.add(ValidationProblem.ofVariable(
                            ProblemIds.COMPONENT_PERMISSION_DENIED,
                            pathPrefix + variable,
                            "Variable " + pathPrefix + variable
                                    + " is protected by permissionGroups"));
                }
                continue;
            }
            JsonNode value = submitted.get(variable);
            boolean hiddenType = ComponentTypes.HIDDEN.equals(type);
            // Element P0 có permissionGroups: caller ngoài nhóm không
            // được nộp giá trị (fail-closed), required cũng không bắt.
            boolean elementPermitted = (!FormElementValidator.isElement(type)
                    && !FormP1WorkflowValidator.isInput(type)
                    && !FormP1SupplementValidator.isInput(type)
                    && !FormP1VizValidator.isChatThread(type))
                    || FormElementValidator.permissionAllowed(component,
                            caller(state).groups(), caller(state).system());
            if (!elementPermitted && !ignoreValidation
                    && !isEmptyValue(value)) {
                problems.add(ValidationProblem.ofVariable(
                        ProblemIds.COMPONENT_PERMISSION_DENIED,
                        pathPrefix + variable,
                        "Variable " + pathPrefix + variable
                                + " is protected by permissionGroups"));
                continue;
            }
            boolean required = !ignoreValidation && !suppressRequired && enabled
                    && elementPermitted
                    && !hiddenType && isRequired(component, context, actor);
            // Hidden values are definition-owned: the client value is
            // discarded and defaultValue (if any) is the stored value.
            // Any other field submitted without a value gets its
            // defaultValue applied server-side, so an API submit matches
            // what the UI (applyDefaultValues) would have sent. File
            // fields are excluded: their value is rebuilt from stored
            // file metadata by the attachment validator.
            if (hiddenType) {
                value = resolveDefaultValue(component, context, cleaned, actor, state);
                if (value == null) {
                    continue;
                }
            } else if ((value == null || value.isNull())
                    && !ComponentTypes.FILE.equals(type)
                    && text(component, FormFields.COMPUTED) == null) {
                JsonNode defaulted = resolveDefaultValue(component, context, cleaned, actor, state);
                if (defaulted != null) {
                    value = defaulted;
                }
            }
            String path = pathPrefix + variable;
            if (ComponentTypes.SUBFORM.equals(type)) {
                cleanSubform(component, value, context, cleaned, problems, ignoreValidation,
                        suppressRequired || !enabled, required, path, actor, state,
                        previousScope == null ? null
                                : previousScope.get(variable));
                continue;
            }
            String computed = text(component, FormFields.COMPUTED);
            if (computed != null && !computed.isBlank()) {
                // Computed: the server value always wins over the client's.
                JsonNode computedValue = computeValue(component, computed, context,
                        cleaned, path, problems, ignoreValidation, actor, state);
                if (computedValue == null) {
                    if (required && problems.stream().noneMatch(problem ->
                            ProblemIds.COMPUTED_FAILED.equals(problem.problemId())
                                    && path.equals(problem.variable()))) {
                        problems.add(ValidationProblem.ofVariable(ProblemIds.REQUIRED,
                                path, "Variable " + path + " is required"));
                    }
                    continue;
                }
                JsonNode coerced = ignoreValidation ? computedValue
                        : checkType(component, type, computedValue, path,
                                problems, actor, state,
                                previousScope == null ? null
                                        : previousScope.get(variable));
                if (coerced != null) {
                    storeValue(component, cleaned, variable, type, coerced,
                            required, path, problems);
                    if (!ignoreValidation) {
                        checkExistence(component, type, coerced, path, problems,
                                context, state, enabled && !suppressRequired);
                        applyValidationRules(component, coerced, context, path,
                                problems, actor, state);
                    }
                }
                continue;
            }
            if (ComponentTypes.FILE.equals(type)) {
                // DOC-06: attachment fields validate against the stored
                // files (count/extension/size/content model/access), and
                // the cleaned value is rebuilt from server metadata.
                var attachment = attachmentValidator.validate(component, value,
                        path, required, enabled && !suppressRequired,
                        ignoreValidation, state.attachmentContext, problems);
                state.attachmentFileIds.addAll(attachment.fileIds());
                if (attachment.value() != null) {
                    cleaned.set(variable, attachment.value());
                    if (!ignoreValidation) {
                        applyValidationRules(component, attachment.value(),
                                context, path, problems, actor, state);
                    }
                }
                continue;
            }
            // chatThread append-only: nộp rỗng không xoá được lịch sử
            // đã lưu cùng scope, bản đã lưu được giữ nguyên.
            if (FormP1VizValidator.isChatThread(type)
                    && isEmptyValue(value)
                    && previousScope != null
                    && previousScope.get(variable) != null
                    && previousScope.get(variable).isArray()
                    && !previousScope.get(variable).isEmpty()) {
                cleaned.set(variable,
                        previousScope.get(variable).deepCopy());
                continue;
            }
            if (isEmptyValue(value)
                    || (ComponentTypes.QUERY_BUILDER.equals(type)
                            && queryBuilderValidator.isEmptyAst(value))) {
                if (required) {
                    problems.add(ValidationProblem.ofVariable(ProblemIds.REQUIRED, path,
                            "Variable " + path + " is required"));
                } else if (ComponentTypes.QUERY_BUILDER.equals(type)
                        && value != null && value.isObject()) {
                    // Store the canonical empty AST, never adapter internals.
                    cleaned.set(variable, objectMapper.createObjectNode()
                            .put("combinator", "and")
                            .set("rules", objectMapper.createArrayNode()));
                }
                continue;
            }
            if ((ComponentTypes.CHECKBOX.equals(type) || ComponentTypes.SWITCH.equals(type))
                    && required && !isTrue(value)) {
                problems.add(ValidationProblem.ofVariable(ProblemIds.REQUIRED, path,
                        "Variable " + path + " must be checked"));
                continue;
            }
            // queryBuilder kiem AST ca khi ignoreValidation (fail-closed);
            // gridData/propertyGrid lam sach + quyen o FormP0GridValidator.
            JsonNode coerced = ComponentTypes.QUERY_BUILDER.equals(type)
                    ? queryBuilderValidator.validateValue(component, value, path,
                            problems)
                    : ignoreValidation ? value
                    : ComponentTypes.GRID_DATA.equals(type)
                            || ComponentTypes.PROPERTY_GRID.equals(type)
                            ? FormP0GridValidator.cleanSubmission(
                                    component, type, value, path,
                                    state.attachmentContext == null
                                            ? java.util.Set.of()
                                            : state.attachmentContext
                                                    .groups(),
                                    state.attachmentContext != null
                                            && state.attachmentContext
                                                    .system(),
                                    problems)
                            : checkType(component, type, value, path,
                                    problems, actor, state,
                                    previousScope == null ? null
                                            : previousScope.get(variable));
            if (coerced != null) {
                storeValue(component, cleaned, variable, type, coerced, required,
                        path, problems);
                if (!ignoreValidation) {
                    checkExistence(component, type, coerced, path, problems,
                            context, state, enabled && !suppressRequired);
                    applyValidationRules(component, coerced, context, path,
                            problems, actor, state);
                }
            }
        }
    }

    /**
     * permissionGroups gate for richText/queryBuilder/wizard: empty/absent
     * allows, system actors bypass, otherwise the caller must belong to one
     * declared group (groups plumbed through the submission context).
     */
    private boolean permissionDenied(JsonNode component, State state) {
        JsonNode groups = component.get(FormFields.PERMISSION_GROUPS);
        if (groups == null || !groups.isArray() || groups.isEmpty()) {
            return false;
        }
        var context = state.attachmentContext;
        if (context == null || context.system()) {
            return false;
        }
        for (JsonNode group : groups) {
            if (group != null && group.isString()
                    && context.groups().contains(group.asString())) {
                return false;
            }
        }
        return true;
    }

    /** Every variable bound in a container subtree (flat binding). */
    private List<String> descendantVariables(JsonNode component) {
        List<String> out = new ArrayList<>();
        collectVariables(component.get(FormFields.COMPONENTS), out);
        for (String field : List.of(FormFields.TABS, FormFields.STEPS,
                FormFields.SECTIONS)) {
            JsonNode groups = component.get(field);
            if (groups != null && groups.isArray()) {
                for (JsonNode group : groups) {
                    if (group != null && group.isObject()) {
                        collectVariables(group.get(FormFields.COMPONENTS), out);
                    }
                }
            }
        }
        return out;
    }

    private void collectVariables(JsonNode components, List<String> out) {
        if (components == null || !components.isArray()) {
            return;
        }
        for (JsonNode child : components) {
            if (child == null || !child.isObject()) {
                continue;
            }
            String variable = text(child, FormFields.VARIABLE);
            if (variable != null && !variable.isBlank()
                    && !ComponentTypes.isDisplay(text(child, FormFields.TYPE))) {
                out.add(variable);
            }
            out.addAll(descendantVariables(child));
        }
    }

    /**
     * Stores a cleaned value. richText HTML is sanitized on every submit,
     * ignoreValidation included; subform rows recurse through
     * cleanComponents (cleanSubform -&gt; cleanRow), so a richText nested in
     * a subform - at any depth, inside containers too - is sanitized row
     * by row exactly like a top-level one. Sanitized richText with no
     * text ("&lt;p&gt;&lt;/p&gt;", a stripped script) counts as empty:
     * required fails and the stored value is "".
     */
    private void storeValue(JsonNode component, ObjectNode cleaned, String variable,
                            String type, JsonNode value, boolean required,
                            String path, List<ValidationProblem> problems) {
        if (ComponentTypes.RICH_TEXT.equals(type) && value.isString()) {
            String sanitized = richTextSanitizer.sanitize(value.asString());
            int maxLength = elementConfigValidator.richTextMaxLength(component);
            if (maxLength > 0 && richTextPlainLength(sanitized) > maxLength) {
                problems.add(ValidationProblem.ofVariable(ProblemIds.TOO_LONG,
                        path, "Variable " + path + " exceeds " + maxLength
                                + " characters"));
                return;
            }
            if (!richTextHasText(sanitized)) {
                if (required) {
                    problems.add(ValidationProblem.ofVariable(ProblemIds.REQUIRED, path,
                            "Variable " + path + " is required"));
                }
                cleaned.set(variable, objectMapper.getNodeFactory().textNode(""));
                return;
            }
            cleaned.set(variable, objectMapper.getNodeFactory().textNode(sanitized));
            return;
        }
        cleaned.set(variable, value.deepCopy());
    }

    /** Plain-text length of sanitized HTML (richText maxLength cap). */
    private int richTextPlainLength(String html) {
        return html.replaceAll("<[^>]*>", "")
                .replace("&nbsp;", " ").replace("&#160;", " ")
                .replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"")
                .trim().length();
    }

    /** True when sanitized HTML carries visible text, not just markup. */
    private boolean richTextHasText(String html) {
        String text = html.replaceAll("<[^>]*>", " ")
                .replace("&nbsp;", " ")
                .replace("&#160;", " ");
        return !text.isBlank();
    }

    /**
     * The component's {@code defaultValue} resolved server-side, or null
     * when there is none (or its template cannot be evaluated, e.g.
     * division by zero - an empty default, consistent with computed).
     * A string that is exactly one {{expr}} template resolves to the
     * expression value (any JSON type); templates embedded in a longer
     * string are substituted as text; any other JSON literal is used
     * as-is. The context is the submitted variables overlaid with the
     * already-cleaned values, like computed.
     */
    private JsonNode resolveDefaultValue(JsonNode component, Map<String, Object> context,
                                         ObjectNode cleaned, String actor, State state) {
        JsonNode defaultValue = component.get(FormFields.DEFAULT_VALUE);
        if (defaultValue == null || defaultValue.isNull()) {
            return null;
        }
        if (!defaultValue.isString() || !defaultValue.asString().contains("{{")) {
            return defaultValue.deepCopy();
        }
        String template = defaultValue.asString();
        Map<String, Object> effective = new LinkedHashMap<>(context);
        cleaned.properties().forEach(entry ->
                effective.put(entry.getKey(), ConditionEvaluator.toJava(entry.getValue())));
        try {
            String trimmed = template.trim();
            if (trimmed.startsWith("{{") && trimmed.endsWith("}}")
                    && trimmed.indexOf("}}") == trimmed.length() - 2) {
                Object result = FormExpressions.evaluate(
                        trimmed.substring(2, trimmed.length() - 2), effective, actor,
                        state.semanticsVersion);
                return result == null ? null : objectMapper.valueToTree(result);
            }
            StringBuilder resolved = new StringBuilder();
            int from = 0;
            while (true) {
                int open = template.indexOf("{{", from);
                if (open < 0) {
                    resolved.append(template.substring(from));
                    break;
                }
                int close = template.indexOf("}}", open + 2);
                if (close < 0) {
                    return null;
                }
                resolved.append(template, from, open);
                Object result = FormExpressions.evaluate(
                        template.substring(open + 2, close), effective, actor,
                        state.semanticsVersion);
                resolved.append(result == null ? "" : String.valueOf(result));
                from = close + 2;
            }
            return objectMapper.getNodeFactory().textNode(resolved.toString());
        } catch (SafeExpressionEvaluator.ExpressionException e) {
            return null;
        }
    }

    private void cleanContainer(JsonNode component, String type, ObjectNode submitted,
                                Map<String, Object> context, ObjectNode cleaned,
                                List<ValidationProblem> problems, boolean ignoreValidation,
                                boolean suppressRequired, String pathPrefix, String actor,
                                State state, JsonNode previousScope) {
        if (ComponentTypes.PANEL.equals(type) || ComponentTypes.MODAL.equals(type)
                || ComponentTypes.SIDE_PANEL.equals(type)) {
            JsonNode nested = component.get(FormFields.COMPONENTS);
            if (nested != null && nested.isArray()) {
                cleanComponents(nested, submitted, context, cleaned, problems,
                        ignoreValidation, suppressRequired, pathPrefix, actor,
                        state, previousScope);
            }
            return;
        }
        String field = switch (type) {
            case ComponentTypes.WIZARD -> FormFields.STEPS;
            case ComponentTypes.ACCORDION, ComponentTypes.SPLITTER ->
                    FormFields.SECTIONS;
            default -> FormFields.TABS;
        };
        JsonNode groups = component.get(field);
        if (groups == null || !groups.isArray()) {
            return;
        }
        for (JsonNode group : groups) {
            if (group == null || !group.isObject() || !isVisible(group, context, actor)) {
                continue;
            }
            JsonNode nested = group.get(FormFields.COMPONENTS);
            if (nested != null && nested.isArray()) {
                cleanComponents(nested, submitted, context, cleaned, problems,
                        ignoreValidation, suppressRequired || !isEnabled(group, context, actor),
                        pathPrefix, actor, state, previousScope);
            }
        }
    }

    private void cleanSubform(JsonNode component, JsonNode value, Map<String, Object> context,
                              ObjectNode cleaned, List<ValidationProblem> problems,
                              boolean ignoreValidation, boolean suppressRequired,
                              boolean required, String path, String actor, State state,
                              JsonNode previousValue) {
        String variable = text(component, FormFields.VARIABLE);
        boolean repeat = component.path(FormFields.REPEAT).asBoolean(false);
        JsonNode nested = component.get(FormFields.COMPONENTS);
        if (isEmptyValue(value)) {
            if (required) {
                problems.add(ValidationProblem.ofVariable(ProblemIds.REQUIRED, path,
                        "Variable " + path + " is required"));
            }
            return;
        }
        if (nested == null || !nested.isArray() || nested.isEmpty()) {
            // Subform referencing another form by formKey (or with an empty
            // nested schema): there is no schema here to validate/sanitize
            // rows against, and this validator has no form registry to
            // resolve the reference, so the value is rejected instead of
            // being stored as raw, unvalidated JSON. Under
            // ignoreValidation it is dropped, never kept.
            if (!ignoreValidation) {
                problems.add(ValidationProblem.ofVariable(ProblemIds.INVALID_TYPE, path,
                        "Variable " + path + " belongs to a formKey-referenced subform "
                                + "and cannot be submitted as raw JSON"));
            }
            return;
        }
        if (repeat) {
            if (!value.isArray() && !value.isObject()) {
                if (!ignoreValidation) {
                    problems.add(ValidationProblem.ofVariable(ProblemIds.INVALID_TYPE, path,
                            "Variable " + path + " must be an array of rows"));
                } else {
                    cleaned.set(variable, value.deepCopy());
                }
                return;
            }
            ArrayNode rows = objectMapper.createArrayNode();
            List<JsonNode> rowNodes = new ArrayList<>();
            if (value.isArray()) {
                value.forEach(rowNodes::add);
            } else {
                rowNodes.add(value);
            }
            for (int i = 0; i < rowNodes.size(); i++) {
                JsonNode previousRow = previousValue != null
                        && previousValue.isArray()
                        && i < previousValue.size()
                        ? previousValue.get(i) : null;
                rows.add(cleanRow(nested, rowNodes.get(i), context, problems, ignoreValidation,
                        suppressRequired, path + "[" + i + "].", actor, state,
                        previousRow));
            }
            cleaned.set(variable, rows);
            if (!ignoreValidation) {
                applyValidationRules(component, rows, context, path, problems, actor, state);
            }
        } else {
            if (!value.isObject()) {
                if (!ignoreValidation) {
                    problems.add(ValidationProblem.ofVariable(ProblemIds.INVALID_TYPE, path,
                            "Variable " + path + " must be an object"));
                } else {
                    cleaned.set(variable, value.deepCopy());
                }
                return;
            }
            ObjectNode row = cleanRow(nested, value, context, problems, ignoreValidation,
                    suppressRequired, path + ".", actor, state,
                    previousValue != null && previousValue.isObject()
                            ? previousValue : null);
            cleaned.set(variable, row);
            if (!ignoreValidation) {
                applyValidationRules(component, row, context, path, problems, actor, state);
            }
        }
    }

    private ObjectNode cleanRow(JsonNode nested, JsonNode row, Map<String, Object> outerContext,
                                List<ValidationProblem> problems, boolean ignoreValidation,
                                boolean suppressRequired, String pathPrefix, String actor,
                                State state, JsonNode previousScope) {
        ObjectNode cleanedRow = objectMapper.createObjectNode();
        if (row == null || !row.isObject()) {
            if (!ignoreValidation) {
                problems.add(ValidationProblem.ofVariable(ProblemIds.INVALID_TYPE,
                        pathPrefix.replaceAll("\\.$", ""), "Subform row must be an object"));
            }
            return cleanedRow;
        }
        Map<String, Object> context = new LinkedHashMap<>(outerContext);
        context.putAll(toContext((ObjectNode) row));
        cleanComponents(nested, (ObjectNode) row, context, cleanedRow, problems, ignoreValidation,
                suppressRequired, pathPrefix, actor, state, previousScope);
        return cleanedRow;
    }


    /**
     * Recomputes a {@code computed} component server-side. The context is
     * the submitted variables overlaid with the already-cleaned values, so
     * a computed field sees fresh values of earlier computed fields (in
     * definition order) instead of stale client-sent ones. Returns the
     * computed JSON value, or null when the result is null/empty or the
     * computation failed (recorded as a computedFailed problem unless
     * ignoreValidation, where the variable is silently dropped).
     */
    private JsonNode computeValue(JsonNode component, String computed,
                                  Map<String, Object> context, ObjectNode cleaned,
                                  String path, List<ValidationProblem> problems,
                                  boolean ignoreValidation, String actor, State state) {
        Map<String, Object> effective = new LinkedHashMap<>(context);
        cleaned.properties().forEach(entry ->
                effective.put(entry.getKey(), ConditionEvaluator.toJava(entry.getValue())));
        Object result;
        try {
            result = FormExpressions.evaluate(computed, effective, actor,
                    state.semanticsVersion);
        } catch (SafeExpressionEvaluator.ExpressionException e) {
            // Division by zero / empty-or-non-numeric operand: the
            // frontend shows an empty result and lets the user submit;
            // the server agrees instead of 422-ing a disabled field.
            // (A garbage source value is still caught by that field's own
            // type check; a required computed then fails as required.)
            if (e.getMessage() != null
                    && (e.getMessage().startsWith("Division by zero")
                            || e.getMessage().contains("is not a number"))) {
                return null;
            }
            if (!ignoreValidation) {
                problems.add(ValidationProblem.ofVariable(ProblemIds.COMPUTED_FAILED,
                        path, "Variable " + path + " could not be computed: "
                                + e.getMessage()));
            }
            return null;
        }
        if (result == null || "".equals(result)) {
            return null;
        }
        return objectMapper.valueToTree(result);
    }

    /**
     * Enforces the component's configured {@code validations[]} rules on
     * the coerced value. The value stays in the cleaned variables when a
     * rule fails (the submission is rejected on the recorded problems);
     * the rule's custom message (vi first, then en) wins over the default
     * description. Definitions deployed before this contract have no
     * rules and are unaffected; malformed rules in stored definitions are
     * skipped defensively instead of failing the submit.
     */
    private void applyValidationRules(JsonNode component, JsonNode value,
                                      Map<String, Object> context, String path,
                                      List<ValidationProblem> problems, String actor,
                                      State state) {
        JsonNode rules = component.get(FormFields.VALIDATIONS);
        if (rules == null || !rules.isArray() || isEmptyValue(value)) {
            return;
        }
        for (JsonNode rule : rules) {
            if (rule == null || !rule.isObject()) {
                continue;
            }
            String type = text(rule, FormFields.TYPE);
            if (type == null) {
                continue;
            }
            String failure = ruleFailure(rule, type, value, component, context, actor, state);
            if (failure != null) {
                String message = customMessage(rule.get(FormFields.MESSAGE));
                problems.add(ValidationProblem.ofVariable(ruleProblemId(type), path,
                        message != null ? message
                                : "Variable " + path + " " + failure));
            }
        }
    }

    /** Failure description suffix, or null when the rule passes. */
    private String ruleFailure(JsonNode rule, String type, JsonNode value,
                               JsonNode component, Map<String, Object> context,
                               String actor, State state) {
        return switch (type) {
            case ValidationActionTypes.RULE_PATTERN -> patternFailure(rule, value);
            case ValidationActionTypes.RULE_MIN -> {
                Double threshold = ruleThreshold(rule);
                Double actual = numericValue(value);
                yield threshold == null ? null
                        : actual == null ? "must be a number"
                        : actual < threshold ? "must be at least " + trimNumber(threshold)
                        : null;
            }
            case ValidationActionTypes.RULE_MAX -> {
                Double threshold = ruleThreshold(rule);
                Double actual = numericValue(value);
                yield threshold == null ? null
                        : actual == null ? "must be a number"
                        : actual > threshold ? "must be at most " + trimNumber(threshold)
                        : null;
            }
            case ValidationActionTypes.RULE_MIN_LENGTH -> {
                Double threshold = ruleThreshold(rule);
                Integer length = lengthValue(value);
                yield threshold == null ? null
                        : length == null ? "must be a string or an array"
                        : length < threshold
                                ? "must be at least " + threshold.longValue() + " long"
                                : null;
            }
            case ValidationActionTypes.RULE_MAX_LENGTH -> {
                Double threshold = ruleThreshold(rule);
                Integer length = lengthValue(value);
                yield threshold == null ? null
                        : length == null ? "must be a string or an array"
                        : length > threshold
                                ? "must be at most " + threshold.longValue() + " long"
                                : null;
            }
            case ValidationActionTypes.RULE_EMAIL ->
                    isEmail(stringValue(value)) ? null : "must be a valid email address";
            case ValidationActionTypes.RULE_URL ->
                    isUrl(stringValue(value)) ? null : "must be a valid http/https URL";
            case ValidationActionTypes.RULE_CUSTOM ->
                    customFailure(rule, value, component, context, actor, state);
            default -> null; // unknown rule type in a stored definition: skip
        };
    }

    private String patternFailure(JsonNode rule, JsonNode value) {
        String pattern = text(rule, FormFields.PATTERN);
        if (pattern == null || pattern.isBlank()
                || ComponentContractValidator.patternError(pattern) != null) {
            return null; // malformed stored rule: deploy validation owns this
        }
        String actual = stringValue(value);
        if (actual == null) {
            return "must be a string";
        }
        if (actual.length() > ValidationActionTypes.MAX_PATTERN_INPUT_LENGTH) {
            return "exceeds " + ValidationActionTypes.MAX_PATTERN_INPUT_LENGTH
                    + " characters";
        }
        // Full match, like the HTML pattern attribute; anchor-free patterns
        // must still cover the whole value.
        return java.util.regex.Pattern.compile(pattern).matcher(actual).matches()
                ? null : "does not match pattern " + pattern;
    }

    private String customFailure(JsonNode rule, JsonNode value, JsonNode component,
                                 Map<String, Object> context, String actor, State state) {
        JsonNode condition = rule.get(FormFields.CONDITION);
        if (condition == null || condition.isNull()) {
            return null;
        }
        Map<String, Object> effective = new LinkedHashMap<>(context);
        Object javaValue = ConditionEvaluator.toJava(value);
        effective.put("value", javaValue);
        String variable = text(component, FormFields.VARIABLE);
        if (variable != null) {
            effective.put(variable, javaValue);
        }
        boolean ok;
        if (condition.isString()) {
            try {
                ok = SafeExpressionEvaluator.truthy(
                        FormExpressions.evaluate(condition.asString(), effective, actor,
                                state.semanticsVersion));
            } catch (SafeExpressionEvaluator.ExpressionException e) {
                return "could not be validated: " + e.getMessage();
            }
        } else if (condition.isObject()) {
            ok = conditionEvaluator.evaluate(condition, effective, actor);
        } else {
            return null;
        }
        return ok ? null : "does not satisfy the custom validation";
    }

    private String ruleProblemId(String type) {
        return switch (type) {
            case ValidationActionTypes.RULE_PATTERN -> ProblemIds.PATTERN_MISMATCH;
            case ValidationActionTypes.RULE_MIN -> ProblemIds.BELOW_MIN;
            case ValidationActionTypes.RULE_MAX -> ProblemIds.ABOVE_MAX;
            case ValidationActionTypes.RULE_MIN_LENGTH -> ProblemIds.TOO_SHORT;
            case ValidationActionTypes.RULE_MAX_LENGTH -> ProblemIds.TOO_LONG;
            case ValidationActionTypes.RULE_EMAIL -> ProblemIds.INVALID_EMAIL;
            case ValidationActionTypes.RULE_URL -> ProblemIds.INVALID_URL;
            default -> ProblemIds.CUSTOM_VALIDATION_FAILED;
        };
    }

    private Double ruleThreshold(JsonNode rule) {
        JsonNode value = rule.get(FormFields.VALUE);
        return value != null && value.isNumber() ? value.asDouble() : null;
    }

    private Double numericValue(JsonNode value) {
        if (value.isNumber()) {
            return value.asDouble();
        }
        if (value.isString()) {
            try {
                return new BigDecimal(value.asString().trim()).doubleValue();
            } catch (RuntimeException e) {
                return null;
            }
        }
        return null;
    }

    private Integer lengthValue(JsonNode value) {
        if (value.isString()) {
            return value.asString().length();
        }
        if (value.isArray()) {
            return value.size();
        }
        return null;
    }

    /** String form for pattern/email/url; scalars stringify, others null. */
    private String stringValue(JsonNode value) {
        if (value.isString()) {
            return value.asString();
        }
        if (value.isNumber() || value.isBoolean()) {
            return value.asString();
        }
        return null;
    }

    private boolean isEmail(String value) {
        return value != null && value.length() <= 254
                && value.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    }

    private boolean isUrl(String value) {
        if (value == null || value.length() > 2048) {
            return false;
        }
        try {
            java.net.URI uri = new java.net.URI(value.trim());
            String scheme = uri.getScheme();
            return ("http".equalsIgnoreCase(scheme)
                    || "https".equalsIgnoreCase(scheme))
                    && uri.getHost() != null;
        } catch (java.net.URISyntaxException e) {
            return false;
        }
    }

    /** Custom rule message: plain string, or LocalizedText vi-first. */
    private String customMessage(JsonNode message) {
        if (message == null || message.isNull()) {
            return null;
        }
        if (message.isString()) {
            return message.asString().isBlank() ? null : message.asString();
        }
        if (message.isObject()) {
            String vi = text(message, "vi");
            if (vi != null && !vi.isBlank()) {
                return vi;
            }
            String en = text(message, "en");
            return en == null || en.isBlank() ? null : en;
        }
        return null;
    }

    private String trimNumber(double value) {
        return value == Math.rint(value) && Double.isFinite(value)
                ? String.valueOf((long) value) : String.valueOf(value);
    }

    /** Returns the (possibly coerced) value, or null after recording a problem. */
    private JsonNode checkType(JsonNode component, String type, JsonNode value, String path,
                               List<ValidationProblem> problems, String actor,
                               State state, JsonNode previousValue) {
        if (FormP1WorkflowValidator.isInput(type)) {
            return FormP1WorkflowValidator.checkValue(
                    component, type, value, path, problems, actor,
                    caller(state).groups(), previousValue);
        }
        if (FormP1SupplementValidator.isInput(type)) {
            String error = FormP1SupplementValidator.checkValue(
                    component, type, value);
            if (error != null) {
                problems.add(ValidationProblem.ofVariable(
                        ProblemIds.INVALID_TYPE, path, error));
                return null;
            }
            return value;
        }
        if (FormP1VizValidator.isChatThread(type)) {
            return FormP1VizValidator.checkChatValue(
                    component, value, path, problems, actor, previousValue);
        }
        if (FormElementValidator.isElement(type)) {
            JsonNode elementValue = FormElementValidator.checkValue(
                    component, type, value, path, problems);
            if (elementValue == null) {
                return null;
            }
            if (!isWithinStaticOptions(component, type, elementValue)) {
                problems.add(ValidationProblem.ofVariable(
                        ProblemIds.INVALID_TYPE, path,
                        "Variable " + path
                                + " is not one of the configured options"));
                return null;
            }
            return elementValue;
        }
        if (ComponentTypes.SLIDER.equals(type)) {
            return checkSlider(component, value, path, problems);
        }
        if (ComponentTypes.QUERY_BUILDER.equals(type)) {
            return queryBuilderValidator.validateValue(component, value, path,
                    problems);
        }
        JsonNode result = switch (type) {
            case ComponentTypes.NUMBER -> coerceNumber(value);
            case ComponentTypes.CHECKBOX, ComponentTypes.SWITCH -> coerceBoolean(value);
            case ComponentTypes.DATE -> isValidDate(value) ? value : null;
            case ComponentTypes.TEXT, ComponentTypes.TEXTAREA, ComponentTypes.HIDDEN,
                    ComponentTypes.RICH_TEXT, ComponentTypes.PASSWORD ->
                    value.isString() ? value : null;
            case ComponentTypes.SIGNATURE ->
                    isValidSignature(value) ? value : null;
            case ComponentTypes.PERSON, ComponentTypes.DATA_OBJECT_SELECT,
                    ComponentTypes.SERVICE_MODEL_SELECT ->
                    isNonBlankString(value) ? value : null;
            case ComponentTypes.SELECT, ComponentTypes.RADIO ->
                    value.isString() || value.isNumber() || value.isBoolean() ? value : null;
            case ComponentTypes.CHECKBOX_GROUP, ComponentTypes.MULTI_SELECT ->
                    isScalarArray(value) && !hasDuplicates(value) ? value : null;
            case ComponentTypes.GROUP_OF_PEOPLE ->
                    isStringArray(value) && !hasDuplicates(value) ? value : null;
            case ComponentTypes.USER_PICKER ->
                    isNonBlankString(value)
                            || (isStringArray(value) && !hasDuplicates(value)) ? value : null;
            case ComponentTypes.FILE ->
                    value.isString() || value.isObject() || value.isArray() ? value : null;
            default -> value;
        };
        if (result == null) {
            problems.add(ValidationProblem.ofVariable(ProblemIds.INVALID_TYPE, path,
                    "Variable " + path + " has an invalid value for type " + type));
            return null;
        }
        if (!isWithinStaticOptions(component, type, result)) {
            problems.add(ValidationProblem.ofVariable(ProblemIds.INVALID_TYPE, path,
                    "Variable " + path + " is not one of the configured options"));
            return null;
        }
        return result;
    }

    private boolean isNonBlankString(JsonNode value) {
        return value.isString() && !value.asString().isBlank();
    }

    /** No duplicate entries in a multi-value binding (scalar equality). */
    private boolean hasDuplicates(JsonNode array) {
        for (int i = 0; i < array.size(); i++) {
            for (int j = i + 1; j < array.size(); j++) {
                if (scalarEquals(array.get(i), array.get(j))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Strict scalar equality, except numbers compare numerically. */
    private boolean scalarEquals(JsonNode first, JsonNode second) {
        if (first == null || second == null) {
            return first == second;
        }
        if (first.isNumber() && second.isNumber()) {
            return first.decimalValue().compareTo(second.decimalValue()) == 0;
        }
        return first.getNodeType() == second.getNodeType()
                && first.asString().equals(second.asString());
    }

    /** AssignmentTarget types whose picker options are directory keys. */
    private static final java.util.Set<String> ASSIGNMENT_KEY_TYPES =
            java.util.Set.of("user", "group", "role", "orgUnit", "position",
                    "caseRole");

    /**
     * Existence check for picker/record values (runtime-1 remainder):
     * person/userPicker/groupOfPeople must name existing users/groups (or
     * existing assignment-target keys) in the caller's tenant;
     * dataObjectSelect/serviceModelSelect and dynamic-datasource choice
     * values must belong to the datasource items. Static-option choice
     * values were already membership-checked in {@link #checkType}.
     * Skipped for disabled fields (prefilled value the user cannot edit);
     * the caller already skips {@code ignoreValidation}. Without a wired
     * lookup the value is unverifiable and fails closed. Problems never
     * echo the submitted value or another tenant.
     */
    private void checkExistence(JsonNode component, String type, JsonNode value,
                                String path, List<ValidationProblem> problems,
                                Map<String, Object> context, State state,
                                boolean enforce) {
        if (!enforce || value == null || isEmptyValue(value)) {
            return;
        }
        PickerExistenceLookup.Verdict verdict = switch (type) {
            case ComponentTypes.PERSON, ComponentTypes.USER_PICKER,
                    ComponentTypes.GROUP_OF_PEOPLE ->
                    pickerVerdict(component, type, value, state);
            case ComponentTypes.DATA_OBJECT_SELECT,
                    ComponentTypes.SERVICE_MODEL_SELECT ->
                    recordVerdict(component, List.of(value), context, state);
            case ComponentTypes.SELECT, ComponentTypes.RADIO,
                    ComponentTypes.CHECKBOX_GROUP, ComponentTypes.MULTI_SELECT,
                    ComponentTypes.LOOKUP, ComponentTypes.TAGBOX,
                    ComponentTypes.TREE_SELECT ->
                    staticOptionValues(component) != null
                            || FormElementValidator.staticTreeValues(component)
                                    != null
                            || (ComponentTypes.TAGBOX.equals(type)
                                    && component.path(FormElementValidator.TAGBOX)
                                            .path(FormElementValidator.ALLOW_CUSTOM)
                                            .asBoolean(false))
                            ? PickerExistenceLookup.Verdict.EXISTS
                            : recordVerdict(component, scalarValues(value),
                                    context, state);
            case ComponentTypes.GRID_DATA ->
                    gridDataVerdict(component, value, context, state);
            case ComponentTypes.CARD_LIST ->
                    staticOptionValues(component) != null
                            || component.path("cardList").path("items")
                                    .isArray()
                            && !component.path("cardList").path("items")
                                    .isEmpty()
                            ? PickerExistenceLookup.Verdict.EXISTS
                            : recordVerdict(component,
                                    scalarValues(value), context, state);
            default -> PickerExistenceLookup.Verdict.EXISTS;
        };
        if (verdict == PickerExistenceLookup.Verdict.NOT_FOUND) {
            problems.add(ValidationProblem.ofVariable(
                    ProblemIds.PICKER_VALUE_NOT_FOUND, path,
                    "Variable " + path
                            + " refers to a value that does not exist"));
        } else if (verdict == PickerExistenceLookup.Verdict.UNVERIFIABLE) {
            problems.add(ValidationProblem.ofVariable(
                    ProblemIds.PICKER_VALUE_UNVERIFIABLE, path,
                    "Variable " + path + " could not be verified"));
        }
    }

    private List<JsonNode> scalarValues(JsonNode value) {
        if (!value.isArray()) {
            return List.of(value);
        }
        List<JsonNode> values = new ArrayList<>();
        value.forEach(values::add);
        return values;
    }

    /**
     * gridData selection existence: the selected row key(s) must belong
     * to the query/datasource rows in the caller's tenant. A dataObject
     * query is checked through the same datasource items the picker
     * reads, keyed by gridData.rowKeyField; processVariables rows have
     * no stable key source to vouch against, so they fail closed only
     * when a definitionKey is absent... (see below).
     */
    private PickerExistenceLookup.Verdict gridDataVerdict(
            JsonNode component, JsonNode value,
            Map<String, Object> context, State state) {
        JsonNode query = component.get(FormFields.QUERY);
        if (query != null && query.isObject()) {
            String source = text(query, FormFields.SOURCE);
            if (!"dataObject".equals(source)) {
                // processVariables: rows are running instances already
                // tenant-scoped by the query endpoint; no key registry
                // exists to re-check against without re-running the
                // query, so accept the scalar shape checked earlier.
                return PickerExistenceLookup.Verdict.EXISTS;
            }
            String definitionKey = text(query, FormFields.DEFINITION_KEY);
            if (definitionKey == null || definitionKey.isBlank()) {
                return PickerExistenceLookup.Verdict.UNVERIFIABLE;
            }
            tools.jackson.databind.node.ObjectNode probe =
                    (tools.jackson.databind.node.ObjectNode)
                            component.deepCopy();
            tools.jackson.databind.node.ObjectNode datasource =
                    probe.putObject(FormFields.DATASOURCE);
            datasource.put(FormFields.TYPE, "dataObject");
            datasource.put(FormFields.DEFINITION_KEY, definitionKey);
            String rowKeyField = text(component.path("gridData"),
                    "rowKeyField");
            if (rowKeyField != null && !rowKeyField.isBlank()) {
                datasource.put(FormFields.VALUE_FIELD, rowKeyField);
                datasource.put(FormFields.LABEL_FIELD, rowKeyField);
            }
            return recordVerdict(probe, scalarValues(value), context, state);
        }
        return recordVerdict(component, scalarValues(value), context, state);
    }

    private PickerExistenceLookup.Verdict recordVerdict(JsonNode component,
            List<JsonNode> values, Map<String, Object> context, State state) {
        if (existenceLookup == null) {
            return PickerExistenceLookup.Verdict.UNVERIFIABLE;
        }
        return existenceLookup.recordValuesExist(caller(state), component,
                values, context);
    }

    private PickerExistenceLookup.Caller caller(State state) {
        var context = state.attachmentContext;
        return new PickerExistenceLookup.Caller(
                context == null ? null : context.tenantId(),
                context == null ? null : context.actor(),
                context == null ? java.util.Set.of() : context.groups(),
                context != null && context.system());
    }

    /**
     * Verdict for person/userPicker/groupOfPeople values, honouring the
     * renderer's value shapes: person binds a user id; groupOfPeople an
     * array of group ids; userPicker follows {@code pickerKind}
     * (user = user id, group = {@code group:<id>}, userGroup = either).
     * An assignmentTarget with a keyed type scopes the picker to
     * assignment options instead (value {@code group:<key>}, except
     * type=user and the multi-value groupOfPeople, which bind the bare
     * key); a configured {@code target.key} is the only offered value.
     */
    private PickerExistenceLookup.Verdict pickerVerdict(JsonNode component,
            String type, JsonNode value, State state) {
        List<String> values = new ArrayList<>();
        if (value.isArray()) {
            for (JsonNode element : value) {
                values.add(element.asString());
            }
        } else {
            values.add(value.asString());
        }
        JsonNode target = assignmentTarget(component);
        String targetType = target == null ? null : text(target, FormFields.TYPE);
        boolean multiple = ComponentTypes.GROUP_OF_PEOPLE.equals(type);
        PickerExistenceLookup.Verdict verdict =
                PickerExistenceLookup.Verdict.EXISTS;
        for (String submitted : values) {
            PickerExistenceLookup.Verdict one = targetType != null
                    && ASSIGNMENT_KEY_TYPES.contains(targetType)
                    ? assignmentVerdict(target, targetType, submitted,
                            multiple, state)
                    : identityVerdict(component, type, submitted, state);
            if (one == PickerExistenceLookup.Verdict.NOT_FOUND) {
                return one;
            }
            if (one == PickerExistenceLookup.Verdict.UNVERIFIABLE) {
                verdict = one;
            }
        }
        return verdict;
    }

    private PickerExistenceLookup.Verdict identityVerdict(JsonNode component,
            String type, String submitted, State state) {
        if (existenceLookup == null) {
            return PickerExistenceLookup.Verdict.UNVERIFIABLE;
        }
        var caller = caller(state);
        if (ComponentTypes.PERSON.equals(type)) {
            return submitted.startsWith("group:")
                    ? PickerExistenceLookup.Verdict.NOT_FOUND
                    : existenceLookup.userExists(caller, submitted);
        }
        if (ComponentTypes.GROUP_OF_PEOPLE.equals(type)) {
            return existenceLookup.groupExists(caller, submitted);
        }
        String kind = text(component, FormFields.PICKER_KIND);
        if (kind == null || kind.isBlank()) {
            kind = "userGroup";
        }
        return switch (kind) {
            case "user" -> submitted.startsWith("group:")
                    ? PickerExistenceLookup.Verdict.NOT_FOUND
                    : existenceLookup.userExists(caller, submitted);
            case "group" -> submitted.startsWith("group:")
                    ? existenceLookup.groupExists(caller,
                            submitted.substring("group:".length()))
                    : PickerExistenceLookup.Verdict.NOT_FOUND;
            case "userGroup" -> submitted.startsWith("group:")
                    ? existenceLookup.groupExists(caller,
                            submitted.substring("group:".length()))
                    : existenceLookup.userExists(caller, submitted);
            default -> PickerExistenceLookup.Verdict.UNVERIFIABLE;
        };
    }

    private PickerExistenceLookup.Verdict assignmentVerdict(JsonNode target,
            String targetType, String submitted, boolean multiple,
            State state) {
        String key = submitted;
        if (!"user".equals(targetType) && !multiple) {
            if (!submitted.startsWith("group:")) {
                return PickerExistenceLookup.Verdict.NOT_FOUND;
            }
            key = submitted.substring("group:".length());
        } else if (submitted.startsWith("group:")) {
            return PickerExistenceLookup.Verdict.NOT_FOUND;
        }
        String configuredKey = text(target, "key");
        if (configuredKey != null && !configuredKey.isBlank()) {
            if (!configuredKey.equals(key)) {
                return PickerExistenceLookup.Verdict.NOT_FOUND;
            }
            if ("caseRole".equals(targetType)) {
                // Case roles have no directory source; the definition's
                // configured key is the only offered value.
                return PickerExistenceLookup.Verdict.EXISTS;
            }
        } else if ("caseRole".equals(targetType)) {
            return PickerExistenceLookup.Verdict.UNVERIFIABLE;
        }
        if (existenceLookup == null) {
            return PickerExistenceLookup.Verdict.UNVERIFIABLE;
        }
        var caller = caller(state);
        // User/group keys may live in either the identity directory or
        // the canonical/org assignment options; either source vouches.
        if ("user".equals(targetType)) {
            var verdict = existenceLookup.userExists(caller, key);
            return verdict == PickerExistenceLookup.Verdict.EXISTS ? verdict
                    : existenceLookup.assignmentKeyExists(caller, targetType, key);
        }
        if ("group".equals(targetType)) {
            var verdict = existenceLookup.groupExists(caller, key);
            return verdict == PickerExistenceLookup.Verdict.EXISTS ? verdict
                    : existenceLookup.assignmentKeyExists(caller, targetType, key);
        }
        return existenceLookup.assignmentKeyExists(caller, targetType, key);
    }

    /** assignmentTarget as an object (JSON string or inline object). */
    private JsonNode assignmentTarget(JsonNode component) {
        JsonNode raw = component.get(FormFields.ASSIGNMENT_TARGET);
        if (raw == null || raw.isNull()) {
            return null;
        }
        if (raw.isObject()) {
            return raw;
        }
        if (raw.isString() && !raw.asString().isBlank()) {
            try {
                JsonNode parsed = objectMapper.readTree(raw.asString());
                return parsed != null && parsed.isObject() ? parsed : null;
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    /**
     * Static-option membership for choice components: when the component
     * carries static options (top-level {@code options[]} or a
     * {@code {type:"static", options[]}} datasource), every submitted
     * value must be one of them. Dynamic-datasource values are
     * existence-checked against the datasource items in
     * {@link #checkExistence}.
     */
    private boolean isWithinStaticOptions(JsonNode component, String type, JsonNode value) {
        boolean choice = ComponentTypes.SELECT.equals(type)
                || ComponentTypes.RADIO.equals(type)
                || ComponentTypes.CHECKBOX_GROUP.equals(type)
                || ComponentTypes.MULTI_SELECT.equals(type)
                || ComponentTypes.LOOKUP.equals(type)
                || (ComponentTypes.TAGBOX.equals(type)
                        && !component.path(FormElementValidator.TAGBOX)
                                .path(FormElementValidator.ALLOW_CUSTOM)
                                .asBoolean(false));
        if (!choice) {
            return true;
        }
        List<JsonNode> optionValues = staticOptionValues(component);
        if (optionValues == null) {
            return true;
        }
        if (value.isArray()) {
            for (JsonNode element : value) {
                if (optionValues.stream().noneMatch(option -> scalarEquals(option, element))) {
                    return false;
                }
            }
            return true;
        }
        return optionValues.stream().anyMatch(option -> scalarEquals(option, value));
    }

    /**
     * The static option values of a component, or null when it has no
     * static option source. Entries may be {@code {label, value}} objects
     * or bare scalars (legacy top-level options).
     */
    private List<JsonNode> staticOptionValues(JsonNode component) {
        JsonNode options = null;
        JsonNode datasource = component.get(FormFields.DATASOURCE);
        if (datasource != null && datasource.isObject()) {
            String datasourceType = text(datasource, FormFields.TYPE);
            if (datasourceType == null) {
                datasourceType = text(datasource, FormFields.KIND);
            }
            if ("static".equals(datasourceType)) {
                options = datasource.get(FormFields.OPTIONS);
            }
        }
        if (options == null) {
            options = component.get(FormFields.OPTIONS);
        }
        if (options == null || !options.isArray()) {
            return null;
        }
        List<JsonNode> values = new ArrayList<>();
        for (JsonNode option : options) {
            if (option == null || option.isNull()) {
                continue;
            }
            JsonNode optionValue = option.isObject() ? option.get(FormFields.VALUE) : option;
            if (optionValue != null && !optionValue.isNull()
                    && (optionValue.isString() || optionValue.isNumber()
                            || optionValue.isBoolean())) {
                values.add(optionValue);
            }
        }
        return values;
    }

    /** Signature binds a PNG data URI (canvas output), size-capped. */
    private boolean isValidSignature(JsonNode value) {
        if (!value.isString()) {
            return false;
        }
        String dataUri = value.asString();
        String prefix = "data:image/png;base64,";
        if (!dataUri.startsWith(prefix)
                || dataUri.length() > MAX_SIGNATURE_DATA_URI_LENGTH) {
            return false;
        }
        try {
            byte[] decoded = java.util.Base64.getDecoder()
                    .decode(dataUri.substring(prefix.length()));
            // PNG magic bytes.
            return decoded.length > 8
                    && (decoded[0] & 0xff) == 0x89 && decoded[1] == 'P'
                    && decoded[2] == 'N' && decoded[3] == 'G';
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** ~512 KiB of PNG, base64-inflated. */
    private static final int MAX_SIGNATURE_DATA_URI_LENGTH = 700_000;

    /** checkboxGroup/multiSelect bind an array of scalar option values. */
    private boolean isScalarArray(JsonNode value) {
        if (!value.isArray()) {
            return false;
        }
        for (JsonNode element : value) {
            if (element == null || !(element.isString() || element.isNumber() || element.isBoolean())) {
                return false;
            }
        }
        return true;
    }

    /** groupOfPeople binds an array of non-blank group-id strings. */
    private boolean isStringArray(JsonNode value) {
        if (!value.isArray()) {
            return false;
        }
        for (JsonNode element : value) {
            if (element == null || !element.isString() || element.asString().isBlank()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Slider binds a number within [min, max] (defaults 0/100); numeric
     * strings coerce like number. Step alignment is a UI concern and is not
     * enforced server-side.
     */
    private JsonNode checkSlider(JsonNode component, JsonNode value, String path,
                                 List<ValidationProblem> problems) {
        JsonNode number = coerceNumber(value);
        if (number == null) {
            problems.add(ValidationProblem.ofVariable(ProblemIds.INVALID_TYPE, path,
                    "Variable " + path + " has an invalid value for type slider"));
            return null;
        }
        double min = component.path(FormFields.MIN).isNumber()
                ? component.path(FormFields.MIN).asDouble() : 0;
        double max = component.path(FormFields.MAX).isNumber()
                ? component.path(FormFields.MAX).asDouble() : 100;
        double actual = number.asDouble();
        if (actual < min || actual > max) {
            problems.add(ValidationProblem.ofVariable(ProblemIds.OUT_OF_RANGE, path,
                    "Variable " + path + " must be between " + min + " and " + max));
            return null;
        }
        return number;
    }

    private JsonNode coerceNumber(JsonNode value) {
        if (value.isNumber()) {
            return value;
        }
        if (value.isString()) {
            try {
                BigDecimal parsed = new BigDecimal(value.asString().trim());
                return parsed.stripTrailingZeros().scale() <= 0
                        ? objectMapper.getNodeFactory().numberNode(parsed.longValueExact())
                        : objectMapper.getNodeFactory().numberNode(parsed);
            } catch (RuntimeException e) {
                return null;
            }
        }
        return null;
    }

    private JsonNode coerceBoolean(JsonNode value) {
        if (value.isBoolean()) {
            return value;
        }
        if (value.isString() && ("true".equalsIgnoreCase(value.asString().trim())
                || "false".equalsIgnoreCase(value.asString().trim()))) {
            return objectMapper.getNodeFactory().booleanNode(Boolean.parseBoolean(value.asString().trim()));
        }
        return null;
    }

    private boolean isValidDate(JsonNode value) {
        if (!value.isString()) {
            return false;
        }
        String text = value.asString().trim();
        try {
            LocalDate.parse(text);
            return true;
        } catch (RuntimeException ignored) {
            // try date-time forms below
        }
        try {
            OffsetDateTime.parse(text);
            return true;
        } catch (RuntimeException ignored) {
            // try next
        }
        try {
            LocalDateTime.parse(text);
            return true;
        } catch (RuntimeException ignored) {
            // try next
        }
        try {
            Instant.parse(text);
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean isVisible(JsonNode component, Map<String, Object> context, String actor) {
        JsonNode visibleWhen = component.get(FormFields.VISIBLE_WHEN);
        return visibleWhen == null || visibleWhen.isNull()
                || conditionEvaluator.evaluate(visibleWhen, context, actor);
    }

    /** Enabled unless {@code disabled} or {@code enabledWhen} evaluates false. */
    private boolean isEnabled(JsonNode component, Map<String, Object> context, String actor) {
        if (component.path(FormFields.DISABLED).asBoolean(false)) {
            return false;
        }
        JsonNode enabledWhen = component.get(FormFields.ENABLED_WHEN);
        return enabledWhen == null || enabledWhen.isNull()
                || conditionEvaluator.evaluate(enabledWhen, context, actor);
    }

    private boolean isRequired(JsonNode component, Map<String, Object> context, String actor) {
        if (component.path(FormFields.REQUIRED).asBoolean(false)) {
            return true;
        }
        JsonNode requiredWhen = component.get(FormFields.REQUIRED_WHEN);
        return requiredWhen != null && !requiredWhen.isNull()
                && conditionEvaluator.evaluate(requiredWhen, context, actor);
    }

    private boolean isEmptyValue(JsonNode value) {
        return value == null || value.isNull()
                || (value.isString() && value.asString().isBlank())
                || (value.isArray() && value.isEmpty())
                || (value.isObject() && value.has(FormElementValidator.FROM)
                        && value.path(FormElementValidator.FROM).asString("").isBlank()
                        && value.path(FormElementValidator.TO).asString("").isBlank())
                // P1 cụm A: savedView chưa lọc / import chưa có dòng = rỗng.
                || (value.isObject() && value.has("filters")
                        && value.path("filters").isArray()
                        && value.path("filters").isEmpty()
                        && value.path("viewId").asString("").isBlank())
                || (value.isObject() && value.has("totalRows")
                        && value.path("totalRows").asLong(-1) == 0);
    }

    private boolean isTrue(JsonNode value) {
        return value != null && ((value.isBoolean() && value.asBoolean())
                || (value.isString() && "true".equalsIgnoreCase(value.asString().trim())));
    }

    private java.util.Set<String> collectDeclaredVariables(JsonNode components) {
        java.util.Set<String> variables = new java.util.LinkedHashSet<>();
        collectDeclaredVariables(components, variables);
        return variables;
    }

    private void collectDeclaredVariables(JsonNode components,
                                          java.util.Set<String> variables) {
        if (components == null || !components.isArray()) {
            return;
        }
        for (JsonNode component : components) {
            if (component == null || !component.isObject()) {
                continue;
            }
            String variable = text(component, FormFields.VARIABLE);
            if (variable != null && !variable.isBlank()) {
                variables.add(variable);
            }
            collectDeclaredVariables(component.get(FormFields.COMPONENTS),
                    variables);
            collectDeclaredVariables(
                    component.get(FormFields.DETAIL_COMPONENTS), variables);
            for (String field : java.util.List.of(FormFields.TABS,
                    FormFields.STEPS, FormFields.SECTIONS)) {
                JsonNode groups = component.get(field);
                if (groups != null && groups.isArray()) {
                    for (JsonNode group : groups) {
                        if (group != null && group.isObject()) {
                            collectDeclaredVariables(
                                    group.get(FormFields.COMPONENTS),
                                    variables);
                        }
                    }
                }
            }
        }
    }

    private Map<String, Object> toContext(ObjectNode variables) {
        Map<String, Object> context = new LinkedHashMap<>();
        variables.properties().forEach(e -> context.put(e.getKey(), ConditionEvaluator.toJava(e.getValue())));
        return context;
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }
}
