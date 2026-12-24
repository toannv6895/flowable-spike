import { Identity } from '../../api/types';
import { requestJson } from '../../formspike/api';
import { HubPage, hubItems } from './api';

// Hợp đồng architect 2026-12-24 §3 (ih-hub) + system-info/health.
// Cmd-K hợp nhất hai nguồn thật: /api/search/work (hồ sơ/quy
// trình/việc, mở được trong Inspect/Work) + /api/hub/search
// (biến tổ chức/panel/sự cố, lọc theo quyền Hub).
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
  // Hợp đồng backend ih-hub: counts lồng theo loại, không phải số phẳng.
  counts?: {
    instances?: { cases?: number; processes?: number;
      tasks?: number };
    jobs?: { executable?: number; timer?: number;
      suspended?: number; deadletter?: number };
    deadLetter?: number;
    deployments?: number;
  };
  health?: { db?: string; engine?: string; index?: string };
}
export interface GlobalSearchItem {
  id: string;
  type: 'case' | 'process' | 'task' | string;
  section?: string;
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

  globalSearch: async (identity: Identity, q: string) => {
    const query = q.trim();
    const work = requestJson<{ items: GlobalSearchItem[];
      total?: number }>(
      identity,
      `/api/search/work${qs({ q: query || undefined, page: 0, perPage: 30 })}`);
    // /api/hub/search bắt buộc q và gate quyền Hub: người chỉ có
    // Inspect sẽ 403 ở nguồn này — bỏ qua nguồn lỗi, không sập Cmd-K.
    const hub = query
      ? requestJson<{ sections?: { section: string; total?: number;
          items?: GlobalSearchItem[] }[]; total?: number }>(
          identity, `/api/hub/search${qs({ q: query, limit: 10 })}`)
      : Promise.resolve(null);
    const [workResult, hubResult] =
      await Promise.allSettled([work, hub]);
    if (workResult.status === 'rejected'
        && hubResult.status === 'rejected') {
      throw workResult.reason;
    }
    const items: GlobalSearchItem[] = workResult.status === 'fulfilled'
      ? [...(workResult.value.items ?? [])] : [];
    if (hubResult.status === 'fulfilled' && hubResult.value) {
      for (const section of hubResult.value.sections ?? []) {
        for (const item of section.items ?? []) {
          items.push({ ...item, type: section.section,
            section: section.section });
        }
      }
    }
    return { items, total: items.length };
  },
};
