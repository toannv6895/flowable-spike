import { describe, expect, it } from 'vitest';
import {
  ALL_COMPONENT_TYPES, collectPayload, createInstancePayload,
  effectiveDatasource, fieldNames, isDatasourceComplete, formVariables, isDisabled, isRequired,
  isVisible, normalizeDatasource, pageSortsParam, parseFormDefinition,
  resolveComponentState,
  parseScriptAction, safeHref, serviceRequestBody, userEventPayload,
} from './antdAdapter';
import { FormSchema, loanForm } from './schema';
import { classifySubmitUrl } from './env';

describe('antd adapter: payload', () => {
  it('collects bound visible variables, drops display/ignored/hidden-by-condition', () => {
    const payload = collectPayload(loanForm, {
      applicant: 'An', amount: 50000, loanType: 'retail',
      collateral: 'should drop (hidden)', confirmed: true,
      guarantors: [{ name: 'Bình', guaranteedAmount: 1000, extra: 'x' }],
      unknown: 'drop',
    });
    expect(payload.applicant).toBe('An');
    expect(payload.collateral).toBeUndefined();
    expect(payload.unknown).toBeUndefined();
    expect(payload.guarantors).toEqual([
      { name: 'Bình', guaranteedAmount: 1000 },
    ]);
  });

  it('keeps collateral when amount > 100000 (condition tree)', () => {
    const payload = collectPayload(loanForm, {
      applicant: 'An', amount: 200000, collateral: 'Nhà',
    });
    expect(payload.collateral).toBe('Nhà');
  });

  it('flat containers (tabs/wizard/accordion/modal/panel) contribute variables', () => {
    const form: FormSchema = {
      key: 'x', name: 'X', outcomes: [],
      components: [
        { id: 't', type: 'tabs', label: 'T', tabs: [
          { label: 'A', components: [
            { id: 'a', type: 'text', label: 'A', variable: 'a' }] }] },
        { id: 'w', type: 'wizard', label: 'W', steps: [
          { label: 'S', components: [
            { id: 'b', type: 'text', label: 'B', variable: 'b' }] }] },
        { id: 'm', type: 'modal', label: 'M', components: [
          { id: 'c', type: 'text', label: 'C', variable: 'c',
            ignored: true }] },
      ],
    };
    expect(formVariables(form)).toEqual(['a', 'b']);
    expect(collectPayload(form, { a: 1, b: 2, c: 3 })).toEqual({ a: 1, b: 2 });
    expect(fieldNames(form.components, {})).toEqual(['a', 'b', 'c']);
  });
});

describe('antd adapter: condition semantics', () => {
  const collateral = loanForm.components.find((c) => c.variable === 'collateral')!;
  it('visibleWhen/requiredWhen follow amount', () => {
    expect(isVisible(collateral, { amount: 10 })).toBe(false);
    expect(isVisible(collateral, { amount: 200000 })).toBe(true);
    expect(isRequired(collateral, { amount: 200000 })).toBe(true);
    expect(isRequired(collateral, { amount: 10 })).toBe(false);
  });
  it('P2-T3 precedence vét cạn 128/128 tổ hợp Hiện/Bật/Bắt buộc', () => {
    // 7 biến boolean: ignored, visibleWhen, enabledWhen, disabled
    // tĩnh, required tĩnh, requiredWhen, container cha tắt.
    // Oracle: ignored/ẩn/tắt => không bắt buộc; còn lại required =
    // tĩnh OR requiredWhen. Denominator 2^7 = 128, chạy đủ.
    const cond = (variable: string) => ({
      op: 'eq' as const, variable, value: true,
    });
    let ran = 0;
    for (let mask = 0; mask < 128; mask += 1) {
      const [ignored, vis, en, dis, req, reqWhen, parentOff] =
        [0, 1, 2, 3, 4, 5, 6].map((bit) => Boolean(mask & (1 << bit)));
      const c = {
        id: 'x', type: 'text' as const, label: 'X', variable: 'x',
        ignored, disabled: dis, required: req,
        visibleWhen: cond('v'), enabledWhen: cond('e'),
        requiredWhen: cond('r'),
      };
      const values = { v: vis, e: en, r: reqWhen };
      const state = resolveComponentState(
        c, values, { enabled: !parentOff });
      const expectVisible = !ignored && vis;
      const expectEnabled = expectVisible && en && !dis && !parentOff;
      const expectRequired = expectEnabled && (req || reqWhen);
      expect(state).toEqual({
        visible: expectVisible,
        enabled: expectEnabled,
        required: expectRequired,
      });
      // isRequired (không container) khớp cùng oracle khi cha bật.
      if (!parentOff) {
        expect(isRequired(c, values)).toBe(expectRequired);
      }
      ran += 1;
    }
    expect(ran).toBe(128);
  });
  it('enabledWhen/disabled/ignored', () => {
    const c = {
      id: 'x', type: 'text' as const, label: 'X', variable: 'x',
      enabledWhen: { op: 'eq' as const, variable: 'flag', value: true },
    };
    expect(isDisabled(c, { flag: false })).toBe(true);
    expect(isDisabled(c, { flag: true })).toBe(false);
    expect(isRequired({ ...c, required: true, ignored: true }, {})).toBe(false);
  });
});

describe('antd adapter: misc', () => {
  it('covers 100 component types (91 palette + hidden, P0 stage2 +3, P1 A+B+C +16)', () => {
    expect(ALL_COMPONENT_TYPES).toHaveLength(100);
    expect(new Set(ALL_COMPONENT_TYPES).size).toBe(100);    for (const type of ['button', 'link', 'list', 'person',
      'createInstanceButton', 'userEventListenerButton', 'expressionButton',
      'serviceButton', 'dataObjectSelect', 'dataObjectTable',
      'serviceModelSelect', 'serviceModelTable', 'attachmentList',
      'imageGallery', 'miniChart', 'orgChart', 'chatThread', 'a11yToolbar']) {
      expect(ALL_COMPONENT_TYPES).toContain(type);
    }
  });
  it('parseScriptAction only literal assignments', () => {
    expect(parseScriptAction("status = 'done'; amount = 100; ok = true"))
      .toEqual({ status: 'done', amount: 100, ok: true });
    expect(parseScriptAction('alert(1)')).toBeNull();
    expect(parseScriptAction('x = y + 1')).toBeNull();
  });
  it('normalizeDatasource legacy kind', () => {
    expect(normalizeDatasource({ kind: 'masterData', collectionKey: 'k' }))
      .toEqual({ type: 'masterData', collectionKey: 'k' });
  });
  it('isDatasourceComplete dictionary/record autocomplete', () => {
    expect(isDatasourceComplete({ type: 'dictionary', dictionaryKey: 'erp', typeName: 'Unit' })).toBe(true);
    expect(isDatasourceComplete({ type: 'dictionary', dictionaryKey: 'erp', typeName: '' })).toBe(false);
    expect(isDatasourceComplete({ type: 'record', typeKey: 'product',
      searchFields: ['code', 'name'], fill: { price: 'price' } })).toBe(true);
    expect(isDatasourceComplete({ type: 'record', typeKey: ' ' })).toBe(false);
  });
  it('pageSortsParam drops bad fields', () => {
    expect(pageSortsParam([
      { field: 'name', direction: 'asc' },
      { field: 'bad-field', direction: 'desc' },
    ])).toBe('name:asc');
    expect(pageSortsParam(undefined)).toBe('');
  });
  it('parseFormDefinition validates shape', () => {
    expect(parseFormDefinition('{"key":"a","components":[]}').schema?.key).toBe('a');
    expect(parseFormDefinition('{"components":[]}').error).toBeTruthy();
  });
  it('classifySubmitUrl', () => {
    expect(classifySubmitUrl('/api/forms/loan/submit')).toBe('form');
    expect(classifySubmitUrl('/api/forms/tasks/t1/submit')).toBe('task');
    expect(classifySubmitUrl('/api/forms/start/p/submit')).toBe('start');
    expect(classifySubmitUrl('/api/forms/case-instances/c1/submit')).toBe('caseScope');
    expect(classifySubmitUrl('/api/pages/x/data')).toBeNull();
  });
});

describe('antd adapter: parity +14 payload semantics', () => {
  const form: FormSchema = {
    key: 'parity14', name: 'Parity 14', outcomes: [],
    components: [
      { id: 'p', type: 'person', label: 'Person', variable: 'assignee' },
      { id: 'd', type: 'dataObjectSelect', label: 'DO', variable: 'recordId',
        datasource: { type: 'dataObject', definitionKey: 'customer' } },
      { id: 's', type: 'serviceModelSelect', label: 'SM', variable: 'modelId',
        datasource: { type: 'serviceRegistry', serviceKey: 'svc',
          operationKey: 'list' } },
      // Display: dù có variable đọc, không vào payload.
      { id: 'b', type: 'button', label: 'Button', variable: 'btn' },
      { id: 'l', type: 'link', label: 'Link', href: 'https://example.com' },
      { id: 'li', type: 'list', label: 'List', variable: 'itemsVar' },
      { id: 'ci', type: 'createInstanceButton', label: 'Create',
        instanceKind: 'case', definitionKey: 'loanCase' },
      { id: 'ue', type: 'userEventListenerButton', label: 'Event',
        planItemDefinitionId: 'plan1' },
      { id: 'eb', type: 'expressionButton', label: 'Expr',
        expression: "status = 'done'" },
      { id: 'sb', type: 'serviceButton', label: 'Service',
        datasource: { type: 'serviceRegistry', serviceKey: 'svc',
          operationKey: 'run' } },
      { id: 'dt', type: 'dataObjectTable', label: 'DO table',
        definitionKey: 'customer' },
      { id: 'st', type: 'serviceModelTable', label: 'SM table',
        datasource: { type: 'serviceRegistry', serviceKey: 'svc',
          operationKey: 'list' } },
      { id: 'al', type: 'attachmentList', label: 'Files',
        variable: 'attachments' },
      { id: 'ig', type: 'imageGallery', label: 'Images',
        variable: 'images' },
    ],
  };

  it('person/dataObjectSelect/serviceModelSelect bind string, rest display', () => {
    expect(formVariables(form)).toEqual(['assignee', 'recordId', 'modelId']);
    expect(collectPayload(form, {
      assignee: 'user1', recordId: 'r1', modelId: 'm1',
      btn: 'x', itemsVar: ['a'], attachments: ['f1'], images: ['f2'],
    })).toEqual({ assignee: 'user1', recordId: 'r1', modelId: 'm1' });
    expect(fieldNames(form.components, {}))
      .toEqual(['assignee', 'recordId', 'modelId']);
  });

  it('safeHref allows safe schemes/relative, blocks dangerous, substitutes', () => {
    expect(safeHref('https://example.com/x')).toBe('https://example.com/x');
    expect(safeHref('/cases/{caseId}', { caseId: 'a b' })).toBe('/cases/a%20b');
    expect(safeHref('mailto:a@example.com')).toBe('mailto:a@example.com');
    expect(safeHref('javascript:alert(1)')).toBeNull();
    expect(safeHref('data:text/html,hi')).toBeNull();
    expect(safeHref('//evil.example.com')).toBeNull();
    expect(safeHref('')).toBeNull();
    expect(safeHref(undefined)).toBeNull();
  });

  it('createInstance/userEvent payloads follow backend contract', () => {
    const create = form.components.find((c) => c.type === 'createInstanceButton')!;
    expect(createInstancePayload(create, { amount: 10 }))
      .toEqual({ kind: 'case', key: 'loanCase', variables: { amount: 10 } });
    expect(createInstancePayload(
      { id: 'x', type: 'createInstanceButton', label: 'X' }, {})).toBeNull();
    expect(createInstancePayload(
      { id: 'x', type: 'createInstanceButton', label: 'X',
        definitionKey: 'proc' }, {})?.kind).toBe('process');

    const event = form.components.find(
      (c) => c.type === 'userEventListenerButton')!;
    expect(userEventPayload(event, { caseInstanceId: 'case-1' }))
      .toEqual({ caseInstanceId: 'case-1', planItemDefinitionId: 'plan1' });
    expect(userEventPayload(
      { ...event, caseInstanceIdVariable: 'myCase' },
      { myCase: 'case-2', caseInstanceId: 'case-1' })?.caseInstanceId)
      .toBe('case-2');
    expect(userEventPayload(event, {})).toBeNull();
  });

  it('serviceRequestBody/effectiveDatasource', () => {
    const service = form.components.find((c) => c.type === 'serviceButton')!;
    expect(serviceRequestBody(service))
      .toEqual({ serviceKey: 'svc', operationKey: 'run', parameters: {} });
    expect(serviceRequestBody({
      id: 'x', type: 'button', label: 'X',
      action: { kind: 'service', serviceKey: 'a', operationKey: 'b',
        parameters: { k: 1 } },
    })).toEqual({ serviceKey: 'a', operationKey: 'b', parameters: { k: 1 } });
    expect(serviceRequestBody({ id: 'x', type: 'button', label: 'X' }))
      .toBeNull();
    expect(effectiveDatasource({
      id: 'x', type: 'dataObjectSelect', label: 'X',
      definitionKey: 'customer',
    })).toEqual({ type: 'dataObject', definitionKey: 'customer' });
  });
});
