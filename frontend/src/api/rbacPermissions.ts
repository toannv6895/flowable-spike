import { useEffect, useState } from 'react';
import { Identity, normalizeTenantId } from './types';
import { csrfHeaders } from './identitySession';

// Permission hiệu lực của chính user (RBAC): UI ẩn menu/tab theo
// quyền thật, backend vẫn là cổng enforce. Lỗi tải = không quyền
// (fail-closed) trừ group legacy mang sẵn trong identity.
const cache = new Map<string, Promise<Set<string>>>();

export function legacySlaAllowed(identity: Identity): boolean {
  const groups = (identity.groups ?? '').split(',')
    .map((g) => g.trim());
  return groups.includes('admin') || groups.includes('access-slas');
}

export function loadMyPermissions(
  identity: Identity,
): Promise<Set<string>> {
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
      if (!res.ok) return new Set<string>();
      const body = await res.json() as { permissions?: unknown };
      return new Set(Array.isArray(body.permissions)
        ? body.permissions.filter(
          (p): p is string => typeof p === 'string')
        : []);
    }).catch(() => new Set<string>());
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
        setAllowed(legacySlaAllowed(identity)
          || permissions.has('sla:sla:view'));
      }
    });
    return () => { cancelled = true; };
  }, [identity.tenant, identity.user, identity.groups]);
  return allowed;
}
