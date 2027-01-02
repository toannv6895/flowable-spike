import { t as tr } from '../i18n';
import { csrfHeaders } from './identitySession';
import { sanitizeApiErrorMessage } from './errorSanitize';
import { ApiError, normalizeTenantId, type Identity } from './types';

/**
 * Client báo cáo/in + màn bản ghi (GĐ6 đội B, gd6-design §3.2/§3.4).
 * Báo cáo chạy bằng quyền người xem phía server; client không mặt
 * nạ trường thay cổng — trường ẩn vắng khỏi dữ liệu trả về.
 */

export interface RecordFieldDef {
  name: string;
  typeRef: string | null;
  kind: 'SCALAR' | 'REFERENCE' | 'CHILD_COLLECTION' | 'RELATION' | null;
  required: boolean;
  unique: boolean;
  indexed: boolean;
  searchable: boolean;
  aggregatable: boolean;
  computedExpression: { source?: string } | null;
  reference: { targetTypeKey: string } | null;
  child: { childTypeKey: string } | null;
  labels: Record<string, string> | null;
  order: number | null;
  sensitive: boolean;
  movement: unknown;
  rollup: unknown;
  pattern?: string | null;
  minValue?: string | null;
  maxValue?: string | null;
}

export interface RecordTypeDef {
  typeKey: string;
  version: number;
  status: 'DRAFT' | 'PUBLISHED' | 'RETIRED';
  fields: RecordFieldDef[];
  allowedGroups: string[];
  initialStatus: string | null;
  labels: Record<string, string> | null;
  transitions: {
    name: string;
    fromStatuses: string[];
    toStatus: string;
    labels: Record<string, string> | null;
    callerGroups: string[];
    actionOnly?: boolean;
  }[];
  lockedStatuses?: string[];
}

export interface RecordView {
  id: string;
  typeKey: string;
  typeVersion: number;
  parentId: string | null;
  businessKey: string | null;
  status: string | null;
  data: Record<string, unknown>;
  rowVersion: number;
  createdAt: string;
  createdBy: string;
  updatedAt: string;
  updatedBy: string;
}

export interface RecordPage {
  items: RecordView[];
  nextCursor: string | null;
  totalCount: number;
}

export interface ReportMeasure {
  function: string;
  field: string | null;
  labels: Record<string, string>;
}

export interface ReportDefinition {
  tenantId: string | null;
  reportKey: string;
  version: number;
  status: 'DRAFT' | 'PUBLISHED' | 'RETIRED';
  labels: Record<string, string>;
  sourceTypeKey: string | null;
  groupByField: string | null;
  measures: ReportMeasure[];
  filter: Record<string, unknown> | null;
  timeField: string | null;
  timeBucket: string | null;
  chartType: string;
  contentHash: string | null;
}

export interface ReportRunResult {
  reportKey: string;
  version: number;
  sourceTypeKey: string;
  groupByField: string;
  columns: { key: string; labels: Record<string, string>; kind: string; masked?: boolean }[];
  rows: Record<string, unknown>[];
  policyVersion: number;
  truncated: boolean;
  ranAt: string;
}

export interface PrintTemplateDefinition {
  tenantId: string | null;
  templateKey: string;
  version: number;
  status: 'DRAFT' | 'PUBLISHED' | 'RETIRED';
  labels: Record<string, string>;
  typeKey: string | null;
  title: string | null;
  fields: string[];
  childField: string | null;
  childFields: string[];
  totalFields: string[];
  contentHash: string | null;
}

export interface PrintField {
  name: string;
  labels: Record<string, string>;
  value: string;
}

export interface PrintRenderView {
  templateKey: string;
  version: number;
  typeKey: string;
  title: string;
  status: string | null;
  businessKey: string | null;
  fields: PrintField[];
  childField: string | null;
  childRows: PrintField[][];
  totals: PrintField[];
  printedAt: string;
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
    response = await fetch(path, {
      ...init,
      headers,
      credentials: 'same-origin',
    });
  } catch {
    throw new ApiError('NETWORK_ERROR',
      tr('common.cannotConnectToTheBackendCheckThe'), 0);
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
    const rawMessage = typeof record.message === 'string'
      ? record.message : text;
    throw new ApiError(errorCode,
      sanitizeApiErrorMessage(rawMessage, response.status),
      response.status);
  }
  return body as T;
}

const enc = encodeURIComponent;

export const recordReportsApi = {
  definitions: (identity: Identity) =>
    request<RecordTypeDef[]>(identity, '/api/records/definitions'),

  query: (identity: Identity, typeKey: string, body: {
    filter?: Record<string, unknown> | null;
    sort?: { field: string; ascending: boolean }[];
    limit?: number;
    offset?: number;
  }) => request<RecordPage>(identity,
    `/api/records/${enc(typeKey)}/query`,
    { method: 'POST', body: JSON.stringify(body) }),

  get: (identity: Identity, typeKey: string, id: string) =>
    request<RecordView>(identity,
      `/api/records/${enc(typeKey)}/instances/${enc(id)}`),

  create: (identity: Identity, typeKey: string,
    data: Record<string, unknown>, businessKey?: string,
    parentId?: string) =>
    request<RecordView>(identity,
      `/api/records/${enc(typeKey)}/instances`,
      {
        method: 'POST',
        body: JSON.stringify({
          clientId: crypto.randomUUID(),
          parentId: parentId || null,
          businessKey: businessKey || null,
          data,
        }),
      }),

  myAccess: (identity: Identity, typeKey: string) =>
    request<{ typeKey: string; operations: string[] }>(identity,
      `/api/records/${enc(typeKey)}/my-access`),

  update: (identity: Identity, typeKey: string, id: string,
    rowVersion: number, data: Record<string, unknown>) =>
    request<RecordView>(identity,
      `/api/records/${enc(typeKey)}/instances/${enc(id)}`,
      { method: 'PUT', body: JSON.stringify({ rowVersion, data }) }),

  remove: (identity: Identity, typeKey: string, id: string,
    rowVersion: number) =>
    request<RecordView>(identity,
      `/api/records/${enc(typeKey)}/instances/${enc(id)}`,
      { method: 'DELETE', body: JSON.stringify({ rowVersion }) }),

  transition: (identity: Identity, typeKey: string, id: string,
    name: string, rowVersion: number) =>
    request<RecordView>(identity,
      `/api/records/${enc(typeKey)}/instances/${enc(id)}`
      + `/transitions/${enc(name)}`,
      { method: 'POST', body: JSON.stringify({ rowVersion }) }),

  children: (identity: Identity, typeKey: string, id: string,
    childField: string) =>
    request<RecordPage>(identity,
      `/api/records/${enc(typeKey)}/instances/${enc(id)}`
      + `/children/${enc(childField)}?limit=200`),

  reports: (identity: Identity) =>
    request<ReportDefinition[]>(identity,
      '/api/record-reports/definitions'),

  saveReport: (identity: Identity, draft: ReportDefinition) =>
    request<ReportDefinition>(identity,
      `/api/record-reports/definitions/${enc(draft.reportKey)}`,
      { method: 'PUT', body: JSON.stringify(draft) }),

  validateReport: (identity: Identity, key: string) =>
    request<{ publishable: boolean; issues: string[] }>(identity,
      `/api/record-reports/definitions/${enc(key)}/validate`,
      { method: 'POST' }),

  publishReport: (identity: Identity, key: string) =>
    request<ReportDefinition>(identity,
      `/api/record-reports/definitions/${enc(key)}/publish`,
      { method: 'POST' }),

  runReport: (identity: Identity, key: string, locale: string,
    filter?: Record<string, unknown> | null) =>
    request<ReportRunResult>(identity,
      `/api/record-reports/${enc(key)}/run`,
      { method: 'POST',
        body: JSON.stringify({ locale, filter: filter ?? null }) }),

  exportReport: async (identity: Identity, key: string,
    locale: string,
    filter?: Record<string, unknown> | null): Promise<Blob> => {
    const response = await fetch(
      `/api/record-reports/${enc(key)}/export?locale=${enc(locale)}`,
      {
        method: 'POST',
        headers: {
          'X-Tenant': normalizeTenantId(identity.tenant),
          'X-User': identity.user || 'anonymous',
          ...(identity.groups ? { 'X-Groups': identity.groups } : {}),
          ...csrfHeaders(),
          'Content-Type': 'application/json',
        },
        credentials: 'same-origin',
        body: JSON.stringify({ locale, filter: filter ?? null }),
      });
    if (!response.ok) {
      const text = await response.text();
      throw new ApiError(`HTTP_${response.status}`,
        sanitizeApiErrorMessage(text, response.status),
        response.status);
    }
    return response.blob();
  },

  printTemplates: (identity: Identity) =>
    request<PrintTemplateDefinition[]>(identity,
      '/api/record-print-templates'),

  savePrintTemplate: (identity: Identity,
    draft: PrintTemplateDefinition) =>
    request<PrintTemplateDefinition>(identity,
      `/api/record-print-templates/${enc(draft.templateKey)}`,
      { method: 'PUT', body: JSON.stringify(draft) }),

  validatePrintTemplate: (identity: Identity, key: string) =>
    request<{ publishable: boolean; issues: string[] }>(identity,
      `/api/record-print-templates/${enc(key)}/validate`,
      { method: 'POST' }),

  publishPrintTemplate: (identity: Identity, key: string) =>
    request<PrintTemplateDefinition>(identity,
      `/api/record-print-templates/${enc(key)}/publish`,
      { method: 'POST' }),

  renderPrint: (identity: Identity, key: string, typeKey: string,
    id: string) =>
    request<PrintRenderView>(identity,
      `/api/record-print-templates/${enc(key)}/render/`
      + `${enc(typeKey)}/${enc(id)}`),
};

/** Nhãn theo locale, thiếu thì VI → EN → mã (mã chỉ khi chưa có nhãn). */
export function localizedLabel(
  labels: Record<string, string> | null | undefined,
  locale: string,
  fallback: string,
): string {
  return labels?.[locale] || labels?.vi || labels?.en || fallback;
}
