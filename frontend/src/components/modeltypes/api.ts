import { Identity } from '../../api/types';
import { requestJson } from '../../formspike/api';
import {
  ModelType1, ModelView, WorkAction, normalizeWorkActions,
} from './logic';

// Authoring + runtime client cho 4 model type đợt 1. PUT body = content
// shape demo trực tiếp; response flattened + content verbatim.

const PATHS: Record<ModelType1, string> = {
  action: '/api/platform-api/action-models',
  query: '/api/platform-api/query-models',
  security: '/api/platform-api/security-models',
  sequence: '/api/platform-api/sequence-models',
  dashboardComponent:
    '/api/platform-api/dashboard-component-models',
  notification: '/api/platform-api/notification-models',
  decisionService: '/api/platform-api/decision-service-models',
};

export const modelTypesApi = {
  list: <T>(identity: Identity, type: ModelType1) =>
    requestJson<{ items: ModelView<T>[] }>(identity, PATHS[type]),
  get: <T>(identity: Identity, type: ModelType1, key: string) =>
    requestJson<ModelView<T>>(
      identity, `${PATHS[type]}/${encodeURIComponent(key)}`),
  deploy: <T>(identity: Identity, type: ModelType1, key: string,
    content: T) =>
    requestJson<ModelView<T>>(
      identity, `${PATHS[type]}/${encodeURIComponent(key)}`,
      { method: 'PUT', body: JSON.stringify(content) }),
  remove: (identity: Identity, type: ModelType1, key: string) =>
    requestJson<unknown>(
      identity, `${PATHS[type]}/${encodeURIComponent(key)}`,
      { method: 'DELETE' }),

  workActions: async (identity: Identity, params: {
    scopeType?: string; scopeId?: string; definitionKey?: string;
    state?: string; channel?: string;
  }): Promise<WorkAction[]> => {
    const query = new URLSearchParams();
    for (const [k, v] of Object.entries(params)) if (v) query.set(k, v);
    const suffix = query.toString() ? `?${query.toString()}` : '';
    return normalizeWorkActions(
      await requestJson<unknown>(identity, `/api/work/actions${suffix}`));
  },
  executeAction: (identity: Identity, key: string, body: {
    scopeType?: string; scopeId?: string;
    variables?: Record<string, unknown>;
    formValues?: Record<string, unknown>;
  }) => requestJson<Record<string, unknown>>(
    identity,
    `/api/platform-api/action-models/${encodeURIComponent(key)}/execute`,
    { method: 'POST', body: JSON.stringify(body) }),

  runQuery: (identity: Identity, key: string, sourceIndex: string,
    body: {
      parameters?: Record<string, unknown>; page?: number;
      perPage?: number; sorts?: { field: string; order: string }[];
    }) => requestJson<{
      data: Record<string, unknown>[]; total: number;
      page: number; perPage: number; warnings?: string[];
    }>(identity,
      `/api/search/query-${sourceIndex === 'work-instances'
        ? 'work' : 'case'}-instances/query/${encodeURIComponent(key)}`,
      // Backend page 0-based; UI page 1-based.
      { method: 'POST', body: JSON.stringify({
        ...body, page: Math.max(0, (body.page ?? 1) - 1),
      }) }),

  // Đợt 2 runtime: catalog/query component, preview/test-send
  // notification, evaluate decision service.
  componentCatalog: (identity: Identity) =>
    requestJson<{ items: Record<string, unknown>[] }>(identity,
      '/api/platform-api/dashboard-component-definitions'),
  componentQuery: (identity: Identity, key: string, body: {
    parameters?: Record<string, unknown>;
    configuration?: Record<string, unknown>;
    pinnedVersion?: number; title?: string;
  }) => requestJson<Record<string, unknown>>(identity,
    '/api/platform-api/dashboard-component-definitions/'
    + `${encodeURIComponent(key)}/query`,
    { method: 'POST', body: JSON.stringify(body) }),
  notificationPreview: (identity: Identity, key: string,
    body: Record<string, unknown>) =>
    requestJson<{ items: Record<string, unknown>[] }>(identity,
      `/api/platform-api/notification-models/${encodeURIComponent(key)}/preview`,
      { method: 'POST', body: JSON.stringify(body) }),
  notificationTestSend: (identity: Identity, key: string,
    body: Record<string, unknown>) =>
    requestJson<{ items: Record<string, unknown>[] }>(identity,
      `/api/platform-api/notification-models/${encodeURIComponent(key)}/test-send`,
      { method: 'POST', body: JSON.stringify(body) }),
  decisionServiceEvaluate: (identity: Identity, key: string,
    variables: Record<string, unknown>) =>
    requestJson<{
      outputs: Record<string, unknown>;
      steps: Record<string, unknown>[];
    }>(identity,
      `/api/platform-api/decision-service-models/${encodeURIComponent(key)}/evaluate`,
      { method: 'POST', body: JSON.stringify({ variables }) }),

  sequenceNext: (identity: Identity, key: string, count = 1) =>
    requestJson<{ formattedValue?: string; formattedValues?: string[] }>(
      identity,
      `/api/platform-api/sequence-models/${encodeURIComponent(key)}/next`,
      { method: 'POST', body: JSON.stringify({ count }) }),
};
