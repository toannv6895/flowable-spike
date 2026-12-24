import { Identity } from '../../api/types';
import { requestJson } from '../../formspike/api';

// Client Inspect (contract: docs/inspect-status.md). Mọi endpoint
// /api/inspect/** gate access-inspect/access-design/admin ở backend.

export type InspectType = 'case' | 'process';

export interface InspectInstance {
  id: string;
  type: InspectType;
  name?: string | null;
  definitionKey?: string | null;
  businessKey?: string | null;
  status?: string | null;
  state?: string | null;
  startTime?: string | null;
  endTime?: string | null;
}

export interface InspectDiagramElement {
  id: string;
  name: string;
  elementType: string;
  kind?: 'stage' | 'step' | 'sentry';
  parentId?: string | null;
  state: 'current' | 'completed' | 'pending' | 'incident';
  x?: number | null;
  y?: number | null;
  width?: number | null;
  height?: number | null;
}

export interface InspectConnector {
  id: string;
  sourceId: string;
  targetId: string;
  kind: 'sequence' | 'sentry-entry' | 'sentry-exit' | string;
  label?: string | null;
}

export interface InspectVariable {
  name: string;
  value: unknown;
  type: string;
  scope?: string;
  truncated?: boolean;
  originalLength?: number | null;
}

export interface InspectWaitingEvent {
  kind: 'timer' | 'signal' | 'message' | 'user-event'
    | 'generic-event' | string;
  name?: string | null;
  elementId?: string | null;
  executionId?: string | null;
  jobId?: string | null;
  dueDate?: string | null;
  retries?: number | null;
  exception?: string | null;
  state?: string | null;
}

export interface InspectExceptionRow {
  jobId: string;
  elementId?: string | null;
  elementName?: string | null;
  exception?: string | null;
  stacktrace?: string | null;
  retries?: number | null;
  dueDate?: string | null;
}

export interface InspectDetails {
  instanceId: string;
  definitionName?: string | null;
  definitionKey?: string | null;
  definitionVersion?: number | null;
  startUserId?: string | null;
  identityLinks: { type: string; userId?: string | null;
    groupId?: string | null }[];
  status?: string | null;
  businessKey?: string | null;
  startTime?: string | null;
  endTime?: string | null;
}

export interface InspectEvaluateResult {
  expression: string;
  value: unknown;
  type: string;
  truncated?: boolean;
  originalLength?: number | null;
}

export interface InspectDetail extends InspectInstance {
  currentActivities: string[];
  incidentActivities?: string[];
  isTestRun?: boolean;
  currentActivityNames?: string[];
  executionTree: Record<string, unknown>[];
  diagram: InspectDiagramElement[];
  connectors?: InspectConnector[];
  variables: InspectVariable[];
  jobs: Record<string, unknown>[];
  waitingEvents?: InspectWaitingEvent[];
  exceptions?: InspectExceptionRow[];
  details?: InspectDetails;
  timeline: Record<string, unknown>[];
  breakpoints: { activityId: string; hit: boolean;
    position?: 'before' | 'after' }[];
  variablesTotal?: number;
  variablesTruncated?: boolean;
  canPause: boolean;
  canResume: boolean;
}

export interface InspectDefinition {
  type: InspectType;
  key: string;
  name: string;
  version: number;
  /** Biến bắt buộc để chạy thử; UI hỏi trước khi chạy. */
  requiredVariables?: string[];
}

export interface InspectTestModel {
  key: string;
  name: string;
  version: number;
  targetType?: string | null;
  targetKey?: string | null;
  tests: number;
}

export interface InspectAssertion {
  name?: string;
  operator?: string;
  expected?: unknown;
  actual?: unknown;
  passed?: boolean;
}

export interface InspectTestResult {
  key: string;
  name: string;
  status: string;
  passed: number;
  failed: number;
  skipped: number;
  tests: {
    key: string;
    name: string;
    status: string;
    assertions: InspectAssertion[];
    log: string[];
  }[];
}

const BASE = '/api/inspect';

function post<T>(identity: Identity, url: string, body: unknown): Promise<T> {
  return requestJson<T>(identity, url, {
    method: 'POST',
    body: JSON.stringify(body ?? {}),
  });
}

export const inspectApi = {
  instances(identity: Identity, type: string, q: string,
    page = 0, size = 20) {
    const params = new URLSearchParams();
    if (type) params.set('type', type);
    if (q) params.set('q', q);
    params.set('page', String(page));
    params.set('size', String(size));
    return requestJson<{ items: InspectInstance[]; total: number;
      page: number; size: number; truncated?: boolean }>(
      identity, `${BASE}/instances?${params}`);
  },
  detail(identity: Identity, type: InspectType, id: string) {
    return requestJson<InspectDetail>(
      identity, `${BASE}/instances/${type}/${encodeURIComponent(id)}`);
  },
  setVariable(identity: Identity, type: InspectType, id: string,
    name: string, value: unknown) {
    return post<InspectDetail>(identity,
      `${BASE}/instances/${type}/${encodeURIComponent(id)}/variables`,
      { name, value });
  },
  trigger(identity: Identity, type: InspectType, id: string,
    kind: string, name?: string,
    opts?: { executionId?: string; jobId?: string }) {
    return post<InspectDetail>(identity,
      `${BASE}/instances/${type}/${encodeURIComponent(id)}/trigger`,
      { kind, name: name || undefined,
        executionId: opts?.executionId || undefined,
        jobId: opts?.jobId || undefined });
  },
  deleteVariable(identity: Identity, type: InspectType, id: string,
    name: string) {
    return requestJson<InspectDetail>(identity,
      `${BASE}/instances/${type}/${encodeURIComponent(id)}`
      + `/variables/${encodeURIComponent(name)}`,
      { method: 'DELETE' });
  },
  evaluate(identity: Identity, type: InspectType, id: string,
    expression: string) {
    return post<InspectEvaluateResult>(identity,
      `${BASE}/instances/${type}/${encodeURIComponent(id)}/evaluate`,
      { expression });
  },
  step(identity: Identity, type: InspectType, id: string, action: string,
    jobId?: string) {
    return post<InspectDetail>(identity,
      `${BASE}/instances/${type}/${encodeURIComponent(id)}/step`,
      { action, jobId: jobId || undefined });
  },
  addBreakpoint(identity: Identity, type: InspectType, id: string,
    activityId: string, position: 'before' | 'after' = 'before') {
    return post<InspectDetail>(identity,
      `${BASE}/instances/${type}/${encodeURIComponent(id)}/breakpoints`,
      { activityId, position });
  },
  removeBreakpoint(identity: Identity, type: InspectType, id: string,
    activityId: string) {
    return requestJson<InspectDetail>(identity,
      `${BASE}/instances/${type}/${encodeURIComponent(id)}`
      + `/breakpoints/${encodeURIComponent(activityId)}`,
      { method: 'DELETE' });
  },
  deleteTestInstance(identity: Identity, type: InspectType, id: string) {
    return requestJson<{ deleted: boolean }>(identity,
      `${BASE}/instances/${type}/${encodeURIComponent(id)}`,
      { method: 'DELETE' });
  },
  definitions(identity: Identity) {
    return requestJson<{ items: InspectDefinition[]; total: number }>(
      identity, `${BASE}/definitions`);
  },
  startTestRun(identity: Identity, type: InspectType,
    definitionKey: string,
    variables: Record<string, unknown> = {}) {
    return post<InspectDetail>(identity, `${BASE}/test-runs`,
      { type, definitionKey, variables });
  },
  testModels(identity: Identity) {
    return requestJson<{ items: InspectTestModel[]; total: number }>(
      identity, `${BASE}/test-models`);
  },
  runTestModel(identity: Identity, key: string) {
    return post<InspectTestResult>(identity,
      `${BASE}/test-models/${encodeURIComponent(key)}/run`, {});
  },
};
