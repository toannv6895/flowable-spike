// Client /api/assignment/* (contract backend đang làm song song).
// Endpoint chưa có lúc dev (404/network) -> fallback local options từ
// identity (/api/identity/users|groups) + org (/api/org/*), preview
// local chỉ compile. Không nuốt lỗi auth: 401/403 vẫn fallback options
// rỗng kèm source để UI hiện badge, không crash editor.
import type { Identity } from '../../api/types';
import { requestJson } from '../../formspike/api';
import {
  AssignmentOption, AssignmentPreview, AssignmentTarget,
  AssignmentTargetType, localAssignmentPreview,
  normalizeAssignmentOptions, normalizeAssignmentPreview,
} from './assignmentTarget';

const BASE = '/api/assignment';

interface OrgRow { [field: string]: unknown }

const rows = (raw: unknown): OrgRow[] => {
  if (Array.isArray(raw)) return raw as OrgRow[];
  const record = raw as { items?: unknown };
  return Array.isArray(record?.items) ? record.items as OrgRow[] : [];
};

const text = (row: OrgRow, ...fields: string[]): string | undefined => {
  for (const field of fields) {
    const value = row[field];
    if (typeof value === 'string' && value.trim()) return value.trim();
    if (typeof value === 'number') return String(value);
  }
  return undefined;
};

const matches = (option: AssignmentOption, q: string): boolean =>
  !q || `${option.key} ${option.label}`.toLowerCase().includes(q.toLowerCase());

/** Options fallback từ identity/org API theo type. */
export async function fallbackAssignmentOptions(
  identity: Identity,
  type: AssignmentTargetType,
  q = '',
): Promise<AssignmentOption[]> {
  const get = (url: string) =>
    requestJson<unknown>(identity, url).catch(() => null);
  let options: AssignmentOption[] = [];
  if (type === 'user' || type === 'managerOf') {
    const [identityUsers, orgUsers] = await Promise.all([
      get('/api/identity/users'), get('/api/org/users'),
    ]);
    const seen = new Set<string>();
    for (const [raw, source] of [
      [identityUsers, 'identity'], [orgUsers, 'org'],
    ] as const) {
      for (const row of rows(raw)) {
        const key = text(row, 'id', 'userId', 'key', 'value');
        if (!key || seen.has(key)) continue;
        seen.add(key);
        options.push({
          type, key, source,
          label: text(row, 'label', 'name', 'displayName') ?? key,
        });
      }
    }
  } else if (type === 'group' || type === 'role') {
    const groups = rows(await get('/api/identity/groups'));
    options = groups.flatMap((row) => {
      const key = text(row, 'id', 'key', 'value', 'name');
      if (!key) return [];
      const memberCount = typeof row.memberCount === 'number'
        ? row.memberCount : null;
      return [{
        type, key, source: 'identity',
        label: text(row, 'label', 'name') ?? key,
        memberCount, empty: memberCount === 0,
      }];
    });
  } else if (type === 'orgUnit' || type === 'position'
    || type === 'orgUnitManager') {
    const [units, positions, users] = await Promise.all([
      get('/api/org/units'), get('/api/org/positions'), get('/api/org/users'),
    ]);
    const userRows = rows(users);
    const countBy = (field: string, id?: string) => id
      ? userRows.filter((u) => text(u, field) === id).length : null;
    if (type === 'orgUnit' || type === 'orgUnitManager') {
      options = rows(units).flatMap((row) => {
        const key = text(row, 'code', 'key', 'id');
        if (!key) return [];
        const memberCount = countBy('orgUnitId', text(row, 'id'))
          ?? countBy('unitId', text(row, 'id'));
        return [{
          type, key, source: 'org',
          label: text(row, 'name', 'label') ?? key,
          memberCount, empty: memberCount === 0,
        }];
      });
    } else {
      options = rows(positions).flatMap((row) => {
        const key = text(row, 'code', 'key', 'id');
        if (!key) return [];
        const memberCount = countBy('positionId', text(row, 'id'));
        return [{
          type, key, source: 'org',
          label: text(row, 'name', 'label') ?? key,
          memberCount, empty: memberCount === 0,
        }];
      });
    }
  }
  // caseRole/authority/expression: không có nguồn local, nhập tay.
  return options.filter((option) => matches(option, q));
}

export const assignmentApi = {
  async options(
    identity: Identity,
    type: AssignmentTargetType,
    q = '',
  ): Promise<AssignmentOption[]> {
    try {
      const query = new URLSearchParams({ type, ...(q ? { q } : {}) });
      const raw = await requestJson<unknown>(
        identity, `${BASE}/options?${query.toString()}`);
      const options = normalizeAssignmentOptions(raw, type);
      if (options.length > 0 || !q) return options;
    } catch {
      // Endpoint chưa deploy -> fallback local bên dưới.
    }
    return fallbackAssignmentOptions(identity, type, q);
  },

  async preview(
    identity: Identity,
    target: AssignmentTarget,
    context: Record<string, unknown> = {},
  ): Promise<AssignmentPreview> {
    try {
      const raw = await requestJson<unknown>(identity, `${BASE}/preview`, {
        method: 'POST',
        body: JSON.stringify({ target, context }),
      });
      return normalizeAssignmentPreview(raw);
    } catch {
      return localAssignmentPreview(target);
    }
  },
};

/**
 * Đồng bộ rules trong model lên registry backend
 * (POST /api/design/security-policies {key, assignmentTargets}) để
 * runtime enforce theo securityPolicyKey. Backend chưa có chiều
 * action nên targets của mọi rule gộp (dedupe); action giữ trong
 * model. Lỗi mạng/permission bỏ qua (rules vẫn còn trong model).
 */
export async function syncSecurityPolicy(
  identity: Identity | undefined,
  key: string | undefined,
  rulesJson: string | undefined,
): Promise<void> {
  if (!identity || !key?.trim() || !rulesJson?.trim()) return;
  let targets: unknown[] = [];
  try {
    const rules = JSON.parse(rulesJson) as { target?: unknown }[];
    const seen = new Set<string>();
    for (const rule of Array.isArray(rules) ? rules : []) {
      if (!rule?.target) continue;
      const id = JSON.stringify(rule.target);
      if (!seen.has(id)) { seen.add(id); targets.push(rule.target); }
    }
  } catch {
    return;
  }
  if (!targets.length) return;
  await requestJson(identity, '/api/design/security-policies', {
    method: 'POST',
    body: JSON.stringify({ key: key.trim(), assignmentTargets: targets }),
  }).catch(() => null);
}
