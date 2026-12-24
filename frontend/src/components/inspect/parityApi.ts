import { Identity } from '../../api/types';
import { requestJson } from '../../formspike/api';
import { InspectDetail, InspectType } from './api';

// Hợp đồng architect 2026-12-24 §2 (ih-inspect). Endpoint chưa có
// trên branch này -> lỗi được panel degrade trung tính, không fake.
const BASE = '/api/inspect';
const enc = encodeURIComponent;
const post = <T,>(identity: Identity, url: string, body: unknown) =>
  requestJson<T>(identity, url, {
    method: 'POST', body: JSON.stringify(body ?? {}),
  });

export interface InspectRecording {
  recordingId?: string;
  id?: string;
  type: InspectType;
  instanceId: string;
  definitionKey?: string | null;
  name?: string | null;
  status: string;
  steps?: InspectRecordingStep[];
  createdAt?: string | null;
}
export interface InspectRecordingStep {
  seq: number;
  action: string;
  payload?: Record<string, unknown> | null;
  at?: string | null;
  actor?: string | null;
}
export interface BulkRunItem {
  key: string;
  passed?: number;
  failed?: number;
  status?: string;
  error?: string | null;
  assertions?: unknown[];
}
export interface EventSubscription {
  kind: string;
  name?: string | null;
  executionId?: string | null;
  createdAt?: string | null;
}
// Hợp đồng backend ih-inspect (ADR-0007): POST form-debug
// {payload, apply} -> diff từng biến; validationAvailable=false
// (chưa validate theo schema biểu mẫu — carry-over tường minh).
export interface FormDebugDiff {
  name: string;
  current?: unknown;
  edited?: unknown;
  changed: boolean;
  masked?: boolean;
}
export interface FormDebugResult {
  type: InspectType;
  instanceId: string;
  taskId?: string | null;
  taskKey?: string | null;
  formKey?: string | null;
  diff: FormDebugDiff[];
  applied: boolean;
  validationAvailable: boolean;
  validationNote?: string | null;
}

export const recordingIdOf = (r: InspectRecording) =>
  r.recordingId ?? r.id ?? '';

export const inspectParityApi = {
  listRecordings: (identity: Identity) =>
    requestJson<{ items: InspectRecording[]; total?: number }>(
      identity, `${BASE}/recordings`),
  startRecording: (identity: Identity, type: InspectType,
    definitionKey: string, name?: string) =>
    post<InspectRecording>(identity, `${BASE}/recordings`,
      { type, definitionKey, name: name || undefined }),
  recordingDetail: (identity: Identity, id: string) =>
    requestJson<InspectRecording>(
      identity, `${BASE}/recordings/${enc(id)}`),
  finishRecording: (identity: Identity, id: string,
    name: string, key?: string) =>
    post<{ testModelKey: string }>(
      identity, `${BASE}/recordings/${enc(id)}/finish`,
      { name, key: key || undefined }),
  deleteRecording: (identity: Identity, id: string) =>
    requestJson<{ deleted?: boolean }>(
      identity, `${BASE}/recordings/${enc(id)}`, { method: 'DELETE' }),

  bulkRun: (identity: Identity, keys: string[]) =>
    post<{ items: BulkRunItem[]; total?: number;
      passed?: number; failed?: number }>(
      identity, `${BASE}/test-models/bulk-run`, { keys }),
  exportTestModel: (identity: Identity, key: string) =>
    requestJson<Record<string, unknown>>(
      identity, `${BASE}/test-models/${enc(key)}/export`),
  importTestModel: (identity: Identity,
    document: Record<string, unknown>, overwrite: boolean) =>
    post<{ key?: string }>(identity, `${BASE}/test-models/import`,
      { document, overwrite }),

  fastForward: (identity: Identity, type: InspectType, id: string) =>
    post<{ executed: number; stoppedReason: string }>(
      identity, `${BASE}/instances/${type}/${enc(id)}/step`,
      { action: 'fast-forward' }),
  skipActivity: (identity: Identity, type: InspectType, id: string,
    activityId: string, reason: string,
    mockVariables?: Record<string, unknown>) =>
    post<InspectDetail>(
      identity, `${BASE}/instances/${type}/${enc(id)}/skip-activity`,
      { activityId, reason, mockVariables }),
  localVariables: (identity: Identity, type: InspectType, id: string,
    executionId: string) =>
    requestJson<{ items: { name: string; value: unknown;
      type?: string }[] }>(
      identity,
      `${BASE}/instances/${type}/${enc(id)}/variables`
      + `?scope=local&executionId=${enc(executionId)}`),
  setLocalVariable: (identity: Identity, type: InspectType, id: string,
    executionId: string, name: string, value: unknown) =>
    post<InspectDetail>(
      identity, `${BASE}/instances/${type}/${enc(id)}/variables`,
      { name, value, scope: 'local', executionId }),
  eventSubscriptions: (identity: Identity, type: InspectType,
    id: string) =>
    requestJson<{ items: EventSubscription[] }>(
      identity,
      `${BASE}/instances/${type}/${enc(id)}/event-subscriptions`),
  // Form debugger: dry-run (apply=false, read gate) hoặc áp dụng
  // payload vào biến phiên (apply=true, write gate + audit).
  formDebug: (identity: Identity, type: InspectType, id: string,
    payload: Record<string, unknown>, apply = false) =>
    post<FormDebugResult>(
      identity, `${BASE}/instances/${type}/${enc(id)}/form-debug`,
      { payload, apply }),
};
