import { describe, expect, it } from 'vitest';
import { computeComputedValues } from './actions';
import { parseFormDefinition } from './antdAdapter';
import {
  Decimal, ExpressionErrorV2, evaluateCondition, evaluateExpression,
} from './expression';
import { normalizeFormDefinition } from './normalize';
import { FormComponent, expressionSemanticsOf } from './schema';

// GĐ1 lát B: cờ phiên bản giữ ngữ nghĩa form cũ (v1), form mới v2
// decimal BigInt + computed tổng hợp dòng con. Corpus hợp đồng đầy đủ
// ở expressionV2.corpus.test.ts; file này kiểm hành vi lớp form.

const V2 = { semanticsVersion: 2 } as const;

describe('form cũ giữ ngữ nghĩa v1 khi thiếu cờ', () => {
  it('thiếu cờ / cờ 1 -> v1, chỉ cờ 2 tường minh mới v2', () => {
    expect(expressionSemanticsOf(null)).toBe(1);
    expect(expressionSemanticsOf({})).toBe(1);
    expect(expressionSemanticsOf({ expressionSemanticsVersion: 1 })).toBe(1);
    expect(expressionSemanticsOf({ expressionSemanticsVersion: 2 })).toBe(2);
  });

  it('v1: null ép 0, so sánh lỏng, round Math.round', () => {
    expect(evaluateExpression('a + null', { a: 5 })).toBe(5);
    expect(evaluateExpression("'1' == 1", {})).toBe(true);
    expect(evaluateExpression("'10' > '2'", {})).toBe(true);
    expect(evaluateExpression('round(-2.5, 0)', {})).toBe(-2);
  });

  it('normalize/parse không tự nâng form cũ, giữ cờ 2 tường minh', () => {
    const legacy = normalizeFormDefinition({
      key: 'old', components: [], outcomes: [],
    });
    expect(legacy?.expressionSemanticsVersion).toBeUndefined();
    const modern = normalizeFormDefinition({
      key: 'new', components: [], outcomes: [],
      expressionSemanticsVersion: 2,
    });
    expect(modern?.expressionSemanticsVersion).toBe(2);
    const parsed = parseFormDefinition(JSON.stringify({
      key: 'new', components: [], outcomes: [],
      expressionSemanticsVersion: 2,
    }));
    expect(parsed.schema?.expressionSemanticsVersion).toBe(2);
  });
});

describe('evaluator v2 qua dispatch form', () => {
  it('decimal chính xác, null lan truyền, so sánh chặt', () => {
    const sum = evaluateExpression('0.1 + 0.2', {}, V2);
    expect(sum).toBeInstanceOf(Decimal);
    expect(String(sum)).toBe('0.3');
    expect(String(evaluateExpression(
      '9007199254740993 + 1', {}, V2))).toBe('9007199254740994');
    expect(evaluateExpression('a + null', { a: 5 }, V2)).toBeNull();
    expect(evaluateExpression("'1' == 1", {}, V2)).toBe(false);
    expect(evaluateExpression("'10' > '2'", {}, V2)).toBe(false);
    expect(String(evaluateExpression('round(-2.5, 0)', {}, V2))).toBe('-3');
  });

  it('Kleene rút gọn + ternary/coalesce lười', () => {
    expect(evaluateExpression("false && (1 + 'x' > 0)", {}, V2)).toBe(false);
    expect(evaluateExpression("true || (1 + 'x' > 0)", {}, V2)).toBe(true);
    expect(String(evaluateExpression(
      'true ? 1 : unknownVar', {}, V2))).toBe('1');
    expect(String(evaluateExpression(
      'coalesce(1, unknownVar)', {}, V2))).toBe('1');
    // Khác v1: chuỗi rỗng là giá trị, không bị coalesce bỏ qua.
    expect(evaluateExpression("coalesce('', 'x')", {}, V2)).toBe('');
  });

  it('biến/hàm lạ lỗi mã ổn định, $temp chỉ trong form', () => {
    expect(() => evaluateExpression('unknownVar + 1', {}, V2))
      .toThrowError(ExpressionErrorV2);
    try {
      evaluateExpression('unknownVar + 1', {}, V2);
      expect.unreachable();
    } catch (error) {
      expect((error as ExpressionErrorV2).code)
        .toBe('EXPRESSION_UNKNOWN_FIELD');
    }
    expect(String(evaluateExpression(
      '$temp.amount * 2', { $temp: { amount: 21 } }, V2))).toBe('42');
    expect(evaluateExpression(
      '$currentUser.id', { $currentUser: { id: 'user-42' } }, V2))
      .toBe('user-42');
  });

  it('điều kiện chuỗi v2: null -> false, không boolean -> fallback', () => {
    expect(evaluateCondition('a > 1', { a: null }, true, V2)).toBe(false);
    expect(evaluateCondition('a + 1', { a: 1 }, true, V2)).toBe(true);
    expect(evaluateCondition('a > 1', { a: 2 }, false, V2)).toBe(true);
  });
});

const orderComponents: FormComponent[] = [
  {
    id: 'lines', type: 'subform', variable: 'lines', repeat: true,
    label: 'Dòng',
    components: [
      { id: 'qty', type: 'number', variable: 'qty', label: 'SL' },
      { id: 'price', type: 'number', variable: 'price', label: 'Giá' },
      {
        id: 'amount', type: 'number', variable: 'amount', label: 'Tiền',
        computed: 'qty * price',
      },
    ],
  },
  {
    id: 'total', type: 'number', variable: 'total', label: 'Tổng',
    computed: 'sum(lines.amount)',
  },
  {
    id: 'average', type: 'number', variable: 'average', label: 'TB',
    computed: 'avg(lines.amount)',
  },
];

describe('computed tổng hợp dòng con (v2)', () => {
  it('tổng khớp từng đồng thập phân, chuỗi decimal từ API được tính', () => {
    const diff = computeComputedValues(orderComponents, {
      lines: [
        { qty: 3, price: '0.1' },
        { qty: 1, price: 0.2 },
        { qty: null, price: 100 },
      ],
    }, {}, V2);
    // 0.3 + 0.2 = 0.5 chính xác; dòng qty null -> amount null, bị bỏ qua.
    expect(diff.total).toBe(0.5);
    expect(diff.average).toBe(0.25);
    const rows = diff.lines as Record<string, unknown>[];
    expect(rows[0].amount).toBe(0.3);
    expect(rows[2].amount).toBeNull();
  });

  it('subform vắng mặt/rỗng: sum = 0, avg = null', () => {
    expect(computeComputedValues(orderComponents, {}, {}, V2).total).toBe(0);
    const diff = computeComputedValues(
      orderComponents, { lines: [] }, {}, V2);
    expect(diff.total).toBe(0);
    expect(diff.average).toBeNull();
  });

  it('thêm/sửa/xoá dòng cập nhật tổng qua lần tính lại', () => {
    const before = computeComputedValues(orderComponents, {
      lines: [{ qty: 2, price: 1500 }],
    }, {}, V2);
    expect(before.total).toBe(3000);
    const after = computeComputedValues(orderComponents, {
      lines: [{ qty: 2, price: 1500 }, { qty: 1, price: 2500 }],
    }, {}, V2);
    expect(after.total).toBe(5500);
    const removed = computeComputedValues(orderComponents, {
      lines: [{ qty: 1, price: 2500 }],
    }, {}, V2);
    expect(removed.total).toBe(2500);
  });

  it('form v1 cùng cấu trúc không tự dùng tổng hợp v2', () => {
    const diff = computeComputedValues(orderComponents, {
      lines: [{ qty: 2, price: 1500 }],
    });
    // v1 không có sum(lines.amount): computed lỗi -> giữ nguyên, không ghi.
    expect(diff.total).toBeUndefined();
  });
});
