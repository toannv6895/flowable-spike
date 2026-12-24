package com.example.spike.dmn.api;

import org.flowable.dmn.engine.DmnEngineConfiguration;
import org.flowable.dmn.engine.RuleEngineExecutor;

/**
 * DMN rule engine có nạp input binding {@code sr:recordField}
 * (ADR-0010): mọi đường chạy DMN engine-native — BPMN
 * businessRuleTask/serviceTask type=dmn, CMMN decisionTask,
 * decision service — đều qua executor này nên binding loại bản
 * ghi + biến mã + trường được nạp theo tenant của execution/case
 * trước khi bảng quyết định chạy, như đường DmnEvaluation đã có.
 *
 * <p>App assembly gắn executor vào cấu hình engine qua
 * {@link #bindConfiguration} rồi đặt làm ruleEngineExecutor của
 * cấu hình; impl ở {@code dmn.application} bọc executor mặc định
 * của engine, không đổi ngữ nghĩa native (resultVariable,
 * throwErrorOnNoHits, fallback tenant, audit, output mapping).
 */
public interface RecordFieldRuleEngine extends RuleEngineExecutor {

    /**
     * Gắn cấu hình engine sắp build: executor hiện có trên cấu
     * hình (nếu có và không phải chính nó) thành delegate; chưa
     * có thì delegate mặc định được tạo lười từ cấu hình sau khi
     * engine init expression manager/hit policy/object mapper.
     */
    void bindConfiguration(DmnEngineConfiguration configuration);
}
