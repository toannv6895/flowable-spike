import { fetchWithTimeout } from './http';
import { csrfHeaders } from './identitySession';
import { sanitizeApiErrorMessage } from './errorSanitize';
import { ApiError, normalizeTenantId, type Identity } from './types';

/**
 * Client Allocation/Reservation/Matching `/api/allocation/**`
 * (ADR-0014). Element chỉ bind pool/demand và gọi API thật; engine
 * phía server giữ bất biến sức chứa, client không tự tính tồn.
 */
const BASE = '/api/allocation';

export interface AllocationPool {
  poolKey: string;
  label: string | null;
  unit: string | null;
  capacity: number;
  held: number;
  consumed: number;
  available: number;
  allowPartial: boolean;
  waitlistEnabled: boolean;
  status: string;
  version: number;
  sortAt: string | null;
}

export interface AllocationReservation {
  id: string;
  poolKey: string;
  demandTypeKey: string | null;
  demandRecordId: string | null;
  demandRef: string | null;
  requested: number;
  held: number;
  consumed: number;
  released: number;
  status: 'WAITLISTED' | 'HELD' | 'PARTIAL' | 'CONSUMED'
    | 'RELEASED' | 'EXPIRED';
  priority: number;
  expiresAt: string | null;
  ownerId: string | null;
  masked: boolean;
  createdAt: string;
}

export interface AllocationMatchGroup {
  groupKey: string;
  documents: {
    docKey: string; side: string; total: number; matched: number;
    remaining: number; status: string; masked: boolean;
    quantity: number | null; unitPrice: number | null;
  }[];
  links: {
    id: string; leftDocKey: string; rightDocKey: string;
    amount: number; status: string;
  }[];
  sideTotals: Record<string, number>;
  variance: number;
  status: string;
  sideQuantities: Record<string, number>;
  quantityVariance: number;
  priceSpread: number;
}

export interface AllocationReserveAcrossResult {
  batchId: string;
  reservations: AllocationReservation[];
  requested: number;
  granted: number;
  shortfall: number;
}

async function request<T>(
  identity: Identity,
  path: string,
  init: RequestInit = {},
  extraHeaders: Record<string, string> = {},
): Promise<T> {
  const headers: Record<string, string> = {
    'X-Tenant': normalizeTenantId(identity.tenant),
    'X-User': identity.user || 'anonymous',
    ...(identity.groups ? { 'X-Groups': identity.groups } : {}),
    ...csrfHeaders(),
    ...extraHeaders,
    ...(init.body ? { 'Content-Type': 'application/json' } : {}),
  };
  let response: Response;
  try {
    response = await fetchWithTimeout(`${BASE}${path}`, {
      ...init, headers, credentials: 'same-origin',
    });
  } catch {
    throw new ApiError('NETWORK_ERROR', 'network', 0);
  }
  if (!response.ok) {
    let code = 'ALLOCATION_ERROR';
    let message = '';
    try {
      const body = await response.json() as {
        errorCode?: string; message?: string;
      };
      code = body.errorCode ?? code;
      message = body.message ?? '';
    } catch { /* thân lỗi không phải JSON */ }
    throw new ApiError(code,
      sanitizeApiErrorMessage(message, response.status),
      response.status);
  }
  return response.json() as Promise<T>;
}

function idempotencyKey(): string {
  return globalThis.crypto?.randomUUID?.()
    ?? `alloc-${Date.now()}-${Math.random().toString(36).slice(2)}`;
}

export function getAllocationPool(
  identity: Identity, poolKey: string,
): Promise<AllocationPool> {
  return request(identity, `/pools/${encodeURIComponent(poolKey)}`);
}

export function listAllocationPools(
  identity: Identity,
): Promise<AllocationPool[]> {
  return request(identity, '/pools');
}

export function reserveAllocationAcross(
  identity: Identity,
  body: {
    pools: { poolKey: string; sortAt?: string | null }[];
    demandTypeKey?: string; demandRef?: string;
    amount: number; priority?: number; allowPartial: boolean;
  },
): Promise<AllocationReserveAcrossResult> {
  return request(identity, '/reservations/across', {
    method: 'POST', body: JSON.stringify(body),
  }, { 'Idempotency-Key': idempotencyKey() });
}

export function listAllocationReservations(
  identity: Identity, poolKey: string,
): Promise<AllocationReservation[]> {
  return request(identity,
    `/reservations?poolKey=${encodeURIComponent(poolKey)}&limit=100`);
}

export function reserveAllocation(
  identity: Identity,
  body: {
    poolKey: string; demandTypeKey?: string; demandRef?: string;
    amount: number; priority?: number;
  },
): Promise<AllocationReservation> {
  return request(identity, '/reservations', {
    method: 'POST', body: JSON.stringify(body),
  }, { 'Idempotency-Key': idempotencyKey() });
}

export function consumeAllocation(
  identity: Identity, id: string, amount?: number,
): Promise<AllocationReservation> {
  return request(identity, `/reservations/${id}/consume`, {
    method: 'POST', body: JSON.stringify({ amount: amount ?? null }),
  }, { 'Idempotency-Key': idempotencyKey() });
}

export function releaseAllocation(
  identity: Identity, id: string, amount?: number,
): Promise<AllocationReservation> {
  return request(identity, `/reservations/${id}/release`, {
    method: 'POST', body: JSON.stringify({ amount: amount ?? null }),
  }, { 'Idempotency-Key': idempotencyKey() });
}

export function getAllocationMatchGroup(
  identity: Identity, groupKey: string,
): Promise<AllocationMatchGroup> {
  return request(identity,
    `/match-groups/${encodeURIComponent(groupKey)}`);
}
