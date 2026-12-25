import { fetchWithTimeout } from './http';
import { t as tr } from '../i18n';
import { csrfHeaders } from './identitySession';
import { sanitizeApiErrorMessage } from './errorSanitize';
import { ApiError, normalizeTenantId, type Identity } from './types';

/**
 * Client template generic `/api/record-templates/**` (GĐ6 đội D):
 * danh sách gói, xem trước diff, cài một thao tác, lịch sử cài.
 * Trùng mã không ghi đè phía server; nhân bản mã bằng hậu tố
 * tường minh do người cài chọn.
 */
const BASE = '/api/record-templates';

export interface RecordTemplateSummary {
  templateKey: string;
  version: number;
  labels: Record<string, string>;
  descriptions: Record<string, string>;
  domainLabels: Record<string, string>;
  typeCount: number;
  actionCount: number;
  grantCount: number;
  reportCount: number;
  printTemplateCount: number;
  sampleRowCount: number;
  screenCount: number;
  typeKeys: string[];
  kind?: 'application' | 'record';
  dependsOn?: { templateKey: string; minVersion: number }[];
  modelCount?: number;
  personaCount?: number;
  menuCount?: number;
  appKey?: string | null;
  installedVersion?: number | null;
  rollbackAvailable?: boolean;
  rollbackVersion?: number | null;
  personaLabels?: Record<string, string>[];
  installedCloneSuffixes?: string[];
}

export type TemplateItemAction =
  | 'CREATE'
  | 'ALREADY_INSTALLED'
  | 'MERGE'
  | 'CONFLICT'
  | 'DEFERRED'
  | 'UPGRADE';

export interface TemplateInstallPreview {
  templateKey: string;
  version: number;
  cloneSuffix: string;
  installable: boolean;
  items: {
    kind: string;
    key: string;
    action: TemplateItemAction;
    detail: string;
    /** Tên hiển thị VI/EN từ định nghĩa trong gói. */
    labels?: Record<string, string>;
  }[];
  sampleRowCount: number;
  warnings: string[];
  previewToken: string;
}

export interface TemplateInstallResult {
  templateKey: string;
  version: number;
  cloneSuffix: string;
  status:
    | 'INSTALLED'
    | 'ALREADY_INSTALLED'
    | 'PARTIAL'
    | 'BLOCKED'
    | 'IN_PROGRESS'
    | 'ROLLED_BACK';
  steps: { kind: string; key: string; outcome: string; detail: string }[];
  installedBy: string;
  installedAt: string;
}

export interface TemplateInstallRequest {
  cloneSuffix?: string;
  includeSample?: boolean;
  includeDependencies?: boolean;
  previewToken?: string;
}

async function request<T>(
  identity: Identity,
  path: string,
  init: RequestInit = {},
): Promise<T> {
  const headers: Record<string, string> = {
    'X-Tenant': normalizeTenantId(identity.tenant),
    'X-User': identity.user || 'anonymous',
    ...(identity.groups ? { 'X-Groups': identity.groups } : {}),
    ...csrfHeaders(),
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
    throw new ApiError(
      'NETWORK_ERROR',
      tr('common.cannotConnectToTheBackendCheckThe'),
      0,
    );
  }
  const text = await response.text();
  let body: unknown = null;
  try {
    body = text ? JSON.parse(text) : null;
  } catch {
    body = text;
  }
  if (!response.ok) {
    const record =
      body && typeof body === 'object'
        ? (body as { errorCode?: unknown; message?: unknown })
        : {};
    const errorCode =
      typeof record.errorCode === 'string'
        ? record.errorCode
        : `HTTP_${response.status}`;
    const rawMessage =
      typeof record.message === 'string' ? record.message : text;
    throw new ApiError(
      errorCode,
      sanitizeApiErrorMessage(rawMessage, response.status),
      response.status,
    );
  }
  return body as T;
}

export const recordTemplatesApi = {
  list: (identity: Identity) => request<RecordTemplateSummary[]>(identity, ''),

  preview: (
    identity: Identity,
    templateKey: string,
    body: TemplateInstallRequest,
  ) =>
    request<TemplateInstallPreview>(
      identity,
      `/${encodeURIComponent(templateKey)}/preview`,
      { method: 'POST', body: JSON.stringify(body) },
    ),

  install: (
    identity: Identity,
    templateKey: string,
    body: TemplateInstallRequest,
  ) =>
    request<TemplateInstallResult>(
      identity,
      `/${encodeURIComponent(templateKey)}/install`,
      { method: 'POST', body: JSON.stringify(body) },
    ),

  installs: (identity: Identity) =>
    request<TemplateInstallResult[]>(identity, '/installs'),

  rollback: (
    identity: Identity,
    templateKey: string,
    body: TemplateInstallRequest,
  ) =>
    request<TemplateInstallResult>(
      identity,
      `/${encodeURIComponent(templateKey)}/rollback`,
      { method: 'POST', body: JSON.stringify(body) },
    ),

  rollbackPreview: (
    identity: Identity,
    templateKey: string,
    body: TemplateInstallRequest,
  ) =>
    request<TemplateInstallPreview>(
      identity,
      `/${encodeURIComponent(templateKey)}/rollback/preview`,
      { method: 'POST', body: JSON.stringify(body) },
    ),
};
