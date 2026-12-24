import { useEffect, useState } from 'react';
import { Identity, normalizeTenantId } from './types';
import { csrfHeaders } from './identitySession';

// Permission hiệu lực của chính user (RBAC): UI ẩn menu/tab theo
// quyền thật, backend vẫn là cổng enforce. Lỗi tải = không quyền
// (fail-closed) trừ group legacy mang sẵn trong identity.
const cache = new Map<string, Promise<Set<string> | null>>();

export function legacySlaAllowed(identity: Identity): boolean {
  const groups = (identity.groups ?? '').split(',')
    .map((g) => g.trim());
  return groups.includes('admin') || groups.includes('access-slas');
}

export function loadMyPermissions(
  identity: Identity,
): Promise<Set<string> | null> {
  const key = `${identity.tenant}|${identity.user}|${identity.groups}`;
  let pending = cache.get(key);
  if (!pending) {
    pending = fetch('/api/rbac/me/permissions', {
      headers: {
        'X-Tenant': normalizeTenantId(identity.tenant),
        'X-User': identity.user || 'anonymous',
        ...(identity.groups ? { 'X-Groups': identity.groups } : {}),
        ...csrfHeaders(),
      },
      credentials: 'same-origin',
    }).then(async (res) => {
      if (!res.ok) return null;
      const body = await res.json() as { permissions?: unknown };
      return new Set(Array.isArray(body.permissions)
        ? body.permissions.filter(
          (p): p is string => typeof p === 'string')
        : []);
    }).catch(() => null);
    cache.set(key, pending);
  }
  return pending;
}

export function useSlaAllowed(identity: Identity): boolean {
  const [allowed, setAllowed] = useState<boolean>(
    () => legacySlaAllowed(identity));
  useEffect(() => {
    let cancelled = false;
    setAllowed(legacySlaAllowed(identity));
    void loadMyPermissions(identity).then((permissions) => {
      if (!cancelled) {
        // Tải được permission hiệu lực thì nó là nguồn sự thật:
        // role deny thắng group legacy. Chỉ khi không tải được
        // mới giữ hiển thị theo group legacy.
        setAllowed(permissions === null
          ? legacySlaAllowed(identity)
          : permissions.has('sla:sla:view')
            || permissions.has('sla:*:*'));
      }
    });
    return () => { cancelled = true; };
  }, [identity.tenant, identity.user, identity.groups]);
  return allowed;
}

export type AppArea = 'design' | 'work' | 'hub' | 'inspect';

const AREA_PERMISSIONS: Record<AppArea, string[]> = {
  design: ['design:model:view', 'design:app:view',
    'design:workspace:view'],
  work: ['work:task:view', 'work:case:view'],
  hub: ['hub:instance:work:read', 'hub:job:read',
    'hub:role:read', 'hub:environment:read'],
  inspect: ['inspect:instance:view'],
};

const AREA_GROUPS: Record<AppArea, string[]> = {
  design: ['admin', 'access-design', 'access-modeling',
    'access-modeling-write'],
  work: ['admin', 'access-forms'],
  hub: ['admin', 'access-hub', 'access-hub-readonly'],
  // Backend Inspect read: access-inspect/access-design/admin.
  inspect: ['admin', 'access-inspect', 'access-design', 'access-hub'],
};

/** Ghi Inspect (backend InspectAccessControl): access-inspect/admin;
 * access-design một mình là chỉ đọc. Permission mịn tương đương. */
export function canWriteInspectGroups(groups: string): boolean {
  const set = new Set((groups ?? '').split(',')
    .map((g) => g.trim()).filter(Boolean));
  return set.has('admin') || set.has('access-inspect')
    || set.has('inspect:instance:update')
    || set.has('inspect:*:*') || set.has('inspect:*');
}

/** Ghi Design/Org (backend RbacSurfaceGate DESIGN write):
 * access-modeling-write/admin; access-design một mình là chỉ đọc. */
export function canWriteDesignGroups(groups: string): boolean {
  const set = new Set((groups ?? '').split(',')
    .map((g) => g.trim()).filter(Boolean));
  return set.has('admin') || set.has('access-modeling-write')
    || set.has('design:model:update')
    || set.has('design:*:*') || set.has('design:*');
}

export function legacyAreaAllowed(
  identity: Identity, area: AppArea,
): boolean {
  const groups = (identity.groups ?? '').split(',')
    .map((g) => g.trim());
  return AREA_GROUPS[area].some((g) => groups.includes(g));
}

/**
 * Khu vực user được thấy trên menu chính. Permission hiệu lực
 * tải được là nguồn sự thật (ẩn menu cùng lúc enforce API);
 * không tải được thì giữ group legacy để không tự khoá.
 */
export function useVisibleAreas(
  identity: Identity,
): Record<AppArea, boolean> {
  const legacy = (): Record<AppArea, boolean> => ({
    design: legacyAreaAllowed(identity, 'design'),
    work: legacyAreaAllowed(identity, 'work'),
    hub: legacyAreaAllowed(identity, 'hub'),
    inspect: legacyAreaAllowed(identity, 'inspect'),
  });
  const [areas, setAreas] = useState<Record<AppArea, boolean>>(
    legacy);
  useEffect(() => {
    let cancelled = false;
    setAreas(legacy());
    void loadMyPermissions(identity).then((permissions) => {
      if (cancelled || permissions === null) return;
      const next = {} as Record<AppArea, boolean>;
      (Object.keys(AREA_PERMISSIONS) as AppArea[]).forEach(
        (area) => {
          next[area] = AREA_PERMISSIONS[area].some(
            (permission) => permissions.has(permission));
        });
      // Không khu vực nào: giữ Work để user không kẹt màn trắng;
      // backend vẫn enforce từng API.
      if (!Object.values(next).some(Boolean)) next.work = true;
      setAreas(next);
    });
    return () => { cancelled = true; };
  }, [identity.tenant, identity.user, identity.groups]);
  return areas;
}
