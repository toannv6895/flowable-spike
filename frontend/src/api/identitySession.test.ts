import { describe, expect, it } from 'vitest';
import { IdentitySession, loginRedirectFor, loginUrlFor } from './identitySession';

const base: IdentitySession = {
  mode: 'oidc',
  bffLogin: true,
  authenticated: false,
  userId: null,
  tenantId: null,
  groups: [],
  name: null,
  email: null,
  authMethod: null,
  csrfToken: null,
  loginUrl: '/api/identity/login',
  logoutUrl: '/api/identity/logout',
};

describe('loginRedirectFor', () => {
  it('redirects unauthenticated OIDC to login keeping returnTo', () => {
    expect(
      loginRedirectFor(base, { pathname: '/', search: '?area=work' }),
    ).toBe('/api/identity/login?returnTo=%2F%3Farea%3Dwork');
  });

  it('does not redirect authenticated or dev-header sessions', () => {
    expect(
      loginRedirectFor({ ...base, authenticated: true }, { pathname: '/', search: '' }),
    ).toBeNull();
    expect(
      loginRedirectFor({ ...base, mode: 'dev-header' }, { pathname: '/', search: '' }),
    ).toBeNull();
    expect(loginRedirectFor(null, { pathname: '/', search: '' })).toBeNull();
  });

  it('adds tenant discovery hint to login url', () => {
    expect(loginUrlFor('/', 'an@acme.com'))
      .toBe('/api/identity/login?returnTo=%2F&hint=an%40acme.com');
    expect(loginUrlFor('/')).toBe('/api/identity/login?returnTo=%2F');
  });

  it('does not loop after a failed callback', () => {
    expect(
      loginRedirectFor(base, { pathname: '/', search: '?identity_error=callback_failed' }),
    ).toBeNull();
  });
});
