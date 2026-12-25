import { requestJson } from '../formspike/api';
import type { Identity } from './types';

// Contract nguồn dữ liệu dùng chung Grid/Page/Report/Form (ADR-0013).
// Definition chỉ giữ sourceId + fields; quyền/masking do máy chủ enforce.

export type DataSourceKind =
  | 'SYSTEM_CASE' | 'SYSTEM_TASK' | 'SYSTEM_PROCESS' | 'SYSTEM_USER'
  | 'SYSTEM_ORG' | 'SYSTEM_DOCUMENT' | 'SYSTEM_AUDIT' | 'RECORD_TYPE'
  | 'DATA_OBJECT' | 'DICTIONARY' | 'MASTER_DATA' | 'API' | 'FILE';

export interface DataSourceField {
  key: string;
  label: string;
  type: string;
  filterable: boolean;
  sortable: boolean;
  groupable: boolean;
  aggregatable: boolean;
  masking: 'NONE' | 'PARTIAL' | 'FULL';
}

export interface DataSourceDescriptor {
  id: string;
  kind: DataSourceKind;
  label: string;
  description: string;
  fields: DataSourceField[];
  capabilities: {
    filter: boolean;
    sort: boolean;
    page: boolean;
    aggregate: boolean;
    search: boolean;
    pushdown: boolean;
  };
  maxPageSize: number;
  version: number;
}

export type DataSourceFilter =
  | { and: DataSourceFilter[] }
  | { or: DataSourceFilter[] }
  | { not: DataSourceFilter }
  | { field: string; op: string; value: unknown }
  | { field: string; isNull: boolean };

export interface DataSourceQuery {
  fields?: string[];
  filter?: DataSourceFilter;
  sort?: { field: string; direction: 'ASC' | 'DESC' }[];
  page?: { offset: number; limit: number; cursor?: string };
  search?: string;
  parameters?: Record<string, unknown>;
}

export interface DataSourceQueryResult {
  sourceId: string;
  rows: Record<string, unknown>[];
  fields: string[];
  maskedFields: string[];
  total: number;
  offset: number;
  limit: number;
  hasMore: boolean;
  nextCursor: string | null;
}

export interface DataSourceAggregate {
  groupBy: string[];
  measures: { function: string; field?: string; alias: string }[];
  filter?: DataSourceFilter;
  sort?: { field: string; direction: 'ASC' | 'DESC' }[];
  page?: { offset: number; limit: number; cursor?: string };
  parameters?: Record<string, unknown>;
}

export interface DataSourceAggregateResult {
  sourceId: string;
  rows: Record<string, unknown>[];
  total: number;
  offset: number;
  limit: number;
  hasMore: boolean;
}

const BASE = '/api/data-sources';

export const dataSourceUrl = (sourceId: string): string =>
  `${BASE}/${encodeURIComponent(sourceId)}`;

export async function listDataSources(
  identity: Identity,
): Promise<DataSourceDescriptor[]> {
  const body = await requestJson<{ items?: DataSourceDescriptor[] }>(
    identity, BASE);
  return body.items ?? [];
}

export function describeDataSource(
  identity: Identity, sourceId: string,
): Promise<DataSourceDescriptor> {
  return requestJson<DataSourceDescriptor>(identity, dataSourceUrl(sourceId));
}

export function queryDataSource(
  identity: Identity, sourceId: string, query: DataSourceQuery,
): Promise<DataSourceQueryResult> {
  return requestJson<DataSourceQueryResult>(
    identity, `${dataSourceUrl(sourceId)}/query`,
    { method: 'POST', body: JSON.stringify(query) });
}

export function aggregateDataSource(
  identity: Identity, sourceId: string, query: DataSourceAggregate,
): Promise<DataSourceAggregateResult> {
  return requestJson<DataSourceAggregateResult>(
    identity, `${dataSourceUrl(sourceId)}/aggregate`,
    { method: 'POST', body: JSON.stringify(query) });
}
