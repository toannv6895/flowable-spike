import type { Identity } from '../../api/types';
import { requestJson } from '../../formspike/api';
import type { AuditEntry } from './logic';

// Contract batch A/C/D (docs/quickwit-audit-status.md,
// docs/archive/history-housekeeping-status.md).

export interface AuditTypeInfo {
  type: string;
  subTypes: string[];
  count: number;
}

export interface Page<T> { items: T[]; total: number }

const qs = (params: Record<string, string | number | boolean | undefined>) => {
  const search = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) {
    if (v !== undefined && v !== '') search.set(k, String(v));
  }
  const text = search.toString();
  return text ? `?${text}` : '';
};

export const auditTrailApi = {
  typeInfo: (identity: Identity, scopeType: string, scopeId: string) =>
    requestJson<{ types: AuditTypeInfo[] }>(identity,
      `/api/work/audit-trail-type-info${qs({ scopeId, scopeType })}`),
  trail: (identity: Identity, scopeType: string, scopeId: string,
    page: number, size: number, type?: string, subType?: string) =>
    requestJson<Page<AuditEntry>>(identity,
      `/api/work/audit-trail${qs({
        scopeId, scopeType, type, subType, includePayload: true,
        page, size, sort: 'creationTime,desc',
      })}`),
};

export interface HistoryRow { [key: string]: unknown }

export const historyApi = {
  activities: (identity: Identity, processId: string, start: number, size: number) =>
    requestJson<Page<HistoryRow>>(identity,
      `/api/work/process-instances/${encodeURIComponent(processId)}/history/activities${qs({ start, size })}`),
  planItems: (identity: Identity, caseId: string, start: number, size: number) =>
    requestJson<Page<HistoryRow>>(identity,
      `/api/work/case-instances/${encodeURIComponent(caseId)}/history/plan-items${qs({ start, size })}`),
  decisions: (identity: Identity, scope: 'case' | 'process',
    scopeId: string, start: number, size: number) =>
    requestJson<Page<HistoryRow>>(identity,
      `/api/work/decisions${qs({
        [scope === 'case' ? 'caseInstanceId' : 'processInstanceId']: scopeId,
        start, size,
      })}`),
  decision: (identity: Identity, id: string) =>
    requestJson<HistoryRow>(identity,
      `/api/work/decisions/${encodeURIComponent(id)}`),
};

export function isForbidden(error: unknown): boolean {
  return typeof error === 'object' && error !== null
    && (error as { status?: number }).status === 403;
}
