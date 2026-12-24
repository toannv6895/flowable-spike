import { describe, expect, it } from 'vitest';
import { FormComponent } from './schema';
import {
  evaluateQuery, resolveRichTextConfig, richTextPlainText, safeRichTextHref,
  summarizeQuery, validateQuery, wizardCanJump,
} from './p0eElements';

const queryComponent: FormComponent = {
  id: 'q', type: 'queryBuilder', label: { vi: 'Điều kiện', en: 'Filter' },
  variable: 'filter',
  queryBuilder: {
    maxDepth: 3, maxRules: 10,
    fields: [
      { name: 'status', label: { vi: 'Trạng thái', en: 'Status' },
        type: 'select',
        options: [{ label: 'Mở', value: 'open' },
          { label: 'Đóng', value: 'closed' }] },
      { name: 'amount', label: { vi: 'Số tiền', en: 'Amount' },
        type: 'number' },
      { name: 'name', label: { vi: 'Tên', en: 'Name' }, type: 'text' },
    ],
  },
};

describe('p0e richText helpers', () => {
  it('defaults toolbar and clamps height', () => {
    const cfg = resolveRichTextConfig({
      id: 'r', type: 'richText', label: 'x',
      richText: { minHeight: 9999 },
    });
    expect(cfg.toolbar).toContain('bold');
    expect(cfg.minHeight).toBe(480);
  });
  it('plain text strips markup and entities', () => {
    expect(richTextPlainText('<p>Xin <b>chào</b></p><p>A &amp; B</p>'))
      .toBe('Xin chào\nA & B');
  });
  it('href only http/https, control chars stripped', () => {
    expect(safeRichTextHref('https://example.com')).toBe('https://example.com');
    expect(safeRichTextHref('java\tscript:alert(1)')).toBeNull();
    expect(safeRichTextHref('/relative')).toBeNull();
  });
});

describe('p0e queryBuilder AST', () => {
  const ast = {
    combinator: 'and' as const,
    rules: [
      { field: 'status', operator: '=' as const, value: 'open' },
      { combinator: 'or' as const, rules: [
        { field: 'amount', operator: '>=' as const, value: 100 },
        { field: 'name', operator: 'contains' as const, value: 'an' },
      ] },
    ],
  };
  it('validates allowlist, operator by type and select options', () => {
    expect(validateQuery(queryComponent, ast)).toEqual([]);
    expect(validateQuery(queryComponent, {
      combinator: 'and',
      rules: [{ field: 'secret', operator: '=', value: 1 }],
    })).toContain('unknownField');
    expect(validateQuery(queryComponent, {
      combinator: 'and',
      rules: [{ field: 'amount', operator: 'contains', value: 'x' }],
    })).toContain('unknownOperator');
    expect(validateQuery(queryComponent, {
      combinator: 'and',
      rules: [{ field: 'status', operator: '=', value: 'nope' }],
    })).toContain('invalidValue');
    expect(validateQuery(queryComponent, { combinator: 'and', rules: [] }))
      .toEqual(['empty']);
  });
  it('evaluates nested groups', () => {
    expect(evaluateQuery(ast,
      { status: 'open', amount: 50, name: 'Lan' })).toBe(true);
    expect(evaluateQuery(ast,
      { status: 'open', amount: 50, name: 'Bo' })).toBe(false);
    expect(evaluateQuery(ast,
      { status: 'closed', amount: 500, name: 'Lan' })).toBe(false);
  });
  it('summarizes in Vietnamese', () => {
    expect(summarizeQuery(queryComponent, ast, 'vi'))
      .toContain('Trạng thái bằng Mở');
  });
});

describe('p0e wizard jump', () => {
  it('back always, forward only visited when allowJump', () => {
    expect(wizardCanJump(0, 2, 2, false)).toBe(true);
    expect(wizardCanJump(2, 0, 2, false)).toBe(false);
    expect(wizardCanJump(2, 0, 2, true)).toBe(true);
    expect(wizardCanJump(3, 0, 2, true)).toBe(false);
  });
});
