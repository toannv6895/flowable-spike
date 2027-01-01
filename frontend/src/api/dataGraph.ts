import { fetchWithTimeout } from './http';
import { t as tr } from '../i18n';
import { ApiError, Identity, normalizeTenantId } from './types';
import { csrfHeaders } from './identitySession';
import { sanitizeApiErrorMessage } from './errorSanitize';

// Client graph dữ liệu generic (/api/data-graphs, ADR-0013).
// Identity headers như client.ts; lỗi sanitize trước khi lên UI.

const BASE = '/api/data-graphs';

export interface DataGraphDef {
  tenantId: string;
  key: string;
  name: string;
  relationType: string;
  nodeType?: string | null;
  acyclic: boolean;
  createdAt: string;
  createdBy?: string | null;
}

export interface DataGraphNode {
  graphKey: string;
  nodeKey: string;
  label: string;
  nodeType?: string | null;
  sensitivity: 'NORMAL' | 'RESTRICTED';
  attributes: Record<string, string>;
  masked: boolean;
}

export interface DataGraphEdge {
  parentNodeKey: string;
  childNodeKey: string;
  quantity: number;
  factor: number;
  sortOrder: number;
  edgeType?: string | null;
  unit?: string | null;
  unitFactor?: number | null;
  lossPercent?: number | null;
}

export interface DataGraphVersion {
  id: string;
  graphKey: string;
  parentNodeKey: string;
  versionNo: number;
  status: 'DRAFT' | 'PUBLISHED' | 'RETIRED';
  effectiveFrom: string;
  effectiveTo?: string | null;
  edges: DataGraphEdge[];
  contentHash: string;
  createdBy?: string | null;
  createdAt: string;
  publishedAt?: string | null;
}

export interface ExplosionLine {
  nodeKey: string;
  label: string;
  nodeType?: string | null;
  level: number;
  path: string[];
  quantityPer: number;
  cumulativeQuantity: number;
  versionNo?: number | null;
  leaf: boolean;
  masked: boolean;
  edgeType?: string | null;
  unit?: string | null;
  lossPercent?: number | null;
}

export interface ExplosionResult {
  graphKey: string;
  rootNodeKey: string;
  asOf: string;
  rootQuantity: number;
  lines: ExplosionLine[];
  totals: Record<string, number>;
  truncated: boolean;
  maxDepth: number;
  maxNodes: number;
}

export interface WhereUsedLine {
  ancestorNodeKey: string;
  label: string;
  level: number;
  path: string[];
  cumulativeQuantity: number;
  versionNo?: number | null;
  masked: boolean;
  edgeType?: string | null;
  unit?: string | null;
  lossPercent?: number | null;
}

export interface DataGraphSnapshot {
  id: string;
  graphKey: string;
  rootNodeKey: string;
  asOf: string;
  rootQuantity: number;
  consumerRef?: string | null;
  explosion: ExplosionResult;
  contentHash: string;
  createdBy?: string | null;
  createdAt: string;
}

export interface PickerNode {
  value: string;
  title: string;
  cumulativeQuantity: number;
  versionNo?: number | null;
  masked: boolean;
  children: PickerNode[];
}

export interface PickerResult {
  graphKey: string;
  relationType: string;
  rootNodeKey: string;
  asOf: string;
  root: PickerNode | null;
  truncated: boolean;
}

async function request<T>(
  identity: Identity, path: string, init: RequestInit = {},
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
      ...init, headers, credentials: 'same-origin',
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
    const record = (body && typeof body === 'object')
      ? body as { errorCode?: unknown; message?: unknown } : {};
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

export const dataGraphApi = {
  listGraphs: (identity: Identity) =>
    request<DataGraphDef[]>(identity, ''),
  createGraph: (identity: Identity, command: {
    key: string; name: string; relationType: string;
    nodeType?: string; acyclic?: boolean;
  }) => request<DataGraphDef>(identity, '', {
    method: 'POST', body: JSON.stringify(command),
  }),
  listNodes: (identity: Identity, graphKey: string, q = '') =>
    request<DataGraphNode[]>(identity,
      `/${enc(graphKey)}/nodes?q=${enc(q)}&limit=200`),
  upsertNode: (identity: Identity, graphKey: string, command: {
    nodeKey: string; label: string; nodeType?: string;
    sensitivity?: string; attributes?: Record<string, string>;
  }) => request<DataGraphNode>(identity, `/${enc(graphKey)}/nodes`, {
    method: 'POST', body: JSON.stringify(command),
  }),
  listVersions: (identity: Identity, graphKey: string) =>
    request<DataGraphVersion[]>(identity,
      `/${enc(graphKey)}/versions`),
  createVersion: (identity: Identity, graphKey: string, command: {
    parentNodeKey: string; effectiveFrom: string;
    effectiveTo?: string;
    edges: { childNodeKey: string; quantity: number;
      factor?: number; edgeType?: string; unit?: string;
      unitFactor?: number; lossPercent?: number }[];
  }) => request<DataGraphVersion>(identity,
    `/${enc(graphKey)}/versions`, {
      method: 'POST', body: JSON.stringify(command),
    }),
  publishVersion: (identity: Identity, graphKey: string,
    versionId: string) =>
    request<DataGraphVersion>(identity,
      `/${enc(graphKey)}/versions/${enc(versionId)}/publish`,
      { method: 'POST' }),
  explode: (identity: Identity, graphKey: string, root: string,
    asOf?: string, quantity?: number) =>
    request<ExplosionResult>(identity,
      `/${enc(graphKey)}/explode?root=${enc(root)}`
      + (asOf ? `&asOf=${enc(asOf)}` : '')
      + (quantity ? `&quantity=${quantity}` : '')),
  whereUsed: (identity: Identity, graphKey: string, node: string,
    asOf?: string) =>
    request<{ lines: WhereUsedLine[]; truncated: boolean }>(identity,
      `/${enc(graphKey)}/where-used?node=${enc(node)}`
      + (asOf ? `&asOf=${enc(asOf)}` : '')),
  createSnapshot: (identity: Identity, graphKey: string, command: {
    rootNodeKey: string; asOf?: string; quantity?: number;
    consumerRef?: string;
  }) => request<DataGraphSnapshot>(identity,
    `/${enc(graphKey)}/snapshots`, {
      method: 'POST', body: JSON.stringify(command),
    }),
  listSnapshots: (identity: Identity, graphKey: string,
    consumerRef?: string) =>
    request<DataGraphSnapshot[]>(identity,
      `/${enc(graphKey)}/snapshots`
      + (consumerRef ? `?consumerRef=${enc(consumerRef)}` : '')),
  picker: (identity: Identity, graphKey: string, root: string,
    asOf?: string, maxDepth?: number) =>
    request<PickerResult>(identity,
      `/${enc(graphKey)}/picker?root=${enc(root)}`
      + (asOf ? `&asOf=${enc(asOf)}` : '')
      + (maxDepth ? `&maxDepth=${maxDepth}` : '')),
};
