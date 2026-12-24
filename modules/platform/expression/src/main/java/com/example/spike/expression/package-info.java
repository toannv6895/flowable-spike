/**
 * AST, parser, type-checker và evaluator biểu thức có kiểu phía server; đặc tả ngữ nghĩa và corpus chung là hợp đồng với browser.
 *
 * <p>Not responsible for: Lưu trữ và schema bản ghi cụ thể (recordmodel/recordstore); dịch biểu thức xuống SQL ngoài tập con đã chứng minh.
 *
 * <p>Tier: platform (index group: Dữ liệu, nội dung & truy vấn). Adjacent modules are
 * reached through their {@code api} package only; this module's own
 * contract for other modules lives in {@code expression.api}.
 */
package com.example.spike.expression;
