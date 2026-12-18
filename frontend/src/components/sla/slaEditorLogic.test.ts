import { describe, expect, it } from 'vitest';
import {
  SlaDoc, actionsForSection, addStep, disableCustomWeek, docToJson,
  dueConfig, enableCustomWeek, escalationVisible, hasCustomWeek,
  jsonToDoc, localProblems, moveStep, newStep, payloadString,
  removeStep, setCalendarType, setDayIntervals, setDueConfig,
  setField, setPayloadField, setStepAction, setSuspendConfig,
  stepsOf, suspendConfig, workingWeekIntervals,
} from './slaEditorLogic';
import {
  listSlaAssignments, removeSlaAssignment, setSlaAssignment,
} from '../assignment/slaAssignment';

const baseDoc = (): SlaDoc => ({
  key: 'loanApplicationSLA',
  name: 'Loan Application SLA',
  description: 'desc',
  slaType: 'all',
  businessCalendarType: 'working_week',
  businessCalendarValue: 'standard',
  holidayCalendarKey: 'vn-holidays',
  timezone: 'Asia/Ho_Chi_Minh',
  completionDueDateValue: '4',
  completionDueDateTimeUnit: 'hour',
  inProgressStartDueDateValue: '1',
  inProgressStartDueDateTimeUnit: 'hour',
  inProgressStartOnClaim: false,
  suspendAllowed: true,
  suspendAllowedRoles: ['assignee'],
  suspendTimeLimitConfig: { type: 'relatedToCompletion', value: '2', unit: 'hour' },
  initializationDefinitions: [],
  assignmentDefinitions: [],
  escalationDefinitions: [{
    stepId: 'esc-1', escalationType: 'completion',
    escalationRelativeType: 'before', escalationTimeValue: '1',
    escalationTimeUnit: 'hour', action: 'priority', condition: '',
    actionConfig: { priorityPayload: { value: 90 } },
  }],
  completionDefinitions: [],
  futureField: { nested: [1, 2, 3] },
});

describe('doc round-trip', () => {
  it('keeps unknown fields through edits and JSON view', () => {
    let doc = baseDoc();
    doc = setField(doc, 'name', 'Renamed');
    doc = addStep(doc, 'initializationDefinitions');
    expect(doc.futureField).toEqual({ nested: [1, 2, 3] });
    const parsed = jsonToDoc(docToJson(doc));
    expect('doc' in parsed && parsed.doc.futureField)
      .toEqual({ nested: [1, 2, 3] });
    expect(jsonToDoc('{bad')).toHaveProperty('error');
    expect(jsonToDoc('[1]')).toHaveProperty('error');
  });

  it('localProblems flags missing key/name only', () => {
    expect(localProblems(baseDoc())).toEqual([]);
    expect(localProblems({})).toEqual(['missingKey', 'missingName']);
  });
});

describe('calendar', () => {
  it('switching type sets preset / null like the editor', () => {
    let doc = setCalendarType(baseDoc(), '24_7');
    expect(doc.businessCalendarValue).toBeNull();
    doc = setCalendarType(doc, 'working_week');
    expect(doc.businessCalendarValue).toBe('standard');
    doc = setCalendarType(doc, 'custom');
    expect(doc.businessCalendarValue).toBe('standard');
  });

  it('custom week seeds from preset and edits per day', () => {
    let doc = enableCustomWeek(baseDoc());
    expect(hasCustomWeek(doc)).toBe(true);
    const intervals = workingWeekIntervals(doc)!;
    expect(intervals.MONDAY).toEqual([{ start: '08:00', end: '17:00' }]);
    expect(intervals.SATURDAY).toBeUndefined();
    doc = setDayIntervals(doc, 'MONDAY', [
      { start: '08:00', end: '12:00' }, { start: '13:00', end: '17:00' },
    ]);
    expect(workingWeekIntervals(doc)!.MONDAY).toHaveLength(2);
    doc = setDayIntervals(doc, 'FRIDAY', []);
    expect(workingWeekIntervals(doc)!.FRIDAY).toBeUndefined();
    // Đổi khỏi working_week bỏ intervals (validator yêu cầu).
    doc = setCalendarType(doc, '24_7');
    expect(hasCustomWeek(doc)).toBe(false);
    expect(hasCustomWeek(disableCustomWeek(enableCustomWeek(baseDoc()))))
      .toBe(false);
  });
});

describe('due config', () => {
  it('value and expression are mutually exclusive', () => {
    let doc = setDueConfig(baseDoc(), 'completion',
      { mode: 'expression', expression: '${hours}' });
    expect(doc.completionDueDateExpression).toBe('${hours}');
    expect(doc.completionDueDateValue).toBeUndefined();
    expect(dueConfig(doc, 'completion').mode).toBe('expression');
    doc = setDueConfig(doc, 'completion', { mode: 'value', value: '8' });
    expect(doc.completionDueDateValue).toBe('8');
    expect(doc.completionDueDateExpression).toBeUndefined();
    expect(dueConfig(doc, 'reaction'))
      .toEqual({ mode: 'value', value: '1', expression: '', unit: 'hour' });
  });

  it('escalation tab hidden only for slaType none', () => {
    expect(escalationVisible('none')).toBe(false);
    expect(escalationVisible('completion')).toBe(true);
    expect(escalationVisible('all')).toBe(true);
  });
});

describe('steps', () => {
  it('adds, moves, removes steps with section defaults', () => {
    let doc = addStep(baseDoc(), 'assignmentDefinitions');
    expect(stepsOf(doc, 'assignmentDefinitions')[0].action).toBe('assignment');
    doc = addStep(doc, 'escalationDefinitions');
    const esc = stepsOf(doc, 'escalationDefinitions');
    expect(esc[1]).toMatchObject({
      stepId: 'step2', escalationType: 'completion',
      escalationRelativeType: 'before', escalationTimeValue: '1',
      escalationTimeUnit: 'day', action: 'startProcess',
    });
    doc = moveStep(doc, 'escalationDefinitions', 1, -1);
    expect(stepsOf(doc, 'escalationDefinitions')[0].stepId).toBe('step2');
    expect(moveStep(doc, 'escalationDefinitions', 0, -1)).toBe(doc);
    doc = removeStep(doc, 'escalationDefinitions', 0);
    expect(stepsOf(doc, 'escalationDefinitions')).toHaveLength(1);
    expect(newStep('completionDefinitions', []).action).toBe('startProcess');
  });

  it('completion section filters priority/assignment actions', () => {
    expect(actionsForSection('completionDefinitions'))
      .not.toContain('priority');
    expect(actionsForSection('completionDefinitions'))
      .not.toContain('assignment');
    expect(actionsForSection('escalationDefinitions')).toContain('priority');
  });

  it('changing action keeps old payload and seeds the new one', () => {
    let doc = setStepAction(baseDoc(), 'escalationDefinitions', 0, 'email');
    let step = stepsOf(doc, 'escalationDefinitions')[0];
    expect(step.actionConfig).toMatchObject({
      priorityPayload: { value: 90 },
      emailPayload: { to: [], subject: '', bodyType: 'text' },
    });
    doc = setPayloadField(doc, 'escalationDefinitions', 0, 'subject', 'Hi');
    step = stepsOf(doc, 'escalationDefinitions')[0];
    expect(payloadString(step, 'subject')).toBe('Hi');
    doc = setStepAction(doc, 'escalationDefinitions', 0, 'priority');
    step = stepsOf(doc, 'escalationDefinitions')[0];
    expect(step.actionConfig).toMatchObject({
      priorityPayload: { value: 90 },
      emailPayload: { subject: 'Hi' },
    });
  });

  it('assignment entries round-trip through the target picker helpers', () => {
    let doc = addStep(baseDoc(), 'assignmentDefinitions');
    const config = stepsOf(doc, 'assignmentDefinitions')[0]
      .actionConfig as SlaDoc;
    config.assignmentPayload = [{
      type: 'candidateGroups', selection: 'static', value: 'loan-reviewers',
    }];
    doc = { ...doc, assignmentDefinitions: [{
      action: 'assignment', condition: '', actionConfig: config,
    }] };
    const locations = listSlaAssignments(doc)
      .filter((l) => l.section === 'assignmentDefinitions');
    expect(locations).toHaveLength(1);
    expect(locations[0].kind).toBe('candidateGroups');
    doc = setSlaAssignment(doc, locations[0], 'assignee',
      { type: 'user', key: 'olivia' });
    const entry = (stepsOf(doc, 'assignmentDefinitions')[0]
      .actionConfig as SlaDoc).assignmentPayload as SlaDoc[];
    expect(entry[0]).toMatchObject({ type: 'assignee', value: 'olivia' });
    doc = removeSlaAssignment(doc, locations[0]);
    expect(stepsOf(doc, 'assignmentDefinitions')).toHaveLength(0);
  });
});

describe('suspension', () => {
  it('reads and writes allowed/roles/limit keeping unknown limit keys', () => {
    const doc = {
      ...baseDoc(),
      suspendTimeLimitConfig: {
        type: 'unlimited', customFlag: true,
      },
    };
    expect(suspendConfig(doc)).toMatchObject({
      allowed: true, roles: ['assignee'], limitType: 'unlimited',
    });
    const next = setSuspendConfig(doc, {
      allowed: false, roles: ['owner', 'participants'],
      limitType: 'relatedToInProgressStart', limitValue: '30',
      limitUnit: 'minute',
    });
    expect(next.suspendAllowed).toBe(false);
    expect(next.suspendAllowedRoles).toEqual(['owner', 'participants']);
    expect(next.suspendTimeLimitConfig).toEqual({
      type: 'relatedToInProgressStart', customFlag: true,
      value: '30', unit: 'minute',
    });
    const cleared = setSuspendConfig(next, { limitValue: '' });
    expect((cleared.suspendTimeLimitConfig as SlaDoc).value).toBeUndefined();
  });
});
