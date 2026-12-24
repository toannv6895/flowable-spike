import {
  ApprovalChecklistConfig, ApprovalChecklistItem, AuditDiffConfig,
  AuditDiffEntry, FormComponent, ImportWizardConfig, ImportWizardValue,
  NotificationCenterConfig, NotificationItem, SavedViewConfig,
  SavedViewFilter, SavedViewOperator, SavedViewValue,
} from './schema';

// Logic thuần element P1 cụm A (workflow/data): chuẩn hoá + kiểm giá
// trị dùng chung runtime/validation; backend kiểm lại fail-closed.
// Không React/antd ở đây để unit test nhanh.

export const P1_WORKFLOW_TYPES = [
  'savedView', 'activityTimeline', 'approvalChecklist', 'importWizard',
  'auditDiff', 'notificationCenter',
] as const;

export const SAVED_VIEW_OPERATORS: readonly SavedViewOperator[] = [
  'eq', 'ne', 'contains', 'gt', 'gte', 'lt', 'lte', 'empty', 'notEmpty',
];

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function text(value: unknown, max = 512): string | undefined {
  return typeof value === 'string' && value.trim()
    ? value.trim().slice(0, max) : undefined;
}

// ------------------------------------------------------------ savedView

export function normalizeSavedViewValue(
  value: unknown, config?: SavedViewConfig,
): SavedViewValue | null {
  if (!isRecord(value) || !Array.isArray(value.filters)) return null;
  const fields = config?.fields?.length
    ? new Set(config.fields.map((field) => field.name)) : null;
  const max = Math.min(config?.maxFilters ?? 20, 50);
  if (value.filters.length > max) return null;
  const filters: SavedViewFilter[] = [];
  for (const raw of value.filters) {
    if (!isRecord(raw)) return null;
    const field = text(raw.field, 128);
    const operator = raw.operator as SavedViewOperator;
    if (!field || !SAVED_VIEW_OPERATORS.includes(operator)) return null;
    if (fields && !fields.has(field)) return null;
    const allowed = config?.fields?.find((item) => item.name === field)
      ?.operators;
    if (allowed?.length && !allowed.includes(operator)) return null;
    const needsValue = operator !== 'empty' && operator !== 'notEmpty';
    const filterValue = text(raw.value);
    if (needsValue && !filterValue) return null;
    filters.push({
      field, operator, ...(needsValue ? { value: filterValue } : {}),
    });
  }
  const viewId = text(value.viewId, 128);
  if (viewId && config?.views?.length
    && !config.views.some((view) => view.id === viewId)) return null;
  return { ...(viewId ? { viewId } : {}), filters };
}

export function savedViewFilterLabel(
  filter: SavedViewFilter, config: SavedViewConfig | undefined,
  locale: 'vi' | 'en',
): string {
  const field = config?.fields?.find((item) => item.name === filter.field);
  const label = field
    ? (typeof field.label === 'string' ? field.label
      : field.label[locale] ?? field.label.vi ?? filter.field)
    : filter.field;
  return filter.value ? `${label}: ${filter.value}` : label;
}

// ----------------------------------------------------- approvalChecklist

export function normalizeApprovalValue(
  value: unknown, config?: ApprovalChecklistConfig,
): ApprovalChecklistItem[] | null {
  if (!Array.isArray(value)) return null;
  const steps = config?.steps ?? [];
  const known = steps.length ? new Set(steps.map((step) => step.id)) : null;
  const seen = new Set<string>();
  const out: ApprovalChecklistItem[] = [];
  for (const raw of value) {
    if (!isRecord(raw)) return null;
    const stepId = text(raw.stepId, 128);
    if (!stepId || seen.has(stepId) || typeof raw.checked !== 'boolean') {
      return null;
    }
    if (known && !known.has(stepId)) return null;
    seen.add(stepId);
    const note = text(raw.note, 1000);
    if (config?.requireNote && raw.checked && !note) return null;
    out.push({
      stepId, checked: raw.checked, ...(note ? { note } : {}),
      ...(typeof raw.checkedBy === 'string' && raw.checkedBy
        ? { checkedBy: raw.checkedBy } : {}),
      ...(typeof raw.checkedAt === 'string' && raw.checkedAt
        ? { checkedAt: raw.checkedAt } : {}),
    });
  }
  // Bước bắt buộc phải có mặt và đã tích mới hợp lệ khi nộp.
  for (const step of steps) {
    if (step.required
      && !out.some((item) => item.stepId === step.id && item.checked)) {
      return null;
    }
  }
  return out;
}

export function approvalProgress(
  value: unknown, config?: ApprovalChecklistConfig,
): { done: number; total: number; percent: number } {
  const steps = config?.steps ?? [];
  const checked = new Set(
    (Array.isArray(value) ? value : [])
      .filter((item) => isRecord(item) && item.checked === true)
      .map((item) => String((item as Record<string, unknown>).stepId)));
  const done = steps.filter((step) => checked.has(step.id)).length;
  return {
    done, total: steps.length,
    percent: steps.length ? Math.round((done / steps.length) * 100) : 0,
  };
}

// ---------------------------------------------------------- importWizard

/** Tách CSV đơn giản (dấu phẩy/chấm phẩy/tab, ô trong ngoặc kép). */
export function parseCsv(textValue: string): string[][] {
  const rows: string[][] = [];
  let row: string[] = [];
  let cell = '';
  let quoted = false;
  const source = textValue.replace(/\r\n?/g, '\n');
  const delimiter = (() => {
    const first = source.split('\n')[0] ?? '';
    const counts = [',', ';', '\t'].map(
      (char) => first.split(char).length - 1);
    return [',', ';', '\t'][counts.indexOf(Math.max(...counts))];
  })();
  for (let i = 0; i < source.length; i += 1) {
    const char = source[i];
    if (quoted) {
      if (char === '"' && source[i + 1] === '"') { cell += '"'; i += 1; }
      else if (char === '"') quoted = false;
      else cell += char;
    } else if (char === '"') quoted = true;
    else if (char === delimiter) { row.push(cell.trim()); cell = ''; }
    else if (char === '\n') {
      row.push(cell.trim()); cell = '';
      if (row.some((item) => item !== '')) rows.push(row);
      row = [];
    } else cell += char;
  }
  row.push(cell.trim());
  if (row.some((item) => item !== '')) rows.push(row);
  return rows;
}

export interface ImportPreview {
  headers: string[];
  rows: string[][];
  mapping: Record<string, string>;
  errors: { row: number; field: string }[];
  result: ImportWizardValue;
}

/** Ánh xạ mặc định theo tên cột trùng tên trường (không phân biệt hoa). */
export function defaultImportMapping(
  headers: string[], config?: ImportWizardConfig,
): Record<string, string> {
  const mapping: Record<string, string> = {};
  for (const field of config?.fields ?? []) {
    const hit = headers.find(
      (header) => header.toLowerCase() === field.name.toLowerCase());
    if (hit) mapping[field.name] = hit;
  }
  return mapping;
}

export function previewImport(
  csvText: string, config: ImportWizardConfig | undefined,
  mapping: Record<string, string>, fileName?: string,
): ImportPreview {
  const parsed = parseCsv(csvText);
  // Tiêu đề trùng tên: hậu tố (2)/(3) để ánh xạ theo tên không mơ hồ
  // và khoá cột trong bảng xem trước không trùng.
  const seenHeaders = new Map<string, number>();
  const headers = (parsed[0] ?? []).map((header) => {
    const count = (seenHeaders.get(header) ?? 0) + 1;
    seenHeaders.set(header, count);
    return count > 1 ? `${header} (${count})` : header;
  });
  const maxRows = Math.min(config?.maxRows ?? 1000, 10000);
  const rows = parsed.slice(1, 1 + maxRows);
  const errors: { row: number; field: string }[] = [];
  const fields = config?.fields ?? [];
  rows.forEach((row, index) => {
    for (const field of fields) {
      if (!field.required) continue;
      const column = headers.indexOf(mapping[field.name] ?? '');
      if (column < 0 || !(row[column] ?? '').trim()) {
        errors.push({ row: index + 2, field: field.name });
      }
    }
  });
  const errorRows = new Set(errors.map((error) => error.row)).size;
  const unmappedRequired = fields.some(
    (field) => field.required && !mapping[field.name]);
  const status: ImportWizardValue['status'] = rows.length === 0
    || unmappedRequired || errorRows === rows.length
    ? 'invalid' : errorRows > 0 ? 'partial' : 'ready';
  return {
    headers, rows, mapping, errors,
    result: {
      ...(fileName ? { fileName: fileName.slice(0, 255) } : {}),
      totalRows: rows.length,
      validRows: rows.length - errorRows,
      errorRows, mapping, status,
      // Rows theo tên cột để server tính lại kết quả, không tin counts.
      rows: rows.map((row) => Object.fromEntries(
        headers.map((header, index) => [header, row[index] ?? '']))),
    },
  };
}

export function normalizeImportValue(
  value: unknown, config?: ImportWizardConfig,
): ImportWizardValue | null {
  if (!isRecord(value) || !Array.isArray(value.rows)) return null;
  const maxRows = Math.min(config?.maxRows ?? 1000, 10000);
  if (value.rows.length > maxRows) return null;
  const rows: Record<string, string>[] = [];
  let totalChars = 0;
  for (const raw of value.rows) {
    if (!isRecord(raw) || Object.keys(raw).length > 100) return null;
    const row: Record<string, string> = {};
    for (const [column, cell] of Object.entries(raw)) {
      if (!column.trim() || column.length > 255
        || typeof cell !== 'string' || cell.length > 2000) return null;
      totalChars += cell.length;
      if (totalChars > 2_000_000) return null;
      row[column] = cell.trim();
    }
    rows.push(row);
  }
  if (!isRecord(value.mapping)) return null;
  const fieldNames = config?.fields?.length
    ? new Set(config.fields.map((field) => field.name)) : null;
  const mapping: Record<string, string> = {};
  for (const [field, column] of Object.entries(value.mapping)) {
    const columnText = text(column, 255);
    if (!columnText || (fieldNames && !fieldNames.has(field))) return null;
    mapping[field] = columnText;
  }
  for (const field of config?.fields ?? []) {
    if (field.required && !mapping[field.name]) return null;
  }
  // Tính lại từ rows; counts/status client khai bị bỏ qua.
  const total = rows.length;
  const error = rows.filter((row) => (config?.fields ?? []).some(
    (field) => field.required
      && !(row[mapping[field.name]] ?? '').trim())).length;
  const valid = total - error;
  const status: ImportWizardValue['status'] = total === 0 || valid === 0
    ? 'invalid' : error > 0 ? 'partial' : 'ready';
  if (status === 'partial' && config?.allowErrors !== true) return null;
  if (status === 'invalid') return null;
  const fileName = text(value.fileName, 255);
  return {
    ...(fileName ? { fileName } : {}),
    totalRows: total, validRows: valid, errorRows: error,
    mapping, rows, status,
  };
}

// ------------------------------------------------- display helpers (pure)

export function visibleAuditEntries(
  config?: AuditDiffConfig,
): AuditDiffEntry[] {
  const entries = config?.entries ?? [];
  if (config?.showUnchanged) return entries;
  return entries.filter((entry) => entry.before !== entry.after
    || entry.detail !== undefined || entry.score !== undefined);
}

export function auditQualityScore(config?: AuditDiffConfig): number | null {
  const scores = (config?.entries ?? [])
    .map((entry) => entry.score)
    .filter((score): score is number => typeof score === 'number');
  if (!scores.length) return null;
  return Math.round(scores.reduce((sum, score) => sum + score, 0)
    / scores.length);
}

export function unreadCount(
  items: NotificationItem[], readIds: ReadonlySet<string>,
): number {
  return items.filter((item) => !item.read && !readIds.has(item.id)).length;
}

export function visibleNotifications(
  config?: NotificationCenterConfig,
): NotificationItem[] {
  const max = Math.min(config?.maxItems ?? 20, 100);
  return (config?.items ?? []).slice(0, max);
}

/** Kiểm giá trị nộp của 3 type bind variable; null = hợp lệ. */
export function validateP1WorkflowValue(
  component: FormComponent, value: unknown,
): 'invalid' | null {
  switch (component.type) {
    case 'savedView':
      return normalizeSavedViewValue(value, component.savedView)
        ? null : 'invalid';
    case 'approvalChecklist':
      return normalizeApprovalValue(value, component.approvalChecklist)
        ? null : 'invalid';
    case 'importWizard':
      return normalizeImportValue(value, component.importWizard)
        ? null : 'invalid';
    default:
      return null;
  }
}

/** Giá trị rỗng theo type (required kiểm riêng ở validation chung). */
export function isP1WorkflowEmpty(
  component: FormComponent, value: unknown,
): boolean {
  if (value === null || value === undefined) return true;
  if (component.type === 'savedView') {
    return !isRecord(value) || !Array.isArray(value.filters)
      || (value.filters.length === 0 && !value.viewId);
  }
  if (component.type === 'approvalChecklist') {
    return !Array.isArray(value) || value.length === 0;
  }
  if (component.type === 'importWizard') {
    return !isRecord(value) || value.totalRows === 0;
  }
  return false;
}
