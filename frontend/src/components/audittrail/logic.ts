// Logic thuần audit trail / history (batch E): phân loại icon theo
// type, payload key:value gọn (không UUID thô), đích điều hướng từ
// payload/subScope, format duration. Test ở logic.test.ts.

export interface AuditEntry {
  id: string;
  type?: string | null;
  subType?: string | null;
  content?: string | null;
  creationTime?: string | null;
  creationType?: string | null;
  creatorId?: string | null;
  subScopeId?: string | null;
  payload?: Record<string, unknown> | null;
}

export type AuditIconKind =
  | 'task' | 'document' | 'comment' | 'decision' | 'variable'
  | 'status' | 'user' | 'system' | 'other';

export function auditIconKind(entry: AuditEntry): AuditIconKind {
  const text = `${entry.type ?? ''} ${entry.subType ?? ''}`.toLowerCase();
  if (/task|plan.?item|activity/.test(text)) return 'task';
  if (/document|file|content|attachment/.test(text)) return 'document';
  if (/comment|conversation|message/.test(text)) return 'comment';
  if (/decision|dmn/.test(text)) return 'decision';
  if (/variable/.test(text)) return 'variable';
  if (/status|state|stage|milestone/.test(text)) return 'status';
  if (/assign|user|people|watcher/.test(text)) return 'user';
  if (entry.creationType === 'system') return 'system';
  return 'other';
}

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
export const isUuidLike = (v: unknown): boolean =>
  typeof v === 'string' && UUID_RE.test(v.trim());

/** Giá trị hiển thị gọn; UUID thô và object lồng sâu bị rút gọn. */
export function displayValue(value: unknown): string {
  if (value == null || value === '') return '—';
  if (typeof value === 'boolean') return value ? '✓' : '—';
  if (typeof value === 'number') return String(value);
  if (typeof value === 'string') {
    if (isUuidLike(value)) return '•••';
    return value.length > 120 ? `${value.slice(0, 117)}…` : value;
  }
  if (Array.isArray(value)) {
    return value.map(displayValue).join(', ') || '—';
  }
  if (typeof value === 'object') {
    const entries = Object.entries(value as Record<string, unknown>);
    if (entries.length === 0) return '—';
    return entries.slice(0, 4)
      .map(([k, v]) => `${k}: ${displayValue(v)}`).join(' · ')
      + (entries.length > 4 ? ' …' : '');
  }
  return String(value);
}

const HIDDEN_PAYLOAD_KEYS = new Set([
  'taskId', 'documentId', 'contentId', 'conversationId', 'scopeId',
  'subScopeId', 'instanceId', 'caseInstanceId', 'processInstanceId',
]);

export function payloadEntries(
  payload?: Record<string, unknown> | null,
): [string, string][] {
  if (!payload) return [];
  return Object.entries(payload)
    .filter(([k, v]) => !HIDDEN_PAYLOAD_KEYS.has(k) && v != null && v !== '')
    .slice(0, 8)
    .map(([k, v]) => [k, displayValue(v)]);
}

export type AuditTarget =
  | { kind: 'task'; id: string }
  | { kind: 'document'; id: string; name?: string }
  | { kind: 'conversation'; id: string };

/** Đích điều hướng chỉ khi payload/subScope chỉ rõ surface local. */
export function auditTarget(entry: AuditEntry): AuditTarget | null {
  const p = entry.payload ?? {};
  const str = (v: unknown) => (typeof v === 'string' && v ? v : null);
  const taskId = str(p.taskId)
    ?? (auditIconKind(entry) === 'task' ? str(entry.subScopeId) : null);
  if (taskId) return { kind: 'task', id: taskId };
  const documentId = str(p.documentId) ?? str(p.contentId);
  if (documentId) {
    return { kind: 'document', id: documentId, name: str(p.documentName) ?? str(p.name) ?? undefined };
  }
  const conversationId = str(p.conversationId);
  if (conversationId) return { kind: 'conversation', id: conversationId };
  return null;
}

export function formatDuration(ms?: number | null): string {
  if (ms == null || !Number.isFinite(ms) || ms < 0) return '—';
  if (ms < 1000) return `${Math.round(ms)}ms`;
  const s = Math.round(ms / 1000);
  if (s < 60) return `${s}s`;
  const m = Math.floor(s / 60);
  if (m < 60) return `${m}m ${s % 60}s`;
  const h = Math.floor(m / 60);
  if (h < 24) return `${h}h ${m % 60}m`;
  return `${Math.floor(h / 24)}d ${h % 24}h`;
}

/** key:value cho inputs/outputs decision (đã redact ở backend). */
export function decisionEntries(
  value: unknown,
): [string, string][] {
  if (Array.isArray(value)) {
    return value.flatMap((row) => decisionEntries(row)).slice(0, 12);
  }
  if (value && typeof value === 'object') {
    return Object.entries(value as Record<string, unknown>)
      .filter(([, v]) => v != null && v !== '')
      .slice(0, 12)
      .map(([k, v]) => [k, displayValue(v)]);
  }
  return value == null ? [] : [['value', displayValue(value)]];
}
