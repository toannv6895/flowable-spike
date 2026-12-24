/**
 * Nối dây Spring cho module expression: một bean cài đặt ba hợp đồng
 * {@code expression.api} (parser/type-checker/evaluator) uỷ quyền cho
 * logic thuần ở {@code expression.domain}. Module khác tiêm interface
 * qua {@code api}, không import domain.
 */
package com.example.spike.expression.application;
