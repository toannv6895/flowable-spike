import { fetchWithTimeout } from '../../api/http';
import { t as tr } from '../../i18n';
import { ApiError, Identity, normalizeTenantId } from '../../api/types';
import { csrfHeaders } from '../../api/identitySession';
import { sanitizeApiErrorMessage } from '../../api/errorSanitize';

/** Client sổ cái/đóng kỳ; tiền là chuỗi thập phân từ server. */

export interface LedgerBook {
  bookKey: string;
  name: string;
  functionalCurrency: string;
  lastSeq: number;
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

export interface ClosingRule {
  sourceAccountKey: string;
  clearingAccountKey: string;
  dimensionKey: string | null;
}

export interface CloseRun {
  bookKey: string;
  runKey: string;
  periodKey: string;
  scheduledFor: string | null;
  lockAfterClose: boolean;
  rules: ClosingRule[];
  status: 'SCHEDULED' | 'COMPLETED' | 'FAILED' | 'CANCELLED';
  findings: string[];
  closingJournalId: string | null;
  executedAt: string | null;
}

export interface DimensionReportRow {
  valueKey: string | null;
  valueName: string | null;
  debitTotal: string;
  creditTotal: string;
  balance: string;
  lineCount: number;
}

export interface DimensionReport {
  bookKey: string;
  dimensionKey: string;
  functionalCurrency: string;
  periodKey: string | null;
  rows: DimensionReportRow[];
  totalDebit: string;
  totalCredit: string;
  trialDebit: string;
  trialCredit: string;
  reconciled: boolean;
}

export interface TrialBalance {
  bookKey: string;
  balanced: boolean;
  functionalCurrency: string;
  functionalDebitTotal: string;
  functionalCreditTotal: string;
}

export interface TemplatePackResult {
  packKey: string;
  bookKey: string;
  functionalCurrency: string;
  accountsCreated: number;
  accountsSkipped: number;
  dimensionsCreated: number;
  dimensionsSkipped: number;
  closingRules: ClosingRule[];
}

export interface LedgerDimension {
  dimensionKey: string;
  name: string;
  requiredOnPost: boolean;
  sensitive: boolean;
  active: boolean;
}

async function request<T>(
  identity: Identity, path: string, init: RequestInit = {},
): Promise<T> {
  const headers: Record<string, string> = {
    'X-Tenant': normalizeTenantId(identity.tenant),
    'X-User': identity.user || 'anonymous',
    ...(identity.groups ? { 'X-Groups': identity.groups } : {}),
    ...csrfHeaders(),
    ...(init.body ? { 'Content-Type': 'application/json' } : {}),
  };
  let response: Response;
  try {
    response = await fetchWithTimeout(`/api/ledger${path}`, {
      ...init, headers, credentials: 'same-origin',
    });
  } catch {
    throw new ApiError('NETWORK_ERROR',
      tr('common.cannotConnectToTheBackendCheckThe'), 0);
  }
  const text = await response.text();
  const body = text ? JSON.parse(text) : null;
  if (!response.ok) {
    const record = (body && typeof body === 'object')
      ? body as { errorCode?: unknown; message?: unknown } : {};
    const raw = typeof record.message === 'string' ? record.message : text;
    throw new ApiError(
      typeof record.errorCode === 'string'
        ? record.errorCode : `HTTP_${response.status}`,
      sanitizeApiErrorMessage(raw, response.status), response.status);
  }
  return body as T;
}

const book = (bookKey: string) => `/books/${encodeURIComponent(bookKey)}`;

export const ledgerApi = {
  books: (identity: Identity) =>
    request<LedgerBook[]>(identity, '/books'),
  periods: (identity: Identity, bookKey: string) =>
    request<LedgerPeriod[]>(identity, `${book(bookKey)}/periods`),
  dimensions: (identity: Identity, bookKey: string) =>
    request<LedgerDimension[]>(identity, `${book(bookKey)}/dimensions`),
  closeRuns: (identity: Identity, bookKey: string) =>
    request<CloseRun[]>(identity, `${book(bookKey)}/close-runs`),
  trialBalance: (identity: Identity, bookKey: string) =>
    request<TrialBalance>(identity, `${book(bookKey)}/trial-balance`),
  dimensionReport: (identity: Identity, bookKey: string,
    dimensionKey: string, periodKey?: string) =>
    request<DimensionReport>(identity,
      `${book(bookKey)}/reports/dimension?dimensionKey=${
        encodeURIComponent(dimensionKey)}`
      + (periodKey ? `&periodKey=${encodeURIComponent(periodKey)}` : '')),
  applyPack: (identity: Identity, packKey: string, bookKey: string,
    bookName?: string) =>
    request<TemplatePackResult>(identity,
      `/template-packs/${encodeURIComponent(packKey)}/apply`,
      { method: 'POST', body: JSON.stringify({ bookKey, bookName }) }),
  scheduleClose: (identity: Identity, bookKey: string, cmd: {
    runKey: string; periodKey: string; scheduledFor: string | null;
    lockAfterClose: boolean; rules: ClosingRule[];
  }) => request<CloseRun>(identity, `${book(bookKey)}/close-runs`,
    { method: 'POST', body: JSON.stringify(cmd) }),
  executeClose: (identity: Identity, bookKey: string, runKey: string) =>
    request<CloseRun>(identity,
      `${book(bookKey)}/close-runs/${encodeURIComponent(runKey)}/execute`,
      { method: 'POST' }),
  executeDue: (identity: Identity, bookKey: string) =>
    request<CloseRun[]>(identity, `${book(bookKey)}/close-runs/execute-due`,
      { method: 'POST', body: JSON.stringify({}) }),
};
