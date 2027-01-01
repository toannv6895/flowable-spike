import { fetchWithTimeout } from './http';
// Client sổ cái P0: gọi API thật /api/ledger/**, tiền giữ dạng
// chuỗi thập phân (không parse float), lỗi sanitize trước khi UI
// hiển thị. Element/panel không tự ghi số dư — chỉ journal/template.
import { identityHeaders } from '../formspike/api';
import { csrfHeaders } from './identitySession';
import {
  apiErrorFallback, sanitizeApiErrorMessage,
} from './errorSanitize';
import type { Identity } from './types';

export class LedgerApiError extends Error {
  readonly status: number;
  readonly code: string | null;
  constructor(status: number, code: string | null, message: string) {
    super(message);
    this.name = 'LedgerApiError';
    this.status = status;
    this.code = code;
  }
  get forbidden(): boolean {
    return this.status === 403;
  }
}

export interface LedgerBook {
  bookKey: string;
  name: string;
  lastSeq: number;
  lastHash: string | null;
}

export interface LedgerBalance {
  accountKey: string;
  currency: string;
  debitTotal: string;
  creditTotal: string;
  balance: string;
  normalSide: 'DEBIT' | 'CREDIT';
}

export interface LedgerJournalLine {
  lineNo: number;
  accountKey: string;
  side: 'DEBIT' | 'CREDIT';
  amount: string;
  currency: string;
  dimensions: Record<string, string>;
  memo: string | null;
}

export interface LedgerJournal {
  journalId: string;
  seq: number;
  bookKey: string;
  kind: string;
  reversalOf: string | null;
  reversedBy: string | null;
  periodKey: string;
  effectiveDate: string;
  postingDate: string;
  sourceType: string | null;
  sourceId: string | null;
  memo: string | null;
  templateKey: string | null;
  actorId: string;
  lines: LedgerJournalLine[];
}

export interface LedgerPeriod {
  bookKey: string;
  periodKey: string;
  startsOn: string;
  endsOn: string;
  status: 'OPEN' | 'CLOSED' | 'LOCKED';
  version: number;
  reopenCount: number;
}

export interface LedgerTemplate {
  bookKey: string;
  templateKey: string;
  name: string;
  active: boolean;
  requiredDimensionKeys: string[];
}

async function ledgerRequest<T>(
  identity: Identity, path: string, init: RequestInit = {},
): Promise<T> {
  let response: Response;
  try {
    response = await fetchWithTimeout(path, {
      ...init,
      headers: {
        ...identityHeaders(identity),
        ...csrfHeaders(),
        ...(init.body ? { 'Content-Type': 'application/json' } : {}),
      },
      credentials: 'same-origin',
    });
  } catch {
    throw new LedgerApiError(0, 'NETWORK_ERROR', apiErrorFallback(0));
  }
  const text = await response.text();
  let body: unknown = null;
  if (text) {
    try { body = JSON.parse(text); } catch { body = text; }
  }
  if (!response.ok) {
    const record = (body && typeof body === 'object')
      ? body as Record<string, unknown> : {};
    const rawMessage = typeof record.message === 'string'
      ? record.message : text;
    throw new LedgerApiError(
      response.status,
      typeof record.code === 'string' ? record.code : null,
      sanitizeApiErrorMessage(rawMessage, response.status),
    );
  }
  return body as T;
}

const enc = encodeURIComponent;

export const ledgerApi = {
  books: (identity: Identity) =>
    ledgerRequest<LedgerBook[]>(identity, '/api/ledger/books'),
  balances: (identity: Identity, bookKey: string) =>
    ledgerRequest<LedgerBalance[]>(
      identity, `/api/ledger/books/${enc(bookKey)}/balances`),
  journals: (identity: Identity, bookKey: string,
             accountKey?: string, limit = 50) => {
    const query = new URLSearchParams({ limit: String(limit) });
    if (accountKey) query.set('accountKey', accountKey);
    return ledgerRequest<LedgerJournal[]>(
      identity,
      `/api/ledger/books/${enc(bookKey)}/journals?${query.toString()}`);
  },
  periods: (identity: Identity, bookKey: string) =>
    ledgerRequest<LedgerPeriod[]>(
      identity, `/api/ledger/books/${enc(bookKey)}/periods`),
  transitionPeriod: (identity: Identity, bookKey: string,
                     periodKey: string, target: string,
                     reason: string | null, expectedVersion: number) =>
    ledgerRequest<LedgerPeriod>(
      identity,
      `/api/ledger/books/${enc(bookKey)}/periods/${enc(periodKey)}/transition`,
      {
        method: 'POST',
        body: JSON.stringify({ target, reason, expectedVersion }),
      }),
  templates: (identity: Identity, bookKey: string) =>
    ledgerRequest<LedgerTemplate[]>(
      identity, `/api/ledger/books/${enc(bookKey)}/templates`),
  postFromTemplate: (identity: Identity, bookKey: string,
                     templateKey: string, amount: string,
                     dimensions: Record<string, string>,
                     effectiveDate: string) =>
    ledgerRequest<LedgerJournal>(
      identity,
      `/api/ledger/books/${enc(bookKey)}/templates/${enc(templateKey)}/post`,
      {
        method: 'POST',
        body: JSON.stringify({
          idempotencyKey: `ui-${Date.now()}-${Math.random()
            .toString(36).slice(2, 10)}`,
          amount,
          dimensions,
          effectiveDate,
          postingDate: null,
          sourceType: 'ui',
          sourceId: null,
          memo: null,
        }),
      }),
  reverseJournal: (identity: Identity, bookKey: string,
                   journalId: string, reason: string) =>
    ledgerRequest<LedgerJournal>(
      identity,
      `/api/ledger/books/${enc(bookKey)}/journals/${enc(journalId)}/reverse`,
      {
        method: 'POST',
        body: JSON.stringify({
          idempotencyKey: `ui-rev-${journalId}`,
          effectiveDate: null,
          postingDate: null,
          reason,
        }),
      }),
};
