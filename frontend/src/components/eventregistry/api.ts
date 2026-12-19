// Client API cho Channel/Event: identity header như các module khác.
import { t as tr } from '../../i18n';
import { Identity } from '../../api/types';
import { identityHeaders } from '../../formspike/api';
import {
  AuditRow,
  ChannelDefinition,
  EventDefinition,
  MappingDefinition,
  PublishResult,
  ValidationProblem,
} from './types';

const BASE = '/api/event-registry';

export class EventApiError extends Error {
  constructor(
    public errorCode: string,
    message: string,
    public status: number,
    public problems: ValidationProblem[] = [],
  ) {
    super(message);
  }
}

async function request<T>(
  identity: Identity,
  path: string,
  init: RequestInit = {},
): Promise<T> {
  let response: Response;
  try {
    response = await fetch(`${BASE}${path}`, {
      ...init,
      headers: {
        ...identityHeaders(identity),
        ...(init.body ? { 'Content-Type': 'application/json' } : {}),
      },
    });
  } catch {
    throw new EventApiError('NETWORK_ERROR',
      tr('eventRegistry.cannotConnectToTheChannelEventBackend'), 0);
  }
  if (response.status === 204) {
    return undefined as T;
  }
  const text = await response.text();
  let body: unknown = null;
  try {
    body = text ? JSON.parse(text) : null;
  } catch {
    body = text;
  }
  if (!response.ok) {
    const record = (body ?? {}) as Record<string, unknown>;
    throw new EventApiError(
      String(record.errorCode ?? `HTTP_${response.status}`),
      String(record.message ?? text ?? response.statusText),
      response.status,
      (record.validations as ValidationProblem[]) ?? [],
    );
  }
  return body as T;
}

const enc = encodeURIComponent;

export const eventApi = {
  listEvents: (identity: Identity) =>
    request<EventDefinition[]>(identity, '/events'),
  deployEvent: (identity: Identity, definition: EventDefinition) =>
    request<EventDefinition>(identity, '/events', {
      method: 'POST', body: JSON.stringify(definition),
    }),
  deleteEvent: (identity: Identity, key: string) =>
    request<void>(identity, `/events/${enc(key)}`, { method: 'DELETE' }),
  validateEvent: (identity: Identity, definition: EventDefinition) =>
    request<{ valid: boolean; validations: ValidationProblem[] }>(
      identity, `/events/${enc(definition.key || 'new')}/validate`, {
        method: 'POST', body: JSON.stringify(definition),
      }),
  eventEngineJson: (identity: Identity, key: string) =>
    request<unknown>(identity, `/events/${enc(key)}/engine-json`),

  listChannels: (identity: Identity) =>
    request<ChannelDefinition[]>(identity, '/channels'),
  deployChannel: (identity: Identity, definition: ChannelDefinition) =>
    request<ChannelDefinition>(identity, '/channels', {
      method: 'POST', body: JSON.stringify(definition),
    }),
  deleteChannel: (identity: Identity, key: string) =>
    request<void>(identity, `/channels/${enc(key)}`, { method: 'DELETE' }),
  validateChannel: (identity: Identity, definition: ChannelDefinition) =>
    request<{ valid: boolean; validations: ValidationProblem[] }>(
      identity, `/channels/${enc(definition.key || 'new')}/validate`, {
        method: 'POST', body: JSON.stringify(definition),
      }),
  channelEngineJson: (identity: Identity, key: string) =>
    request<unknown>(identity, `/channels/${enc(key)}/engine-json`),
  testConnection: (identity: Identity, key: string) =>
    request<Record<string, unknown>>(identity,
      `/channels/${enc(key)}/test-connection`, { method: 'POST' }),

  listMappings: (identity: Identity) =>
    request<MappingDefinition[]>(identity, '/mappings'),
  deployMapping: (identity: Identity, definition: MappingDefinition) =>
    request<MappingDefinition>(identity, '/mappings', {
      method: 'POST', body: JSON.stringify(definition),
    }),
  deleteMapping: (identity: Identity, key: string) =>
    request<void>(identity, `/mappings/${enc(key)}`, { method: 'DELETE' }),
  mappingXmlSnippet: async (identity: Identity, key: string): Promise<string> => {
    const response = await fetch(`${BASE}/mappings/${enc(key)}/xml-snippet`, {
      headers: identityHeaders(identity),
    });
    if (!response.ok) {
      throw new EventApiError(`HTTP_${response.status}`,
        await response.text(), response.status);
    }
    return response.text();
  },

  publish: (identity: Identity, channelKey: string, eventKey: string,
    payload: Record<string, unknown>, dedupKey?: string) =>
    request<PublishResult>(identity, '/runtime/publish', {
      method: 'POST',
      body: JSON.stringify({ channelKey, eventKey, payload, dedupKey }),
    }),
  send: (identity: Identity, channelKey: string, eventKey: string,
    payload: Record<string, unknown>, dedupKey?: string) =>
    request<PublishResult>(identity, '/runtime/send', {
      method: 'POST',
      body: JSON.stringify({ channelKey, eventKey, payload, dedupKey }),
    }),
  audit: (identity: Identity, eventKey?: string) =>
    request<AuditRow[]>(identity,
      `/runtime/audit${eventKey ? `?eventKey=${enc(eventKey)}` : ''}`),
  deployed: (identity: Identity) =>
    request<Record<string, unknown>>(identity, '/runtime/deployed'),
};
