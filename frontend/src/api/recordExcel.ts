import { fetchWithTimeout } from './http';
import { csrfHeaders } from './identitySession';
import { sanitizeApiErrorMessage } from './errorSanitize';
import { ApiError, normalizeTenantId, type Identity } from './types';
import type { ExcelImportMode, ExcelLocale } from '../components/recordexcel/excelLogic';

/**
 * Client Excel bản ghi `/api/records/{typeKey}/excel/**`
 * (core generic GĐ6 đội C). Quyền cột/hàng do server quyết qua
 * cổng phân quyền; client không tự lọc cột ẩn. Tải file xuất đi
 * qua endpoint download kiểm lại quyền hiện tại phía server.
 */

export interface ExcelJobView {
  jobId: string;
  typeKey: string;
  kind: string;
  status: 'QUEUED' | 'RUNNING' | 'DONE' | 'FAILED' | 'CONFIRMED';
  rowCount: number;
  truncated: boolean;
  policyVersion: number;
  errorMessage: string | null;
  createdAt: string;
  finishedAt: string | null;
}

export interface ExcelRowError {
  sheet: string;
  rowNumber: number;
  column: string;
  message: string;
}

export interface ExcelImportPreview {
  previewId: string;
  typeKey: string;
  mode: ExcelImportMode;
  fileHash: string;
  columns: string[];
  totalRows: number;
  validRows: number;
  errorRows: number;
  childRows: number;
  childErrorRows: number;
  errors: ExcelRowError[];
  errorsTruncated: boolean;
  expiresAt: string;
}

export interface ExcelImportResult {
  previewId: string;
  typeKey: string;
  mode: ExcelImportMode;
  totalRows: number;
  createdRows: number;
  updatedRows: number;
  replayedRows: number;
  errorRows: number;
  childCreatedRows: number;
  childErrorRows: number;
  errors: ExcelRowError[];
  errorsTruncated: boolean;
}

function headers(identity: Identity, json: boolean): Record<string, string> {
  return {
    'X-Tenant': normalizeTenantId(identity.tenant),
    'X-User': identity.user || 'anonymous',
    ...(identity.groups ? { 'X-Groups': identity.groups } : {}),
    ...csrfHeaders(),
    ...(json ? { 'Content-Type': 'application/json' } : {}),
  };
}

function base(typeKey: string): string {
  return `/api/records/${encodeURIComponent(typeKey)}/excel`;
}

async function fail(response: Response): Promise<never> {
  const text = await response.text();
  let body: unknown = null;
  try {
    body = text ? JSON.parse(text) : null;
  } catch {
    body = text;
  }
  const record = body && typeof body === 'object'
    ? (body as { errorCode?: unknown; message?: unknown })
    : {};
  const errorCode = typeof record.errorCode === 'string'
    ? record.errorCode
    : 'EXCEL_ERROR';
  const message = typeof record.message === 'string' && record.message
    ? sanitizeApiErrorMessage(record.message, response.status)
    : sanitizeApiErrorMessage('', response.status);
  throw new ApiError(errorCode, message, response.status);
}

async function requestJson<T>(
  identity: Identity,
  path: string,
  init: RequestInit = {},
): Promise<T> {
  let response: Response;
  try {
    response = await fetchWithTimeout(path, {
      ...init,
      headers: headers(identity, Boolean(init.body)),
      credentials: 'same-origin',
    });
  } catch {
    throw new ApiError('NETWORK_ERROR', 'Không kết nối được máy chủ', 0);
  }
  if (!response.ok) {
    await fail(response);
  }
  return (await response.json()) as T;
}

async function requestBlob(
  identity: Identity,
  path: string,
): Promise<{ blob: Blob; fileName: string }> {
  let response: Response;
  try {
    response = await fetchWithTimeout(path, {
      headers: headers(identity, false),
      credentials: 'same-origin',
    });
  } catch {
    throw new ApiError('NETWORK_ERROR', 'Không kết nối được máy chủ', 0);
  }
  if (!response.ok) {
    await fail(response);
  }
  const disposition = response.headers.get('Content-Disposition') ?? '';
  const match = /filename="([^"]+)"/.exec(disposition);
  return {
    blob: await response.blob(),
    fileName: match ? match[1] : 'export.xlsx',
  };
}

export function saveBlob(blob: Blob, fileName: string): void {
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = fileName;
  anchor.click();
  URL.revokeObjectURL(url);
}

export const recordExcelApi = {
  async downloadTemplate(
    identity: Identity,
    typeKey: string,
    locale: ExcelLocale,
    mode: ExcelImportMode,
  ): Promise<void> {
    const { blob, fileName } = await requestBlob(
      identity,
      `${base(typeKey)}/template?locale=${locale}&mode=${mode}`,
    );
    saveBlob(blob, fileName);
  },

  createExportJob(
    identity: Identity,
    typeKey: string,
    request: {
      columns?: string[];
      filter?: unknown;
      locale: ExcelLocale;
      limit?: number;
    },
  ): Promise<ExcelJobView> {
    return requestJson(identity, `${base(typeKey)}/export`, {
      method: 'POST',
      body: JSON.stringify(request),
    });
  },

  job(
    identity: Identity,
    typeKey: string,
    jobId: string,
  ): Promise<ExcelJobView> {
    return requestJson(
      identity,
      `${base(typeKey)}/jobs/${encodeURIComponent(jobId)}`,
    );
  },

  async downloadExport(
    identity: Identity,
    typeKey: string,
    jobId: string,
  ): Promise<void> {
    const { blob, fileName } = await requestBlob(
      identity,
      `${base(typeKey)}/jobs/${encodeURIComponent(jobId)}/download`,
    );
    saveBlob(blob, fileName);
  },

  async previewImport(
    identity: Identity,
    typeKey: string,
    mode: ExcelImportMode,
    file: File,
  ): Promise<ExcelImportPreview> {
    const form = new FormData();
    form.append('file', file);
    let response: Response;
    try {
      response = await fetchWithTimeout(
        `${base(typeKey)}/import/preview?mode=${mode}`,
        {
          method: 'POST',
          headers: headers(identity, false),
          body: form,
          credentials: 'same-origin',
        },
      );
    } catch {
      throw new ApiError('NETWORK_ERROR', 'Không kết nối được máy chủ', 0);
    }
    if (!response.ok) {
      await fail(response);
    }
    return (await response.json()) as ExcelImportPreview;
  },

  confirmImport(
    identity: Identity,
    typeKey: string,
    previewId: string,
    fileHash: string,
  ): Promise<ExcelImportResult> {
    return requestJson(
      identity,
      `${base(typeKey)}/import/${encodeURIComponent(previewId)}/confirm`,
      { method: 'POST', body: JSON.stringify({ fileHash }) },
    );
  },
};
