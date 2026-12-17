// BFF identity session handling: the backend owns authentication
// (OIDC Authorization Code + PKCE, server-side session cookie). The
// frontend only asks /api/identity/config + /me who is logged in,
// keeps the CSRF token for mutating session requests, and redirects
// to login/logout. In dev-header mode nothing changes: the editable
// X-User/X-Tenant/X-Groups stand-in keeps working as before.

export interface IdentitySession {
  mode: 'dev-header' | 'oidc';
  preset?: string;
  bffLogin: boolean;
  authenticated: boolean;
  userId: string | null;
  tenantId: string | null;
  groups: string[];
  name: string | null;
  email: string | null;
  authMethod: string | null;
  csrfToken: string | null;
  loginUrl: string | null;
  logoutUrl: string | null;
}

const CONFIG_URL = '/api/identity/config';
const ME_URL = '/api/identity/me';
export const CSRF_HEADER = 'X-CSRF-Token';

let current: IdentitySession | null = null;

export function currentIdentitySession(): IdentitySession | null {
  return current;
}

/** CSRF header for session-authenticated requests (empty otherwise). */
export function csrfHeaders(): Record<string, string> {
  return current?.csrfToken
    ? { [CSRF_HEADER]: current.csrfToken }
    : {};
}

async function getJson(url: string): Promise<Record<string, unknown> | null> {
  try {
    const response = await fetch(url, { credentials: 'same-origin' });
    if (!response.ok) return null;
    return (await response.json()) as Record<string, unknown>;
  } catch {
    return null;
  }
}

/**
 * Loads config + current user. In oidc mode without a session, /me is
 * 401 and the result is authenticated=false with a loginUrl; the UI
 * shows a login action instead of the dev-header editor.
 */
export async function loadIdentitySession(): Promise<IdentitySession> {
  const config = await getJson(CONFIG_URL);
  const mode = config?.mode === 'oidc' ? 'oidc' : 'dev-header';
  const me = mode === 'oidc' ? await getJson(ME_URL) : null;
  current = {
    mode,
    preset: typeof config?.preset === 'string' ? config.preset : undefined,
    bffLogin: config?.bffLogin === true,
    authenticated: me?.authenticated === true,
    userId: typeof me?.userId === 'string' ? me.userId : null,
    tenantId: typeof me?.tenantId === 'string' ? me.tenantId : null,
    groups: Array.isArray(me?.groups)
      ? me.groups.filter((g): g is string => typeof g === 'string')
      : [],
    name: typeof me?.name === 'string' ? me.name : null,
    email: typeof me?.email === 'string' ? me.email : null,
    authMethod: typeof me?.authMethod === 'string' ? me.authMethod : null,
    csrfToken: typeof me?.csrfToken === 'string' ? me.csrfToken : null,
    loginUrl: typeof config?.loginUrl === 'string' ? config.loginUrl : null,
    logoutUrl:
      typeof config?.logoutUrl === 'string' ? config.logoutUrl : null,
  };
  return current;
}

/** Redirects the browser to the IdP via the BFF login endpoint. */
export function startLogin(returnTo = window.location.pathname): void {
  const loginUrl = current?.loginUrl ?? '/api/identity/login';
  window.location.assign(
    `${loginUrl}?returnTo=${encodeURIComponent(returnTo)}`,
  );
}

/**
 * Destroys the BFF session (CSRF-protected POST), then follows the
 * RP-initiated IdP logout URL when the backend returns one.
 */
export async function logout(): Promise<void> {
  let logoutUrl: string | null = null;
  try {
    const response = await fetch('/api/identity/logout', {
      method: 'POST',
      credentials: 'same-origin',
      headers: { ...csrfHeaders() },
    });
    if (response.ok) {
      const body = (await response.json()) as { logoutUrl?: unknown };
      logoutUrl =
        typeof body.logoutUrl === 'string' ? body.logoutUrl : null;
    }
  } catch {
    // Session may already be gone; still leave the app state clean.
  }
  current = current
    ? { ...current, authenticated: false, csrfToken: null, userId: null }
    : null;
  window.location.assign(logoutUrl ?? '/');
}
