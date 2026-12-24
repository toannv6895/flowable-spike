import { t as tr } from '../../i18n';
import { ReactNode, useEffect, useState } from 'react';
import {
  Button, Input, Segmented, Skeleton, Tag,
} from 'antd';
import {
  CheckCircleOutlined, CloseCircleOutlined, GlobalOutlined,
  KeyOutlined, LockOutlined, SaveOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { RefreshBtn, toastError, toastSuccess } from '../ui';
import { hubApi } from './api';
import {
  HubEnvironment, SsoMode,
  ssoError, subdomainError,
} from './rbacLogic';
import { groupLabel, hubApiPending } from './logic';
import { HubEmpty, HubError, MetaRow } from './shared';

// Hub → Môi trường: subdomain của tenant + cấu hình SSO.
// API thật /api/identity/admin/environments qua adapter hubApi.
// Cấu hình IdP đầy đủ vẫn ở màn Danh tính; đây là mức môi trường.

type CheckState = 'idle' | 'available' | 'taken';

export function EnvironmentPanel({ identity, canWrite }: {
  identity: Identity; canWrite: boolean;
}) {
  const [env, setEnv] = useState<HubEnvironment | null>(null);
  const [saved, setSaved] = useState<HubEnvironment | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [unavailable, setUnavailable] = useState(false);
  const [busy, setBusy] = useState(false);
  const [testing, setTesting] = useState(false);
  const [check, setCheck] = useState<CheckState>('idle');
  const [testOk, setTestOk] = useState<boolean | null>(null);
  const [nonce, setNonce] = useState(0);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    hubApi.getEnvironment(identity)
      .then((loaded) => {
        if (cancelled) return;
        setEnv(structuredClone(loaded));
        setSaved(structuredClone(loaded));
        setError(null); setLoading(false);
      })
      .catch((loadError) => {
        if (cancelled) return;
        setLoading(false);
        setError(hubApiPending(loadError)
          ? null : describeError(loadError));
        setUnavailable(hubApiPending(loadError));
      });
    return () => { cancelled = true; };
  }, [identity, nonce]);

  if (loading || !env) {
    return (
      <section className="hub-panel" aria-label={tr('hub.sectionEnvironment')}>
        <HubError error={error} />
        {loading && <Skeleton active paragraph={{ rows: 5 }} />}
        {!loading && unavailable && (
          <HubEmpty text={tr('common.unavailable')} />
        )}
      </section>
    );
  }

  const host = window.location.hostname;
  const domain = env.domain?.trim()
    || (/^[\d.]+$/.test(host) || host === 'localhost'
      ? 'example.com' : host.replace(/^[^.]+\./, ''));
  const subError = subdomainError(env.subdomain);
  const invalidSso = ssoError(env);
  const dirty = JSON.stringify(env) !== JSON.stringify(saved);
  const preview = `https://${env.subdomain.trim().toLowerCase()}.${domain}`;

  const patch = (part: Partial<HubEnvironment>) => {
    setEnv((prev) => (prev ? { ...prev, ...part } : prev));
    setTestOk(null);
  };
  const patchSso = (part: Partial<HubEnvironment['sso']>) =>
    patch({ sso: { ...env.sso, ...part } });

  const checkSubdomain = async () => {
    if (subError) return;
    try {
      const result = await hubApi.checkSubdomain(
        identity, env.subdomain.trim().toLowerCase());
      setCheck(result.available ? 'available' : 'taken');
    } catch (checkError) {
      toastError(describeError(checkError));
    }
  };

  const save = async () => {
    if (busy || subError || invalidSso || check === 'taken') return;
    setBusy(true);
    try {
      const next = await hubApi.putEnvironment(identity, env);
      setEnv(structuredClone(next));
      setSaved(structuredClone(next));
      toastSuccess(tr('hub.envSaved'));
    } catch (saveError) {
      toastError(describeError(saveError));
    } finally {
      setBusy(false);
    }
  };

  const testSso = async () => {
    if (testing || invalidSso) return;
    setTesting(true);
    try {
      const result = await hubApi.testEnvironmentSso(identity, env);
      setTestOk(result.ok);
    } catch {
      setTestOk(false);
    } finally {
      setTesting(false);
    }
  };

  const field = (label: string, control: ReactNode) => (
    <label className="hub-rbac-field">
      <span className="muted">{label}</span>
      {control}
    </label>
  );

  return (
    <section className="hub-panel" data-region="hub.environment"
      aria-label={tr('hub.sectionEnvironment')}>
      <div className="hub-filters">
        {env.displayName && <strong>{env.displayName}</strong>}
        <Tag color={env.enabled === false ? 'default' : 'green'}>
          {env.enabled === false
            ? tr('hub.envDisabled') : tr('hub.envEnabled')}
        </Tag>
        <Tag color={env.production ? 'red' : 'default'}>
          {env.production
            ? tr('hub.envProduction') : tr('hub.envNonProduction')}
        </Tag>
        {dirty && <Tag color="gold">{tr('hub.unsaved')}</Tag>}
        <span className="hub-env-actions">
          <RefreshBtn label={tr('hub.reload')}
            onClick={() => setNonce((n) => n + 1)} />
          {canWrite && (
            <Button type="primary" icon={<SaveOutlined aria-hidden />}
              loading={busy}
              disabled={!dirty || Boolean(subError) || invalidSso
                || check === 'taken'}
              onClick={() => { void save(); }}>
              {tr('common.save')}
            </Button>
          )}
        </span>
      </div>
      <HubError error={error} />

      <div className="hub-env-grid">
        <div className="hub-card hub-env-card">
          <h4>
            <GlobalOutlined aria-hidden /> {tr('hub.envSubdomain')}
          </h4>
          <div className="hub-env-fields">
            {field(
              tr('hub.envName'),
              <Input value={env.displayName ?? ''}
                disabled={!canWrite}
                aria-label={tr('hub.envName')}
                onChange={(event) => patch({
                  displayName: event.target.value,
                })} />,
            )}
          </div>
          <div className="hub-env-subdomain">
            <Input value={env.subdomain} disabled={!canWrite}
              aria-label={tr('hub.envSubdomain')}
              placeholder="cong-ty-abc"
              status={subError && env.subdomain ? 'error' : undefined}
              addonAfter={`.${domain}`}
              onChange={(event) => {
                patch({ subdomain: event.target.value });
                setCheck('idle');
              }} />
            <Button disabled={!canWrite || Boolean(subError)}
              onClick={() => { void checkSubdomain(); }}>
              {tr('hub.envCheck')}
            </Button>
          </div>
          {subError === 'invalid' && env.subdomain && (
            <p className="hub-error" role="alert">
              {tr('hub.envSubdomainInvalid')}
            </p>
          )}
          {subError === 'reserved' && (
            <p className="hub-error" role="alert">
              {tr('hub.envSubdomainReserved')}
            </p>
          )}
          {check === 'available' && (
            <p className="hub-env-ok" role="status">
              <CheckCircleOutlined aria-hidden />{' '}
              {tr('hub.envAvailable')}
            </p>
          )}
          {check === 'taken' && (
            <p className="hub-error" role="alert">
              <CloseCircleOutlined aria-hidden /> {tr('hub.envTaken')}
            </p>
          )}
          {!subError && (
            <p className="muted hub-env-preview">{preview}</p>
          )}
          <div className="hub-env-summary">
            <MetaRow label={tr('hub.envAddress')}>
              {preview.replace('https://', '')}
            </MetaRow>
            <MetaRow label={tr('hub.oauthStatus')}>
              {env.enabled === false
                ? tr('hub.envDisabled') : tr('hub.envEnabled')}
              {' · '}
              {env.production
                ? tr('hub.envProduction')
                : tr('hub.envNonProduction')}
            </MetaRow>
            <MetaRow label={tr('hub.envBaseDomain')}>
              {domain}
            </MetaRow>
            <MetaRow label={tr('hub.envSso')}>
              {env.sso.mode === 'off'
                ? tr('hub.envSsoOff')
                : env.sso.mode.toUpperCase()}
            </MetaRow>
            <MetaRow label={tr('hub.envConfigVersion')}>
              v{env.version}
            </MetaRow>
          </div>
          {((env.accessGroups?.length ?? 0) > 0
            || (env.adminGroups?.length ?? 0) > 0) && (
            <div className="hub-env-fields">
              {(env.accessGroups?.length ?? 0) > 0 && field(
                tr('hub.envAccessGroups'),
                <span className="hub-chips">
                  {env.accessGroups!.map((g) => (
                    <Tag key={g}>{groupLabel(g)}</Tag>
                  ))}
                </span>,
              )}
              {(env.adminGroups?.length ?? 0) > 0 && field(
                tr('hub.envAdminGroups'),
                <span className="hub-chips">
                  {env.adminGroups!.map((g) => (
                    <Tag key={g}>{groupLabel(g)}</Tag>
                  ))}
                </span>,
              )}
            </div>
          )}
        </div>

        <div className="hub-card hub-env-card">
          <h4>
            <KeyOutlined aria-hidden /> {tr('hub.envSso')}
          </h4>
          <Segmented value={env.sso.mode} disabled={!canWrite}
            aria-label={tr('hub.envSso')}
            onChange={(value) => patchSso({ mode: value as SsoMode })}
            options={[
              { value: 'off', label: tr('hub.envSsoOff') },
              { value: 'oidc', label: 'OIDC' },
              { value: 'saml', label: 'SAML' },
            ]} />
          {env.sso.mode !== 'off' && (
            <div className="hub-env-fields">
              {field(
                env.sso.mode === 'saml'
                  ? tr('hub.envMetadata') : tr('hub.envIssuer'),
                <Input value={env.sso.issuerUri ?? ''}
                  disabled={!canWrite}
                  aria-label={tr('hub.envIssuer')}
                  placeholder="https://…"
                  status={invalidSso
                    && !/^https:\/\//.test(env.sso.issuerUri ?? '')
                    ? 'error' : undefined}
                  onChange={(event) => patchSso({
                    issuerUri: event.target.value,
                  })} />,
              )}
              {env.sso.mode === 'oidc' && field(
                tr('hub.oauthClientId'),
                <Input value={env.sso.clientId ?? ''}
                  disabled={!canWrite}
                  aria-label={tr('hub.oauthClientId')}
                  onChange={(event) => patchSso({
                    clientId: event.target.value,
                  })} />,
              )}
              {env.sso.mode === 'oidc' && field(
                tr('hub.oauthSecretRef'),
                <>
                  <Input value={env.sso.clientSecretRef ?? ''}
                    disabled={!canWrite}
                    prefix={<LockOutlined aria-hidden />}
                    aria-label={tr('hub.oauthSecretRef')}
                    placeholder="secret://tenant/ten-bi-mat"
                    onChange={(event) => patchSso({
                      clientSecretRef: event.target.value,
                    })} />
                  <span className="muted hub-secret-ref-note">
                    {tr('hub.secretRefOnly')}
                  </span>
                </>,
              )}
              {env.sso.mode === 'oidc' && field(
                tr('hub.oauthScope'),
                <Input value={env.sso.scopes ?? ''}
                  disabled={!canWrite}
                  aria-label={tr('hub.oauthScope')}
                  placeholder="openid profile email"
                  onChange={(event) => patchSso({
                    scopes: event.target.value,
                  })} />,
              )}
              {field(
                tr('hub.envEmailDomains'),
                <Input value={env.sso.emailDomains ?? ''}
                  disabled={!canWrite}
                  aria-label={tr('hub.envEmailDomains')}
                  placeholder="vd: congty.vn"
                  onChange={(event) => patchSso({
                    emailDomains: event.target.value,
                  })} />,
              )}
              <div className="hub-env-test">
                <Button loading={testing} disabled={invalidSso}
                  onClick={() => { void testSso(); }}>
                  {tr('hub.envTest')}
                </Button>
                {testOk === true && (
                  <Tag color="green">
                    <CheckCircleOutlined aria-hidden />{' '}
                    {tr('hub.envTestOk')}
                  </Tag>
                )}
                {invalidSso && (
                  <span className="muted">
                    {tr('hub.envSsoIncomplete')}
                  </span>
                )}
                {testOk === false && (
                  <Tag color="red">
                    <CloseCircleOutlined aria-hidden />{' '}
                    {tr('hub.envTestFail')}
                  </Tag>
                )}
              </div>
            </div>
          )}
        </div>
      </div>
    </section>
  );
}
