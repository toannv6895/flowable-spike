import { Identity } from './types';
import { FormApiError, requestJson } from '../formspike/api';

// Modeling client (/api/modeling): BPMN/DMN/CMMN definition versioned theo
// tenant, content = graph/bảng quyết định của editor, xml = bản deploy
// xuống engine. Backend đang làm song song theo contract này.

export type ModelingType = 'bpmn' | 'dmn' | 'cmmn';

export interface ModelingDefinition {
  type: ModelingType;
  key: string;
  name: string;
  version: number;
  tenantId: string;
  /** Object JSON của editor; backend có thể trả string JSON. */
  content: unknown;
  xml: string;
  updatedAt: string;
}

export interface ModelingProblem {
  id: string;
  severity: string;
  message: string;
}

export interface ModelingValidation {
  valid: boolean;
  problems: ModelingProblem[];
}

export interface ModelingDeployResult {
  deploymentId: string;
  key: string;
  version: number;
}

export interface BpmnStartResult {
  processInstanceId: string;
  processDefinitionKey: string;
}

export interface CmmnStartResult {
  caseInstanceId: string;
  caseDefinitionKey: string;
}

export interface ModelingLock {
  type: ModelingType;
  key: string;
  locked: boolean;
  owner: string | null;
  acquiredAt: string | null;
  expiresAt: string | null;
}

export interface DmnEvaluateResult {
  results: unknown[];
  result: unknown;
}

const BASE = '/api/modeling/definitions';
const enc = encodeURIComponent;

export function isNotFound(error: unknown): boolean {
  return error instanceof FormApiError && error.status === 404;
}

/** content backend trả object hoặc string JSON đều đọc được. */
export function parseContent<T>(content: unknown): T | null {
  if (content == null) return null;
  if (typeof content === 'string') {
    try {
      return JSON.parse(content) as T;
    } catch {
      return null;
    }
  }
  return content as T;
}

export const modelingApi = {
  saveDefinition: (
    identity: Identity,
    definition: {
      type: ModelingType; key: string; name: string;
      content: unknown; xml: string;
      /** Version kỳ vọng đang sửa; lệch -> 409 MODELING_VERSION_CONFLICT. */
      expectedVersion?: number;
    },
  ) => requestJson<ModelingDefinition>(identity, BASE, {
    method: 'POST',
    body: JSON.stringify(definition),
  }),

  getDefinition: (identity: Identity, type: ModelingType, key: string) =>
    requestJson<ModelingDefinition>(identity, `${BASE}/${type}/${enc(key)}`),

  listVersions: (identity: Identity, type: ModelingType, key: string) =>
    requestJson<ModelingDefinition[]>(
      identity, `${BASE}/${type}/${enc(key)}/versions`),

  getVersion: (
    identity: Identity, type: ModelingType, key: string, version: number,
  ) => requestJson<ModelingDefinition>(
    identity, `${BASE}/${type}/${enc(key)}/versions/${version}`),

  getLock: (identity: Identity, type: ModelingType, key: string) =>
    requestJson<ModelingLock>(identity, `${BASE}/${type}/${enc(key)}/lock`),

  acquireLock: (identity: Identity, type: ModelingType, key: string) =>
    requestJson<ModelingLock>(identity, `${BASE}/${type}/${enc(key)}/lock`, {
      method: 'POST',
      body: JSON.stringify({}),
    }),

  releaseLock: (identity: Identity, type: ModelingType, key: string) =>
    requestJson<ModelingLock>(identity, `${BASE}/${type}/${enc(key)}/lock`, {
      method: 'DELETE',
    }),

  validate: (
    identity: Identity, type: ModelingType, key: string,
    payload: { content: unknown; xml: string },
  ) => requestJson<ModelingValidation>(
    identity, `${BASE}/${type}/${enc(key)}/validate`, {
      method: 'POST',
      body: JSON.stringify(payload),
    }),

  deployBpmn: (identity: Identity, key: string) =>
    requestJson<ModelingDeployResult>(identity, `${BASE}/bpmn/${enc(key)}/deploy`, {
      method: 'POST',
      body: JSON.stringify({}),
    }),

  startBpmn: (identity: Identity, key: string, variables: Record<string, unknown>) =>
    requestJson<BpmnStartResult>(identity, `${BASE}/bpmn/${enc(key)}/start`, {
      method: 'POST',
      body: JSON.stringify({ variables }),
    }),

  deployDmn: (identity: Identity, key: string) =>
    requestJson<ModelingDeployResult>(identity, `${BASE}/dmn/${enc(key)}/deploy`, {
      method: 'POST',
      body: JSON.stringify({}),
    }),

  evaluateDmn: (identity: Identity, key: string, variables: Record<string, unknown>) =>
    requestJson<DmnEvaluateResult>(identity, `${BASE}/dmn/${enc(key)}/evaluate`, {
      method: 'POST',
      body: JSON.stringify({ variables }),
    }),

  deployCmmn: (identity: Identity, key: string) =>
    requestJson<ModelingDeployResult>(identity, `${BASE}/cmmn/${enc(key)}/deploy`, {
      method: 'POST',
      body: JSON.stringify({}),
    }),

  startCmmn: (identity: Identity, key: string, variables: Record<string, unknown>) =>
    requestJson<CmmnStartResult>(identity, `${BASE}/cmmn/${enc(key)}/start`, {
      method: 'POST',
      body: JSON.stringify({ variables }),
    }),
};
