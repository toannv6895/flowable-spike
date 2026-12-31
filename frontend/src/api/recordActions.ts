import { fetchWithTimeout } from './http';
import { t as tr } from '../i18n';
import { csrfHeaders } from './identitySession';
import { sanitizeApiErrorMessage } from './errorSanitize';
import { ApiError, normalizeTenantId, type Identity } from './types';

/**
 * Client hành động khai báo `/api/record-actions/**` (core generic
 * GĐ2-A). Bước thi hành nằm trong định nghĩa đã publish phía
 * server; client chỉ gửi đích + đầu vào. Execute mang
 * `Idempotency-Key` sinh cho mỗi ý định bấm; dry-run không ghi.
 */
const BASE = '/api/record-actions';

export interface RecordActionDefinition {
  actionKey: string;
  version: number;
  status: 'DRAFT' | 'PUBLISHED' | 'RETIRED';
  labels: Record<string, string>;
  callerGroups: string[];
  targetTypeKey: string | null;
  inputs: { name: string; required: boolean }[];
}

export interface RecordActionResult {
  executionId: string;
  actionKey: string;
  actionVersion: number;
  status: 'RUNNING' | 'SUCCEEDED' | 'DRY_RUN';
  replayed: boolean;
  dryRun: boolean;
  transitions: { typeKey: string; id: string; fromStatus: string | null; toStatus: string | null }[];
  created: { typeKey: string; id: string }[];
  updated: { typeKey: string; id: string }[];
  deleted: { typeKey: string; id: string }[];
  trace: { stepId: string; kind: string; outcome: string }[];
}

export interface RecordActionRequest {
  targetId?: string;
  expectedRowVersion?: number;
  input?: Record<string, unknown>;
  version?: number;
}

async function request<T>(
  identity: Identity,
  path: string,
  init: RequestInit = {},
  extraHeaders: Record<string, string> = {},
): Promise<T> {
  const headers: Record<string, string> = {
    'X-Tenant': normalizeTenantId(identity.tenant),
    'X-User': identity.user || 'anonymous',
    ...(identity.groups ? { 'X-Groups': identity.groups } : {}),
    ...csrfHeaders(),
    ...extraHeaders,
    ...(init.body ? { 'Content-Type': 'application/json' } : {}),
  };
  let response: Response;
  try {
    response = await fetchWithTimeout(`${BASE}${path}`, {
      ...init,
      headers,
      credentials: 'same-origin',
    });
  } catch {
    throw new ApiError('NETWORK_ERROR', tr('common.cannotConnectToTheBackendCheckThe'), 0);
  }
  const text = await response.text();
  let body: unknown = null;
  try {
    body = text ? JSON.parse(text) : null;
  } catch {
    body = text;
  }
  if (!response.ok) {
    const record = body && typeof body === 'object'
      ? body as { errorCode?: unknown; message?: unknown }
      : {};
    const errorCode = typeof record.errorCode === 'string'
      ? record.errorCode : `HTTP_${response.status}`;
    const rawMessage = typeof record.message === 'string' ? record.message : text;
    throw new ApiError(
      errorCode,
      sanitizeApiErrorMessage(rawMessage, response.status),
      response.status,
    );
  }
  return body as T;
}

export const recordActionsApi = {
  /** Hành động khả dụng cho loại đích (nút hành động trên bản ghi). */
  available: (identity: Identity, targetTypeKey: string) =>
    request<RecordActionDefinition[]>(
      identity,
      `/available?targetTypeKey=${encodeURIComponent(targetTypeKey)}`,
    ),

  execute: (
    identity: Identity,
    actionKey: string,
    body: RecordActionRequest,
    idempotencyKey: string = crypto.randomUUID(),
  ) =>
    request<RecordActionResult>(
      identity,
      `/${encodeURIComponent(actionKey)}/execute`,
      { method: 'POST', body: JSON.stringify(body) },
      { 'Idempotency-Key': idempotencyKey },
    ),

  /** Chạy thử không ghi, không cần khoá idempotency. */
  dryRun: (identity: Identity, actionKey: string, body: RecordActionRequest) =>
    request<RecordActionResult>(
      identity,
      `/${encodeURIComponent(actionKey)}/dry-run`,
      { method: 'POST', body: JSON.stringify(body) },
    ),
};

/** Nhãn nút: nhãn theo locale của định nghĩa, thiếu thì actionKey. */
export function recordActionLabel(
  definition: RecordActionDefinition,
  locale: string,
): string {
  return definition.labels?.[locale]
    || definition.labels?.vi
    || definition.labels?.en
    || definition.actionKey;
}
