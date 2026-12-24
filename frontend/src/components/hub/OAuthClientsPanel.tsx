import { t as tr } from '../../i18n';
import { useEffect, useState } from 'react';
import {
  AutoComplete, Button, Checkbox, Input, Modal, Popconfirm,
  Select, Skeleton, Tag,
} from 'antd';
import {
  DeleteOutlined, EditOutlined, LockOutlined, PauseCircleOutlined,
  PlayCircleOutlined, PlusOutlined, SearchOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import {
  RefreshBtn, toastError, toastSuccess, toastWarning,
} from '../ui';
import { HubOAuthClient, HubOAuthClientDraft, hubApi } from './api';
import { formatDateTime, hubApiPending } from './logic';
import { HubEmpty, HubError, MetaRow } from './shared';

// OAuth client registry (design §3.3/§5.2): bảng key|displayName|
// token host|status|version|updatedAt, không clientId đầy đủ ở
// bảng, KHÔNG ô nhập client secret value — secret nằm ở panel
// Bí mật, ở đây chỉ chọn/nhập secretRef. 409 version: báo tải lại
// + refresh, không ghi đè lặng. Disable riêng có confirm; delete
// chỉ hiện khi DISABLED.

const MODES = ['NONE', 'ON_BEHALF_OF', 'TOKEN_EXCHANGE'];
const AUTH_METHODS = ['CLIENT_SECRET_POST', 'CLIENT_SECRET_BASIC'];

function tokenHost(tokenUrl?: string | null): string {
  if (!tokenUrl) return '—';
  try {
    return new URL(tokenUrl).host;
  } catch {
    return '—';
  }
}

interface FormState {
  clientKey: string;
  displayName: string;
  tokenUrl: string;
  tokenExchangeUrl: string;
  clientId: string;
  clientSecretRef: string;
  authMethod: string;
  scope: string;
  audience: string;
  modes: string[];
  status: string;
  revocationUrl: string;
  version?: number;
  editing: boolean;
}

const EMPTY_FORM: FormState = {
  clientKey: '', displayName: '', tokenUrl: '',
  tokenExchangeUrl: '', clientId: '', clientSecretRef: '',
  authMethod: 'CLIENT_SECRET_POST', scope: '', audience: '',
  modes: ['NONE'], status: 'ACTIVE', revocationUrl: '',
  editing: false,
};

function draftOf(form: FormState): HubOAuthClientDraft {
  return {
    displayName: form.displayName.trim() || undefined,
    tokenUrl: form.tokenUrl.trim(),
    tokenExchangeUrl: form.tokenExchangeUrl.trim() || undefined,
    clientId: form.clientId.trim(),
    clientSecretRef: form.clientSecretRef.trim(),
    authMethod: form.authMethod,
    scope: form.scope.trim() || undefined,
    audience: form.audience.trim() || undefined,
    allowedPropagationModes: form.modes,
    status: form.status,
    revocationUrl: form.revocationUrl.trim() || undefined,
    expectedVersion: form.editing ? form.version : undefined,
  };
}

function modeLabel(mode: string): string {
  if (mode === 'ON_BEHALF_OF') return tr('hub.oauthModeObo');
  if (mode === 'TOKEN_EXCHANGE') return tr('hub.oauthModeExchange');
  return tr('hub.oauthModeNone');
}
function authLabel(method?: string | null): string {
  return method === 'CLIENT_SECRET_BASIC'
    ? tr('hub.oauthAuthBasic') : tr('hub.oauthAuthPost');
}
/** Tham chiếu bí mật hiện dạng tên bí mật, không như giá trị. */
function secretRefName(ref?: string | null): string {
  if (!ref) return '—';
  const name = ref.replace(/^secret:\/\/[^/]+\//, '');
  return tr('hub.secretRefName', [name]);
}

export function OAuthClientsPanel({ identity, canWrite }: {
  identity: Identity; canWrite: boolean;
}) {
  const [items, setItems] = useState<HubOAuthClient[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [pending, setPending] = useState(false);
  const [query, setQuery] = useState('');
  const [nonce, setNonce] = useState(0);
  const [form, setForm] = useState<FormState | null>(null);
  const [fieldError, setFieldError] = useState<string | null>(null);
  const [secretRefs, setSecretRefs] = useState<string[]>([]);
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(true);
  const [selectedKey, setSelectedKey] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    hubApi.listOAuthClients(identity)
      .then((loaded) => {
        if (!cancelled) {
          setItems(loaded); setError(null); setPending(false);
          setLoading(false);
        }
      })
      .catch((loadError) => {
        if (cancelled) return;
        setItems([]); setLoading(false);
        if (hubApiPending(loadError)) {
          setPending(true); setError(null);
        } else {
          setPending(false); setError(describeError(loadError));
        }
      });
    // Dropdown secretRef từ bí mật tenant; không đọc được thì
    // vẫn nhập tay ref operator được.
    hubApi.listSecrets(identity)
      .then((secrets) => {
        if (!cancelled) {
          setSecretRefs(secrets.map(
            (secret) => `secret://tenant/${secret.name}`));
        }
      })
      .catch(() => { if (!cancelled) setSecretRefs([]); });
    return () => { cancelled = true; };
  }, [identity, nonce]);

  const reload = () => setNonce((n) => n + 1);
  const rows = items.filter((item) => !query.trim()
    || `${item.clientKey} ${item.displayName ?? ''}`
      .toLowerCase().includes(query.trim().toLowerCase()));
  const selected = rows.find((c) => c.clientKey === selectedKey)
    ?? rows[0] ?? null;
  const set = (patch: Partial<FormState>) =>
    setForm((current) => current && { ...current, ...patch });

  const openCreate = () => { setForm({ ...EMPTY_FORM }); setFieldError(null); };
  const openEdit = (client: HubOAuthClient) => {
    setFieldError(null);
    setForm({
      clientKey: client.clientKey,
      displayName: client.displayName ?? '',
      tokenUrl: client.tokenUrl ?? '',
      tokenExchangeUrl: client.tokenExchangeUrl ?? '',
      clientId: client.clientId ?? '',
      clientSecretRef: client.clientSecretRef ?? '',
      authMethod: client.authMethod ?? 'CLIENT_SECRET_POST',
      scope: client.scope ?? '',
      audience: client.audience ?? '',
      modes: client.allowedPropagationModes?.length
        ? client.allowedPropagationModes : ['NONE'],
      status: client.status ?? 'ACTIVE',
      revocationUrl: client.revocationUrl ?? '',
      version: client.version,
      editing: true,
    });
  };

  const handleConflict = (actionError: unknown): boolean => {
    if ((actionError as { status?: unknown })?.status !== 409) {
      return false;
    }
    toastWarning(tr('hub.oauthConflictReload'));
    setForm(null);
    reload();
    return true;
  };

  const save = async () => {
    if (!form || busy) return;
    if (!/^https:\/\//i.test(form.tokenUrl.trim())) {
      setFieldError(tr('hub.oauthTokenUrlInvalid'));
      return;
    }
    setFieldError(null);
    setBusy(true);
    try {
      await hubApi.putOAuthClient(
        identity, form.clientKey.trim(), draftOf(form));
      toastSuccess(tr('hub.oauthSaved'));
      setForm(null);
      reload();
    } catch (saveError) {
      if (!handleConflict(saveError)) {
        toastError(describeError(saveError));
      }
    } finally {
      setBusy(false);
    }
  };

  const setStatus = async (client: HubOAuthClient, status: string) => {
    try {
      await hubApi.putOAuthClient(identity, client.clientKey, {
        displayName: client.displayName ?? undefined,
        tokenUrl: client.tokenUrl,
        tokenExchangeUrl: client.tokenExchangeUrl ?? undefined,
        clientId: client.clientId,
        clientSecretRef: client.clientSecretRef,
        authMethod: client.authMethod,
        scope: client.scope ?? undefined,
        audience: client.audience ?? undefined,
        allowedPropagationModes:
          client.allowedPropagationModes ?? ['NONE'],
        status,
        revocationUrl: client.revocationUrl ?? undefined,
        expectedVersion: client.version,
      });
      toastSuccess(tr('hub.oauthSaved'));
      reload();
    } catch (actionError) {
      if (!handleConflict(actionError)) {
        toastError(describeError(actionError));
      }
    }
  };

  const remove = async (client: HubOAuthClient) => {
    try {
      await hubApi.deleteOAuthClient(identity, client.clientKey);
      toastSuccess(tr('hub.oauthDeleted'));
      reload();
    } catch (deleteError) {
      if (!handleConflict(deleteError)) {
        toastError(describeError(deleteError));
      }
    }
  };

  const formValid = Boolean(form
    && form.clientKey.trim() && form.tokenUrl.trim()
    && form.clientId.trim() && form.clientSecretRef.trim()
    && form.modes.length > 0);

  return (
    <>
      <div className="hub-filters">
        <Input className="hub-search" value={query}
          aria-label={tr('hub.oauthSearch')}
          placeholder={tr('hub.oauthSearch')}
          prefix={<SearchOutlined aria-hidden />}
          onChange={(event) => setQuery(event.target.value)} />
        {canWrite && (
          <Button type="primary" disabled={pending}
            icon={<PlusOutlined aria-hidden />} onClick={openCreate}>
            {tr('hub.oauthCreate')}
          </Button>
        )}
        {!loading && items.length > 0 && (
          <span className="muted hub-count-note">
            {tr('hub.oauthCount', [items.length,
              items.filter((c) => c.status === 'ACTIVE').length])}
          </span>
        )}
        <RefreshBtn label={tr('hub.reload')} onClick={reload} />
      </div>
      <HubError error={error} />
      {loading ? (
        <Skeleton active paragraph={{ rows: 3 }} />
      ) : (
      <div className="hub-oauth-split">
      <div className="hub-list">
        {rows.map((client) => (
          <div key={client.clientKey}
            className={`hub-row${selected?.clientKey === client.clientKey
              ? ' selected' : ''}`} style={{ flexWrap: 'wrap' }}>
            <button type="button" className="hub-row-main"
              style={{ flex: '1 1 150px' }}
              aria-pressed={selected?.clientKey === client.clientKey}
              onClick={() => setSelectedKey(client.clientKey)}>
              <strong>{client.displayName || client.clientKey}</strong>
              <span className="muted">
                {[client.displayName ? client.clientKey : null,
                  tokenHost(client.tokenUrl)]
                  .filter(Boolean).join(' · ')}
              </span>
            </button>
            <Tag color={client.status === 'ACTIVE' ? 'green' : 'default'}>
              {client.status === 'ACTIVE'
                ? tr('hub.oauthActive') : tr('hub.oauthDisabled')}
            </Tag>
            <span className="hub-row-meta muted">
              v{client.version} · {formatDateTime(client.updatedAt)}
            </span>
          </div>
        ))}
        {rows.length === 0 && !error && (
          <HubEmpty text={pending
            ? tr('hub.apiPending') : tr('hub.oauthEmpty')} />
        )}
        {rows.length > 0 && (
          <p className="muted hub-list-foot">
            {tr('hub.oauthPickDetail')}
          </p>
        )}
      </div>
      {selected && (
        <aside className="hub-detail-panel hub-oauth-detail"
          aria-label={selected.displayName || selected.clientKey}>
          <div className="hub-detail-head">
            <strong>{selected.displayName || selected.clientKey}</strong>
            <Tag color={selected.status === 'ACTIVE'
              ? 'green' : 'default'}>
              {selected.status === 'ACTIVE'
                ? tr('hub.oauthActive') : tr('hub.oauthDisabled')}
            </Tag>
          </div>
          <MetaRow label={tr('hub.oauthKey')}>
            {selected.clientKey}
          </MetaRow>
          <MetaRow label={tr('hub.oauthTokenHost')}>
            {tokenHost(selected.tokenUrl)}
          </MetaRow>
          <MetaRow label={tr('hub.oauthClientId')}>
            {selected.clientId}
          </MetaRow>
          <MetaRow label={tr('hub.oauthSecretRef')}>
            <span className="hub-secret-ref">
              <LockOutlined aria-hidden />{' '}
              {secretRefName(selected.clientSecretRef)}
            </span>
            <span className="muted hub-secret-ref-note">
              {tr('hub.secretRefOnly')}
            </span>
          </MetaRow>
          <MetaRow label={tr('hub.oauthScope')}>
            {selected.scope || '—'}
          </MetaRow>
          <MetaRow label={tr('hub.oauthModes')}>
            {(selected.allowedPropagationModes?.length
              ? selected.allowedPropagationModes : ['NONE'])
              .map(modeLabel).join(' · ')}
          </MetaRow>
          <MetaRow label={tr('hub.oauthAuthMethod')}>
            {authLabel(selected.authMethod)}
          </MetaRow>
          <MetaRow label={tr('hub.oauthUpdated')}>
            v{selected.version} · {formatDateTime(selected.updatedAt)}
            {selected.updatedBy ? ` · ${selected.updatedBy}` : ''}
          </MetaRow>
          {canWrite && (
            <div className="hub-detail-actions">
              <Button size="small" icon={<EditOutlined aria-hidden />}
                onClick={() => openEdit(selected)}>
                {tr('common.edit')}
              </Button>
              {selected.status === 'ACTIVE' ? (
                <Popconfirm title={tr('hub.oauthDisableConfirm')}
                  okText={tr('hub.oauthDisable')}
                  cancelText={tr('common.cancel')}
                  onConfirm={() => {
                    void setStatus(selected, 'DISABLED');
                  }}>
                  <Button size="small"
                    icon={<PauseCircleOutlined aria-hidden />}>
                    {tr('hub.oauthDisable')}
                  </Button>
                </Popconfirm>
              ) : (
                <>
                  <Button size="small" type="primary"
                    icon={<PlayCircleOutlined aria-hidden />}
                    onClick={() => {
                      void setStatus(selected, 'ACTIVE');
                    }}>
                    {tr('hub.oauthEnable')}
                  </Button>
                  <Popconfirm title={tr('hub.oauthDeleteConfirm')}
                    okText={tr('common.delete')}
                    cancelText={tr('common.cancel')}
                    okButtonProps={{ danger: true }}
                    onConfirm={() => { void remove(selected); }}>
                    <Button size="small" danger
                      icon={<DeleteOutlined aria-hidden />}>
                      {tr('common.delete')}
                    </Button>
                  </Popconfirm>
                </>
              )}
            </div>
          )}
        </aside>
      )}
      </div>
      )}
      <Modal open={form != null} destroyOnHidden
        title={form?.editing
          ? tr('hub.oauthEdit') : tr('hub.oauthCreate')}
        okText={tr('common.save')} cancelText={tr('common.cancel')}
        confirmLoading={busy}
        okButtonProps={{ disabled: !formValid }}
        onOk={() => { void save(); }}
        onCancel={() => setForm(null)}>
        {form && (
          <div className="hub-confirm">
            <Input value={form.clientKey} disabled={form.editing}
              autoComplete="off" aria-label={tr('hub.oauthKey')}
              placeholder={tr('hub.oauthKey')}
              onChange={(event) => set({ clientKey: event.target.value })} />
            <Input value={form.displayName} autoComplete="off"
              aria-label={tr('hub.oauthDisplayName')}
              placeholder={tr('hub.oauthDisplayName')}
              onChange={(event) => set({ displayName: event.target.value })} />
            <Input value={form.tokenUrl} autoComplete="off"
              aria-label={tr('hub.oauthTokenUrl')}
              placeholder={tr('hub.oauthTokenUrl')}
              status={fieldError ? 'error' : undefined}
              onChange={(event) => set({ tokenUrl: event.target.value })} />
            {fieldError && <p className="hub-error">{fieldError}</p>}
            <Input value={form.tokenExchangeUrl} autoComplete="off"
              aria-label={tr('hub.oauthTokenExchangeUrl')}
              placeholder={tr('hub.oauthTokenExchangeUrl')}
              onChange={(event) => set({ tokenExchangeUrl: event.target.value })} />
            <Input value={form.revocationUrl} autoComplete="off"
              aria-label={tr('hub.oauthRevocationUrl')}
              placeholder={tr('hub.oauthRevocationUrl')}
              onChange={(event) => set({ revocationUrl: event.target.value })} />
            <Input value={form.clientId} autoComplete="off"
              aria-label={tr('hub.oauthClientId')}
              placeholder={tr('hub.oauthClientId')}
              onChange={(event) => set({ clientId: event.target.value })} />
            <AutoComplete value={form.clientSecretRef}
              aria-label={tr('hub.oauthSecretRef')}
              placeholder={tr('hub.oauthSecretRef')}
              options={secretRefs.map((value) => ({ value }))}
              onChange={(value) => set({ clientSecretRef: value })} />
            <span className="muted">{tr('hub.oauthSecretRefHint')}</span>
            <Select value={form.authMethod}
              aria-label={tr('hub.oauthAuthMethod')}
              options={AUTH_METHODS.map((value) => ({
                value, label: authLabel(value),
              }))}
              onChange={(value) => set({ authMethod: value })} />
            <Input value={form.scope} autoComplete="off"
              aria-label={tr('hub.oauthScope')}
              placeholder={tr('hub.oauthScope')}
              onChange={(event) => set({ scope: event.target.value })} />
            <Input value={form.audience} autoComplete="off"
              aria-label={tr('hub.oauthAudience')}
              placeholder={tr('hub.oauthAudience')}
              onChange={(event) => set({ audience: event.target.value })} />
            <span className="muted">{tr('hub.oauthModes')}</span>
            <Checkbox.Group value={form.modes}
              options={MODES.map((value) => ({ value, label: modeLabel(value) }))}
              onChange={(values) => set({ modes: values as string[] })} />
            <Select value={form.status}
              aria-label={tr('hub.oauthStatus')}
              options={[
                { value: 'ACTIVE', label: tr('hub.oauthActive') },
                { value: 'DISABLED', label: tr('hub.oauthDisabled') },
              ]}
              onChange={(value) => set({ status: value })} />
          </div>
        )}
      </Modal>
    </>
  );
}
