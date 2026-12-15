import { Identity } from '../api/types';
import { identityHeaders } from './api';
import {
  FILE_UPLOAD_URL,
  fileDownloadUrl,
  IDENTITY_GROUPS_URL,
  IDENTITY_USERS_URL,
} from './constants';
import {
  extractProblems,
  FileRef,
  FormProblem,
  identityItemsToOptions,
  isRecord,
} from './normalize';

// env.fetcher cho amis: gắn identity header, chuyển response backend sang
// envelope amis {status, data}, và báo kết quả submit/upload về panel qua
// handler để hiển thị submissionId/processInstanceId/problems/link file.

export type SubmitKind = 'form' | 'task' | 'start' | 'processScope' | 'caseScope';

export interface SubmitResult {
  kind: SubmitKind;
  url: string;
  ok: boolean;
  status: number;
  body: unknown;
  problems: FormProblem[];
}

export interface OpenWorkItem {
  kind: 'task' | 'process' | 'case';
  id: string;
  row?: Record<string, unknown>;
}

export interface AmisEnvHandlers {
  onSubmit?: (result: SubmitResult) => void;
  onUpload?: (file: FileRef) => void;
  onApiError?: (message: string) => void;
  /** taskList/processList/caseList bấm Mở: panel cha mở form tương ứng.
   *  Không có handler thì renderer dùng link API form làm fallback. */
  onOpenWorkItem?: (item: OpenWorkItem) => void;
}

interface FetcherConfig {
  url: string;
  method?: string;
  data?: unknown;
  headers?: Record<string, string>;
}

export function classifySubmitUrl(url: string): SubmitKind | null {
  const path = url.split('?')[0];
  if (/^\/api\/forms\/start\/[^/]+\/submit$/.test(path)) return 'start';
  if (/^\/api\/forms\/process-instances\/[^/]+\/submit$/.test(path)) return 'processScope';
  if (/^\/api\/forms\/case-instances\/[^/]+\/submit$/.test(path)) return 'caseScope';
  if (/^\/api\/forms\/tasks\/[^/]+\/submit$/.test(path)) return 'task';
  if (/^\/api\/forms\/[^/]+\/submit$/.test(path)) return 'form';
  return null;
}

function amisError(status: number, message: string, problems: FormProblem[] = []) {
  return {
    status,
    data: { status: status === 0 ? 500 : status, msg: message, data: { problems } },
  };
}

export function createAmisEnv(identity: Identity, handlers: AmisEnvHandlers = {}) {
  return {
    // Custom renderer (documentGallery/pdfViewer/export CSV) tải blob
    // kèm identity header — <img>/<a> trần không gửi được header.
    fetchBlob: async (url: string): Promise<Blob> => {
      const response = await fetch(url, { headers: identityHeaders(identity) });
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      return response.blob();
    },
    flwOpenWorkItem: handlers.onOpenWorkItem
      ? (item: OpenWorkItem) => handlers.onOpenWorkItem?.(item)
      : undefined,
    fetcher: async (config: FetcherConfig) => {
      const method = (config.method ?? 'get').toLowerCase();
      const isFormData = typeof FormData !== 'undefined' && config.data instanceof FormData;
      const submitKind = classifySubmitUrl(config.url);

      let response: Response;
      try {
        response = await fetch(config.url, {
          method,
          headers: {
            ...(config.data && !isFormData ? { 'Content-Type': 'application/json' } : {}),
            ...config.headers,
            ...identityHeaders(identity),
          },
          body: method === 'get' || method === 'head' || !config.data
            ? undefined
            : isFormData
              ? (config.data as FormData)
              : JSON.stringify(config.data),
        });
      } catch {
        const message = 'Không kết nối được backend. Kiểm tra ứng dụng Spring Boot ở cổng 8080.';
        if (submitKind) {
          handlers.onSubmit?.({
            kind: submitKind,
            url: config.url,
            ok: false,
            status: 0,
            body: null,
            problems: [{ problemId: 'NETWORK_ERROR', description: message }],
          });
        } else {
          handlers.onApiError?.(message);
        }
        return amisError(500, message);
      }

      const text = await response.text().catch(() => '');
      let body: unknown = null;
      if (text) {
        try {
          body = JSON.parse(text);
        } catch {
          body = text;
        }
      }

      if (!response.ok) {
        const problems = extractProblems(body);
        const message = isRecord(body) && typeof body.message === 'string'
          ? body.message
          : `Request thất bại (HTTP ${response.status})`;
        if (submitKind) {
          handlers.onSubmit?.({
            kind: submitKind,
            url: config.url,
            ok: false,
            status: response.status,
            body,
            problems: problems.length > 0
              ? problems
              : [{ problemId: `HTTP_${response.status}`, description: message }],
          });
        } else {
          handlers.onApiError?.(`${config.url}: ${message}`);
        }
        return amisError(response.status, message, problems);
      }

      if (submitKind) {
        handlers.onSubmit?.({
          kind: submitKind,
          url: config.url,
          ok: true,
          status: response.status,
          body,
          problems: [],
        });
        return { status: 200, data: { status: 0, msg: 'Submitted', data: body } };
      }

      // Upload thật: backend trả {fileId,name,size,contentType}; amis
      // input-file lấy data.value làm giá trị và giữ cả object metadata
      // làm biến form, nên value=fileId, url=link download.
      if (config.url.split('?')[0] === FILE_UPLOAD_URL && method === 'post' && isRecord(body)) {
        const fileId = typeof body.fileId === 'string'
          ? body.fileId
          : typeof body.fileId === 'number'
            ? String(body.fileId)
            : typeof body.id === 'string'
              ? body.id
              : '';
        if (!fileId) {
          const message = 'Upload thành công nhưng backend không trả fileId.';
          handlers.onApiError?.(message);
          return amisError(502, message);
        }
        const file: FileRef = {
          fileId,
          name: typeof body.name === 'string' ? body.name : undefined,
          size: typeof body.size === 'number' ? body.size : undefined,
          contentType: typeof body.contentType === 'string' ? body.contentType : undefined,
        };
        handlers.onUpload?.(file);
        return {
          status: 200,
          data: {
            status: 0,
            data: { ...file, value: fileId, url: fileDownloadUrl(fileId) },
          },
        };
      }

      // Identity picker: {items:[{id,label}]} -> options.
      if (config.url.startsWith(IDENTITY_USERS_URL)) {
        return {
          status: 200,
          data: { status: 0, data: { options: identityItemsToOptions(body, 'user') } },
        };
      }
      if (config.url.startsWith(IDENTITY_GROUPS_URL)) {
        return {
          status: 200,
          data: { status: 0, data: { options: identityItemsToOptions(body, 'group') } },
        };
      }

      // Datasource resolve (masterData/serviceRegistry) -> select options.
      if (config.url.includes('/api/forms/datasources/')
        && isRecord(body) && Array.isArray(body.items)) {
        const items = body.items as Record<string, unknown>[];
        return {
          status: 200,
          data: {
            status: 0,
            // Giữ field phụ của item (masterDetail hiện detail fields);
            // select của amis chỉ đọc label/value nên không ảnh hưởng.
            data: {
              options: items.map((item) => ({
                ...item, label: item.label, value: item.value,
              })),
            },
          },
        };
      }

      // Page data contract {items,total}: giữ nguyên cho amis CRUD
      // (filter/sort/paginate do backend xử lý qua query params).
      if (/^\/api\/pages\/[^/]+\/data/.test(config.url)
        && isRecord(body) && Array.isArray(body.items)) {
        return {
          status: 200,
          data: {
            status: 0,
            data: {
              items: body.items,
              total: typeof body.total === 'number' ? body.total : body.items.length,
            },
          },
        };
      }

      // Legacy: page cũ trỏ thẳng /api/sla/definitions (mảng trần) thì
      // filter/sort/paginate phía client.
      if (config.url.includes('/api/sla/definitions') && Array.isArray(body)) {
        const query = new URLSearchParams(config.url.split('?')[1] ?? '');
        const keyword = (query.get('keyword') ?? '').toLowerCase();
        const orderBy = query.get('orderBy') ?? '';
        const orderDir = query.get('orderDir') ?? 'asc';
        const page = Number(query.get('page') ?? 1);
        const perPage = Number(query.get('perPage') ?? 5);
        let items = body as Record<string, unknown>[];
        if (keyword) {
          items = items.filter((item) =>
            `${item.key ?? ''} ${item.name ?? ''}`.toLowerCase().includes(keyword));
        }
        if (orderBy) {
          items = [...items].sort((a, b) => {
            const cmp = String(a[orderBy] ?? '').localeCompare(String(b[orderBy] ?? ''));
            return orderDir === 'desc' ? -cmp : cmp;
          });
        }
        const total = items.length;
        items = items.slice((page - 1) * perPage, page * perPage);
        return { status: 200, data: { status: 0, data: { items, total } } };
      }

      return { status: 200, data: { status: 0, data: body } };
    },
    notify: () => undefined,
    alert: (message: string) => handlers.onApiError?.(message),
    confirm: () => Promise.resolve(true),
  };
}
