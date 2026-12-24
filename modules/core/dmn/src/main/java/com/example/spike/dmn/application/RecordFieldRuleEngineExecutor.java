package com.example.spike.dmn.application;

import com.example.spike.dmn.api.RecordFieldRuleEngine;
import com.example.spike.engineshared.api.EngineDefaults;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ErrorCodes;
import com.example.spike.engineshared.api.RecordFieldBinding;
import com.example.spike.engineshared.api.RecordFieldPort;
import com.example.spike.engineshared.api.RecordPortException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import org.flowable.common.engine.impl.el.ExpressionManager;
import org.flowable.dmn.api.DecisionExecutionAuditContainer;
import org.flowable.dmn.api.ExecuteDecisionContext;
import org.flowable.dmn.engine.DmnEngineConfiguration;
import org.flowable.dmn.engine.RuleEngineExecutor;
import org.flowable.dmn.engine.impl.RuleEngineExecutorImpl;
import org.flowable.dmn.engine.impl.hitpolicy.AbstractHitPolicy;
import org.flowable.dmn.model.Decision;
import org.flowable.dmn.model.DecisionTable;
import org.flowable.dmn.model.DmnExtensionAttribute;
import org.flowable.dmn.model.DmnExtensionElement;
import org.flowable.dmn.model.InputClause;
import org.flowable.dmn.model.LiteralExpression;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import tools.jackson.databind.ObjectMapper;

/**
 * Executor DMN native có nạp {@code sr:recordField} (ADR-0010,
 * khép carry-over ADR-0009): bọc executor mặc định của engine,
 * trước mỗi lần chạy bảng quyết định thì nạp giá trị trường bản
 * ghi cho input mang binding (loại bản ghi + biến chứa mã bản
 * ghi + trường) qua {@link RecordFieldPort} theo tenant của
 * execution/case trong {@link ExecuteDecisionContext}, thắng giá
 * trị caller tự cấp cùng tên — đúng như đường DmnEvaluation.
 * Nhờ đặt ở tầng executor, BPMN businessRuleTask/serviceTask
 * type=dmn, CMMN decisionTask và decision service đều được nạp
 * mà không đổi element/implementation hay ngữ nghĩa native
 * (resultVariable, throwErrorOnNoHits, fallback tenant, audit).
 *
 * <p>Fail-closed, không oracle: binding thiếu một phần, biến mã
 * thiếu/không phải UUID, bản ghi không tồn tại/thuộc tenant
 * khác/đã xóa (cùng một {@code RECORD_NOT_FOUND} từ port),
 * trường không khai, giá trị trường thiếu/rỗng/sai kiểu, port
 * vắng mặt đều chặn chạy bảng với cùng dạng lỗi 422 của đường
 * DmnEvaluation; thông điệp không mang mã bản ghi hay tenant.
 * Tenant trống là tenant mặc định (BPMN tenant mặc định chạy
 * engine tenant trống); tenant khác giữ nguyên tenant của
 * execution/case kể cả khi bảng quyết định fallback về tenant
 * mặc định — dữ liệu bản ghi không bao giờ đọc chéo tenant.
 */
@Component
public class RecordFieldRuleEngineExecutor
        implements RecordFieldRuleEngine {

    private static final Pattern VARIABLE =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private final RecordFieldPort port;
    private volatile DmnEngineConfiguration configuration;
    private volatile RuleEngineExecutor delegate;
    private Map<String, AbstractHitPolicy> hitPolicyBehaviors;
    private ExpressionManager expressionManager;
    private ObjectMapper objectMapper;

    @Autowired
    public RecordFieldRuleEngineExecutor(
            ObjectProvider<RecordFieldPort> port) {
        this(port == null ? null : port.getIfAvailable(), null);
    }

    RecordFieldRuleEngineExecutor(RecordFieldPort port,
                                  RuleEngineExecutor delegate) {
        this.port = port;
        this.delegate = delegate;
    }

    @Override
    public void bindConfiguration(
            DmnEngineConfiguration configuration) {
        this.configuration = configuration;
        RuleEngineExecutor existing = configuration == null
                ? null : configuration.getRuleEngineExecutor();
        if (existing != null && existing != this
                && delegate == null) {
            delegate = existing;
        }
    }

    @Override
    public DecisionExecutionAuditContainer execute(
            Decision decision, ExecuteDecisionContext context) {
        bindInputs(decision, context);
        return delegate().execute(decision, context);
    }

    private void bindInputs(Decision decision,
                            ExecuteDecisionContext context) {
        if (decision == null
                || !(decision.getExpression()
                        instanceof DecisionTable table)) {
            return;
        }
        Map<String, Object> bound = null;
        for (InputClause input : table.getInputs()) {
            RecordFieldBinding.Binding binding = binding(input);
            if (binding == null) {
                continue;
            }
            if (bound == null) {
                bound = new LinkedHashMap<>(
                        context.getVariables() == null
                                ? Map.of()
                                : context.getVariables());
            }
            bindInput(input, binding, context, bound);
        }
        if (bound != null) {
            // Bản sao riêng cho lần chạy này: giá trị đã nạp
            // không ghi ngược vào biến của process/case.
            context.setVariables(bound);
        }
    }

    private void bindInput(InputClause input,
                           RecordFieldBinding.Binding binding,
                           ExecuteDecisionContext context,
                           Map<String, Object> variables) {
        List<String> problems =
                RecordFieldBinding.problems(binding);
        if (!problems.isEmpty()) {
            throw failed("DMN input '" + input.getId()
                    + "' record field binding is invalid: "
                    + String.join("; ", problems));
        }
        if (port == null) {
            throw failed("DMN input '" + input.getId()
                    + "' record field binding cannot run: "
                    + RecordPortException.PORT_UNAVAILABLE);
        }
        LiteralExpression expression = input.getInputExpression();
        String variable = expression == null ? null
                : variableName(expression.getText());
        if (variable == null) {
            throw failed("DMN input '" + input.getId()
                    + "' record field binding requires a plain "
                    + "variable input expression");
        }
        Object rawId = variables.get(binding.recordIdVariable());
        if (rawId == null) {
            throw failed("DMN input '" + input.getId()
                    + "' record id variable '"
                    + binding.recordIdVariable() + "' is missing");
        }
        UUID recordId;
        try {
            recordId = rawId instanceof UUID uuid ? uuid
                    : UUID.fromString(
                            String.valueOf(rawId).trim());
        } catch (IllegalArgumentException e) {
            throw failed("DMN input '" + input.getId()
                    + "' record id variable '"
                    + binding.recordIdVariable()
                    + "' is not a record id");
        }
        Object value;
        try {
            value = port.loadField(tenant(context),
                    binding.typeKey(), recordId,
                    binding.fieldKey());
        } catch (RecordPortException e) {
            throw new EngineException(ErrorCodes.EVALUATE_FAILED,
                    422, "DMN input '" + input.getId()
                            + "' record field binding failed ("
                            + e.code() + "): " + e.getMessage());
        }
        String typeRef = expression.getTypeRef();
        String problem =
                DmnRecordFieldBinder.valueProblem(typeRef, value);
        if (problem != null) {
            throw new EngineException(ErrorCodes.EVALUATE_FAILED,
                    422, "DMN input '" + input.getId()
                            + "' record field binding failed ("
                            + RecordPortException.FIELD_INVALID
                            + "): " + problem);
        }
        variables.put(variable,
                DmnRecordFieldBinder.coerceValue(typeRef, value));
    }

    /**
     * Binding của một input từ extension đã parse của engine;
     * chỉ namespace sr tính, extension vendor cùng tên là
     * metadata. Hơn một binding sr trên một input là cấu hình
     * mơ hồ, chặn thay vì chọn cái đầu tiên.
     */
    private RecordFieldBinding.Binding binding(InputClause input) {
        List<DmnExtensionElement> elements = input
                .getExtensionElements()
                .getOrDefault(RecordFieldBinding.ELEMENT,
                        List.of())
                .stream()
                .filter(element -> RecordFieldBinding.NAMESPACE
                        .equals(element.getNamespace()))
                .toList();
        if (elements.isEmpty()) {
            return null;
        }
        if (elements.size() > 1) {
            throw failed("DMN input '" + input.getId()
                    + "' carries more than one record field "
                    + "binding; keep one");
        }
        Map<String, List<DmnExtensionAttribute>> attributes =
                elements.get(0).getAttributes();
        return new RecordFieldBinding.Binding(
                attribute(attributes, "typeKey"),
                attribute(attributes, "recordIdVariable"),
                attribute(attributes, "field"));
    }

    private String attribute(
            Map<String, List<DmnExtensionAttribute>> attributes,
            String name) {
        List<DmnExtensionAttribute> values =
                attributes.get(name);
        if (values == null || values.isEmpty()) {
            return null;
        }
        return blankToNull(
                values.get(0).getValue());
    }

    private String tenant(ExecuteDecisionContext context) {
        String tenantId = context.getTenantId();
        return tenantId == null || tenantId.isBlank()
                ? EngineDefaults.DEFAULT_TENANT
                : tenantId.trim();
    }

    private String variableName(String expression) {
        if (expression == null) {
            return null;
        }
        String name = expression.trim();
        if (name.startsWith("${") && name.endsWith("}")) {
            name = name.substring(2, name.length() - 1).trim();
        }
        return VARIABLE.matcher(name).matches() ? name : null;
    }

    private EngineException failed(String message) {
        return new EngineException(ErrorCodes.EVALUATE_FAILED,
                422, message);
    }

    private RuleEngineExecutor delegate() {
        RuleEngineExecutor current = delegate;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (delegate == null) {
                delegate = new RuleEngineExecutorImpl(
                        hitPolicyBehaviors, expressionManager,
                        objectMapper, configuration);
            }
            return delegate;
        }
    }

    @Override
    public Map<String, AbstractHitPolicy> getHitPolicyBehaviors() {
        return hitPolicyBehaviors;
    }

    @Override
    public void setHitPolicyBehaviors(
            Map<String, AbstractHitPolicy> hitPolicyBehaviors) {
        this.hitPolicyBehaviors = hitPolicyBehaviors;
        RuleEngineExecutor current = delegate;
        if (current != null) {
            current.setHitPolicyBehaviors(hitPolicyBehaviors);
        }
    }

    @Override
    public ExpressionManager getExpressionManager() {
        return expressionManager;
    }

    @Override
    public void setExpressionManager(
            ExpressionManager expressionManager) {
        this.expressionManager = expressionManager;
        RuleEngineExecutor current = delegate;
        if (current != null) {
            current.setExpressionManager(expressionManager);
        }
    }

    @Override
    public ObjectMapper getObjectMapper() {
        return objectMapper;
    }

    @Override
    public void setObjectMapper(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        RuleEngineExecutor current = delegate;
        if (current != null) {
            current.setObjectMapper(objectMapper);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null
                : value.trim();
    }
}
