import { fetchWithTimeout } from './http';
import type { Identity } from './types';
import { normalizeTenantId } from './types';
import { csrfHeaders } from './identitySession';

// Client API Schedule/Calendar (/api/schedules). Cùng cơ chế header
// identity + CSRF như api/client.ts; lỗi giữ status để panel phân
// biệt 403 (không quyền) với lỗi thường.
export interface ScheduleCalendar {
  key: string; name: string; zoneId: string;
  weekly: Record<string, string[][]>; holidays: string[];
  exceptions: Record<string, string[][]>; version: number;
}
export interface ScheduleDef {
  key: string; name: string; status: string; rrule: string;
  dtstartLocal: string; zoneId: string; calendarKey: string | null;
  adjustPolicy: string; cutoffTime: string | null;
  cutoffPolicy: string; misfirePolicy: string; actionKey: string;
  maxAttempts: number; horizonDays: number; version: number;
}
export interface Occurrence {
  id: number; scheduleKey: string; scheduledFor: string;
  localWall: string; zoneId: string; status: string;
  attempts: number; nextAttemptAt: string; lastError: string | null;
}
export interface PreviewItem {
  scheduledFor: string; localWall: string; zoneId: string;
  offset: string;
}

export class ScheduleApiError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
}

async function request<T>(identity: Identity, path: string,
    init: RequestInit = {}): Promise<T> {
  const headers: Record<string, string> = {
    'X-Tenant': normalizeTenantId(identity.tenant),
    'X-User': identity.user || 'anonymous',
    ...(identity.groups ? { 'X-Groups': identity.groups } : {}),
    ...csrfHeaders(),
    ...(init.body ? { 'Content-Type': 'application/json' } : {}),
  };
  const response = await fetchWithTimeout(`/api/schedules${path}`,
    { ...init, headers, credentials: 'same-origin' });
  if (response.status === 204) return undefined as T;
  const text = await response.text();
  const body = text ? JSON.parse(text) : null;
  if (!response.ok) {
    throw new ScheduleApiError(response.status,
      body?.message ?? `HTTP ${response.status}`);
  }
  return body as T;
}

export const scheduleApi = {
  calendars: (id: Identity) =>
    request<ScheduleCalendar[]>(id, '/calendars'),
  createCalendar: (id: Identity, body: unknown) =>
    request<ScheduleCalendar>(id, '/calendars',
      { method: 'POST', body: JSON.stringify(body) }),
  deleteCalendar: (id: Identity, key: string) =>
    request<void>(id, `/calendars/${encodeURIComponent(key)}`,
      { method: 'DELETE' }),
  schedules: (id: Identity) => request<ScheduleDef[]>(id, ''),
  create: (id: Identity, body: unknown) =>
    request<ScheduleDef>(id, '',
      { method: 'POST', body: JSON.stringify(body) }),
  delete: (id: Identity, key: string) =>
    request<void>(id, `/${encodeURIComponent(key)}`,
      { method: 'DELETE' }),
  pause: (id: Identity, key: string) =>
    request<ScheduleDef>(id, `/${encodeURIComponent(key)}/pause`,
      { method: 'POST' }),
  resume: (id: Identity, key: string) =>
    request<ScheduleDef>(id, `/${encodeURIComponent(key)}/resume`,
      { method: 'POST' }),
  cancel: (id: Identity, key: string) =>
    request<ScheduleDef>(id, `/${encodeURIComponent(key)}/cancel`,
      { method: 'POST' }),
  materialize: (id: Identity, key: string) =>
    request<{ created: number; planned: number }>(id,
      `/${encodeURIComponent(key)}/materialize`, { method: 'POST' }),
  occurrences: (id: Identity, key: string) =>
    request<Occurrence[]>(id,
      `/${encodeURIComponent(key)}/occurrences`),
  preview: (id: Identity, body: unknown) =>
    request<PreviewItem[]>(id, '/preview',
      { method: 'POST', body: JSON.stringify(body) }),
  dlq: (id: Identity) => request<Occurrence[]>(id, '/dlq'),
  requeue: (id: Identity, occId: number) =>
    request<Occurrence>(id, `/occurrences/${occId}/requeue`,
      { method: 'POST' }),
  cancelOccurrence: (id: Identity, occId: number) =>
    request<Occurrence>(id, `/occurrences/${occId}/cancel`,
      { method: 'POST' }),
};
