import { hasHubPermission } from './logic';
import { HUB_PANEL_KINDS, HubPanelKind } from './parityApi';

export const TENANT_VAR_KEY = /^[A-Za-z][A-Za-z0-9_.-]{0,99}$/;
export const isTenantVarKey = (key: string) =>
  TENANT_VAR_KEY.test(key.trim());

export function visiblePanels(groups: string): HubPanelKind[] {
  return HUB_PANEL_KINDS.filter((panel) =>
    hasHubPermission(groups, `hub:panel:${panel}:read`));
}
export function canWriteTenantVariables(groups: string): boolean {
  const set = new Set(groups.split(',').map((g) => g.trim()));
  if (set.has('access-hub') || set.has('admin')) return true;
  return [...set].some((g) => g === 'hub:tenant-variable:write'
    || g === 'hub:tenant-variable:*' || g === 'hub:*');
}

/** 404/403 từ API chưa hợp nhất -> degrade trung tính, không fake. */
export function isUnavailable(error: unknown): boolean {
  const status = (error as { status?: unknown })?.status;
  return status === 404 || status === 403 || status === 501;
}
export function healthTone(value?: string | null):
    'ok' | 'bad' | 'unknown' {
  if (!value) return 'unknown';
  const v = value.toLowerCase();
  if (['up', 'ok', 'healthy', 'available'].includes(v)) return 'ok';
  if (['down', 'degraded', 'error', 'unavailable'].includes(v)) {
    return 'bad';
  }
  return 'unknown';
}
/** Tên hiển thị: không bao giờ rơi xuống raw UUID. */
export function displayName(name?: string | null,
    fallback = '—'): string {
  const text = (name ?? '').trim();
  if (!text) return fallback;
  if (/^[0-9a-f]{8}-[0-9a-f-]{27,}$/i.test(text)) return fallback;
  return text;
}
export function parseMockVariables(text: string):
    Record<string, unknown> | null {
  if (!text.trim()) return {};
  try {
    const parsed = JSON.parse(text) as unknown;
    if (!parsed || typeof parsed !== 'object'
        || Array.isArray(parsed)) return null;
    return parsed as Record<string, unknown>;
  } catch {
    return null;
  }
}
