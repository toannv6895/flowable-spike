import { Identity } from '../../api/types';
import { requestJson } from '../../formspike/api';
import { HubPage, hubItems } from './api';

// Hợp đồng architect 2026-12-24 §3 (ih-hub) + system-info/health,
// global search dùng /api/search/work hiện hữu.
const enc = encodeURIComponent;
const qs = (params: Record<string, string | number | undefined>) => {
  const s = new URLSearchParams();
  Object.entries(params).forEach(([k, v]) => {
    if (v !== undefined && String(v).trim() !== '') s.set(k, String(v));
  });
  const t = s.toString();
  return t ? `?${t}` : '';
};

export type HubPanelKind = 'decisions' | 'master-data'
  | 'form-instances' | 'action-instances' | 'sequence-values'
  | 'sla-audit';
export const HUB_PANEL_KINDS: HubPanelKind[] = [
  'decisions', 'master-data', 'form-instances', 'action-instances',
  'sequence-values', 'sla-audit',
];

export interface TenantVariable {
  key: string;
  value?: string | null;
  sensitive?: boolean;
  updatedBy?: string | null;
  updatedAt?: string | null;
}
export interface HubPanelItem {
  id: string;
  name?: string | null;
  status?: string | null;
  createdAt?: string | null;
  detail?: Record<string, unknown> | null;
}
export interface HubPanelPage extends HubPage<HubPanelItem> {
  sourceAvailable?: boolean;
  totalIsLowerBound?: boolean;
}
export interface HubIncident {
  id: string;
  source: 'dead-letter' | 'failed-job' | string;
  name?: string | null;
  exception?: string | null;
  createdAt?: string | null;
  status?: string | null;
}
export interface HubBatch {
  id: string;
  name?: string | null;
  status?: string | null;
  createdAt?: string | null;
  total?: number;
  completed?: number;
}
export interface HubSystemInfo {
  version?: string | null;
  startedAt?: string | null;
  counts?: {
    instances?: number; jobs?: number; deadLetter?: number;
    deployments?: number;
  };
  health?: { db?: string; engine?: string; index?: string };
}
export interface GlobalSearchItem {
  id: string;
  type: 'case' | 'process' | 'task' | string;
  name?: string | null;
  title?: string | null;
  status?: string | null;
  startTime?: string | null;
  definitionName?: string | null;
}

export const hubParityApi = {
  listTenantVariables: async (identity: Identity) =>
    hubItems<TenantVariable>(await requestJson<unknown>(
      identity, '/api/hub/tenant-variables')),
  putTenantVariable: (identity: Identity, key: string,
    value: string, sensitive: boolean) =>
    requestJson<TenantVariable>(
      identity, `/api/hub/tenant-variables/${enc(key)}`,
      { method: 'PUT', body: JSON.stringify({ value, sensitive }) }),
  deleteTenantVariable: (identity: Identity, key: string) =>
    requestJson<{ deleted?: boolean }>(
      identity, `/api/hub/tenant-variables/${enc(key)}`,
      { method: 'DELETE' }),

  panel: (identity: Identity, panel: HubPanelKind,
    params: { q?: string; page?: number; perPage?: number }) =>
    requestJson<HubPanelPage>(
      identity, `/api/hub/panels/${enc(panel)}${qs({ ...params })}`),
  incidents: (identity: Identity,
    params: { q?: string; page?: number; perPage?: number } = {}) =>
    requestJson<HubPage<HubIncident>>(
      identity, `/api/hub/incidents${qs({ ...params })}`),
  batches: (identity: Identity,
    params: { page?: number; perPage?: number } = {}) =>
    requestJson<HubPage<HubBatch>>(
      identity, `/api/hub/batches${qs({ ...params })}`),
  systemInfo: (identity: Identity) =>
    requestJson<HubSystemInfo>(identity, '/api/hub/system-info'),

  globalSearch: (identity: Identity, q: string) =>
    requestJson<{ items: GlobalSearchItem[]; total?: number }>(
      identity, `/api/search/work${qs({ q: q || undefined, page: 0, perPage: 30 })}`),
};
