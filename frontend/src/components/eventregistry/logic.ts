// Logic thuần cho editor Channel/Event: validate phía client (khớp
// problemId backend), sinh payload mẫu và mapping mặc định từ event fields.
import {
  ChannelDefinition,
  EventDefinition,
  MappingDefinition,
  MappingEntry,
  PayloadField,
  ValidationProblem,
} from './types';

export const PAYLOAD_TYPES = [
  'string', 'boolean', 'integer', 'long', 'double', 'float', 'json', 'dataDictionary',
];
export const CORRELATION_TYPES = ['string', 'boolean', 'integer', 'long', 'double', 'float'];
export const CHANNEL_TYPES = [
  'internal', 'rest', 'kafka', 'rabbitmq', 'jms', 'sqs', 'sns', 'email', 'camel',
];
export const CAMEL_COMPONENTS = ['file', 'sql', 'ftp', 'sftp', 'azureServiceBus'];
export const DETECTION_MODES = ['fixed', 'jsonField', 'jsonPointer', 'expression', 'xpath'];
export const MAPPING_SCOPES = [
  'bpmnStart', 'bpmnCatch', 'bpmnBoundary', 'bpmnSend', 'cmmnListener', 'cmmnStart',
];

const KEY_PATTERN = /^[A-Za-z][A-Za-z0-9_-]*$/;

function problem(problemId: string, field: string, description: string): ValidationProblem {
  return { problemId, field, description };
}

export function validateEvent(definition: EventDefinition): ValidationProblem[] {
  const problems: ValidationProblem[] = [];
  if (!definition.key?.trim()) {
    problems.push(problem('keyRequired', 'key', 'Key is required'));
  } else if (!KEY_PATTERN.test(definition.key)) {
    problems.push(problem('keyInvalid', 'key', 'Key must start with a letter'));
  }
  if (!definition.name?.trim()) {
    problems.push(problem('nameRequired', 'name', 'Name is required'));
  }
  const seen = new Set<string>();
  for (const field of definition.fields ?? []) {
    if (!field.name?.trim()) {
      problems.push(problem('fieldNameRequired', 'fields', 'Payload field name is required'));
      continue;
    }
    if (seen.has(field.name)) {
      problems.push(problem('fieldNameDuplicate', field.name, `Duplicate field ${field.name}`));
    }
    seen.add(field.name);
    if (!PAYLOAD_TYPES.includes(field.type)) {
      problems.push(problem('fieldTypeInvalid', field.name, `Unknown type ${field.type}`));
    }
    if (field.correlation && !CORRELATION_TYPES.includes(field.type)) {
      problems.push(problem('correlationFieldTypeInvalid', field.name,
        'Correlation field must be a scalar type'));
    }
    if (field.type === 'dataDictionary' && !field.dataDictionaryKey?.trim()) {
      problems.push(problem('dataDictionaryKeyRequired', field.name,
        'dataDictionary field needs a dataDictionaryKey'));
    }
  }
  return problems;
}

export function validateChannel(definition: ChannelDefinition): ValidationProblem[] {
  const problems: ValidationProblem[] = [];
  if (!definition.key?.trim()) {
    problems.push(problem('keyRequired', 'key', 'Key is required'));
  } else if (!KEY_PATTERN.test(definition.key)) {
    problems.push(problem('keyInvalid', 'key', 'Key must start with a letter'));
  }
  if (!definition.name?.trim()) {
    problems.push(problem('nameRequired', 'name', 'Name is required'));
  }
  if (!['inbound', 'outbound'].includes(definition.direction)) {
    problems.push(problem('directionInvalid', 'direction', 'Direction must be inbound or outbound'));
  }
  if (!CHANNEL_TYPES.includes(definition.type)) {
    problems.push(problem('channelTypeInvalid', 'type', `Unknown channel type ${definition.type}`));
  }
  if (definition.type === 'internal' && !definition.eventKey?.trim()) {
    problems.push(problem('eventKeyRequired', 'eventKey', 'Internal channel needs an event key'));
  }
  // Kafka inbound may subscribe by topicPattern instead of a destination;
  // groupId defaults to channelKey-tenant server-side when omitted.
  const kafkaPattern = definition.type === 'kafka'
    && definition.direction === 'inbound'
    && !!definition.options?.topicPattern?.trim();
  if (['kafka', 'rabbitmq', 'jms'].includes(definition.type)
    && !definition.destination?.trim() && !kafkaPattern) {
    problems.push(problem('destinationRequired', 'destination',
      'Broker channel needs a destination (topic/queue)'));
  }
  if (['sqs', 'sns', 'email', 'camel'].includes(definition.type)
    && !definition.destination?.trim()) {
    problems.push(problem('destinationRequired', 'destination',
      'Channel needs a destination (queue/topic/folder/dir)'));
  }
  if (definition.type === 'sns' && definition.direction === 'inbound') {
    problems.push(problem('directionNotSupported', 'direction',
      'SNS channel is outbound only'));
  }
  if (definition.type === 'email' && !definition.options?.host?.trim()) {
    problems.push(problem('channelOptionRequired', 'options.host',
      'Email channel needs options.host (IMAP/SMTP)'));
  }
  if (definition.type === 'camel') {
    const component = definition.options?.component;
    if (!component?.trim()) {
      problems.push(problem('channelOptionRequired', 'options.component',
        'Camel channel needs options.component'));
    } else if (!CAMEL_COMPONENTS.includes(component)) {
      problems.push(problem('channelOptionInvalid', 'options.component',
        `Unknown Camel component ${component}`));
    } else if (component === 'sql') {
      if (!definition.options?.jdbcUrl?.trim()) {
        problems.push(problem('channelOptionRequired', 'options.jdbcUrl',
          'Camel SQL needs options.jdbcUrl'));
      }
      const sqlOption = definition.direction === 'inbound' ? 'sqlQuery' : 'sqlStatement';
      if (!definition.options?.[sqlOption]?.trim()) {
        problems.push(problem('channelOptionRequired', `options.${sqlOption}`,
          `Camel SQL needs options.${sqlOption}`));
      }
    } else if ((component === 'ftp' || component === 'sftp')
      && !definition.options?.host?.trim()) {
      problems.push(problem('channelOptionRequired', 'options.host',
        'Camel FTP needs options.host (config-only)'));
    } else if (component === 'azureServiceBus'
      && !definition.options?.connectionStringSecretRef?.trim()) {
      problems.push(problem('channelOptionRequired',
        'options.connectionStringSecretRef',
        'Azure Service Bus needs connectionStringSecretRef=secret://… (config-only)'));
    }
  }
  for (const name of ['concurrency', 'retryAttempts', 'retryNumPartitions',
    'retryReplicationFactor']) {
    const value = definition.options?.[name];
    if (value && (!/^\d+$/.test(value.trim()))) {
      problems.push(problem('concurrencyInvalid', `options.${name}`,
        `Option ${name} must be a non-negative integer`));
    }
  }
  if (definition.type === 'rest' && definition.direction === 'outbound'
    && !definition.options?.url?.trim()) {
    problems.push(problem('webhookUrlRequired', 'options.url',
      'Outbound REST channel needs options.url'));
  }
  const authMode = definition.authMode ?? 'none';
  if (authMode !== 'none'
    && !(definition.authSecretRef ?? '').startsWith('secret://')) {
    problems.push(problem('secretReferenceInvalid', 'authSecretRef',
      'Credential must be a secret:// reference'));
  }
  for (const [name, value] of Object.entries(definition.options ?? {})) {
    if ((['password', 'secret', 'apiKey', 'token', 'saslPassword', 'credential',
        'accessKey', 'secretAccessKey', 'connectionString', 'privateKey',
        'credentials'].includes(name)
      || name.toLowerCase().includes('password')
      || name.toLowerCase().includes('secret')
      || (name.startsWith('custom.') && value?.toLowerCase().includes('password=')))
      && value && !value.startsWith('secret://')) {
      problems.push(problem('plainSecretNotAllowed', `options.${name}`,
        `Option ${name} must be a secret:// reference`));
    }
    if (name.endsWith('SecretRef') && value && !value.startsWith('secret://')) {
      problems.push(problem('secretReferenceInvalid', `options.${name}`,
        `Option ${name} must be a secret:// reference`));
    }
    if (value && /AKIA[0-9A-Z]{16}/.test(value)
      && !value.startsWith('secret://')) {
      problems.push(problem('plainSecretNotAllowed', `options.${name}`,
        `Option ${name} looks like a plain AWS access key`));
    }
  }
  return problems;
}

export function validateMapping(definition: MappingDefinition): ValidationProblem[] {
  const problems: ValidationProblem[] = [];
  if (!definition.key?.trim()) {
    problems.push(problem('keyRequired', 'key', 'Key is required'));
  }
  if (!MAPPING_SCOPES.includes(definition.scope)) {
    problems.push(problem('mappingScopeInvalid', 'scope', `Unknown scope ${definition.scope}`));
  }
  if (!definition.eventKey?.trim()) {
    problems.push(problem('eventKeyRequired', 'eventKey', 'Mapping needs an event key'));
  }
  for (const entry of definition.mappings ?? []) {
    if (!entry.payloadField?.trim()) {
      problems.push(problem('mappingFieldRequired', 'mappings', 'Entry needs payloadField'));
    }
    if (!['in', 'out', 'correlation'].includes(entry.direction)) {
      problems.push(problem('mappingDirectionInvalid', 'mappings',
        'Direction must be in, out or correlation'));
    } else if (entry.direction === 'correlation') {
      if (!entry.expression?.trim() && !entry.variable?.trim()) {
        problems.push(problem('mappingVariableRequired', 'mappings',
          'Correlation entry needs expression or variable'));
      }
    } else if (!entry.variable?.trim()) {
      problems.push(problem('mappingVariableRequired', 'mappings', 'Entry needs variable'));
    }
  }
  return problems;
}

/** Payload mẫu cho test publish: correlation field có giá trị nhận diện được. */
export function samplePayload(event: EventDefinition | undefined): Record<string, unknown> {
  const payload: Record<string, unknown> = {};
  for (const field of event?.fields ?? []) {
    payload[field.name] = sampleValue(field);
  }
  return payload;
}

function sampleValue(field: PayloadField): unknown {
  switch (field.type) {
    case 'boolean': return true;
    case 'integer':
    case 'long': return 1;
    case 'double':
    case 'float': return 100.0;
    case 'json':
    case 'dataDictionary': return {};
    default: return field.correlation ? `${field.name}-001` : 'sample';
  }
}

/** Mapping mặc định từ event: correlation -> correlation, còn lại in/out theo scope. */
export function defaultMappings(
  event: EventDefinition | undefined,
  scope: string,
): MappingEntry[] {
  const outbound = scope === 'bpmnSend';
  return (event?.fields ?? []).map((field) => {
    if (field.correlation && !outbound && scope !== 'bpmnStart' && scope !== 'cmmnStart') {
      return {
        payloadField: field.name,
        variable: field.name,
        direction: 'correlation',
        expression: `\${${field.name}}`,
        type: field.type,
      };
    }
    return {
      payloadField: field.name,
      variable: field.name,
      direction: outbound ? 'out' : 'in',
      type: field.type,
    };
  });
}

export function newEvent(): EventDefinition {
  return {
    key: 'newEvent',
    name: 'New event',
    description: '',
    fields: [
      { name: 'id', type: 'string', correlation: true },
      { name: 'note', type: 'string' },
    ],
  };
}

export function newChannel(): ChannelDefinition {
  return {
    key: 'newChannel',
    name: 'New channel',
    description: '',
    direction: 'inbound',
    type: 'internal',
    eventKey: 'loanApproved',
    format: 'json',
    eventKeyDetectionMode: 'fixed',
    eventKeyDetectionValue: 'loanApproved',
    tenantDetectionMode: 'fixed',
    tenantDetectionValue: 'default',
    payloadMappings: [],
    authMode: 'none',
    options: {},
  };
}

export function newMapping(): MappingDefinition {
  return {
    key: 'newMapping',
    name: 'New mapping',
    scope: 'bpmnStart',
    eventKey: 'loanApproved',
    channelKey: 'loanInternalInbound',
    mappings: [],
  };
}
