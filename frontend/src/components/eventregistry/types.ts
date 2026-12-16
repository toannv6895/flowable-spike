// Types cho module Channel/Event (khớp schema backend eventregistry).

export interface PayloadField {
  name: string;
  type: string;
  header?: boolean;
  correlation?: boolean;
  meta?: boolean;
  dataDictionaryKey?: string;
  useRootScope?: boolean;
}

export interface EventDefinition {
  key: string;
  name: string;
  description?: string;
  tenantId?: string;
  version?: number;
  fields: PayloadField[];
  engineStatus?: string;
  engineDeploymentId?: string;
}

export interface PayloadMapping {
  source: string;
  target: string;
}

export interface ChannelDefinition {
  key: string;
  name: string;
  description?: string;
  tenantId?: string;
  version?: number;
  direction: string;
  type: string;
  eventKey?: string;
  destination?: string;
  format?: string;
  eventKeyDetectionMode?: string;
  eventKeyDetectionValue?: string;
  tenantDetectionMode?: string;
  tenantDetectionValue?: string;
  payloadMappings?: PayloadMapping[];
  authMode?: string;
  authSecretRef?: string;
  authHeader?: string;
  options?: Record<string, string>;
  engineStatus?: string;
  engineDeploymentId?: string;
}

export interface MappingEntry {
  payloadField: string;
  variable?: string;
  direction: string;
  expression?: string;
  type?: string;
}

export interface MappingDefinition {
  key: string;
  name: string;
  tenantId?: string;
  version?: number;
  scope: string;
  eventKey: string;
  channelKey?: string;
  mappings: MappingEntry[];
}

export interface ValidationProblem {
  problemId: string;
  field: string;
  description: string;
}

export interface PublishResult {
  auditId: number;
  eventKey: string;
  channelKey: string;
  direction: string;
  status: string;
  duplicate: boolean;
  correlationValues: Record<string, unknown>;
  error?: string;
}

export interface AuditRow {
  id: number;
  tenantId: string;
  eventKey?: string;
  channelKey?: string;
  direction: string;
  status: string;
  correlationValuesJson?: string;
  payloadJson?: string;
  dedupKey?: string;
  source: string;
  error?: string;
  createdAt?: string;
}
