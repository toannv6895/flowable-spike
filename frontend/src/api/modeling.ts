import { Identity, normalizeTenantId } from './types';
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
  /** Tác giả version nếu backend trả (version explorer); thiếu -> '—'. */
  author?: string | null;
  createdBy?: string | null;
  updatedBy?: string | null;
  createdAt?: string | null;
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
  results: Record<string, unknown>[];
  result: Record<string, unknown> | null;
  warnings?: string[];
  definitionVersion?: number;
  deployedVersion?: number;
}

// --- Case view model-driven (Work) ---------------------------------------
// GET /api/modeling/cases/{caseInstanceId}/view
// POST /api/modeling/cases/{caseInstanceId}/user-events {planItemDefinitionId}
// POST /api/modeling/cases/{caseInstanceId}/discretionary {planItemDefinitionId}
// Backend làm song song nên normalize chấp nhận nhiều alias phổ biến:
// planItems/stages/tasks/milestones lồng nhau, userEvents/
// availableUserEvents, discretionaryItems/planningTableItems,
// variables dạng object hoặc [{name,value}], state/status, type/kind.

export type CasePlanItemKind = 'stage' | 'task' | 'milestone' | 'userEvent' | 'other';

export interface CaseViewPlanItem {
  /** Plan item instance id (nếu backend trả); discretionary chưa thêm có thể thiếu. */
  id?: string;
  planItemDefinitionId: string;
  name: string;
  kind: CasePlanItemKind;
  /** Type gốc của backend, vd humanTask/processTask/userEventListener. */
  rawType?: string;
  /** State gốc của backend, vd available/enabled/active/completed/terminated. */
  state?: string;
  /** Instance id hoặc definition id của stage cha (UI tự khớp cả hai). */
  parentRef?: string;
  assignee?: string;
  dueDate?: string;
  startTime?: string;
  endTime?: string;
  discretionary?: boolean;
  lifecycleTransition?: string;
  lifecyclePreset?: string;
  /** Backend nói rõ còn trigger/thêm được hay không (nếu có). */
  available?: boolean;
  enabled?: boolean;
  /** Lifecycle order (stage/step); alternate stages sort after primary. */
  order?: number;
  alternate?: boolean;
  /** False when the item completed without ever being entered. */
  entered?: boolean;
}

export interface CaseView {
  caseInstanceId: string;
  caseDefinitionKey?: string;
  caseDefinitionName?: string;
  name?: string;
  businessStatus?: string;
  businessKey?: string;
  state?: string;
  startTime?: string;
  startedBy?: string;
  endTime?: string;
  variables: Record<string, unknown>;
  planItems: CaseViewPlanItem[];
  userEvents: CaseViewPlanItem[];
  discretionaryItems: CaseViewPlanItem[];
  /** Enabled manual-activation items waiting to be started. */
  startableItems: CaseViewPlanItem[];
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function asText(value: unknown): string | undefined {
  if (typeof value === 'string' && value.trim() !== '') return value.trim();
  if (typeof value === 'number' && Number.isFinite(value)) return String(value);
  return undefined;
}

function firstText(
  record: Record<string, unknown>, keys: string[],
): string | undefined {
  for (const key of keys) {
    const text = asText(record[key]);
    if (text) return text;
  }
  return undefined;
}

function firstTextFrom(
  records: Record<string, unknown>[], keys: string[],
): string | undefined {
  for (const record of records) {
    const text = firstText(record, keys);
    if (text) return text;
  }
  return undefined;
}

function asBool(value: unknown): boolean | undefined {
  return typeof value === 'boolean' ? value : undefined;
}

function localizedText(value: unknown): string | undefined {
  if (isRecord(value)) return asText(value.vi) ?? asText(value.en);
  return undefined;
}

function normalizeCaseVariables(value: unknown): Record<string, unknown> {
  if (isRecord(value)) {
    // Dạng Flowable {amount:{value:100,type:'long'}} -> bóc value;
    // object biến thật có thêm field khác thì giữ nguyên.
    return Object.fromEntries(Object.entries(value).map(([name, entry]) => [
      name,
      isRecord(entry) && 'value' in entry
        && Object.keys(entry).every((key) =>
          ['value', 'type', 'scope', 'valueUrl'].includes(key))
        ? entry.value
        : entry,
    ]));
  }
  if (!Array.isArray(value)) return {};
  const variables: Record<string, unknown> = {};
  for (const entry of value) {
    if (!isRecord(entry)) continue;
    const name = firstText(entry, ['name', 'key', 'variableName']);
    if (name) variables[name] = entry.value ?? entry.variableValue ?? null;
  }
  return variables;
}

function casePlanItemKind(
  rawType: string | undefined,
  record: Record<string, unknown>,
  forced?: CasePlanItemKind,
): CasePlanItemKind {
  if (forced) return forced;
  const type = (rawType ?? '').toLowerCase().replace(/[\s_-]/g, '');
  if (type.includes('stage')) return 'stage';
  if (type.includes('milestone')) return 'milestone';
  if (type.includes('userevent') || type === 'eventlistener') return 'userEvent';
  if (type.includes('task')) return 'task';
  if (record.isStage === true || record.stage === true) return 'stage';
  if (record.isMilestone === true || record.milestone === true) return 'milestone';
  if (record.isUserEvent === true || record.userEvent === true) return 'userEvent';
  return 'other';
}

function toCasePlanItem(
  record: Record<string, unknown>,
  forcedKind?: CasePlanItemKind,
  parentRef?: string,
): CaseViewPlanItem | null {
  const rawType = firstText(record, [
    'type', 'kind', 'planItemType', 'elementType', 'definitionType', 'category',
  ]);
  const id = firstText(record, ['planItemInstanceId', 'instanceId', 'id']);
  const planItemDefinitionId = firstText(record, [
    'planItemDefinitionId', 'definitionId', 'elementId', 'planItemId', 'key',
  ]) ?? id;
  if (!planItemDefinitionId) return null;
  const disabled = asBool(record.disabled) ?? asBool(record.isDisabled);
  return {
    id,
    planItemDefinitionId,
    name: firstText(record, ['name', 'label', 'title', 'definitionName'])
      ?? localizedText(record.name) ?? localizedText(record.label)
      ?? planItemDefinitionId,
    kind: casePlanItemKind(rawType, record, forcedKind),
    rawType,
    state: firstText(record, ['state', 'status', 'planItemState', 'lifecycleState'])
      ?? (record.completed === true ? 'completed'
        : record.active === true ? 'active'
          : record.available === true ? 'available' : undefined),
    parentRef: firstText(record, [
      'parentPlanItemInstanceId', 'parentPlanItemId', 'parentId',
      'stagePlanItemInstanceId', 'stagePlanItemId', 'stageId',
      'parentPlanItemDefinitionId', 'parentDefinitionId', 'stageDefinitionId',
    ]) ?? parentRef,
    assignee: firstText(record, ['assignee', 'assignedTo', 'owner']),
    dueDate: firstText(record, ['dueDate', 'dueTime']),
    startTime: firstText(record, ['startTime', 'createTime', 'createdAt', 'enteredTime']),
    endTime: firstText(record, ['endTime', 'completedTime', 'completedAt', 'exitTime']),
    discretionary: asBool(record.discretionary) ?? asBool(record.isDiscretionary)
      ?? (rawType?.toLowerCase().includes('discretionary') ? true : undefined),
    lifecycleTransition: firstText(record, ['lifecycleTransition']),
    lifecyclePreset: firstText(record, ['lifecyclePreset']),
    available: asBool(record.canTrigger) ?? asBool(record.canAdd)
      ?? asBool(record.triggerable) ?? asBool(record.addable)
      ?? asBool(record.isAvailable) ?? asBool(record.available),
    enabled: disabled === undefined
      ? asBool(record.enabled) ?? asBool(record.isEnabled)
      : !disabled,
    order: typeof record.order === 'number' ? record.order : undefined,
    alternate: asBool(record.alternate),
    entered: asBool(record.entered),
  };
}

/** Gom mảng (hoặc map id->item) và flatten children/stages/tasks lồng nhau. */
function collectCasePlanItems(
  value: unknown,
  out: CaseViewPlanItem[],
  forcedKind?: CasePlanItemKind,
  parentRef?: string,
): void {
  const entries: Record<string, unknown>[] = Array.isArray(value)
    ? value.flatMap((entry) => isRecord(entry)
      ? [entry]
      : typeof entry === 'string' && entry.trim() !== ''
        ? [{ planItemDefinitionId: entry.trim(), name: entry.trim() }]
        : [])
    : isRecord(value)
      ? Object.entries(value).flatMap(([key, entry]) =>
        isRecord(entry) ? [{ id: key, ...entry }] : [])
      : [];
  for (const entry of entries) {
    const item = toCasePlanItem(entry, forcedKind, parentRef);
    if (item) out.push(item);
    const childParent = item?.id ?? item?.planItemDefinitionId ?? parentRef;
    const nested: [string, CasePlanItemKind | undefined][] = [
      ['children', undefined], ['planItems', undefined], ['items', undefined],
      ['subPlanItems', undefined], ['stages', 'stage'], ['tasks', 'task'],
      ['milestones', 'milestone'], ['userEvents', 'userEvent'],
    ];
    for (const [key, kind] of nested) {
      if (entry[key] !== undefined) {
        collectCasePlanItems(entry[key], out, kind, childParent);
      }
    }
  }
}

function normalizeState(state?: string): string {
  return (state ?? '').trim().toLowerCase();
}

function dedupeCasePlanItems(items: CaseViewPlanItem[]): CaseViewPlanItem[] {
  const seen = new Set<string>();
  return items.filter((item) => {
    // Cùng instance xuất hiện ở cả planItems lẫn stages/tasks -> một dòng.
    // Repetition thật có instance id khác nhau nên không bị gộp.
    const key = item.id
      ? `id:${item.id}`
      : `def:${item.planItemDefinitionId}|${item.kind}|${item.state ?? ''}|${item.parentRef ?? ''}`;
    if (seen.has(key)) return false;
    seen.add(key);
    return true;
  });
}

function dedupeCaseActions(items: CaseViewPlanItem[]): CaseViewPlanItem[] {
  const seen = new Set<string>();
  return items.filter((item) => {
    const key = `${item.planItemDefinitionId}|${item.parentRef ?? ''}`;
    if (seen.has(key)) return false;
    seen.add(key);
    return true;
  });
}

export function normalizeCaseView(
  payload: unknown,
  fallbackCaseInstanceId = '',
): CaseView {
  const root = isRecord(payload) ? payload : {};
  const sources = [root, root.view, root.caseView, root.case, root.caseInstance]
    .filter(isRecord);
  const planItems: CaseViewPlanItem[] = [];
  const userEvents: CaseViewPlanItem[] = [];
  const discretionaryItems: CaseViewPlanItem[] = [];
  const startableItems: CaseViewPlanItem[] = [];

  if (Array.isArray(payload)) collectCasePlanItems(payload, planItems);
  for (const source of sources) {
    for (const key of ['planItems', 'planItemInstances', 'plan', 'items']) {
      collectCasePlanItems(source[key], planItems);
    }
    collectCasePlanItems(source.stages, planItems, 'stage');
    collectCasePlanItems(source.tasks, planItems, 'task');
    collectCasePlanItems(source.humanTasks, planItems, 'task');
    collectCasePlanItems(source.milestones, planItems, 'milestone');
    for (const key of [
      'userEvents', 'availableUserEvents', 'triggerableUserEvents',
      'userEventListeners',
    ]) {
      collectCasePlanItems(source[key], userEvents, 'userEvent');
    }
    for (const key of [
      'discretionaryItems', 'discretionaryPlanItems',
      'availableDiscretionaryItems', 'planningTableItems', 'discretionary',
    ]) {
      collectCasePlanItems(source[key], discretionaryItems);
    }
    collectCasePlanItems(source.startableItems, startableItems);
    if (isRecord(source.actions)) {
      collectCasePlanItems(source.actions.userEvents, userEvents, 'userEvent');
      collectCasePlanItems(source.actions.discretionary, discretionaryItems);
      collectCasePlanItems(source.actions.discretionaryItems, discretionaryItems);
    }
    if (Array.isArray(source.availableActions)) {
      for (const entry of source.availableActions.filter(isRecord)) {
        const type = firstText(entry, ['type', 'kind', 'actionType'])?.toLowerCase() ?? '';
        if (type.includes('discretionary') || type.includes('planning')) {
          collectCasePlanItems([entry], discretionaryItems);
        } else if (type.includes('user') || type.includes('event')) {
          collectCasePlanItems([entry], userEvents, 'userEvent');
        }
      }
    }
  }

  const dedupedPlanItems = dedupeCasePlanItems(planItems);
  // Backend chỉ trả planItems thì suy quick menu từ chính các item đó:
  // user event chưa kết thúc trigger được; discretionary còn available/
  // enabled (chưa instantiate) thêm được.
  const derivedUserEvents = dedupedPlanItems.filter((item) =>
    item.kind === 'userEvent'
    && !['completed', 'terminated', 'disabled'].includes(
      (item.state ?? '').toLowerCase()));
  const derivedDiscretionary = dedupedPlanItems.filter((item) =>
    item.discretionary === true
    && ['available', 'enabled', ''].includes((item.state ?? '').toLowerCase()));

  let variables: Record<string, unknown> = {};
  for (const source of sources) {
    for (const key of ['variables', 'caseVariables', 'variableInstances']) {
      const parsed = normalizeCaseVariables(source[key]);
      if (Object.keys(parsed).length > 0) variables = { ...parsed, ...variables };
    }
  }

  return {
    caseInstanceId: firstTextFrom(sources, ['caseInstanceId', 'caseId', 'id'])
      ?? fallbackCaseInstanceId,
    caseDefinitionKey: firstTextFrom(sources, [
      'caseDefinitionKey', 'definitionKey', 'caseDefinitionId', 'definitionId',
    ]),
    caseDefinitionName: firstTextFrom(sources, [
      'caseDefinitionName', 'definitionName',
    ]),
    name: firstTextFrom(sources, ['name', 'caseName', 'title'])
      ?? sources.map((source) => localizedText(source.name)).find(Boolean),
    businessStatus: firstTextFrom(sources, ['businessStatus', 'businessState'])
      ?? asText(variables.businessStatus),
    businessKey: firstTextFrom(sources, ['businessKey']),
    state: firstTextFrom(sources, ['state', 'status', 'caseState']),
    startTime: firstTextFrom(sources, ['startTime', 'createTime', 'createdAt']),
    startedBy: firstTextFrom(sources, ['startedBy', 'startUserId', 'initiator']),
    endTime: firstTextFrom(sources, ['endTime', 'completedTime', 'completedAt']),
    variables,
    planItems: dedupedPlanItems,
    userEvents: dedupeCaseActions(
      userEvents.length > 0 ? userEvents : derivedUserEvents),
    discretionaryItems: dedupeCaseActions(
      discretionaryItems.length > 0 ? discretionaryItems : derivedDiscretionary)
      .map((item) => ({ ...item, discretionary: true })),
    startableItems: dedupeCaseActions(startableItems.length > 0
      ? startableItems
      : dedupedPlanItems.filter((item) =>
        normalizeState(item.state) === 'enabled'
        && item.discretionary !== true && item.kind !== 'userEvent')),
  };
}

// Case start gần nhất (từ CMMN editor ở Design hoặc Create New ở Work):
// Work dùng làm lối vào case view khi GET /api/work/case-instances chưa
// liệt kê case modeling. Chỉ lưu id/key/tenant/thời gian, không biến case.
export interface LatestStartedCase {
  caseInstanceId: string;
  caseDefinitionKey?: string;
  /** Tên hiển thị của case/model; list Work không hiện key thô. */
  name?: string;
  tenantId: string;
  startedAt: string;
}

const LATEST_CASE_STORAGE_KEY = 'orchestrate-latest-started-case';

export function rememberLatestStartedCase(
  identity: Identity,
  result: { caseInstanceId: string; caseDefinitionKey?: string;
    name?: string },
): LatestStartedCase | null {
  if (!result.caseInstanceId) return null;
  const latest: LatestStartedCase = {
    caseInstanceId: result.caseInstanceId,
    caseDefinitionKey: result.caseDefinitionKey,
    name: result.name,
    tenantId: normalizeTenantId(identity.tenant),
    startedAt: new Date().toISOString(),
  };
  try {
    localStorage.setItem(LATEST_CASE_STORAGE_KEY, JSON.stringify(latest));
  } catch {
    // Storage không khả dụng (private mode/test): bỏ qua, không chặn start.
  }
  return latest;
}

export function readLatestStartedCase(identity?: Identity): LatestStartedCase | null {
  try {
    const raw = localStorage.getItem(LATEST_CASE_STORAGE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<LatestStartedCase>;
    if (!parsed.caseInstanceId || !parsed.startedAt) return null;
    if (identity && parsed.tenantId
      && parsed.tenantId !== normalizeTenantId(identity.tenant)) return null;
    return {
      caseInstanceId: parsed.caseInstanceId,
      caseDefinitionKey: parsed.caseDefinitionKey,
      name: parsed.name,
      tenantId: normalizeTenantId(parsed.tenantId ?? identity?.tenant),
      startedAt: parsed.startedAt,
    };
  } catch {
    return null;
  }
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

  // List is metadata-only + paged on the server; ask for the max
  // page so Ctrl+K still sees every orphan definition.
  listDefinitions: (identity: Identity, type?: ModelingType) =>
    requestJson<ModelingDefinition[]>(identity,
      type ? `${BASE}?type=${type}&size=500` : `${BASE}?size=500`),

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

  // Empty payload validates the stored definition, exactly what
  // deploy/start operate on; a payload validates that candidate pair.
  validate: (
    identity: Identity, type: ModelingType, key: string,
    payload: { content?: unknown; xml?: string },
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

  startCmmn: async (
    identity: Identity, key: string, variables: Record<string, unknown>,
    name?: string,
  ): Promise<CmmnStartResult> => {
    const result = await requestJson<CmmnStartResult>(
      identity, `${BASE}/cmmn/${enc(key)}/start`, {
        method: 'POST',
        body: JSON.stringify({ variables }),
      });
    rememberLatestStartedCase(identity, { ...result, name });
    return result;
  },

  getCaseView: async (identity: Identity, caseInstanceId: string) =>
    normalizeCaseView(
      await requestJson<unknown>(
        identity, `/api/modeling/cases/${enc(caseInstanceId)}/view`),
      caseInstanceId),

  triggerCaseUserEvent: (
    identity: Identity, caseInstanceId: string, planItemDefinitionId: string,
  ) => requestJson<unknown>(
    identity, `/api/modeling/cases/${enc(caseInstanceId)}/user-events`, {
      method: 'POST',
      body: JSON.stringify({ planItemDefinitionId }),
    }),

  terminateCase: (identity: Identity, caseInstanceId: string) =>
    requestJson<unknown>(
      identity, `/api/modeling/cases/${enc(caseInstanceId)}/terminate`, {
        method: 'POST',
        body: JSON.stringify({}),
      }),

  startCasePlanItem: (
    identity: Identity, caseInstanceId: string, planItemDefinitionId: string,
  ) => requestJson<unknown>(
    identity,
    `/api/modeling/cases/${enc(caseInstanceId)}/plan-items/start`, {
      method: 'POST',
      body: JSON.stringify({ planItemDefinitionId }),
    }),

  addCaseDiscretionaryPlanItem: (
    identity: Identity, caseInstanceId: string, planItemDefinitionId: string,
  ) => requestJson<unknown>(
    identity, `/api/modeling/cases/${enc(caseInstanceId)}/discretionary`, {
      method: 'POST',
      body: JSON.stringify({ planItemDefinitionId }),
    }),
};
