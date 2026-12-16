import { Identity } from '../../api/types';
import { identityHeaders } from '../../formspike/api';
import {
  normalizeApproval, normalizeDelegates, normalizePositions, normalizeResolve,
  normalizeTree, normalizeUnits, normalizeUsers,
} from './logic';
import { ApprovalResult, OrgData, OrgResource, ResolveStep } from './types';

const BASE = '/api/org';

export class OrgApiError extends Error {
  constructor(
    public errorCode: string,
    message: string,
    public status: number,
  ) {
    super(message);
  }
}

async function request<T>(
  identity: Identity, path: string, init: RequestInit = {},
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
    throw new OrgApiError('NETWORK_ERROR', 'Không kết nối được backend Organization.', 0);
  }
  if (response.status === 204) return undefined as T;
  const text = await response.text();
  let body: unknown = null;
  try {
    body = text ? JSON.parse(text) : null;
  } catch {
    body = text;
  }
  if (!response.ok) {
    const record = (body ?? {}) as Record<string, unknown>;
    throw new OrgApiError(
      String(record.errorCode ?? `HTTP_${response.status}`),
      String(record.message ?? text ?? response.statusText),
      response.status,
    );
  }
  return body as T;
}

export const orgApi = {
  /** Tải song song; resource nào lỗi thì để null cho panel quyết fallback. */
  async loadAll(identity: Identity): Promise<{
    data: Partial<OrgData>; failures: string[];
  }> {
    const calls: [keyof OrgData, Promise<unknown>, (value: unknown) => unknown][] = [
      ['units', request(identity, '/units'), normalizeUnits],
      ['positions', request(identity, '/positions'), normalizePositions],
      ['users', request(identity, '/users'), normalizeUsers],
      ['delegates', request(identity, '/delegates'), normalizeDelegates],
      ['tree', request(identity, '/tree'), normalizeTree],
    ];
    const settled = await Promise.allSettled(calls.map(([, call]) => call));
    const data: Partial<OrgData> = {};
    const failures: string[] = [];
    settled.forEach((result, index) => {
      const [key, , normalize] = calls[index];
      if (result.status === 'fulfilled') {
        (data as Record<string, unknown>)[key] = normalize(result.value);
      } else {
        failures.push(key);
      }
    });
    return { data, failures };
  },

  create: (identity: Identity, resource: OrgResource, payload: unknown) =>
    request<unknown>(identity, `/${resource}`, {
      method: 'POST', body: JSON.stringify(payload),
    }),

  update: (identity: Identity, resource: OrgResource, id: string, payload: unknown) =>
    request<unknown>(identity, `/${resource}/${encodeURIComponent(id)}`, {
      method: 'PUT', body: JSON.stringify(payload),
    }),

  remove: (identity: Identity, resource: OrgResource, id: string) =>
    request<void>(identity, `/${resource}/${encodeURIComponent(id)}`,
      { method: 'DELETE' }),

  resolve: async (
    identity: Identity, rule: string, userId: string,
  ): Promise<ResolveStep[]> => normalizeResolve(await request<unknown>(
    identity,
    `/resolve?rule=${encodeURIComponent(rule)}&userId=${encodeURIComponent(userId)}`,
  )),

  approvalCheck: async (
    identity: Identity, userId: string, amount: number, currency?: string,
  ): Promise<ApprovalResult> => normalizeApproval(await request<unknown>(
    identity, '/approval/check', {
      method: 'POST',
      body: JSON.stringify({
        userId, amount, ...(currency ? { currency } : {}),
      }),
    },
  )),
};
