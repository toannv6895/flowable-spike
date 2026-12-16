import { Identity } from './types';
import { requestJson } from '../formspike/api';

// Design shell registry client (/api/design): workspace/app/model metadata.
// The real definitions stay in their owning modules (form/page/service/...).

export type ModelType =
  | 'form' | 'page' | 'service' | 'dataDictionary' | 'dataObject'
  | 'masterData' | 'sla' | 'bpmn' | 'cmmn' | 'dmn' | 'event' | 'channel';

export const MODEL_TYPES: { type: ModelType; label: string }[] = [
  { type: 'form', label: 'Form' },
  { type: 'page', label: 'Page' },
  { type: 'service', label: 'Service' },
  { type: 'dataDictionary', label: 'Data Dictionary' },
  { type: 'dataObject', label: 'Data Object' },
  { type: 'masterData', label: 'Master Data' },
  { type: 'sla', label: 'SLA' },
  { type: 'bpmn', label: 'Process (BPMN)' },
  { type: 'cmmn', label: 'Case (CMMN)' },
  { type: 'dmn', label: 'Decision (DMN)' },
  { type: 'event', label: 'Event' },
  { type: 'channel', label: 'Channel' },
];

export interface DesignWorkspace {
  key: string;
  name: string;
  description?: string | null;
  version: number;
  tenantId: string;
  createdAt: string;
  updatedAt: string;
}

export interface DesignApp extends DesignWorkspace {
  workspaceKey: string;
}

export interface DesignModel extends DesignWorkspace {
  type: ModelType;
  workspaceKey: string;
  appKey: string;
  refKey: string;
  content?: string | null;
}

const BASE = '/api/design';

export const designApi = {
  listWorkspaces: (identity: Identity) =>
    requestJson<DesignWorkspace[]>(identity, `${BASE}/workspaces`),
  listApps: (identity: Identity, workspaceKey?: string) =>
    requestJson<DesignApp[]>(identity,
      `${BASE}/apps${workspaceKey ? `?workspaceKey=${encodeURIComponent(workspaceKey)}` : ''}`),
  listModels: (identity: Identity, params: {
    workspaceKey?: string; appKey?: string; type?: string; q?: string;
  } = {}) => {
    const query = new URLSearchParams();
    if (params.workspaceKey) query.set('workspaceKey', params.workspaceKey);
    if (params.appKey) query.set('appKey', params.appKey);
    if (params.type) query.set('type', params.type);
    if (params.q) query.set('q', params.q);
    const suffix = query.toString() ? `?${query.toString()}` : '';
    return requestJson<DesignModel[]>(identity, `${BASE}/models${suffix}`);
  },
  getModel: (identity: Identity, key: string, type: string) =>
    requestJson<DesignModel>(identity,
      `${BASE}/models/${encodeURIComponent(key)}?type=${encodeURIComponent(type)}`),
  createModel: (identity: Identity, model: {
    key: string; name: string; type: ModelType; workspaceKey: string; appKey: string;
  }) =>
    requestJson<DesignModel>(identity, `${BASE}/models`, {
      method: 'POST',
      body: JSON.stringify(model),
    }),
};
