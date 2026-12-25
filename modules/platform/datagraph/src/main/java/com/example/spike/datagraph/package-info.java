/**
 * Graph du lieu generic co kieu: node/edge versioned theo node cha, effective-date, explosion nhieu cap co quantity/factor, where-used, snapshot va impact.
 *
 * <p>Not responsible for: Graph BPMN/CMMN (bpmn/cmmn), ban ghi nghiep vu (recordstore), master data lookup (masterdata).
 *
 * <p>Tier: platform (index group: Dữ liệu, nội dung & truy vấn). Adjacent modules are
 * reached through their {@code api} package only; this module's own
 * contract for other modules lives in {@code datagraph.api}.
 */
package com.example.spike.datagraph;
