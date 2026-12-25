// Persona (P1): kiểu + hàm thuần cho panel Persona trong
// Bảo mật. Binding user/group/role/scope/tenant + ngữ cảnh;
// preview/test-as-user chỉ đọc ở backend.

export interface PersonaScope { type: string; key: string }

export interface PersonaBinding {
  displayName: string;
  description: string;
  userId: string | null;
  groups: string[];
  roleKeys: string[];
  scope: PersonaScope;
  context: Record<string, string>;
  expectedVersion?: number | null;
}

export interface PersonaView {
  tenantId: string;
  personaKey: string;
  version: number;
  contentHash: string;
  binding: PersonaBinding;
  createdBy?: string | null;
  updatedBy?: string | null;
  createdAt?: string | null;
  updatedAt?: string | null;
}

export interface PersonaDecision {
  allowed: boolean;
  permission: string;
  reason: string;
  matchedRoleKey?: string | null;
}

export interface PersonaPreview {
  tenantId: string;
  personaKey: string;
  version: number;
  actor: string;
  userId: string | null;
  groups: string[];
  roleKeys: string[];
  scope: PersonaScope;
  context: Record<string, string>;
  effectivePermissions: string[];
  visibleModules: string[];
  decisions: PersonaDecision[];
  readOnly: boolean;
  hypothetical: boolean;
  generatedAt: string;
}

export interface PersonaTestResult {
  preview: PersonaPreview;
  expiresAt: string;
  adminPersona: boolean;
}

export interface PersonaDiff {
  leftKey: string;
  leftVersion: number;
  rightKey: string;
  rightVersion: number;
  groupsAdded: string[];
  groupsRemoved: string[];
  rolesAdded: string[];
  rolesRemoved: string[];
  permissionsAdded: string[];
  permissionsRemoved: string[];
  userChanged: boolean;
  scopeChanged: boolean;
  contextChangedKeys: string[];
}

export function slugPersonaKey(name: string): string {
  const slug = name.normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/g, 'd').replace(/Đ/g, 'd')
    .toLowerCase().replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '').slice(0, 64);
  return /^[a-z]/.test(slug) ? slug : `p-${slug}`.slice(0, 64);
}

export function parseCsv(value: string): string[] {
  return [...new Set(value.split(',')
    .map((item) => item.trim()).filter(Boolean))];
}

export function parseContext(value: string): Record<string, string> {
  const context: Record<string, string> = {};
  for (const line of value.split('\n')) {
    const index = line.indexOf('=');
    if (index <= 0) continue;
    const key = line.slice(0, index).trim();
    const item = line.slice(index + 1).trim();
    if (key) context[key] = item;
  }
  return context;
}

export function formatContext(
  context: Record<string, string> | undefined,
): string {
  return Object.entries(context ?? {})
    .map(([key, value]) => `${key}=${value}`).join('\n');
}

export function emptyBinding(): PersonaBinding {
  return {
    displayName: '', description: '', userId: null, groups: [],
    roleKeys: [], scope: { type: 'tenant', key: '' }, context: {},
  };
}

export function bindingError(binding: PersonaBinding): string | null {
  if (!binding.displayName.trim()) return 'displayName';
  if (!binding.userId && binding.groups.length === 0
      && binding.roleKeys.length === 0) return 'subject';
  if (binding.scope.type !== 'tenant' && !binding.scope.key.trim()) {
    return 'scopeKey';
  }
  return null;
}
