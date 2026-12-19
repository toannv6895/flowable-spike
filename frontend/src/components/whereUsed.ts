// Where-used toàn app + version explorer: quét content/definition của
// mọi model trong app hiện tại tìm tham chiếu tới key đích (formKey,
// serviceKey, decisionKey, calledElement, eventKey...), và chuẩn hoá
// danh sách version (tác giả/thời gian nếu API có, thiếu -> '—').
import { DesignModel } from '../api/design';
import { Identity } from '../api/types';
import { modelingApi, ModelingType } from '../api/modeling';
import {
  api, dataObjectApi, dictionaryApi, masterDataApi, slaApi,
} from '../api/client';
import { workApi } from '../formspike/api';
import { eventApi } from './eventregistry/api';
import { modelTypesApi } from './modeltypes/api';

export interface WhereUsedHit {
  model: DesignModel;
  /** Đường dẫn field tham chiếu, vd nodes[1].props.formKey. */
  refs: string[];
}

const SKIP_FIELDS = new Set(['key', 'refKey', 'name', 'label', 'title']);

/** Tìm mọi field trong content có giá trị đúng bằng một trong keys. */
export function findReferences(content: unknown, keys: string[]): string[] {
  const wanted = new Set(keys.filter(Boolean));
  if (wanted.size === 0) return [];
  const refs: string[] = [];
  const walk = (value: unknown, path: string, depth: number) => {
    if (typeof value === 'string') {
      const field = path.split('.').pop()?.replace(/\[\d+\]$/, '') ?? '';
      if (depth === 1 && SKIP_FIELDS.has(field)) return;
      if (wanted.has(value)) {
        refs.push(path || '(root)');
        return;
      }
      // Content dạng XML/text: khớp token nguyên vẹn, không khớp chuỗi con.
      if (depth === 0) {
        for (const key of wanted) {
          const pattern = new RegExp(
            `(^|[^A-Za-z0-9_-])${key.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}([^A-Za-z0-9_-]|$)`);
          if (pattern.test(value)) refs.push('(xml/text)');
        }
      }
      return;
    }
    if (Array.isArray(value)) {
      value.forEach((item, index) => walk(item, `${path}[${index}]`, depth + 1));
      return;
    }
    if (value && typeof value === 'object') {
      for (const [field, entry] of Object.entries(
        value as Record<string, unknown>)) {
        walk(entry, path ? `${path}.${field}` : field, depth + 1);
      }
    }
  };
  let parsed = content;
  if (typeof content === 'string') {
    try {
      parsed = JSON.parse(content) as unknown;
    } catch {
      parsed = content;
    }
  }
  walk(parsed, '', 0);
  return [...new Set(refs)];
}

/** Model nào trong app tham chiếu tới target (trừ chính nó). */
export function whereUsedInApp(
  target: DesignModel,
  models: DesignModel[],
  contents: Map<string, unknown>,
): WhereUsedHit[] {
  const keys = [...new Set([target.refKey, target.key])];
  return models
    .filter((m) => !(m.type === target.type && m.key === target.key))
    .flatMap((model) => {
      const content = contents.get(`${model.type}/${model.key}`);
      if (content === undefined) return [];
      const refs = findReferences(content, keys);
      return refs.length ? [{ model, refs }] : [];
    })
    .sort((a, b) => a.model.type.localeCompare(b.model.type)
      || a.model.name.localeCompare(b.model.name));
}

/**
 * Tải content/definition của mọi model trong app: type có list API thì
 * một request cho cả type, còn lại get từng model. Lỗi từng nguồn gom
 * vào errors (partial), không chặn phần quét được.
 */
export async function fetchAppContents(
  identity: Identity, models: DesignModel[],
): Promise<{ contents: Map<string, unknown>; errors: string[] }> {
  const contents = new Map<string, unknown>();
  const errors: string[] = [];
  const byType = new Map<string, DesignModel[]>();
  for (const model of models) {
    byType.set(model.type, [...(byType.get(model.type) || []), model]);
    if (model.content) contents.set(`${model.type}/${model.key}`, model.content);
  }
  const listSources: Record<string, () => Promise<{ key: string }[]>> = {
    service: () => api.listDefinitions(identity),
    dataDictionary: () => dictionaryApi.list(identity),
    dataObject: () => dataObjectApi.listDefinitions(identity),
    masterData: () => masterDataApi.list(identity),
    sla: () => slaApi.listDefinitions(identity),
    event: () => eventApi.listEvents(identity),
    channel: () => eventApi.listChannels(identity),
    action: async () => (await modelTypesApi.list(identity, 'action')).items,
    query: async () => (await modelTypesApi.list(identity, 'query')).items,
    security: async () =>
      (await modelTypesApi.list(identity, 'security')).items,
    sequence: async () =>
      (await modelTypesApi.list(identity, 'sequence')).items,
    dashboardComponent: async () =>
      (await modelTypesApi.list(identity, 'dashboardComponent')).items,
    notification: async () =>
      (await modelTypesApi.list(identity, 'notification')).items,
    decisionService: async () =>
      (await modelTypesApi.list(identity, 'decisionService')).items,
  };
  const jobs: Promise<void>[] = [];
  for (const [type, typeModels] of byType) {
    const list = listSources[type];
    if (list) {
      jobs.push(list()
        .then((definitions) => {
          const byKey = new Map(definitions.map((d) => [d.key, d]));
          for (const model of typeModels) {
            const definition = byKey.get(model.refKey);
            if (definition) {
              contents.set(`${model.type}/${model.key}`, definition);
            }
          }
        })
        .catch(() => { errors.push(type); }));
    } else {
      for (const model of typeModels) {
        const load = async (): Promise<unknown> => {
          if (type === 'bpmn' || type === 'cmmn' || type === 'dmn') {
            const definition = await modelingApi.getDefinition(
              identity, type as ModelingType, model.refKey);
            return definition.content ?? definition.xml;
          }
          if (type === 'form') {
            return workApi.getFormDefinition(identity, model.refKey);
          }
          if (type === 'page') {
            return workApi.getPageDefinition(identity, model.refKey);
          }
          return undefined;
        };
        jobs.push(load()
          .then((content) => {
            if (content !== undefined) {
              contents.set(`${model.type}/${model.key}`, content);
            }
          })
          .catch(() => { errors.push(`${type}/${model.key}`); }));
      }
    }
  }
  await Promise.all(jobs);
  return { contents, errors };
}

export interface VersionRow {
  version: number;
  author: string;
  time: string;
}

function textField(
  record: Record<string, unknown>, fields: string[],
): string | undefined {
  for (const field of fields) {
    const value = record[field];
    if (typeof value === 'string' && value.trim()) return value.trim();
    if (typeof value === 'number' && Number.isFinite(value)) {
      return String(value);
    }
  }
  return undefined;
}

/**
 * Chuẩn hoá payload versions của API (mảng definition hoặc bọc trong
 * versions/items): version + tác giả + thời gian; thiếu author/time
 * hiển thị '—' (partial, backend chưa trả). Không có payload thì một
 * dòng fallback từ metadata model.
 */
export function normalizeVersionRows(
  payload: unknown,
  fallback: { version: number; updatedAt?: string },
): VersionRow[] {
  const list = Array.isArray(payload)
    ? payload
    : payload && typeof payload === 'object'
      ? ((payload as Record<string, unknown>).versions
        ?? (payload as Record<string, unknown>).items)
      : undefined;
  const rows = (Array.isArray(list) ? list : [])
    .filter((entry): entry is Record<string, unknown> =>
      Boolean(entry) && typeof entry === 'object')
    .flatMap((entry) => {
      const version = Number(entry.version);
      if (!Number.isFinite(version)) return [];
      return [{
        version,
        author: textField(entry, [
          'author', 'createdBy', 'updatedBy', 'owner', 'user', 'modifiedBy',
        ]) ?? '—',
        time: textField(entry, [
          'updatedAt', 'createdAt', 'modifiedAt', 'time', 'timestamp',
        ]) ?? '—',
      }];
    })
    .sort((a, b) => b.version - a.version);
  if (rows.length) return rows;
  return [{
    version: fallback.version,
    author: '—',
    time: fallback.updatedAt ?? '—',
  }];
}
