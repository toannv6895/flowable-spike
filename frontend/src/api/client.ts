import { t as tr } from '../i18n';
import {
  ApiError,
  DataDictionaryDefinition,
  DataObjectDefinition,
  DataObjectInstance,
  ExecutionLog,
  Identity,
  IdentityLink,
  InstancePage,
  MasterDataCollection,
  MasterDataItem,
  Metrics,
  ServiceDefinition,
  HolidayCalendar,
  SlaDashboard,
  SlaDefinition,
  SlaInstance,
  SlaPreviewResult,
  SlaValidationResult,
  ValidationResult,
  normalizeTenantId,
} from './types';
import { csrfHeaders } from './identitySession';
import { sanitizeApiErrorMessage } from './errorSanitize';
import { fetchWithTimeout } from './http';

const BASE = '/api/service-registry';
const DICTIONARY_BASE = '/api/data-dictionary';
const DATA_OBJECT_BASE = '/api/data-objects';
const MASTER_DATA_BASE = '/api/master-data';
const SLA_BASE = '/api/sla';

async function request<T>(
  identity: Identity,
  path: string,
  init: RequestInit = {},
  base: string = BASE,
): Promise<T> {
  const headers: Record<string, string> = {
    'X-Tenant': normalizeTenantId(identity.tenant),
    'X-User': identity.user || 'anonymous',
    ...(identity.groups ? { 'X-Groups': identity.groups } : {}),
    // BFF session: CSRF token on mutating requests (no-op in
    // dev-header mode / Bearer calls). Identity headers above are
    // overwritten server-side when a session or token is present.
    ...csrfHeaders(),
    ...(init.body ? { 'Content-Type': 'application/json' } : {}),
  };
  let response: Response;
  try {
    response = await fetchWithTimeout(`${base}${path}`, { ...init, headers, credentials: 'same-origin' });
  } catch {
    throw new ApiError('NETWORK_ERROR', tr('common.cannotConnectToTheBackendCheckThe'), 0);
  }
  if (response.status === 204) {
    return undefined as T;
  }
  const text = await response.text();
  const body = text ? safeParse(text) : null;
  if (!response.ok) {
    const record = (body && typeof body === 'object')
      ? body as { errorCode?: unknown; message?: unknown } : {};
    const errorCode = typeof record.errorCode === 'string'
      ? record.errorCode : `HTTP_${response.status}`;
    // Backend vắng/proxy trả HTML hoặc JSON dump: message thô
    // không bao giờ vào ApiError (banner/toast render message);
    // errorCode/status giữ nguyên cho logic + console.
    const rawMessage = typeof record.message === 'string'
      ? record.message : text;
    const message = sanitizeApiErrorMessage(rawMessage, response.status);
    if (rawMessage && rawMessage !== message) {
      console.debug('[api-error]', errorCode, response.status, rawMessage);
    }
    throw new ApiError(errorCode, message, response.status);
  }
  return body as T;
}

function safeParse(text: string): unknown {
  try {
    return JSON.parse(text);
  } catch {
    return text;
  }
}

export const api = {
  listDefinitions: (identity: Identity) =>
    request<ServiceDefinition[]>(identity, '/definitions'),

  getDefinition: (identity: Identity, key: string, version?: number) =>
    request<ServiceDefinition>(
      identity,
      `/definitions/${encodeURIComponent(key)}${version ? `?version=${version}` : ''}`,
    ),

  deployDefinition: (identity: Identity, definition: ServiceDefinition) =>
    request<ServiceDefinition>(identity, '/definitions', {
      method: 'POST',
      body: JSON.stringify(definition),
    }),

  deleteDefinition: (identity: Identity, key: string) =>
    request<void>(identity, `/definitions/${encodeURIComponent(key)}`, { method: 'DELETE' }),

  testOperation: (
    identity: Identity,
    key: string,
    operation: string,
    inputs: Record<string, unknown>,
  ) =>
    request<unknown>(
      identity,
      `/definitions/${encodeURIComponent(key)}/operations/${encodeURIComponent(operation)}/test`,
      { method: 'POST', body: JSON.stringify({ inputs }) },
    ),

  searchOperation: (
    identity: Identity,
    key: string,
    operation: string,
    params: Record<string, string>,
  ) => {
    const query = new URLSearchParams(params).toString();
    return request<unknown>(
      identity,
      `/definitions/${encodeURIComponent(key)}/operations/${encodeURIComponent(operation)}/search${query ? `?${query}` : ''}`,
    );
  },

  logs: (identity: Identity) => request<ExecutionLog[]>(identity, '/logs'),

  metrics: (identity: Identity) => request<Metrics>(identity, '/metrics'),

  importOpenApi: (identity: Identity, key: string, openApiJson: string) =>
    request<ServiceDefinition>(identity, `/import/openapi?key=${encodeURIComponent(key)}`, {
      method: 'POST',
      body: openApiJson,
    }),
};

export const dictionaryApi = {
  list: (identity: Identity) =>
    request<DataDictionaryDefinition[]>(identity, '/definitions', {}, DICTIONARY_BASE),
  deploy: (identity: Identity, definition: DataDictionaryDefinition) =>
    request<DataDictionaryDefinition>(identity, '/definitions',
      { method: 'POST', body: JSON.stringify(definition) }, DICTIONARY_BASE),
  validate: (identity: Identity, key: string, typeName: string, value: unknown) =>
    request<ValidationResult>(identity,
      `/definitions/${encodeURIComponent(key)}/validate/${encodeURIComponent(typeName)}`,
      { method: 'POST', body: JSON.stringify(value) }, DICTIONARY_BASE),
};

export const dataObjectApi = {
  listDefinitions: (identity: Identity) =>
    request<DataObjectDefinition[]>(identity, '/definitions', {}, DATA_OBJECT_BASE),
  deployDefinition: (identity: Identity, definition: DataObjectDefinition) =>
    request<DataObjectDefinition>(identity, '/definitions',
      { method: 'POST', body: JSON.stringify(definition) }, DATA_OBJECT_BASE),
  searchInstances: (identity: Identity, key: string, q: string, page: number, size: number) =>
    request<InstancePage>(identity,
      `/definitions/${encodeURIComponent(key)}/instances?q=${encodeURIComponent(q)}&page=${page}&size=${size}`,
      {}, DATA_OBJECT_BASE),
  createInstance: (identity: Identity, key: string, data: unknown) =>
    request<DataObjectInstance>(identity, `/definitions/${encodeURIComponent(key)}/instances`,
      { method: 'POST', body: JSON.stringify(data) }, DATA_OBJECT_BASE),
  updateInstance: (identity: Identity, key: string, id: number, data: unknown) =>
    request<DataObjectInstance>(identity, `/definitions/${encodeURIComponent(key)}/instances/${id}`,
      { method: 'PUT', body: JSON.stringify(data) }, DATA_OBJECT_BASE),
  deleteInstance: (identity: Identity, key: string, id: number) =>
    request<void>(identity, `/definitions/${encodeURIComponent(key)}/instances/${id}`,
      { method: 'DELETE' }, DATA_OBJECT_BASE),
  lookup: (identity: Identity, key: string, externalId: string) =>
    request<DataObjectInstance>(identity,
      `/definitions/${encodeURIComponent(key)}/lookup?externalId=${encodeURIComponent(externalId)}`,
      {}, DATA_OBJECT_BASE),
  links: (identity: Identity, id: number) =>
    request<IdentityLink[]>(identity, `/instances/${id}/links`, {}, DATA_OBJECT_BASE),
};

export const masterDataApi = {
  list: (identity: Identity) =>
    request<MasterDataCollection[]>(identity, '/collections', {}, MASTER_DATA_BASE),
  importCollection: (identity: Identity, collection: MasterDataCollection, mode: string) =>
    request<MasterDataCollection>(identity, `/import?mode=${encodeURIComponent(mode)}`,
      { method: 'POST', body: JSON.stringify(collection) }, MASTER_DATA_BASE),
  autocomplete: (identity: Identity, key: string, q: string) =>
    request<MasterDataItem[]>(identity,
      `/collections/${encodeURIComponent(key)}/autocomplete?q=${encodeURIComponent(q)}&limit=20`,
      {}, MASTER_DATA_BASE),
  toggleFavorite: (identity: Identity, key: string, itemId: string) =>
    request<MasterDataCollection>(identity,
      `/collections/${encodeURIComponent(key)}/items/${encodeURIComponent(itemId)}/favorite`,
      { method: 'POST' }, MASTER_DATA_BASE),
};

export const slaApi = {
  listDefinitions: (identity: Identity) =>
    request<SlaDefinition[]>(identity, '/definitions', {}, SLA_BASE),
  deployDefinition: (identity: Identity, definition: unknown) =>
    request<SlaDefinition>(identity, '/definitions',
      { method: 'POST', body: JSON.stringify(definition) }, SLA_BASE),
  validateDefinition: (identity: Identity, key: string, definition: unknown) =>
    request<SlaValidationResult>(identity, `/definitions/${encodeURIComponent(key)}/validate`,
      { method: 'POST', body: JSON.stringify(definition) }, SLA_BASE),
  previewDefinition: (identity: Identity, key: string,
    definition: unknown, startAt?: string) =>
    request<SlaPreviewResult>(identity, `/definitions/${encodeURIComponent(key)}/preview`,
      { method: 'POST', body: JSON.stringify({ definition, startAt }) }, SLA_BASE),
  deleteDefinition: (identity: Identity, key: string) =>
    request<void>(identity, `/definitions/${encodeURIComponent(key)}`, { method: 'DELETE' }, SLA_BASE),
  listHolidayCalendars: (identity: Identity) =>
    request<HolidayCalendar[]>(identity, '/holiday-calendars', {}, SLA_BASE),
  importHolidays: (identity: Identity, key: string, format: string, content: string) =>
    request<HolidayCalendar>(identity, `/holiday-calendars/${encodeURIComponent(key)}/import`,
      { method: 'POST', body: JSON.stringify({ format, content }) }, SLA_BASE),
  listInstances: (identity: Identity) =>
    request<SlaInstance[]>(identity, '/instances', {}, SLA_BASE),
  dashboard: (identity: Identity, atRiskWithinHours = 4) =>
    request<SlaDashboard>(identity, `/dashboard?atRiskWithinHours=${atRiskWithinHours}`, {}, SLA_BASE),
  startProgress: (identity: Identity, id: number) =>
    request<SlaInstance>(identity, `/instances/${id}/start-progress`, { method: 'POST' }, SLA_BASE),
  suspend: (identity: Identity, id: number) =>
    request<SlaInstance>(identity, `/instances/${id}/suspend`,
      { method: 'POST', body: JSON.stringify({}) }, SLA_BASE),
  resume: (identity: Identity, id: number) =>
    request<SlaInstance>(identity, `/instances/${id}/resume`, { method: 'POST' }, SLA_BASE),
};
