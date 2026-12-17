// SLA assignment/escalation editor logic: đọc/ghi assignmentPayload
// trong SLA definition JSON mà không đụng phần còn lại của document.
import {
  AssignmentTarget, SlaAssignmentKind, isQueueTarget,
  slaEntryFromTarget, targetFromSlaEntry,
} from './assignmentTarget';

export type SlaStepSection =
  | 'initializationDefinitions' | 'assignmentDefinitions'
  | 'escalationDefinitions' | 'completionDefinitions';

export const SLA_STEP_SECTIONS: SlaStepSection[] = [
  'initializationDefinitions', 'assignmentDefinitions',
  'escalationDefinitions', 'completionDefinitions',
];

export interface SlaAssignmentLocation {
  section: SlaStepSection;
  stepIndex: number;
  entryIndex: number;
  kind: SlaAssignmentKind;
  target: AssignmentTarget | null;
  /** stepId của escalation step (nếu có). */
  stepId?: string;
}

type Doc = Record<string, unknown>;

const isRecord = (v: unknown): v is Doc =>
  Boolean(v) && typeof v === 'object' && !Array.isArray(v);

const stepsOf = (doc: Doc, section: SlaStepSection): Doc[] =>
  Array.isArray(doc[section]) ? doc[section] as Doc[] : [];

const entriesOf = (step: Doc): Doc[] => {
  const config = isRecord(step.actionConfig) ? step.actionConfig : {};
  return Array.isArray(config.assignmentPayload)
    ? config.assignmentPayload as Doc[] : [];
};

/** Mọi entry assignment trong definition (assignment + escalation...). */
export function listSlaAssignments(doc: unknown): SlaAssignmentLocation[] {
  if (!isRecord(doc)) return [];
  const locations: SlaAssignmentLocation[] = [];
  for (const section of SLA_STEP_SECTIONS) {
    stepsOf(doc, section).forEach((step, stepIndex) => {
      if (!isRecord(step) || step.action !== 'assignment') return;
      entriesOf(step).forEach((entry, entryIndex) => {
        if (!isRecord(entry)) return;
        locations.push({
          section, stepIndex, entryIndex,
          kind: (typeof entry.type === 'string'
            ? entry.type : 'assignee') as SlaAssignmentKind,
          target: targetFromSlaEntry(entry),
          stepId: typeof step.stepId === 'string' ? step.stepId : undefined,
        });
      });
    });
  }
  return locations;
}

const cloneDoc = (doc: Doc): Doc => JSON.parse(JSON.stringify(doc)) as Doc;

/** Ghi target vào một entry; kind tự khớp queue/personal khi cần. */
export function setSlaAssignment(
  doc: Doc,
  location: Pick<SlaAssignmentLocation, 'section' | 'stepIndex' | 'entryIndex'>,
  kind: SlaAssignmentKind,
  target: AssignmentTarget,
): Doc {
  const next = cloneDoc(doc);
  const step = stepsOf(next, location.section)[location.stepIndex];
  if (!isRecord(step)) return next;
  const effectiveKind = isQueueTarget(target) && kind === 'assignee'
    ? 'candidateGroups'
    : !isQueueTarget(target) && kind === 'candidateGroups'
      ? 'assignee' : kind;
  const config = isRecord(step.actionConfig) ? step.actionConfig : {};
  const entries = entriesOf(step);
  entries[location.entryIndex] = slaEntryFromTarget(effectiveKind, target);
  config.assignmentPayload = entries;
  step.actionConfig = config;
  return next;
}

/** Xoá một entry; step rỗng payload thì xoá cả step. */
export function removeSlaAssignment(
  doc: Doc,
  location: Pick<SlaAssignmentLocation, 'section' | 'stepIndex' | 'entryIndex'>,
): Doc {
  const next = cloneDoc(doc);
  const steps = stepsOf(next, location.section);
  const step = steps[location.stepIndex];
  if (!isRecord(step)) return next;
  const entries = entriesOf(step);
  entries.splice(location.entryIndex, 1);
  if (entries.length === 0) {
    steps.splice(location.stepIndex, 1);
    next[location.section] = steps;
  } else {
    const config = isRecord(step.actionConfig) ? step.actionConfig : {};
    config.assignmentPayload = entries;
    step.actionConfig = config;
  }
  return next;
}

/** Thêm step assignment mới (assignmentDefinitions hoặc escalation). */
export function addSlaAssignment(
  doc: Doc,
  section: 'assignmentDefinitions' | 'escalationDefinitions',
  target: AssignmentTarget = { type: 'group' },
): Doc {
  const next = cloneDoc(doc);
  const steps = stepsOf(next, section);
  const kind: SlaAssignmentKind = isQueueTarget(target)
    ? 'candidateGroups' : 'assignee';
  const step: Doc = {
    ...(section === 'escalationDefinitions' ? {
      stepId: `esc-${steps.length + 1}`,
      escalationType: 'completion',
      escalationRelativeType: 'before',
      escalationTimeValue: '1',
      escalationTimeUnit: 'hour',
    } : {}),
    action: 'assignment',
    condition: '',
    actionConfig: { assignmentPayload: [slaEntryFromTarget(kind, target)] },
  };
  next[section] = [...steps, step];
  return next;
}
