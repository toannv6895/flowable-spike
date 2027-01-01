import { describe, expect, it } from 'vitest';
import {
  BusinessApiContent, DashboardComponentContent,
  DecisionServiceContent, NotificationContent, TestContent,
  UserContent, PERMISSION_KEYS, componentRenderKind, defaultContent,
  formatSequenceValue, initialValuesToText, mappingsToText,
  actionDisplayName, normalizeMappings, normalizeWorkActions,
  sortParamsToText, normalizeVariableExtractorContent,
  validateVariableExtractor,
  textToInitialValues, textToMappings, textToSortParams,
} from './logic';

describe('model types logic', () => {
  it('permission catalog đủ 61 key (case/process 20, task 21)', () => {
    expect(PERMISSION_KEYS).toHaveLength(61);
    expect(PERMISSION_KEYS.filter((k) => k.startsWith('case.')))
      .toHaveLength(20);
    expect(PERMISSION_KEYS.filter((k) => k.startsWith('task.')))
      .toHaveLength(21);
    expect(normalizeMappings(undefined)).toHaveLength(61);
    const partial = normalizeMappings([{
      key: 'case.view',
      definition: {
        label: 'view',
        permissionValues: {
          owner: true, assignee: false, candidate: false,
          participant: false, watcher: true,
        },
      },
    }]);
    expect(partial[0].definition.permissionValues.watcher).toBe(true);
    expect(partial[1].definition.permissionValues.owner).toBe(false);
  });

  it('default content 4 type đúng shape demo', () => {
    const action = defaultContent('action', 'a1', 'A');
    expect(action).toMatchObject({
      botKey: 'cmmn-start-case-instance-bot', channels: ['menu'],
    });
    const query = defaultContent('query', 'q1', 'Q');
    expect(query).toMatchObject({
      type: 'template-query', subType: 'safe-query',
      sourceIndex: 'case-instances',
    });
    const security = defaultContent('security', 's1', 'S');
    expect('permissionMappings' in security
      && security.permissionMappings).toHaveLength(61);
    expect(defaultContent('sequence', 'seq1', 'Seq')).toMatchObject({
      start: 1, increment: 1, cycle: true,
      format: { digits: 4, prefix: 'Case-' },
    });
  });

  it('format sequence prefix + zero-pad', () => {
    expect(formatSequenceValue(7, 'Approval-', 3)).toBe('Approval-007');
    expect(formatSequenceValue(12345, 'Case-', 4)).toBe('Case-12345');
    expect(formatSequenceValue(3, null, null)).toBe('3');
    expect(formatSequenceValue(7, 'HD-{yyyy}-', 4, null, null,
      new Date(2027, 0, 2))).toBe('HD-2027-0007');
    expect(formatSequenceValue(7, null, null, null,
      'HD-{yyyy}-{MM}-{seq:6}', new Date(2027, 0, 2)))
      .toBe('HD-2027-01-000007');
    expect(formatSequenceValue(3, 'N-', 2, '-X')).toBe('N-03-X');
  });

  it('sortParameters text round-trip', () => {
    const parsed = textToSortParams('startTime:desc, name:asc');
    expect(parsed).toEqual({
      startTime: { order: 'desc' }, name: { order: 'asc' },
    });
    expect(sortParamsToText(parsed)).toBe('startTime:desc, name:asc');
  });

  it('normalize work actions từ flattened + content', () => {
    const actions = normalizeWorkActions({
      items: [{
        key: 'createLoanCaseAction', name: 'Create Loan Case',
        supported: true,
        content: {
          key: 'createLoanCaseAction', name: 'Create Loan Case',
          botKey: 'cmmn-start-case-instance-bot',
          form: { key: 'loanApplication' },
          ignoreConfirmationMessage: false,
        },
      }, { bad: true }],
    });
    expect(actions).toHaveLength(1);
    expect(actions[0].form?.key).toBe('loanApplication');
    expect(actions[0].ignoreConfirmationMessage).toBe(false);
  });
});

describe('model types đợt 2 logic', () => {
  it('defaultContent 3 type đúng schema observed', () => {
    const component = defaultContent(
      'dashboardComponent', 'loanCasesByStatus', 'Loan cases') as
      DashboardComponentContent;
    expect(component.type).toBe('barChart');
    expect(component.category).toBe('case');
    expect(component.configuration.source).toBe('cases');
    const notification = defaultContent(
      'notification', 'loanTaskNotification', 'Loan task') as
      NotificationContent;
    expect(notification.entries).toHaveLength(1);
    expect(notification.entries[0].event).toBe('taskCreated');
    expect(notification.entries[0].deliveryMethods).toEqual(['email']);
    const service = defaultContent(
      'decisionService', 'loanDecisionService', 'Loan decision') as
      DecisionServiceContent;
    expect(service.outputDecisions[0].decisionKey).toBe('loanDecision');
    expect(service.encapsulatedDecisions).toEqual([]);
  });

  it('mappings text round-trip', () => {
    const mappings = textToMappings('salary=salary; score=riskScore; bad');
    expect(mappings).toEqual([
      { source: 'salary', target: 'salary' },
      { source: 'score', target: 'riskScore' },
    ]);
    expect(mappingsToText(mappings))
      .toBe('salary=salary; score=riskScore');
  });

  it('default content đợt 3 đúng shape observed', () => {
    const user = defaultContent('user', 'u1', 'U') as UserContent;
    expect(user.initialUserType).toBe('default');
    expect(user.memberGroups).toEqual(['flowableUser']);
    const api = defaultContent(
      'businessApi', 'api1', 'API') as BusinessApiContent;
    expect(api.endpoints[0].operation).toEqual({
      type: 'startInstance', targetScopeKey: 'loanCase',
      targetScopeType: 'cmmn',
    });
    expect(api.endpoints[0].inputParameters?.[0].target).toEqual({
      type: 'variable', value: 'customerName',
    });
    const test = defaultContent('test', 't1', 'T') as TestContent;
    expect(test.targetType).toBe('dmn');
    expect(test.tests[0].assertions?.[0].expected).toBe('APPROVE');
  });

  it('initial values text round-trip', () => {
    const values = textToInitialValues('locale=vi; amount=100; bad');
    expect(values).toEqual([
      { variable: 'locale', value: 'vi' },
      { variable: 'amount', value: 100 },
    ]);
    expect(initialValuesToText(values)).toBe('locale=vi; amount=100');
  });

  it('componentRenderKind map type sang widget', () => {
    expect(componentRenderKind('value')).toBe('kpi');
    expect(componentRenderKind('pieChart')).toBe('pie');
    expect(componentRenderKind('lineChart')).toBe('line');
    expect(componentRenderKind('barChart')).toBe('bar');
    expect(componentRenderKind('table')).toBe('table');
  });
});

describe('actionDisplayName (ui-3)', () => {
  it('labels theo locale thắng tên gốc', () => {
    const action = {
      key: 'x', name: 'Create Loan Case',
      content: { labels: { vi: { name: 'Tạo hồ sơ vay' } } },
    } as never;
    expect(actionDisplayName(action, 'vi')).toBe('Tạo hồ sơ vay');
    expect(actionDisplayName(action, 'en')).toBe('Create Loan Case');
  });
  it('seed cũ chưa labels vẫn tiếng Việt ở locale VI', () => {
    const seed = { key: 'createLoanCaseAction', name: 'Create Loan Case' };
    expect(actionDisplayName(seed, 'vi')).toBe('Tạo hồ sơ vay');
    expect(actionDisplayName(seed, 'en')).toBe('Create Loan Case');
  });
});

describe('variable extractor QA fix 2026-12-27 (D3/D7)', () => {
  it('normalize object-map variableProperties thành mảng', () => {
    const content = normalizeVariableExtractorContent({
      key: 'k1', name: 'K', extends: 'work',
      variableProperties: {
        region: { type: 'string', analyzer: 'standard' },
        amount: { type: 'double' },
      } as never,
      variableExtractors: [{
        filter: { name: 'regionName' }, to: 'region',
        type: 'string',
      }],
    });
    expect(content.variableProperties).toEqual([
      { name: 'region', type: 'string', analyzer: 'standard' },
      { name: 'amount', type: 'double', analyzer: undefined },
    ]);
    expect(validateVariableExtractor(content)).toEqual([]);
  });

  it('normalize mảng giữ nguyên + tắt transform xoá expression', () => {
    const content = normalizeVariableExtractorContent({
      key: 'k1', name: 'K', extends: 'work',
      variableProperties: [
        { name: 'region', type: 'string', analyzer: 'keyword' },
      ],
      variableExtractors: [
        {
          filter: { name: 'v' }, path: '/a', to: 't',
          type: 'string', transform: false,
          transformExpression: 'upper(value)',
        },
        {
          filter: { name: 'v' }, path: '/b', to: 'u',
          type: 'string', transform: true,
          transformExpression: 'upper(value)',
        },
      ],
    });
    expect(content.variableProperties).toHaveLength(1);
    expect(content.variableExtractors[0])
      .not.toHaveProperty('transformExpression');
    expect(content.variableExtractors[1].transformExpression)
      .toBe('upper(value)');
  });
});
