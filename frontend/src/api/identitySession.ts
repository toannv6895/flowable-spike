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
  samlLogin?: boolean;
  samlLoginUrl?: string | null;
  acr?: string | null;
  amr?: string[];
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
    samlLogin: config?.samlLogin === true,
    samlLoginUrl: typeof config?.samlLoginUrl === 'string'
      ? config.samlLoginUrl : null,
    acr: typeof me?.acr === 'string' ? me.acr : null,
    amr: Array.isArray(me?.amr)
      ? me.amr.filter((g): g is string => typeof g === 'string') : [],
  };
  return current;
}

/**
 * Login redirect for an unauthenticated OIDC session, or null when no
 * redirect should happen (dev-header mode, already authenticated, or
 * the callback just failed with identity_error — redirecting again
 * would loop). returnTo keeps path + query, minus identity_error.
 */
export function loginRedirectFor(
  session: IdentitySession | null,
  location: { pathname: string; search: string },
): string | null {
  if (!session || session.mode !== 'oidc' || session.authenticated) {
    return null;
  }
  const params = new URLSearchParams(location.search);
  if (params.has('identity_error')) return null;
  const query = params.toString();
  const returnTo = query ? `${location.pathname}?${query}` : location.pathname;
  const loginUrl = session.loginUrl ?? '/api/identity/login';
  return `${loginUrl}?returnTo=${encodeURIComponent(returnTo)}`;
}

/** Login URL with optional tenant-discovery hint (email/org/tenant). */
export function loginUrlFor(returnTo: string, hint?: string): string {
  const loginUrl = current?.loginUrl ?? '/api/identity/login';
  const base = `${loginUrl}?returnTo=${encodeURIComponent(returnTo)}`;
  return hint && hint.trim()
    ? `${base}&hint=${encodeURIComponent(hint.trim())}` : base;
}

/** Redirects the browser to the IdP via the BFF login endpoint. */
export function startLogin(
  returnTo = window.location.pathname, hint?: string): void {
  window.location.assign(loginUrlFor(returnTo, hint));
}

/**
 * Destroys the BFF session (CSRF-protected POST), then follows the
 * RP-initiated IdP logout URL when the backend returns one.
 */
/** SAML login redirect (when SP enabled). */
export function startSamlLogin(
  returnTo = window.location.pathname): void {
  const url = current?.samlLoginUrl ?? '/api/identity/saml/login';
  window.location.assign(
    `${url}?relayState=${encodeURIComponent(returnTo)}`);
}

export async function logout(): Promise<void> {
  let logoutUrl: string | null = null;
  try {
    const response = await fetch('/api/identity/logout', {
      method: 'POST',
      credentials: 'same-origin',
      headers: { ...csrfHeaders() },
    });
    if (response.ok) {
      const body = (await response.json()) as {
        logoutUrl?: unknown; frontChannelUrls?: unknown;
      };
      logoutUrl =
        typeof body.logoutUrl === 'string' ? body.logoutUrl : null;
      // Front-channel logout iframes for other RPs.
      if (Array.isArray(body.frontChannelUrls)) {
        for (const url of body.frontChannelUrls) {
          if (typeof url !== 'string' || url === logoutUrl) continue;
          const frame = document.createElement('iframe');
          frame.style.display = 'none';
          frame.src = url;
          document.body.appendChild(frame);
        }
      }
    }
  } catch {
    // Session may already be gone; still leave the app state clean.
  }
  current = current
    ? { ...current, authenticated: false, csrfToken: null, userId: null }
    : null;
  window.location.assign(logoutUrl ?? '/');
}
