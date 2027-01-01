import { fetchWithTimeout } from '../api/http';
import { t as tr } from '../i18n';
import { sanitizeApiErrorMessage } from '../api/errorSanitize';
import { friendlyError } from '../components/errorText';
import { Identity } from '../api/types';
import { csrfHeaders } from '../api/identitySession';
import {
  caseInstanceFormUrl,
  fileDownloadUrl,
  FORM_API_BASE,
  FORM_DEFINITIONS_URL,
  formDefinitionUrl,
  formValidateUrl,
  FILES_URL,
  fileDeleteUrl,
  PAGE_DEFINITIONS_URL,
  pageDefinitionUrl,
  pageValidateUrl,
  processInstanceFormUrl,
  WORK_DEFINITIONS_URL,
  workDefinitionStartUrl,
  startFormUrl,
  taskClaimUrl,
  taskFormUrl,
  workTasksUrl, workTasksFilterUrl, workInstancesUrl, workUnifiedInstancesUrl,
  taskDetailUrl, taskActionsUrl,
  taskCommentUrl, WORK_TASKS_URL,
  taskSubtasksUrl, taskWatchersUrl, taskCommentsUrl, taskDocumentsUrl,
  contentItemCopyUrl, contentItemDataUrl, contentItemMetadataUrl,
  contentItemNewVersionUrl, contentItemRevertUrl, contentItemUrl,
  contentItemVersionsUrl, CONTENT_QUERY_URL,
  DOCUMENT_DEFINITIONS_URL, DOCUMENT_MODELS_URL,
  documentModelUrl, FOLDER_ITEMS_URL, TEMPLATE_MODELS_URL, templateModelUrl,
  FOLDER_MIME_TYPE, folderDataUrl, folderItemUrl,
  platformContentItemMetadataUrl, galleryUrl,
  type DocSortField, type DocSortOrder, type GalleryQueryParams,
} from './constants';
import type { AttachmentRef } from './attachment';
import {
  extractProblems,
  FileRef,
  FormDefinitionSummary,
  FormProblem,
  isRecord,
  normalizeFileList,
  normalizeFormDefinitionList,
  normalizePageDefinitionList,
  normalizeWorkInstances,
  normalizeWorkTasks,
  WorkInstance,
  WorkTask,
} from './normalize';
import { FormSchema, PageSchema, UnifiedPageSchema } from './schema';
import { deployPagePayload } from './pageUnify';

// Client HTTP cho Form/Work/Page/Identity: gắn identity header như api
// client hiện tại (X-Tenant/X-User/X-Groups), lỗi mang theo problems 422
// để UI hiển thị thay vì crash.

export class FormApiError extends Error {
  constructor(
    public errorCode: string,
    message: string,
    public status: number,
    public problems: FormProblem[] = [],
  ) {
    super(message);
  }
}

export function identityHeaders(identity: Identity): Record<string, string> {
  return {
    'X-Tenant': identity.tenant || 'default',
    'X-User': identity.user || 'anonymous',
    ...(identity.groups ? { 'X-Groups': identity.groups } : {}),
    // BFF session CSRF token (empty in dev-header mode); harmless on
    // GETs, required on mutating session requests. Session identity
    // itself is bridged server-side, headers above are overwritten.
    ...csrfHeaders(),
  };
}

/**
 * Message for the UI: plain language only. The raw error code /
 * HTTP status never reach the screen (Olivia rule), whichever
 * surface renders this string; technical detail stays in console
 * via errorDetail where a caller needs it.
 */
export function describeError(error: unknown): string {
  return friendlyError(error);
}

export async function requestJson<T>(
  identity: Identity,
  url: string,
  init: RequestInit = {},
): Promise<T> {
  const isFormData = typeof FormData !== 'undefined' && init.body instanceof FormData;
  let response: Response;
  try {
    response = await fetchWithTimeout(url, {
      ...init,
      credentials: 'same-origin',
      headers: {
        ...(init.body && !isFormData ? { 'Content-Type': 'application/json' } : {}),
        ...(init.headers as Record<string, string> | undefined),
        ...identityHeaders(identity),
      },
    });
  } catch {
    throw new FormApiError(
      'NETWORK_ERROR',
      tr('common.cannotConnectToTheBackendCheckThe'),
      0,
    );
  }
  const text = await response.text().catch(() => '');
  const body: unknown = text ? safeParse(text) : null;
  if (!response.ok) {
    const record = isRecord(body) ? body : {};
    const errorCode = typeof record.errorCode === 'string'
      ? record.errorCode : `HTTP_${response.status}`;
    // Backend vắng/proxy trả HTML, statusText trần, JSON dump:
    // message thô không bao giờ vào FormApiError (banner/toast
    // render message); errorCode/status giữ cho logic + console.
    const rawMessage = typeof record.message === 'string'
      ? record.message : text;
    const message = sanitizeApiErrorMessage(rawMessage, response.status);
    if (rawMessage && rawMessage !== message) {
      console.debug('[api-error]', errorCode, response.status, rawMessage);
    }
    throw new FormApiError(
      errorCode, message, response.status, extractProblems(body));
  }
  return body as T;
}

/** Tải file nhị phân (export grid CSV/XLSX) cùng identity/CSRF;
 *  lỗi vẫn qua sanitize như requestJson, không lộ message thô. */
export async function requestBlob(
  identity: Identity,
  url: string,
  init: RequestInit = {},
): Promise<{ blob: Blob; filename?: string }> {
  let response: Response;
  try {
    response = await fetchWithTimeout(url, {
      ...init,
      credentials: 'same-origin',
      headers: {
        ...(init.body ? { 'Content-Type': 'application/json' } : {}),
        ...(init.headers as Record<string, string> | undefined),
        ...identityHeaders(identity),
      },
    });
  } catch {
    throw new FormApiError(
      'NETWORK_ERROR',
      tr('common.cannotConnectToTheBackendCheckThe'),
      0,
    );
  }
  if (!response.ok) {
    const text = await response.text().catch(() => '');
    const body: unknown = text ? safeParse(text) : null;
    const record = isRecord(body) ? body : {};
    const errorCode = typeof record.errorCode === 'string'
      ? record.errorCode : `HTTP_${response.status}`;
    const rawMessage = typeof record.message === 'string'
      ? record.message : text;
    throw new FormApiError(
      errorCode,
      sanitizeApiErrorMessage(rawMessage, response.status),
      response.status, extractProblems(body));
  }
  const disposition = response.headers.get('Content-Disposition') ?? '';
  const match = /filename="?([^";]+)"?/.exec(disposition);
  return { blob: await response.blob(), filename: match?.[1] };
}

function safeParse(text: string): unknown {
  try {
    return JSON.parse(text);
  } catch {
    return text;
  }
}

export const workApi = {
  listTasks: async (identity: Identity, mine = false): Promise<WorkTask[]> =>
    normalizeWorkTasks(await requestJson<unknown>(identity, workTasksUrl(mine))),

  /** Nhận task chưa có assignee; 409 nếu đã có người nhận trước. */
  listTasksFiltered: (identity: Identity, filter: string,
    start = 0, size = 20, q?: string, sort?: string, sla?: string) =>
    requestJson<Record<string, unknown>>(
      identity, workTasksFilterUrl(filter, start, size, q, sort, sla)),
  createAdHocTask: (identity: Identity, body: Record<string, unknown>) =>
    requestJson<Record<string, unknown>>(identity, WORK_TASKS_URL, {
      method: 'POST', body: JSON.stringify(body),
    }),
  editTaskComment: (identity: Identity, taskId: string,
    commentId: string, message: string) =>
    requestJson<Record<string, unknown>>(
      identity, taskCommentUrl(taskId, commentId), {
        method: 'PUT', body: JSON.stringify({ message }),
      }),
  deleteTaskComment: (identity: Identity, taskId: string,
    commentId: string) =>
    requestJson<Record<string, unknown>>(
      identity, taskCommentUrl(taskId, commentId), { method: 'DELETE' }),
  taskDetail: (identity: Identity, taskId: string) =>
    requestJson<Record<string, unknown>>(identity, taskDetailUrl(taskId)),
  taskAction: (identity: Identity, taskId: string, body: Record<string, unknown>) =>
    requestJson<Record<string, unknown>>(identity, taskActionsUrl(taskId), {
      method: 'POST', body: JSON.stringify(body),
    }),
  taskApproval: (identity: Identity, taskId: string) =>
    requestJson<Record<string, unknown>>(
      identity, `${taskDetailUrl(taskId)}/approval`),
  taskApprovalDecision: (identity: Identity, taskId: string,
    decision: string, note?: string) =>
    requestJson<Record<string, unknown>>(
      identity,
      `${taskDetailUrl(taskId)}/approval/${encodeURIComponent(decision)}`,
      { method: 'POST',
        body: JSON.stringify({ note,
          idempotencyKey: `ui:${taskId}:${decision}:`
            + `${identity.user}:${Date.now()}` }) }),
  recordApprovalByRecord: (identity: Identity, bindingKey: string,
    recordId: string) =>
    requestJson<Record<string, unknown>>(identity,
      '/api/record-approvals/by-record?bindingKey='
      + `${encodeURIComponent(bindingKey)}&recordId=`
      + encodeURIComponent(recordId)),
  recordApprovalDecide: (identity: Identity, bindingKey: string,
    recordId: string, decision: string, note?: string) =>
    requestJson<Record<string, unknown>>(identity,
      '/api/record-approvals/decide', {
        method: 'POST',
        body: JSON.stringify({ bindingKey, recordId, decision,
          note, idempotencyKey: `ui:${bindingKey}:${recordId}:`
            + `${decision}:${identity.user}:${Date.now()}` }),
      }),
  notificationInbox: (identity: Identity) =>
    requestJson<Record<string, unknown>>(
      identity, '/api/notifications/inbox?limit=50'),
  notificationRead: (identity: Identity, id: string) =>
    requestJson<Record<string, unknown>>(
      identity, `/api/notifications/inbox/${encodeURIComponent(id)}/read`,
      { method: 'POST' }),
  createSubtask: (identity: Identity, taskId: string, body: Record<string, unknown>) =>
    requestJson<Record<string, unknown>>(identity, taskSubtasksUrl(taskId), {
      method: 'POST', body: JSON.stringify(body),
    }),
  taskWatcher: (identity: Identity, taskId: string, body: Record<string, unknown>) =>
    requestJson<Record<string, unknown>>(identity, taskWatchersUrl(taskId), {
      method: 'POST', body: JSON.stringify(body),
    }),
  addTaskComment: (identity: Identity, taskId: string, message: string) =>
    requestJson<Record<string, unknown>>(identity, taskCommentsUrl(taskId), {
      method: 'POST', body: JSON.stringify({ message }),
    }),
  addTaskDocument: (identity: Identity, taskId: string, body: Record<string, unknown>) =>
    requestJson<Record<string, unknown>>(identity, taskDocumentsUrl(taskId), {
      method: 'POST', body: JSON.stringify(body),
    }),
  claimTask: (identity: Identity, taskId: string) =>
    requestJson<Record<string, unknown>>(identity, taskClaimUrl(taskId), {
      method: 'POST',
      body: JSON.stringify({}),
    }),

  listFiles: async (identity: Identity): Promise<FileRef[]> =>
    normalizeFileList(await requestJson<unknown>(identity, FILES_URL)),

  deleteFile: (
    identity: Identity, fileId: string,
    formKey?: string, componentId?: string,
  ) => requestJson<unknown>(
    identity, fileDeleteUrl(fileId, formKey, componentId),
    { method: 'DELETE' }),

  /** DOC-06 gallery query over the content store. */
  gallery: async (
    identity: Identity, query: GalleryQueryParams,
  ): Promise<FileRef[]> =>
    normalizeFileList(await requestJson<unknown>(identity, galleryUrl(query))),

  getTaskForm: (identity: Identity, taskId: string) =>
    requestJson<unknown>(identity, taskFormUrl(taskId)),

  getStartForm: (identity: Identity, processKey: string) =>
    requestJson<unknown>(identity, startFormUrl(processKey)),

  // Gate B designer read: draft=true trả bản nháp khi có (draft-only
  // vẫn mở được, nháp đè published), không có nháp thì published.
  // Runtime mặc định không draft: chỉ thấy bản đã xuất bản.
  getFormDefinition: (identity: Identity, formKey: string, draft = false) =>
    requestJson<unknown>(identity,
      `${FORM_API_BASE}/${encodeURIComponent(formKey)}${draft ? '?draft=true' : ''}`),

  getPageDefinition: (identity: Identity, pageKey: string, draft = false) =>
    requestJson<unknown>(identity,
      `${pageDefinitionUrl(pageKey)}${draft ? '?draft=true' : ''}`),

  // Page builder: danh sách, validate, deploy version mới (PUT /api/pages/{key}).
  listPageDefinitions: async (identity: Identity): Promise<FormDefinitionSummary[]> =>
    normalizePageDefinitionList(
      await requestJson<unknown>(identity, PAGE_DEFINITIONS_URL)),

  validatePageDefinition: (
    identity: Identity, page: PageSchema | UnifiedPageSchema,
  ) => requestJson<unknown>(identity, pageValidateUrl(page.key), {
    method: 'POST',
    body: JSON.stringify(unifiedPagePayload(page)),
  }),

  deployPageDefinition: (
    identity: Identity, page: PageSchema | UnifiedPageSchema,
  ) => requestJson<unknown>(identity, pageDefinitionUrl(page.key), {
    method: 'PUT',
    // expectedVersion = phiên bản đã tải (0 khi tạo mới): lưu đè bản
    // người khác vừa sửa bị server chặn 409 thay vì ghi đè lặng lẽ.
    body: JSON.stringify({
      ...unifiedPagePayload(page),
      expectedVersion: page.version ?? 0,
    }),
  }),

  // Gate B: lưu nháp server (element chưa cấu hình vẫn lưu được) và
  // xuất bản qua publish gate (chặn structured error element/field).
  savePageDraft: (
    identity: Identity, page: PageSchema | UnifiedPageSchema,
  ) => requestJson<unknown>(
    identity, `${pageDefinitionUrl(page.key)}?draft=true`, {
      method: 'PUT',
      body: JSON.stringify({
        ...unifiedPagePayload(page),
        expectedVersion: page.version ?? 0,
      }),
    }),

  publishPageDefinition: (
    identity: Identity, page: PageSchema | UnifiedPageSchema,
  ) => requestJson<unknown>(
    identity, `${pageDefinitionUrl(page.key)}/publish`, {
      method: 'POST',
      body: JSON.stringify({
        ...unifiedPagePayload(page),
        expectedVersion: page.version ?? 0,
      }),
    }),

  // Builder: danh sách definition, validate, deploy version mới (PUT).
  listFormDefinitions: async (identity: Identity): Promise<FormDefinitionSummary[]> =>
    normalizeFormDefinitionList(await requestJson<unknown>(identity, FORM_DEFINITIONS_URL)),

  validateFormDefinition: (identity: Identity, schema: FormSchema) =>
    requestJson<unknown>(identity, formValidateUrl(schema.key), {
      method: 'POST',
      body: JSON.stringify(schema),
    }),

  deployFormDefinition: (identity: Identity, schema: FormSchema) =>
    requestJson<unknown>(identity, formDefinitionUrl(schema.key), {
      method: 'PUT',
      body: JSON.stringify({
        ...schema, expectedVersion: schema.version ?? 0,
      }),
    }),

  // Gate B: lưu nháp server + xuất bản qua publish gate (như Page).
  saveFormDraft: (identity: Identity, schema: FormSchema) =>
    requestJson<unknown>(
      identity, `${formDefinitionUrl(schema.key)}?draft=true`, {
        method: 'PUT',
        body: JSON.stringify({
          ...schema, expectedVersion: schema.version ?? 0,
        }),
      }),

  publishFormDefinition: (identity: Identity, schema: FormSchema) =>
    requestJson<unknown>(
      identity, `${formDefinitionUrl(schema.key)}/publish`, {
        method: 'POST',
        body: JSON.stringify({
          ...schema, expectedVersion: schema.version ?? 0,
        }),
      }),

  // Work form scope theo process/case instance.
  listProcessInstances: async (
    identity: Identity, start = 0, size = 100, q?: string,
  ): Promise<{ items: WorkInstance[]; total: number;
      counts?: { case: number; process: number } }> => {
    const body = await requestJson<unknown>(
      identity, workInstancesUrl('process', start, size, q));
    const items = normalizeWorkInstances(body, 'process');
    const total = isRecord(body) && typeof body.total === 'number'
      ? body.total : items.length;
    const counts = isRecord(body) && isRecord(body.counts)
      ? { case: Number(body.counts.case ?? 0),
          process: Number(body.counts.process ?? 0) }
      : undefined;
    return { items, total, counts };
  },

  listCaseInstances: async (
    identity: Identity, start = 0, size = 100, q?: string,
    definitionKey?: string,
  ): Promise<{ items: WorkInstance[]; total: number }> => {
    const body = await requestJson<unknown>(
      identity, workInstancesUrl('case', start, size, q, definitionKey));
    const items = normalizeWorkInstances(body, 'case');
    const total = isRecord(body) && typeof body.total === 'number'
      ? body.total : items.length;
    return { items, total };
  },

  /** Unified Work inbox page (case+process merged server-side). */
  listInstances: async (
    identity: Identity, start = 0, size = 20, q?: string,
    sort?: string, sla?: string, filter?: string,
  ): Promise<{ items: WorkInstance[]; total: number;
      counts?: { case: number; process: number };
      filterCounts?: Record<string, number> }> => {
    const body = await requestJson<unknown>(
      identity, workUnifiedInstancesUrl(start, size, q, sort, sla, filter));
    const items = normalizeWorkInstances(body, 'case');
    const total = isRecord(body) && typeof body.total === 'number'
      ? body.total : items.length;
    const counts = isRecord(body) && isRecord(body.counts)
      ? { case: Number(body.counts.case ?? 0),
          process: Number(body.counts.process ?? 0) }
      : undefined;
    const filterCounts = isRecord(body) && isRecord(body.filterCounts)
      ? Object.fromEntries(Object.entries(body.filterCounts)
          .map(([key, value]) => [key, Number(value ?? 0)]))
      : undefined;
    return { items, total, counts, filterCounts };
  },

  getProcessInstanceForm: (identity: Identity, instanceId: string) =>
    requestJson<unknown>(identity, processInstanceFormUrl(instanceId)),

  getCaseInstanceForm: (identity: Identity, instanceId: string) =>
    requestJson<unknown>(identity, caseInstanceFormUrl(instanceId)),

  /** Create New catalog: latest deployed process/case definitions. */
  listDefinitions: (identity: Identity) =>
    requestJson<unknown>(identity, WORK_DEFINITIONS_URL),

  /** Start a real instance of a deployed definition (no start form). */
  startDefinition: (identity: Identity, kind: 'process' | 'case', key: string) =>
    requestJson<Record<string, unknown>>(
      identity, workDefinitionStartUrl(kind, key), {
        method: 'POST',
        body: JSON.stringify({ variables: {} }),
      }),
};

/** Tải file qua fetch để gắn identity header (link <a> trần không gửi được). */
export async function downloadFile(identity: Identity, file: FileRef): Promise<void> {
  let response: Response;
  try {
    response = await fetchWithTimeout(fileDownloadUrl(file.fileId), {
      headers: identityHeaders(identity),
    });
  } catch {
    throw new FormApiError('NETWORK_ERROR', tr('form.cannotConnectToTheBackendToDownload'), 0);
  }
  if (!response.ok) {
    throw new FormApiError(
      `HTTP_${response.status}`,
      tr('form.downloadingFileFailed', [file.name ?? file.fileId]),
      response.status,
    );
  }
  const blob = await response.blob();
  const objectUrl = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = objectUrl;
  anchor.download = file.name ?? file.fileId;
  document.body.appendChild(anchor);
  anchor.click();
  anchor.remove();
  URL.revokeObjectURL(objectUrl);
}

export interface FormFileUploadOptions {
  taskId?: string;
  caseInstanceId?: string;
  definitionKey?: string;
  metadataProperties?: Record<string, string>;
  formKey?: string;
  componentId?: string;
}

/**
 * DOC-06 form file upload with real per-file progress (XHR; fetch has
 * no upload progress). Sends scope, content type + metadata and the
 * form/component reference so the server enforces the field config.
 */
export function uploadFormFile(
  identity: Identity,
  file: File,
  options: FormFileUploadOptions,
  onProgress?: (percent: number) => void,
): Promise<AttachmentRef> {
  return new Promise((resolve, reject) => {
    const formData = new FormData();
    formData.append('file', file);
    if (options.taskId) formData.append('taskId', options.taskId);
    if (options.caseInstanceId) {
      formData.append('caseInstanceId', options.caseInstanceId);
    }
    if (options.definitionKey) {
      formData.append('definitionKey', options.definitionKey);
    }
    if (options.metadataProperties
      && Object.keys(options.metadataProperties).length > 0) {
      formData.append('metadataProperties',
        JSON.stringify(options.metadataProperties));
    }
    if (options.formKey) formData.append('formKey', options.formKey);
    if (options.componentId) {
      formData.append('componentId', options.componentId);
    }
    const xhr = new XMLHttpRequest();
    xhr.open('POST', FILES_URL);
    xhr.withCredentials = true;
    for (const [name, value] of Object.entries(identityHeaders(identity))) {
      xhr.setRequestHeader(name, value);
    }
    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable && onProgress) {
        onProgress(Math.min(100,
          Math.round((event.loaded / event.total) * 100)));
      }
    };
    xhr.onerror = () => reject(new FormApiError(
      'NETWORK_ERROR', tr('form.cannotConnectToTheBackendToDownload'), 0));
    xhr.onload = () => {
      let body: unknown = null;
      try { body = xhr.responseText ? JSON.parse(xhr.responseText) : null; }
      catch { body = xhr.responseText; }
      if (xhr.status < 200 || xhr.status >= 300 || !isRecord(body)) {
        const record = isRecord(body) ? body : {};
        const errorCode = typeof record.errorCode === 'string'
          ? record.errorCode : `HTTP_${xhr.status}`;
        const rawMessage = typeof record.message === 'string'
          ? record.message
          : typeof body === 'string' ? body : '';
        const message = sanitizeApiErrorMessage(rawMessage, xhr.status);
        if (rawMessage && rawMessage !== message) {
          console.debug('[api-error]', errorCode, xhr.status, rawMessage);
        }
        reject(new FormApiError(
          errorCode, message, xhr.status, extractProblems(body)));
        return;
      }
      const fileId = String(body.fileId ?? body.id ?? '');
      resolve({
        fileId,
        id: fileId,
        name: typeof body.name === 'string' ? body.name : file.name,
        size: typeof body.size === 'number' ? body.size : file.size,
        contentType: typeof body.contentType === 'string'
          ? body.contentType : file.type || undefined,
        value: fileId,
        url: `${FILES_URL}/${encodeURIComponent(fileId)}`,
        definitionId: typeof body.definitionId === 'string'
          ? body.definitionId : undefined,
        definitionKey: typeof body.definitionKey === 'string'
          ? body.definitionKey : options.definitionKey,
        metadataProperties: isRecord(body.metadataProperties)
          ? body.metadataProperties as Record<string, string>
          : options.metadataProperties,
        submitted: false,
        ...(typeof body.thumbnailUrl === 'string' || body.thumbnailUrl === null
          ? { thumbnailUrl: body.thumbnailUrl as string | null } : {}),
        ...(typeof body.previewUrl === 'string' || body.previewUrl === null
          ? { previewUrl: body.previewUrl as string | null } : {}),
      });
    };
    xhr.send(formData);
  });
}

// ---------- Work Documents (content service) ----------

export type DocumentPermission =
  | 'document.view' | 'document.create' | 'document.edit'
  | 'document.move-or-copy' | 'document.delete';

export interface DocumentItem {
  id: string;
  name: string;
  mimeType?: string;
  simpleType?: string;
  size?: number;
  version?: number;
  parentFolderId?: string;
  scopeType?: string;
  scopeId?: string;
  definitionId?: string;
  definitionKey?: string;
  definitionName?: string;
  created?: string;
  createdBy?: string;
  lastModified?: string;
  readOnly?: boolean;
  folder?: boolean;
  special?: boolean;
  permissions?: DocumentPermission[];
  downloadUrl?: string | null;
  /**
   * DOC-08 rendition fields. `undefined` = payload cũ không có field
   * (suy từ mime), `null` = backend nói không convert/preview được.
   * previewUrl: docx/text -> PDF rendition, PDF/ảnh -> bản gốc.
   */
  thumbnailRenditionAvailable?: boolean;
  pdfRenditionAvailable?: boolean;
  thumbnailUrl?: string | null;
  pdfUrl?: string | null;
  previewUrl?: string | null;
}

/** DOC-10 query body: mọi filter optional, kết hợp AND. */
export interface DocumentSearchQuery {
  nameLike?: string;
  scopeType?: string;
  scopeId?: string;
  definitionId?: string;
  definitionKey?: string;
  mimeType?: string;
  metadataKey?: string;
  metadataValue?: string;
  createdBy?: string;
  createdFrom?: string;
  createdTo?: string;
  modifiedFrom?: string;
  modifiedTo?: string;
  page?: number;
  size?: number;
  sort?: 'name' | 'createdAt' | 'lastModifiedAt';
  order?: DocSortOrder;
}

export interface DocumentFolder extends DocumentItem {
  path?: { id: string; name: string }[];
  content?: DocumentItem[];
}

export interface DocumentDefinition {
  id: string;
  key: string;
  name: string;
  version?: number;
  /** Observed model shape: metadata forms by slot. */
  forms?: { create?: { key: string }; edit?: { key: string } };
}

/** DOC-04 authored document model (latest definition version). */
export interface DocumentModel {
  id: string;
  key: string;
  name: string;
  version: number;
  createFormKey?: string | null;
  editFormKey?: string | null;
  usageCount?: number;
}

/** Bytes (file data / folder ZIP) qua fetch để gắn identity header. */
export async function fetchBlob(identity: Identity, url: string): Promise<Blob> {
  let response: Response;
  try {
    response = await fetchWithTimeout(url, {
      credentials: 'same-origin',
      headers: identityHeaders(identity),
    });
  } catch {
    throw new FormApiError('NETWORK_ERROR', tr('form.cannotConnectToTheBackend'), 0);
  }
  if (!response.ok) {
    const text = await response.text().catch(() => '');
    const body: unknown = text ? safeParse(text) : null;
    const record = isRecord(body) ? body : {};
    const errorCode = typeof record.errorCode === 'string'
      ? record.errorCode : `HTTP_${response.status}`;
    const rawMessage = typeof record.message === 'string'
      ? record.message : text;
    const message = sanitizeApiErrorMessage(rawMessage, response.status);
    if (rawMessage && rawMessage !== message) {
      console.debug('[api-error]', errorCode, response.status, rawMessage);
    }
    throw new FormApiError(errorCode, message, response.status);
  }
  return response.blob();
}

export const documentsApi = {
  /** Folder gốc 'top' với content [Personal, Work]. */
  top: (identity: Identity) =>
    requestJson<unknown>(identity, FOLDER_ITEMS_URL),

  folder: (
    identity: Identity, folderId: string,
    query: { showFolders: boolean; sort: DocSortField; order: DocSortOrder },
  ) => requestJson<unknown>(identity, folderItemUrl(folderId, query)),

  upload: (identity: Identity, file: File, parentFolderId: string) => {
    const form = new FormData();
    form.append('file', file);
    form.append('name', file.name);
    form.append('parentFolderId', parentFolderId);
    return requestJson<unknown>(identity, FOLDER_ITEMS_URL, {
      method: 'POST', body: form,
    });
  },

  createFolder: (identity: Identity, name: string, parentFolderId: string) =>
    requestJson<unknown>(identity, FOLDER_ITEMS_URL, {
      method: 'POST',
      body: JSON.stringify({
        name, parentFolderId, mimeType: FOLDER_MIME_TYPE, type: 'folder',
      }),
    }),

  update: (
    identity: Identity, itemId: string,
    patch: { name?: string; parentFolderId?: string; definitionId?: string | null },
  ) => requestJson<unknown>(identity, contentItemUrl(itemId), {
    method: 'PUT', body: JSON.stringify(patch),
  }),

  copy: (identity: Identity, itemId: string, parentFolderId: string) =>
    requestJson<unknown>(identity, contentItemCopyUrl(itemId), {
      method: 'POST', body: JSON.stringify({ parentFolderId }),
    }),

  remove: (identity: Identity, itemId: string) =>
    requestJson<unknown>(identity, contentItemUrl(itemId), { method: 'DELETE' }),

  downloadItem: (identity: Identity, itemId: string) =>
    fetchBlob(identity, contentItemDataUrl(itemId)),

  downloadFolderZip: (identity: Identity, folderId: string) =>
    fetchBlob(identity, folderDataUrl(folderId)),

  newVersion: (identity: Identity, itemId: string, file: File) => {
    const form = new FormData();
    form.append('fileContent', file);
    return requestJson<unknown>(identity, contentItemNewVersionUrl(itemId), {
      method: 'POST', body: form,
    });
  },

  versions: (identity: Identity, itemId: string) =>
    requestJson<unknown>(identity, contentItemVersionsUrl(itemId)),

  revert: (identity: Identity, itemId: string, targetId: string) =>
    requestJson<unknown>(identity, contentItemRevertUrl(itemId, targetId), {
      method: 'POST', body: JSON.stringify({}),
    }),

  getMetadata: (identity: Identity, itemId: string) =>
    requestJson<unknown>(identity, contentItemMetadataUrl(itemId)),

  saveMetadata: (
    identity: Identity, itemId: string,
    metadataProperties: Record<string, string>,
  ) => requestJson<unknown>(identity, platformContentItemMetadataUrl(itemId), {
    method: 'POST',
    body: JSON.stringify({ attachments: [{ id: itemId, metadataProperties }] }),
  }),

  definitions: (identity: Identity) =>
    requestJson<unknown>(identity, DOCUMENT_DEFINITIONS_URL),

  /** DOC-10: {items,total,page,size}, chỉ latest + view được. */
  search: (identity: Identity, query: DocumentSearchQuery) =>
    requestJson<unknown>(identity, CONTENT_QUERY_URL, {
      method: 'POST', body: JSON.stringify(query),
    }),

  // DOC-04 document model authoring (Design permission on the backend).
  listModels: (identity: Identity) =>
    requestJson<unknown>(identity, DOCUMENT_MODELS_URL),
  getModel: (identity: Identity, key: string) =>
    requestJson<unknown>(identity, documentModelUrl(key)),
  deployModel: (identity: Identity, key: string, model: {
    name: string; createFormKey?: string | null; editFormKey?: string | null;
  }) => requestJson<unknown>(identity, documentModelUrl(key), {
    method: 'PUT', body: JSON.stringify(model),
  }),
  deleteModel: (identity: Identity, key: string) =>
    requestJson<unknown>(identity, documentModelUrl(key), { method: 'DELETE' }),
};

// DOC-09 template model (Design authoring + generate-document config).
export type TemplateType = 'document' | 'text';
export type DocumentOutputFormat = 'word' | 'pdf' | 'text';

export interface TemplateVariation {
  templateFileResourceId?: string;
  templateResourceType?: string;
  fileName: string;
  country?: string | null;
  language?: string | null;
}

export interface TemplateModel {
  id: string;
  key: string;
  name: string;
  version: number;
  templateType: TemplateType;
  variationContentType?: 'word' | 'text';
  variations: TemplateVariation[];
  usageCount?: number;
  updatedAt?: string;
}

export interface TemplateVariationInput {
  country?: string | null;
  language?: string | null;
  fileName: string;
  /** Nội dung file mới (base64); variation cũ giữ resource qua id. */
  contentBase64?: string;
  templateFileResourceId?: string;
}

export interface TemplateModelInput {
  name: string;
  templateType: TemplateType;
  variations: TemplateVariationInput[];
}

export const templatesApi = {
  list: (identity: Identity) =>
    requestJson<{ items: TemplateModel[] }>(identity, TEMPLATE_MODELS_URL),
  get: (identity: Identity, key: string) =>
    requestJson<TemplateModel>(identity, templateModelUrl(key)),
  deploy: (identity: Identity, key: string, model: TemplateModelInput) =>
    requestJson<TemplateModel>(identity, templateModelUrl(key), {
      method: 'PUT', body: JSON.stringify(model),
    }),
  delete: (identity: Identity, key: string) =>
    requestJson<unknown>(identity, templateModelUrl(key),
      { method: 'DELETE' }),
  inspect: (identity: Identity, key: string, body: {
    templateType: TemplateType; fileName?: string;
    contentBase64?: string; templateFileResourceId?: string;
    mockVariables?: Record<string, string>;
  }) => requestJson<TemplateInspectResult>(identity,
    `${templateModelUrl(key)}/editor/inspect`,
    { method: 'POST', body: JSON.stringify(body) }),
  build: (identity: Identity, key: string, body: {
    templateType: TemplateType; fileName?: string;
    blocks: TemplateBlock[];
  }) => requestJson<{ fileName: string; contentBase64: string }>(
    identity, `${templateModelUrl(key)}/editor/build`,
    { method: 'POST', body: JSON.stringify(body) }),
};

export interface TemplateBlock {
  type: 'paragraph' | 'heading1' | 'heading2' | 'bullet' | 'table';
  text: string;
  rows?: string[][];
}

export interface TemplateInspectResult {
  templateType: TemplateType;
  blocks: TemplateBlock[];
  variables: { name: string; blocks: number[];
    hasMockValue: boolean }[];
  issues: { severity: string; code: string;
    blockIndex: number | null; message: string }[];
  previewText: string;
  previewPdfBase64: string | null;
}

/**
 * Template mặc định khi tạo từ Design: backend yêu cầu >= 1 variation
 * nên seed 1 variation text (templateType 'text'); user đổi sang
 * document + upload .docx trong editor.
 */
export function defaultTemplateModelInput(
  key: string, name: string,
): TemplateModelInput {
  const sample = 'Document ${customerName}\n';
  return {
    name,
    templateType: 'text',
    variations: [{
      country: null,
      language: null,
      fileName: `${key}.txt`,
      contentBase64: btoa(sample),
    }],
  };
}

/** Payload deploy page luôn là format hợp nhất (schemaVersion 2). */
export function unifiedPagePayload(
  page: PageSchema | UnifiedPageSchema,
): UnifiedPageSchema {
  // Serializer chung: legacy -> hợp nhất + static items -> options
  // (trước đây gửi nguyên trạng nên static mất dữ liệu phía backend).
  return deployPagePayload(page);
}
