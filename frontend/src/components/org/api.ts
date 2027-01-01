import { fetchWithTimeout } from '../../api/http';
import { t as tr } from '../../i18n';
import { sanitizeApiErrorMessage } from '../../api/errorSanitize';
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

/**
 * Chỉ fallback seed khi không nối được backend (network, status 0)
 * hoặc lỗi 5xx. Lỗi 4xx (400 rule sai, 403, 404, 409...) phải hiện
 * cho user, không được seed che mất.
 */
export function isOrgFallbackError(error: unknown): boolean {
  return error instanceof OrgApiError
    && (error.status === 0 || error.status >= 500);
}

async function request<T>(
  identity: Identity, path: string, init: RequestInit = {},
): Promise<T> {
  let response: Response;
  try {
    response = await fetchWithTimeout(`${BASE}${path}`, {
      ...init,
      headers: {
        ...identityHeaders(identity),
        ...(init.body ? { 'Content-Type': 'application/json' } : {}),
      },
    });
  } catch {
    throw new OrgApiError('NETWORK_ERROR', tr('org.cannotConnectToTheOrganizationBackend'), 0);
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
    const record = (body && typeof body === 'object' ? body : {}) as
      Record<string, unknown>;
    const errorCode = typeof record.errorCode === 'string'
      ? record.errorCode : `HTTP_${response.status}`;
    // HTML/statusText trần/JSON dump từ proxy không lên UI:
    // message qua sanitizer dùng chung, chi tiết gốc vào console.
    const rawMessage = typeof record.message === 'string'
      ? record.message : text;
    const message = sanitizeApiErrorMessage(rawMessage, response.status);
    if (rawMessage && rawMessage !== message) {
      console.debug('[api-error]', errorCode, response.status, rawMessage);
    }
    throw new OrgApiError(errorCode, message, response.status);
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

  /**
   * GET /api/org/resolve — rule phải thuộc RESOLVE_RULES (BE 400 nếu khác).
   * positionCode chỉ gửi khi rule=position, amount chỉ khi rule=authority.
   */
  resolve: async (
    identity: Identity, rule: string, userId: string,
    options: { positionCode?: string; amount?: number } = {},
  ): Promise<ResolveStep[]> => {
    const params = new URLSearchParams({ rule });
    if (userId) params.set('userId', userId);
    if (rule === 'position' && options.positionCode) {
      params.set('positionCode', options.positionCode);
    }
    if (rule === 'authority' && options.amount != null) {
      params.set('amount', String(options.amount));
    }
    return normalizeResolve(await request<unknown>(
      identity, `/resolve?${params.toString()}`));
  },

  /** POST /api/org/approval/check — BE ApprovalCheckRequest. */
  approvalCheck: async (
    identity: Identity, approverId: string, initiatorId: string,
    amount: number,
  ): Promise<ApprovalResult> => normalizeApproval(await request<unknown>(
    identity, '/approval/check', {
      method: 'POST',
      body: JSON.stringify({ approverId, initiatorId, amount }),
    },
  )),
};
