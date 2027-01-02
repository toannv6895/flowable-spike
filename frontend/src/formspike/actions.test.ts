import { describe, expect, it, vi } from 'vitest';
import { FormAction, FormComponent } from './schema';
import {
  applyDefaultValues, componentActions, computeComputedValues,
  todayInUserTimezone,
  detailActionScope, formatContextParams, hasButtonPermission,
  isDetailActionComponent, isDuplicateOutcomeButton,
  isLegacyMenuTargetKind, OnChangeGuard, parseContextParams,
  runActionChain, safeNavigationUrl,
} from './actions';

describe('componentActions legacy compatibility', () => {
  it('actions[] wins over legacy action', () => {
    const c: FormComponent = {
      id: 'b1', type: 'button', label: 'Go',
      action: { kind: 'script', script: "x = 'old'" },
      actions: [{ kind: 'assign', targetVariable: 'x', expression: "'new'" }],
    };
    expect(componentActions(c)).toEqual(c.actions);
  });

  it('synthesizes from legacy fields', () => {
    expect(componentActions({
      id: 'b1', type: 'createInstanceButton', label: 'Create',
      definitionKey: 'loan', instanceKind: 'case', navigationUrl: '#/x',
      responseMapping: { createdId: 'id' },
    })).toEqual([{
      kind: 'createInstance', definitionKey: 'loan', instanceKind: 'case',
      navigationUrl: '#/x', responseMapping: { createdId: 'id' },
    }]);
    expect(componentActions({
      id: 'b2', type: 'expressionButton', label: 'Expr',
      expression: "status = 'done'",
    })).toEqual([{ kind: 'script', script: "status = 'done'" }]);
    expect(componentActions({
      id: 'b3', type: 'serviceButton', label: 'Svc',
      datasource: { type: 'serviceRegistry', serviceKey: 's', operationKey: 'o' },
    })).toEqual([{ kind: 'service', serviceKey: 's', operationKey: 'o',
      parameters: undefined, responseMapping: undefined }]);
    expect(componentActions({
      id: 'b4', type: 'actionButton', label: 'Act',
      action: { kind: 'event', channelKey: 'ch', eventKey: 'ev' },
    })).toEqual([{ kind: 'event', channelKey: 'ch', eventKey: 'ev' }]);
    expect(componentActions({ id: 'b5', type: 'button', label: 'Plain' }))
      .toEqual([]);
  });
});

describe('isDuplicateOutcomeButton (R98 duplicate Gửi ticket)', () => {
  const outcomes = [
    { value: 'create', primary: true, label: { vi: 'Gửi ticket', en: 'Send ticket' } },
    { value: 'cancel', ignoreValidation: true, label: { vi: 'Huỷ', en: 'Cancel' } },
  ];

  it('plain canvas button matching outcome label is duplicate', () => {
    expect(isDuplicateOutcomeButton(
      { id: 'f7', type: 'button', label: { vi: 'Gửi ticket', en: 'Send ticket' } },
      outcomes)).toBe(true);
    expect(isDuplicateOutcomeButton(
      { id: 'f8', type: 'button', label: ' send ticket ' }, outcomes)).toBe(true);
  });

  it('button with its own action is kept', () => {
    expect(isDuplicateOutcomeButton({
      id: 'b1', type: 'button', label: 'Gửi ticket',
      actions: [{ kind: 'assign', targetVariable: 'x', expression: "'1'" }],
    }, outcomes)).toBe(false);
    expect(isDuplicateOutcomeButton({
      id: 'b2', type: 'button', label: 'Gửi ticket',
      onClick: [{ kind: 'assign', targetVariable: 'x', expression: "'1'" }],
    }, outcomes)).toBe(false);
  });

  it('different label, no outcomes, or non-button is kept', () => {
    expect(isDuplicateOutcomeButton(
      { id: 'b3', type: 'button', label: 'Tính SLA' }, outcomes)).toBe(false);
    expect(isDuplicateOutcomeButton(
      { id: 'b4', type: 'button', label: 'Gửi ticket' }, [])).toBe(false);
    expect(isDuplicateOutcomeButton(
      { id: 'b5', type: 'actionButton', label: 'Gửi ticket' },
      outcomes)).toBe(false);
  });
});

describe('runActionChain', () => {
  const actions: FormAction[] = [
    { kind: 'assign', targetVariable: 'a', expression: '1' },
    { kind: 'service', serviceKey: 's', operationKey: 'o' },
    { kind: 'navigation', navigationUrl: '#/done' },
  ];

  it('runs sequentially in order', async () => {
    const order: string[] = [];
    const result = await runActionChain(actions, async (action) => {
      order.push(action.kind);
      return action.kind;
    });
    expect(order).toEqual(['assign', 'service', 'navigation']);
    expect(result).toEqual({
      completed: 3, results: ['assign', 'service', 'navigation'],
    });
  });

  it('stops on error, later actions do not run', async () => {
    const execute = vi.fn(async (action: FormAction) => {
      if (action.kind === 'service') throw new Error('boom');
      return action.kind;
    });
    const result = await runActionChain(actions, execute);
    expect(result.completed).toBe(1);
    expect(result.error).toBe('boom');
    expect(execute).toHaveBeenCalledTimes(2);
  });
});

describe('OnChangeGuard', () => {
  it('blocks self-recursion and caps depth', () => {
    const guard = new OnChangeGuard(3);
    expect(guard.tryEnter('a')).toBe(true);
    expect(guard.tryEnter('a')).toBe(false);
    expect(guard.tryEnter('b')).toBe(true);
    expect(guard.tryEnter('c')).toBe(true);
    expect(guard.tryEnter('d')).toBe(false);
    guard.exit('c');
    expect(guard.tryEnter('d')).toBe(true);
    guard.exit('a');
    guard.exit('b');
    guard.exit('d');
    expect(guard.currentDepth).toBe(0);
    expect(guard.tryEnter('a')).toBe(true);
  });
});

describe('permission / navigation safety', () => {
  it('permissionGroups', () => {
    const c: FormComponent = {
      id: 'b1', type: 'button', label: 'Go', permissionGroups: ['admin'],
    };
    expect(hasButtonPermission(c, ['admin', 'user'])).toBe(true);
    expect(hasButtonPermission(c, ['user'])).toBe(false);
    expect(hasButtonPermission({ ...c, permissionGroups: [] }, [])).toBe(true);
    expect(hasButtonPermission({ ...c, permissionGroups: undefined }, []))
      .toBe(true);
  });

  it('safeNavigationUrl', () => {
    expect(safeNavigationUrl('#/work/tasks')).toBe('#/work/tasks');
    expect(safeNavigationUrl('/work')).toBe('/work');
    expect(safeNavigationUrl('https://example.com')).toBe('https://example.com');
    expect(safeNavigationUrl('javascript:alert(1)')).toBeNull();
    expect(safeNavigationUrl('//evil.example')).toBeNull();
    expect(safeNavigationUrl('')).toBeNull();
  });
});

describe('defaultValue / computed', () => {
  const components: FormComponent[] = [
    { id: 'c1', type: 'text', label: 'Channel', variable: 'channel',
      defaultValue: 'web' },
    { id: 'c2', type: 'number', label: 'Amount', variable: 'amount',
      defaultValue: '{{qty * 100}}' },
    { id: 'c3', type: 'text', label: 'Owner', variable: 'owner',
      defaultValue: '{{$currentUser.id}}' },
    { id: 'c4', type: 'number', label: 'Total', variable: 'total',
      computed: 'amount * qty' },
    { id: 'c5', type: 'number', label: 'Grand', variable: 'grandTotal',
      computed: 'total + 10' },
  ];

  it('R120 date defaultToday = hôm nay theo timezone user', () => {
    // 2027-01-02T17:30Z = 2027-01-03 00:30 ở Asia/Ho_Chi_Minh,
    // vẫn 2027-01-02 ở UTC — không dùng ngày UTC.
    const now = new Date('2027-01-02T17:30:00Z');
    expect(todayInUserTimezone(now, 'Asia/Ho_Chi_Minh'))
      .toBe('2027-01-03');
    expect(todayInUserTimezone(now, 'UTC')).toBe('2027-01-02');
    const filled = applyDefaultValues([
      { id: 'd1', type: 'date', label: 'Ngày', variable: 'd1',
        defaultToday: true },
      { id: 'd2', type: 'date', label: 'Hạn', variable: 'd2',
        defaultToday: true },
    ], { d2: '2027-02-01' });
    expect(filled.d1).toBe(todayInUserTimezone());
    expect(filled.d2).toBe('2027-02-01');
  });

  it('defaults only fill missing values, {{expr}} keeps type', () => {
    const filled = applyDefaultValues(components,
      { qty: 2, channel: 'branch' },
      { $currentUser: { id: 'alice', groups: [] } });
    expect(filled).toEqual({
      qty: 2, channel: 'branch', amount: 200, owner: 'alice',
    });
  });

  it('computed chains converge and only diff is returned', () => {
    expect(computeComputedValues(components, { amount: 50, qty: 2 }))
      .toEqual({ total: 100, grandTotal: 110 });
    expect(computeComputedValues(components,
      { amount: 50, qty: 2, total: 100, grandTotal: 110 })).toEqual({});
  });

  it('circular computed terminates', () => {
    const circular: FormComponent[] = [
      { id: 'a', type: 'number', label: 'A', variable: 'a', computed: 'b + 1' },
      { id: 'b', type: 'number', label: 'B', variable: 'b', computed: 'a + 1' },
    ];
    const diff = computeComputedValues(circular, { a: 0, b: 0 });
    expect(typeof diff.a).toBe('number');
  });
});

// adv-4 (FP-EDITOR-GAP): action thật trong masterDetail detail.
describe('wave2 form-page adv-4: masterDetail detail action', () => {
  it('classifies only action button types as runnable in detail', () => {
    for (const type of ['button', 'actionButton', 'serviceButton',
      'expressionButton', 'createInstanceButton', 'userEventListenerButton',
      'work-action'] as const) {
      expect(isDetailActionComponent(
        { id: 'd', type, label: 'Go' })).toBe(true);
    }
    for (const type of ['text', 'number', 'heading', 'badge', 'link',
      'checkbox', 'masterDetail', 'panel'] as const) {
      expect(isDetailActionComponent(
        { id: 'd', type, label: 'X' })).toBe(false);
    }
  });
  it('detail scope overlays selected row on form values without mutation', () => {
    const form = { amount: 10, channel: 'branch' };
    const row = { amount: 99, loanId: 'L-1' };
    expect(detailActionScope(form, row))
      .toEqual({ amount: 99, channel: 'branch', loanId: 'L-1' });
    expect(form).toEqual({ amount: 10, channel: 'branch' });
    expect(detailActionScope(form, null)).toEqual(form);
    expect(detailActionScope(form, undefined)).toEqual(form);
  });
});

describe('R54 action chaining onSuccess/onFailure', () => {
  it('onSuccess chạy sau, onFailure xử lý lỗi rồi chuỗi tiếp tục', async () => {
    const ran: string[] = [];
    const result = await runActionChain([
      { kind: 'assign', targetVariable: 'a', expression: '1',
        onSuccess: [{ kind: 'assign', targetVariable: 'b', expression: '2' }] },
      { kind: 'service', serviceKey: 's', operationKey: 'op',
        onFailure: [{ kind: 'assign', targetVariable: 'c', expression: '3' }] },
      { kind: 'assign', targetVariable: 'd', expression: '4' },
    ], async (action) => {
      ran.push(action.targetVariable ?? action.kind);
      if (action.kind === 'service') throw new Error('service down');
      return action.targetVariable;
    });
    expect(ran).toEqual(['a', 'b', 'service', 'c', 'd']);
    expect(result.error).toBeUndefined();
    expect(result.completed).toBe(3);
  });
  it('không onFailure thì lỗi dừng chuỗi như cũ', async () => {
    const result = await runActionChain([
      { kind: 'service', serviceKey: 's', operationKey: 'op' },
      { kind: 'assign', targetVariable: 'd', expression: '4' },
    ], async () => { throw new Error('down'); });
    expect(result.error).toBe('down');
    expect(result.completed).toBe(0);
  });
});

describe('R107 openForm/exportReport context params', () => {
  it('parses record/branch/status context with templates', () => {
    expect(parseContextParams(
      'recordId={{recordId}}, branch={{branch}}, status=APPROVED',
    )).toEqual({
      recordId: '{{recordId}}', branch: '{{branch}}', status: 'APPROVED',
    });
  });
  it('drops malformed entries and round-trips', () => {
    expect(parseContextParams('nope, =x, 1bad=y')).toBeUndefined();
    const params = { recordId: '{{id}}', branch: 'HN' };
    expect(parseContextParams(formatContextParams(params))).toEqual(params);
    expect(formatContextParams(undefined)).toBe('');
  });
  it('form/report menu targets are legacy, page is not', () => {
    expect(isLegacyMenuTargetKind('form')).toBe(true);
    expect(isLegacyMenuTargetKind('report')).toBe(true);
    expect(isLegacyMenuTargetKind('page')).toBe(false);
    expect(isLegacyMenuTargetKind(null)).toBe(false);
  });
});
