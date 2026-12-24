/**
 * Tenant mặc định tường minh (IDREF24/40): child process deploy
 * tenant trống, case chạy tenant "default". Một hằng dùng chung
 * thay cho literal rải rác tại chỗ sinh XML/header.
 */
export const DEFAULT_TENANT_ID = 'default';

/**
 * Tenant rỗng/trắng = tenant mặc định (MRR-313/IDREF46): ô
 * tenant xoá được và localStorage cũ có thể mang chuỗi rỗng —
 * header API, loadIdentity và chỗ sinh XML phải nhất quán một
 * chỗ này, không nơi default nơi fallback=false.
 */
export function normalizeTenantId(
  tenantId: string | null | undefined,
): string {
  const trimmed = tenantId?.trim();
  return trimmed ? trimmed : DEFAULT_TENANT_ID;
}

export type ServiceType = 'REST' | 'DATABASE' | 'SCRIPT' | 'BEAN' | 'EXPRESSION';
export type AuthType = 'NONE' | 'BASIC' | 'BEARER' | 'API_KEY' | 'CUSTOM_HEADER' | 'OAUTH2';
export type OperationType = 'lookup' | 'search' | 'create' | 'update' | 'delete' | 'execute';

export interface AuthProfile {
  type: AuthType;
  username?: string | null;
  secretRef?: string | null;
  headerName?: string | null;
  tokenUrl?: string | null;
  clientId?: string | null;
  clientSecretRef?: string | null;
  scope?: string | null;
  propagationMode?: 'NONE' | 'ON_BEHALF_OF' | 'TOKEN_EXCHANGE'
    | 'PASSTHROUGH' | null;
  audience?: string | null;
  tokenExchangeUrl?: string | null;
  oauthClientKey?: string | null;
}

export interface ParameterDef {
  name: string;
  type: string;
  required: boolean;
  path?: string | null;
}

export interface OperationDefinition {
  key: string;
  type: OperationType;
  method?: string | null;
  pathTemplate?: string | null;
  headers?: Record<string, string>;
  bodyTemplate?: string | null;
  inputParameters: ParameterDef[];
  outputParameters: ParameterDef[];
  errorParameters: ParameterDef[];
  script?: string | null;
  beanName?: string | null;
  sql?: string | null;
}

export interface ServiceDefinition {
  key: string;
  name?: string | null;
  type: ServiceType;
  tenantId?: string | null;
  version: number;
  baseUrl?: string | null;
  auth?: AuthProfile | null;
  allowedGroups: string[];
  operations: Record<string, OperationDefinition>;
}

export interface ExecutionLog {
  id: number;
  tenantId: string;
  serviceKey: string;
  operationKey: string;
  definitionVersion: number;
  status: 'SUCCESS' | 'ERROR';
  errorCode?: string | null;
  durationMs: number;
  summary?: string | null;
  createdAt: string;
}

export interface Metrics {
  success: number;
  error: number;
}

export interface Identity {
  tenant: string;
  user: string;
  groups: string;
}

export class ApiError extends Error {
  constructor(
    public errorCode: string,
    message: string,
    public status: number,
  ) {
    super(message);
  }
}

// ---------- Data Dictionary ----------
export interface DictionaryFieldDef {
  name: string;
  typeRef: string;
  required: boolean;
  pattern?: string | null;
  labels?: Record<string, string> | null;
  order?: number | null;
  // Mở rộng core-generic GĐ1 (backend FieldDef): mặc định + quan hệ.
  referenceType?: string | null;
  unique?: boolean | null;
  indexed?: boolean | null;
  searchable?: boolean | null;
  aggregatable?: boolean | null;
  defaultExpression?: string | null;
  computedExpression?: string | null;
  minValue?: string | null;
  maxValue?: string | null;
  onDeleteBehavior?: string | null;
}

export interface DictionaryTypeDef {
  name: string;
  kind: string;
  fields: DictionaryFieldDef[];
  itemType?: string | null;
  enumValues?: string[] | null;
  labels?: Record<string, string> | null;
}

export interface DataDictionaryDefinition {
  key: string;
  name?: string | null;
  tenantId?: string | null;
  version: number;
  types: DictionaryTypeDef[];
}

export interface ValidationResult {
  valid: boolean;
  errors: string[];
}

// ---------- Data Object ----------
export interface DataObjectDefinition {
  key: string;
  name?: string | null;
  tenantId?: string | null;
  version: number;
  dictionaryKey?: string | null;
  typeName?: string | null;
  storageType: string;
  serviceKey?: string | null;
  operations: Record<string, string>;
  lookupKeyField?: string | null;
  externalIdField?: string | null;
  allowedGroups: string[];
  fieldMappings: { name: string; path: string }[];
}

export interface IdentityLink {
  linkType: string;
  targetType: string;
  targetId: string;
  createdBy?: string | null;
  createdAt: string;
}

export interface DataObjectInstance {
  id: number | null;
  definitionKey: string;
  tenantId: string;
  externalId?: string | null;
  businessKey?: string | null;
  data: Record<string, unknown>;
  version: number;
  createdAt: string;
  updatedAt: string;
  createdBy?: string | null;
  updatedBy?: string | null;
  identityLinks: IdentityLink[];
}

export interface InstancePage {
  items: DataObjectInstance[];
  page: number;
  size: number;
  total: number;
}

// ---------- Master Data ----------
export interface MasterDataItem {
  id: string;
  label: string;
  value?: string | null;
  sortOrder?: number | null;
  favorite: boolean;
  attributes?: Record<string, unknown> | null;
}

export interface MasterDataCollection {
  key: string;
  name?: string | null;
  tenantId?: string | null;
  version: number;
  items: MasterDataItem[];
}

// ---------- SLA ----------
export interface SlaWorkingInterval {
  start: string;
  end: string;
  [field: string]: unknown;
}

/** Lifecycle step (initialization/assignment/completion). */
export interface SlaStep {
  action?: string | null;
  condition?: string | null;
  actionConfig?: Record<string, unknown> | null;
  [field: string]: unknown;
}

export interface SlaEscalationStep extends SlaStep {
  stepId?: string | null;
  escalationType?: string | null;
  escalationRelativeType?: string | null;
  escalationTimeValue?: string | null;
  escalationTimeExpression?: string | null;
  escalationTimeUnit?: string | null;
}

export interface SlaSuspendTimeLimit {
  type?: string | null;
  value?: string | null;
  unit?: string | null;
  [field: string]: unknown;
}

export interface SlaDefinition {
  key: string;
  name?: string | null;
  description?: string | null;
  tenantId?: string | null;
  version: number;
  slaType?: string | null;
  businessCalendarType?: string | null;
  businessCalendarValue?: string | null;
  workingWeekIntervals?: Record<string, SlaWorkingInterval[]> | null;
  holidayCalendarKey?: string | null;
  timezone?: string | null;
  completionDueDateValue?: string | null;
  completionDueDateExpression?: string | null;
  completionDueDateTimeUnit?: string | null;
  inProgressStartDueDateValue?: string | null;
  inProgressStartDueDateExpression?: string | null;
  inProgressStartDueDateTimeUnit?: string | null;
  inProgressStartOnClaim?: boolean | null;
  suspendAllowed?: boolean | null;
  suspendAllowedRoles?: string[] | null;
  suspendTimeLimitConfig?: SlaSuspendTimeLimit | null;
  initializationDefinitions?: SlaStep[] | null;
  assignmentDefinitions?: SlaStep[] | null;
  escalationDefinitions?: SlaEscalationStep[] | null;
  completionDefinitions?: SlaStep[] | null;
  [field: string]: unknown;
}

/** POST /api/sla/definitions/{key}/preview response. */
export interface SlaPreviewResult {
  startAt?: string | null;
  reactionDue?: string | null;
  completionDue?: string | null;
  timezone?: string | null;
  businessCalendarType?: string | null;
  businessCalendarValue?: string | null;
  holidayCalendarKey?: string | null;
  problems: SlaValidationProblem[];
}

export type SlaWorkStatus =
  | 'onTrack' | 'atRisk' | 'breached' | 'suspended' | 'completed';

/** SLA indicator attached to Work task/case/process items. */
export interface SlaWorkIndicator {
  definitionKey?: string | null;
  definitionVersion?: number | null;
  state?: string | null;
  status?: SlaWorkStatus | string | null;
  dueAt?: string | null;
  minutesRemaining?: number | null;
  completionDue?: string | null;
  reactionDue?: string | null;
  breached?: boolean | null;
  timezone?: string | null;
  suspendedAt?: string | null;
  suspendedTotalSeconds?: number | null;
  businessCalendarType?: string | null;
  businessCalendarValue?: string | null;
  holidayCalendarKey?: string | null;
  [field: string]: unknown;
}

export interface SlaValidationProblem {
  problemId: string;
  description: string;
}

export interface SlaValidationResult {
  validationStatus: string;
  validations: SlaValidationProblem[];
}

export interface Holiday {
  name: string;
  month: number;
  day: number;
  year?: number | null;
  recurring?: boolean | null;
  offStart?: string | null;
  offEnd?: string | null;
}

export interface HolidayCalendar {
  key: string;
  name?: string | null;
  tenantId?: string | null;
  region?: string | null;
  version: number;
  holidays: Holiday[];
}

export interface SlaInstance {
  id: number;
  definitionKey: string;
  definitionVersion: number;
  scopeType: string;
  scopeId: string;
  taskId?: string | null;
  state: string;
  reactionDue?: string | null;
  reactionActual?: string | null;
  reactionBreached: boolean;
  completionDue?: string | null;
  completionActual?: string | null;
  completionBreached: boolean;
  suspendedTotalSeconds: number;
}

export interface SlaDashboardKpis {
  total: number;
  active: number;
  suspended: number;
  completed: number;
  breached: number;
  atRisk: number;
  breachRatePercent: number;
}

export interface SlaDashboardByDefinition {
  definitionKey: string;
  total: number;
  active: number;
  suspended: number;
  completed: number;
  breached: number;
  atRisk: number;
}

export interface SlaDashboardByScope {
  scopeType: string;
  total: number;
  active: number;
  suspended: number;
  completed: number;
  breached: number;
  atRisk: number;
}

export interface SlaDashboardAtRisk {
  instanceId: number;
  definitionKey: string;
  scopeType: string;
  scopeId: string;
  state: string;
  dueKind: string;
  dueAt: string;
  minutesRemaining: number;
}

export interface SlaDashboardRecentBreach {
  auditId: number;
  instanceId: number;
  definitionKey?: string | null;
  eventType: string;
  detail?: string | null;
  createdAt: string;
}

export interface SlaDashboard {
  tenantId: string;
  generatedAt: string;
  atRiskWithinHours: number;
  kpis: SlaDashboardKpis;
  byDefinition: SlaDashboardByDefinition[];
  byScope: SlaDashboardByScope[];
  atRisk: SlaDashboardAtRisk[];
  recentBreaches: SlaDashboardRecentBreach[];
  /** DB scan cap hit: KPIs cover a capped subset only (AG-3). */
  scanTruncated?: boolean;
}
