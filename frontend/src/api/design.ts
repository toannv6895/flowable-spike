import { fetchWithTimeout } from './http';
import { t as tr } from '../i18n';
import { Identity } from './types';
import { FormApiError, identityHeaders, requestJson } from '../formspike/api';
import {
  apiErrorFallback, sanitizeApiErrorMessage,
} from './errorSanitize';

// Design shell registry client (/api/design): workspace/app/model metadata.
// The real definitions stay in their owning modules (form/page/service/...).

export type ModelType =
  | 'form' | 'page' | 'service' | 'dataDictionary' | 'dataObject'
  | 'masterData' | 'sla' | 'bpmn' | 'cmmn' | 'dmn' | 'event' | 'channel'
  | 'document' | 'template' | 'action' | 'query' | 'security' | 'sequence'
  | 'dashboardComponent' | 'notification' | 'decisionService'
  | 'user' | 'businessApi' | 'test' | 'report' | 'variableExtractor';

export const MODEL_TYPES: { type: ModelType; label: string }[] = [
  { type: 'form', get label() { return tr('common.form'); } },
  { type: 'page', get label() { return tr('common.page'); } },
  { type: 'service', get label() { return tr('common.service'); } },
  { type: 'dataDictionary', get label() { return tr('api.dataDictionary'); } },
  { type: 'dataObject', get label() { return tr('api.dataObject'); } },
  { type: 'masterData', get label() { return tr('api.masterData'); } },
  { type: 'sla', label: 'SLA' },
  { type: 'bpmn', get label() { return tr('common.processBPMN'); } },
  { type: 'cmmn', get label() { return tr('common.caseCMMN'); } },
  { type: 'dmn', get label() { return tr('api.decisionDMN'); } },
  { type: 'event', get label() { return tr('common.event'); } },
  { type: 'channel', get label() { return tr('common.channel'); } },
  { type: 'document', get label() { return tr('api.document'); } },
  { type: 'template', get label() { return tr('common.template'); } },
  { type: 'action', get label() { return tr('common.action'); } },
  { type: 'query', get label() { return tr('api.query'); } },
  { type: 'security', get label() { return tr('api.security'); } },
  { type: 'sequence', get label() { return tr('api.sequence'); } },
  { type: 'dashboardComponent', get label() { return tr('api.dashboardComponent'); } },
  { type: 'notification', get label() { return tr('api.notification'); } },
  { type: 'decisionService', get label() { return tr('api.decisionService'); } },
  { type: 'user', get label() { return tr('api.userModel'); } },
  { type: 'businessApi', get label() { return tr('api.businessApi'); } },
  { type: 'test', get label() { return tr('api.testModel'); } },
  { type: 'report', get label() { return tr('api.report'); } },
  { type: 'variableExtractor',
    get label() { return tr('api.variableExtractor'); } },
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
  /** Explorer state [bundle tabs]. */
  starred?: boolean;
  lockedBy?: string | null;
  updatedBy?: string | null;
  deployedVersion?: number | null;
  invalid?: boolean;
  main?: boolean;
  status?: 'deployed' | 'modified' | 'invalid';
}

const BASE = '/api/design';

/** Một model đã deploy trong app package. */
export interface AppPackageDeployed {
  type: string;
  key: string;
  version: number;
}

/** Kết quả deploy/rollback app package (contract backend). */
export interface AppPackageResult {
  packageVersion: number;
  deployed?: AppPackageDeployed[];
  status?: string;
}

/** Trạng thái app package: version hiện tại + lịch sử version. */
export interface AppPackageInfo {
  currentVersion: number | null;
  /** DEPLOYED / UNDEPLOYED / FAILED / ROLLED_BACK / NOT_DEPLOYED. */
  status?: string;
  versions: unknown[];
}

export const designApi = {
  listWorkspaces: (identity: Identity) =>
    requestJson<DesignWorkspace[]>(identity, `${BASE}/workspaces`),
  createWorkspace: (identity: Identity, workspace: { key: string; name: string }) =>
    requestJson<DesignWorkspace>(identity, `${BASE}/workspaces`, {
      method: 'POST', body: JSON.stringify(workspace),
    }),
  createApp: (identity: Identity, app: {
    key: string; name: string; workspaceKey: string;
  }) =>
    requestJson<DesignApp>(identity, `${BASE}/apps`, {
      method: 'POST', body: JSON.stringify(app),
    }),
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
  saveModelContent: (identity: Identity, model: DesignModel,
    content: string, expectedVersion: number) =>
    requestJson<DesignModel>(identity, BASE + "/models", {
      method: "POST",
      body: JSON.stringify({
        key: model.key, name: model.name, type: model.type,
        workspaceKey: model.workspaceKey, appKey: model.appKey,
        refKey: model.refKey, content, expectedVersion,
      }),
    }),
  starModel: (identity: Identity, model: DesignModel, starred: boolean) =>
    requestJson<DesignModel>(identity,
      `${BASE}/models/${encodeURIComponent(model.key)}/star`,
      { method: 'POST',
        body: JSON.stringify({ type: model.type, starred }) }),
  lockModel: (identity: Identity, model: DesignModel, locked: boolean) =>
    requestJson<DesignModel>(identity,
      `${BASE}/models/${encodeURIComponent(model.key)}/lock`,
      { method: 'POST',
        body: JSON.stringify({ type: model.type, locked }) }),
  // App package: deploy toàn bộ model của app thành một package version,
  // rollback về package version trước. Thiếu quyền -> HTTP 403.
  deployAppPackage: (identity: Identity, appKey: string, workspaceKey: string) =>
    requestJson<AppPackageResult>(identity,
      `${BASE}/apps/${encodeURIComponent(appKey)}/package/deploy`, {
        method: 'POST',
        body: JSON.stringify({ workspaceKey }),
      }),
  rollbackAppPackage: (identity: Identity, appKey: string, workspaceKey: string) =>
    requestJson<AppPackageResult>(identity,
      `${BASE}/apps/${encodeURIComponent(appKey)}/package/rollback`, {
        method: 'POST',
        body: JSON.stringify({ workspaceKey }),
      }),
  // Backend: GET .../package/status trả manifest mới nhất
  // (packageVersion); chưa deploy lần nào là 200 NOT_DEPLOYED
  // với packageVersion null (không phải lỗi 404).
  getAppPackage: async (identity: Identity, appKey: string,
    workspaceKey?: string): Promise<AppPackageInfo> => {
    try {
      const status = await requestJson<{
        packageVersion?: number; status?: string;
      }>(
        identity,
        `${BASE}/apps/${encodeURIComponent(appKey)}/package/status`
        + (workspaceKey
          ? `?workspaceKey=${encodeURIComponent(workspaceKey)}` : ''));
      return {
        currentVersion: status.packageVersion ?? null,
        status: status.status,
        versions: [],
      };
    } catch (e) {
      if (e instanceof FormApiError && e.status === 404) {
        return { currentVersion: null, versions: [] };
      }
      throw e;
    }
  },
  // DES-04: tải app package dạng zip (model hiện tại của app).
  exportAppPackage: async (identity: Identity, appKey: string,
    workspaceKey?: string): Promise<void> => {
    let response: Response;
    try {
      response = await fetchWithTimeout(
        `${BASE}/apps/${encodeURIComponent(appKey)}/package/export`
        + (workspaceKey
          ? `?workspaceKey=${encodeURIComponent(workspaceKey)}` : ''),
        { credentials: 'same-origin', headers: identityHeaders(identity) });
    } catch {
      throw new FormApiError('NETWORK_ERROR', apiErrorFallback(0), 0);
    }
    if (!response.ok) {
      // Lỗi có thể là HTML của proxy (backend vắng), không chỉ JSON:
      // đọc text rồi sanitize, statusText trần không lên UI.
      const text = await response.text().catch(() => '');
      type ErrorBody = { errorCode?: string; message?: string };
      let body: ErrorBody | null = null;
      try {
        body = text ? JSON.parse(text) as ErrorBody : null;
      } catch { /* HTML/text trần: sanitize theo status bên dưới */ }
      const rawMessage = body?.message ?? text;
      const message = sanitizeApiErrorMessage(rawMessage, response.status);
      if (rawMessage && rawMessage !== message) {
        console.debug('[api-error]', body?.errorCode ?? response.status,
          rawMessage);
      }
      throw new FormApiError(
        body?.errorCode ?? `HTTP_${response.status}`,
        message, response.status);
    }
    const blob = await response.blob();
    const disposition = response.headers.get('Content-Disposition') ?? '';
    const match = /filename="([^"]+)"/.exec(disposition);
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = match?.[1] ?? `${appKey}.zip`;
    link.click();
    URL.revokeObjectURL(url);
  },
  // DES-04: nhập zip app package; app đã tồn tại cần overwrite=true
  // (UI hỏi xác nhận khi backend trả 409 conflict).
  importAppPackage: (identity: Identity, file: File,
    overwrite: boolean) => {
    const form = new FormData();
    form.append('file', file);
    form.append('overwrite', String(overwrite));
    return requestJson<AppPackageResult & { appKey?: string }>(
      identity, `${BASE}/apps/package/import`,
      { method: 'POST', body: form });
  },
  // EVT-05: gỡ triển khai app package (idempotent phía backend).
  undeployAppPackage: (identity: Identity, appKey: string,
    workspaceKey: string) =>
    requestJson<AppPackageResult>(identity,
      `${BASE}/apps/${encodeURIComponent(appKey)}/package/undeploy`, {
        method: 'POST',
        body: JSON.stringify({ workspaceKey }),
      }),
};
