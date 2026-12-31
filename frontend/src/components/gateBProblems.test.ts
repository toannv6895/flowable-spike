import { createElement } from 'react';
import { renderToString } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import {
  liveDefinitionProblems, problemDisplayText,
  resolveProblemElementId, unconfiguredProblems,
} from './builderLifecycle';
import { FormProblems } from './FormProblems';
import { extractProblems } from '../formspike/normalize';
import { createComponent } from '../formspike/builder';

// Gate B seeded: insert element chưa cấu hình -> dock chỉ đúng
// element/field, draft semantics không chặn; đủ cấu hình -> sạch;
// publish structured error map đúng element, không mã thô/UUID/HTTP.
const UNCONFIGURED_TYPES = [
  'iframe', 'pdfViewer', 'queryTable', 'createInstanceButton',
  'userEventListenerButton', 'serviceButton', 'dataObjectTable',
  'serviceModelTable', 'work-action', 'record', 'kanban', 'calendar',
  'dataObjectSelect', 'gridData', 'image', 'serviceModelSelect',
] as const;

describe('gate B unconfiguredProblems', () => {
  it('palette default chưa cấu hình bị chỉ đúng element/field', () => {
    for (const type of UNCONFIGURED_TYPES) {
      const component = createComponent(type as never, []);
      const problems = unconfiguredProblems([component], 'vi');
      expect(problems.length, type).toBeGreaterThan(0);
      expect(problems[0].elementId).toBe(component.id);
      expect(problems[0].path).toBe('components[0]');
      expect(problems[0].field).toBeTruthy();
      expect(problems[0].message).toContain('chưa cấu hình đủ');
      expect(problems[0].message).not.toMatch(/HTTP|\d{3}|[0-9a-f]{8}-/);
    }
  });

  it('đủ cấu hình thì không còn vấn đề chưa cấu hình', () => {
    const iframe = { ...createComponent('iframe' as never, []),
      src: 'https://example.com/embed' };
    const query = createComponent('queryTable' as never, []) as unknown as
      Record<string, unknown>;
    query.query = { source: 'dataObject', definitionKey: 'orders' };
    const text = createComponent('text' as never, []);
    expect(unconfiguredProblems([iframe, query, text], 'vi')).toEqual([]);
  });

  it('lồng trong panel/tabs vẫn map đúng path + element', () => {
    const inner = createComponent('iframe' as never, []);
    const tree = [{ id: 'p1', type: 'panel', label: 'Khung',
      components: [{ id: 't1', type: 'text', label: 'Tên' }, inner] }];
    const [problem] = unconfiguredProblems(tree, 'vi');
    expect(problem.path).toBe('components[0].components[1]');
    expect(resolveProblemElementId(problem, tree)).toBe(inner.id);
  });

  it('dock live gộp server+local không nhân đôi cùng element', () => {
    const component = createComponent('iframe' as never, []);
    const server = [{ code: 'invalidIframe', path: 'components[0]',
      field: 'src', message: 'Iframe chưa có địa chỉ nhúng.' }];
    const merged = liveDefinitionProblems(
      server, [component], 'form', 'vi');
    expect(merged).toHaveLength(1);
    expect(merged[0].code).toBe('invalidIframe');
    // Chưa bấm Kiểm tra/publish: local vẫn hiện ngay.
    expect(liveDefinitionProblems([], [component], 'form', 'vi'))
      .toHaveLength(1);
  });
});

describe('gate B structured publish error', () => {
  it('extractProblems nhận mọi vỏ + alias element/field', () => {
    const shapes = [
      { problems: [{ code: 'invalidQuery', path: 'components[2]',
        componentId: 'q1', property: 'query', message: 'Thiếu nguồn.' }] },
      { errors: [{ problemId: 'invalidQuery', elementId: 'q1',
        field: 'query', message: 'Thiếu nguồn.' }] },
      { error: { problems: [{ code: 'invalidQuery', elementId: 'q1',
        field: 'query', message: 'Thiếu nguồn.' }] } },
      { validations: [{ code: 'invalidQuery', elementId: 'q1',
        field: 'query', message: 'Thiếu nguồn.' }] },
    ];
    for (const shape of shapes) {
      const [problem] = extractProblems(shape);
      expect(problem.elementId).toBe('q1');
      expect(problem.field).toBe('query');
      expect(problem.code).toBe('invalidQuery');
    }
    expect(extractProblems({ problems: ['rác', null] })).toEqual([]);
    expect(extractProblems(null)).toEqual([]);
  });

  it('hiển thị không lộ mã thô/UUID/HTTP, click chọn đúng element', () => {
    const problem = {
      code: 'invalidIframe', path: 'components[0]', field: 'src',
      elementId: 'el-1',
      message: '[invalidIframe] Iframe chưa cấu hình '
        + '3f9c2a1e-1111-4222-8333-444455556666 (HTTP 422)',
      suggestion: 'Bổ sung địa chỉ nhúng rồi xuất bản lại.',
    };
    const text = problemDisplayText(problem) ?? '';
    expect(text).toContain('Iframe chưa cấu hình');
    expect(text).not.toContain('invalidIframe');
    expect(text).not.toContain('HTTP');
    expect(text).not.toMatch(/[0-9a-f]{8}-[0-9a-f]{4}-/);
    const html = renderToString(createElement(FormProblems, {
      problems: [problem], onSelectProblem: () => undefined,
    }));
    expect(html).toContain('<button');
    expect(html).toContain('data-problem-element="el-1"');
    expect(html).toContain('data-problem-field="src"');
    expect(html.replace(/<[^>]+>/g, '')).not.toContain('components[0]');
  });
});
