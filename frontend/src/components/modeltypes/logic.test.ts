import { describe, expect, it } from 'vitest';
import {
  PERMISSION_KEYS, defaultContent, formatSequenceValue,
  normalizeMappings, normalizeWorkActions, sortParamsToText,
  textToSortParams,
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
