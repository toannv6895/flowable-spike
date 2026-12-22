import { describe, expect, it } from 'vitest';
import {
  applyExpandedSteps, defaultTemplate, existingEscalationStepIds,
  expandErrorLabel, ladderActionAt, missingByStep, missingFieldLabel,
  templateProblems, unitLabel,
} from './repeatingTemplateLogic';
import type { ExpandedTemplate } from '../../api/slaClient';

describe('repeatingTemplateLogic', () => {
  it('blank templateKey is a clear error, not a silent default', () => {
    expect(templateProblems({ ...defaultTemplate(), templateKey: '  ' }))
      .toContain('keyRequired');
    expect(templateProblems({ ...defaultTemplate(), templateKey: 'a b,c' }))
      .toContain('keyInvalid');
    expect(templateProblems(defaultTemplate())).toEqual([]);
  });

  it('validates interval, repeats, ladder and priority ranges', () => {
    expect(templateProblems({ ...defaultTemplate(), intervalValue: 0 }))
      .toContain('intervalInvalid');
    expect(templateProblems({ ...defaultTemplate(), maxRepeats: 21 }))
      .toContain('repeatsInvalid');
    expect(templateProblems({ ...defaultTemplate(), maxRepeats: 0 }))
      .toContain('repeatsInvalid');
    expect(templateProblems({ ...defaultTemplate(), actionLadder: [] }))
      .toContain('ladderEmpty');
    expect(templateProblems({ ...defaultTemplate(), basePriority: 101 }))
      .toContain('priorityInvalid');
    expect(templateProblems({ ...defaultTemplate(), urgencyIncrement: 51 }))
      .toContain('priorityInvalid');
  });

  it('ladder walks rungs then repeats the last one', () => {
    const ladder = ['email', 'priority', 'assignment'];
    expect([1, 2, 3, 4, 5].map((n) => ladderActionAt(ladder, n)))
      .toEqual(['email', 'priority', 'assignment', 'assignment', 'assignment']);
  });

  it('apply replaces same stepIds in place, keeps unrelated steps', () => {
    const doc = {
      key: 'loan',
      escalationDefinitions: [
        { stepId: 'manual-1', action: 'email' },
        { stepId: 'passed-deadline-r1', action: 'email', stale: true },
      ],
    };
    const next = applyExpandedSteps(doc, [
      { stepId: 'passed-deadline-r1', action: 'priority' },
      { stepId: 'passed-deadline-r2', action: 'assignment' },
    ]);
    const steps = next.escalationDefinitions as Record<string, unknown>[];
    expect(steps.map((s) => s.stepId)).toEqual([
      'manual-1', 'passed-deadline-r1', 'passed-deadline-r2',
    ]);
    expect(steps[1].action).toBe('priority');
    expect(steps[1].stale).toBeUndefined();
    // Doc gốc không bị sửa.
    expect(doc.escalationDefinitions[1].action).toBe('email');
  });

  it('missing fields are labelled per step in plain language', () => {
    const expanded: ExpandedTemplate = {
      templateKey: 'x', dueKind: 'completion', repeatCount: 1,
      deployable: false,
      missingFields: [{
        stepId: 'x-r1', action: 'startProcess',
        fields: ['startProcessPayload.key'],
      }],
      steps: [{ stepId: 'x-r1', action: 'startProcess' }],
    };
    expect(missingByStep(expanded).get('x-r1')).toEqual(['Bắt đầu quy trình']);
  });

  it('existing step ids are collected for collision checks', () => {
    expect(existingEscalationStepIds({
      escalationDefinitions: [{ stepId: 'a' }, { action: 'email' }],
    })).toEqual(['a']);
    expect(existingEscalationStepIds({})).toEqual([]);
  });
});

describe('repeatingTemplateLogic TR-SLA fix round', () => {
  it('missing fields never leak raw paths', () => {
    expect(missingFieldLabel('sendconversationmessage.conversationId'))
      .toBe('Cuộc trò chuyện');
    expect(missingFieldLabel('sendconversationmessage.messageText'))
      .toBe('Nội dung tin nhắn');
    expect(missingFieldLabel('emailPayload.to')).toBe('Email tới');
    expect(missingFieldLabel('brandNewPayload.field'))
      .toBe('thông tin còn thiếu');
  });

  it('expand 422 is translated by field, never raw server English', () => {
    expect(expandErrorLabel('templateKey must not be blank'))
      .toContain('Mã mẫu');
    expect(expandErrorLabel('intervalValue must be positive'))
      .toContain('Sau hạn, mỗi');
    expect(expandErrorLabel('totally unknown server sentence'))
      .toBe('Không xem trước được mẫu. Thử lại sau.');
  });

  it('units carry a clear label', () => {
    expect(unitLabel('hour', 1)).toBe('giờ');
    expect(unitLabel('minute', 6)).toBe('phút');
  });
});
