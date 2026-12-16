import { afterEach, describe, expect, it, vi } from 'vitest';
import { modelingApi, normalizeCaseView } from '../api/modeling';
import {
  buildCasePlanTree, canAddDiscretionary, canTriggerUserEvent,
  caseStateLabel, caseStateTone, caseVariableEntries, mergeLatestCase,
} from './caseViewLogic';

const identity = { tenant: 'default', user: 'olivia', groups: 'approvers' };

afterEach(() => vi.restoreAllMocks());

describe('normalizeCaseView', () => {
  it('đọc planItems + userEvents + discretionary + variables object', () => {
    const view = normalizeCaseView({
      caseInstanceId: 'case-1',
      caseDefinitionKey: 'loanCase',
      name: 'Loan',
      businessStatus: 'Đang thẩm định',
      state: 'active',
      variables: { amount: 100, approved: false },
      planItems: [
        { id: 'pi-stage', planItemDefinitionId: 'stage1', name: 'Thẩm định',
          type: 'stage', state: 'active' },
        { id: 'pi-task', planItemDefinitionId: 'review', name: 'Review',
          type: 'humanTask', state: 'enabled', parentId: 'pi-stage',
          assignee: 'olivia' },
        { id: 'pi-mile', planItemDefinitionId: 'approvedMile',
          name: 'Đã duyệt', type: 'milestone', state: 'available',
          stageId: 'stage1' },
      ],
      userEvents: [
        { planItemDefinitionId: 'escalate', name: 'Escalate',
          type: 'userEventListener', state: 'available' },
      ],
      discretionaryItems: [
        { planItemDefinitionId: 'extraCheck', name: 'Kiểm tra thêm',
          type: 'humanTask' },
      ],
    }, 'fallback');
    expect(view.caseInstanceId).toBe('case-1');
    expect(view.businessStatus).toBe('Đang thẩm định');
    expect(view.planItems.map((item) => item.kind))
      .toEqual(['stage', 'task', 'milestone']);
    expect(view.planItems[1].assignee).toBe('olivia');
    expect(view.userEvents[0].planItemDefinitionId).toBe('escalate');
    expect(view.discretionaryItems[0]).toMatchObject({
      planItemDefinitionId: 'extraCheck', discretionary: true,
    });
    expect(view.variables).toEqual({ amount: 100, approved: false });
  });

  it('đọc alias stages/tasks lồng nhau, variables mảng, status/kind', () => {
    const view = normalizeCaseView({
      id: 'case-2',
      definitionKey: 'claimCase',
      status: 'active',
      variables: [
        { name: 'businessStatus', value: 'Chờ giấy tờ' },
        { name: 'score', value: 7 },
      ],
      stages: [{
        id: 's1', definitionId: 'intake', name: 'Tiếp nhận',
        status: 'active',
        tasks: [{ id: 't1', definitionId: 'collect', name: 'Thu thập',
          kind: 'humanTask', status: 'completed' }],
        milestones: [{ id: 'm1', definitionId: 'ready', name: 'Sẵn sàng',
          status: 'available' }],
      }],
      availableUserEvents: [{ definitionId: 'ping', name: 'Ping' }],
      planningTableItems: [{ definitionId: 'audit', name: 'Audit',
        kind: 'humanTask', canAdd: false }],
    });
    expect(view.businessStatus).toBe('Chờ giấy tờ');
    expect(view.planItems).toHaveLength(3);
    expect(view.planItems.find((item) => item.planItemDefinitionId === 'collect'))
      .toMatchObject({ kind: 'task', state: 'completed', parentRef: 's1' });
    expect(view.userEvents[0].kind).toBe('userEvent');
    expect(view.discretionaryItems[0].available).toBe(false);
  });

  it('suy quick menu từ planItems khi backend không trả list riêng', () => {
    const view = normalizeCaseView({
      caseInstanceId: 'case-3',
      planItems: [
        { id: 'e1', planItemDefinitionId: 'approveNow', name: 'Duyệt ngay',
          type: 'userEventListener', state: 'available' },
        { id: 'e2', planItemDefinitionId: 'oldEvent', name: 'Event cũ',
          type: 'userEventListener', state: 'completed' },
        { id: 'd1', planItemDefinitionId: 'optionalTask', name: 'Việc tùy chọn',
          type: 'humanTask', state: 'available', discretionary: true },
        { id: 'd2', planItemDefinitionId: 'addedTask', name: 'Đã thêm',
          type: 'humanTask', state: 'active', discretionary: true },
      ],
    });
    expect(view.userEvents.map((item) => item.planItemDefinitionId))
      .toEqual(['approveNow']);
    expect(view.discretionaryItems.map((item) => item.planItemDefinitionId))
      .toEqual(['optionalTask']);
  });

  it('đọc action dạng string, name vi/en, variable {value,type}', () => {
    const view = normalizeCaseView({
      caseInstanceId: 'case-4',
      name: { vi: 'Hồ sơ vay', en: 'Loan file' },
      variables: {
        amount: { value: 500, type: 'long' },
        payload: { value: 1, other: true },
      },
      planItems: [{
        id: 't1', planItemDefinitionId: 'review',
        name: { vi: 'Thẩm định', en: 'Review' },
        type: 'humanTask', state: 'active',
      }],
      userEvents: ['escalate'],
      discretionaryItems: ['extraCheck'],
    });
    expect(view.name).toBe('Hồ sơ vay');
    expect(view.planItems[0].name).toBe('Thẩm định');
    expect(view.variables).toEqual({
      amount: 500, payload: { value: 1, other: true },
    });
    expect(view.userEvents[0].planItemDefinitionId).toBe('escalate');
    expect(view.discretionaryItems[0].planItemDefinitionId).toBe('extraCheck');
  });

  it('payload rỗng vẫn ra view với fallback id, không crash', () => {
    const view = normalizeCaseView(null, 'case-x');
    expect(view.caseInstanceId).toBe('case-x');
    expect(view.planItems).toEqual([]);
    expect(view.variables).toEqual({});
  });
});

describe('case view logic', () => {
  it('tone + nhãn trạng thái', () => {
    expect(caseStateTone('active')).toBe('active');
    expect(caseStateTone('ENABLED')).toBe('available');
    expect(caseStateTone('completed')).toBe('completed');
    expect(caseStateTone('terminated')).toBe('terminated');
    expect(caseStateTone('weird')).toBe('unknown');
    expect(caseStateLabel('enabled')).toBe('Sẵn sàng');
    expect(caseStateLabel('customState')).toBe('customState');
  });

  it('điều kiện trigger/thêm tôn trọng cờ và state', () => {
    const base = { planItemDefinitionId: 'x', name: 'X', kind: 'userEvent' as const };
    expect(canTriggerUserEvent({ ...base, state: 'available' })).toBe(true);
    expect(canTriggerUserEvent({ ...base, state: 'completed' })).toBe(false);
    expect(canTriggerUserEvent({ ...base, available: false })).toBe(false);
    expect(canAddDiscretionary({ ...base, kind: 'task' })).toBe(true);
    expect(canAddDiscretionary({ ...base, kind: 'task', state: 'active' }))
      .toBe(true);
    expect(canAddDiscretionary({ ...base, kind: 'task', enabled: false }))
      .toBe(false);
  });

  it('cây stage khớp parent theo instance id lẫn definition id', () => {
    const tree = buildCasePlanTree([
      { id: 'pi1', planItemDefinitionId: 'stage1', name: 'Stage',
        kind: 'stage', state: 'active' },
      { id: 'pi2', planItemDefinitionId: 'task1', name: 'Task',
        kind: 'task', state: 'enabled', parentRef: 'pi1' },
      { id: 'pi3', planItemDefinitionId: 'mile1', name: 'Mile',
        kind: 'milestone', state: 'available', parentRef: 'stage1' },
      { id: 'pi4', planItemDefinitionId: 'orphan', name: 'Orphan',
        kind: 'task', state: 'active', parentRef: 'missing' },
    ]);
    expect(tree.map((node) => node.item.planItemDefinitionId))
      .toEqual(['stage1', 'orphan']);
    expect(tree[0].children.map((node) => node.item.planItemDefinitionId))
      .toEqual(['task1', 'mile1']);
  });

  it('format variables + merge case gần nhất', () => {
    expect(caseVariableEntries({ b: { x: 1 }, a: null, c: true }))
      .toEqual([
        { name: 'a', value: null, display: '—' },
        { name: 'b', value: { x: 1 }, display: '{"x":1}' },
        { name: 'c', value: true, display: 'true' },
      ]);
    const latest = {
      caseInstanceId: 'case-new', caseDefinitionKey: 'loanCase',
      tenantId: 'default', startedAt: '2026-12-16T09:00:00.000Z',
    };
    const merged = mergeLatestCase([], latest);
    expect(merged[0]).toMatchObject({ id: 'case-new', scopeType: 'case' });
    expect(mergeLatestCase(merged, latest)).toBe(merged);
    expect(mergeLatestCase(merged, null)).toBe(merged);
  });
});

describe('modelingApi case view', () => {
  it('GET view + POST user-events/discretionary đúng contract', async () => {
    const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) =>
      new Response(JSON.stringify({
        caseInstanceId: 'case/1', planItems: [],
      }), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);

    const view = await modelingApi.getCaseView(identity, 'case/1');
    expect(view.caseInstanceId).toBe('case/1');
    expect(String(fetchMock.mock.calls[0][0]))
      .toBe('/api/modeling/cases/case%2F1/view');

    await modelingApi.triggerCaseUserEvent(identity, 'case/1', 'escalate');
    expect(String(fetchMock.mock.calls[1][0]))
      .toBe('/api/modeling/cases/case%2F1/user-events');
    const eventInit = fetchMock.mock.calls[1][1] as RequestInit;
    expect(eventInit.method).toBe('POST');
    expect(JSON.parse(String(eventInit.body)))
      .toEqual({ planItemDefinitionId: 'escalate' });

    await modelingApi.addCaseDiscretionaryPlanItem(
      identity, 'case/1', 'extraCheck');
    expect(String(fetchMock.mock.calls[2][0]))
      .toBe('/api/modeling/cases/case%2F1/discretionary');
    const discretionaryInit = fetchMock.mock.calls[2][1] as RequestInit;
    expect(JSON.parse(String(discretionaryInit.body)))
      .toEqual({ planItemDefinitionId: 'extraCheck' });
  });
});
