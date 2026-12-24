import { t as tr } from '../../i18n';
import { useEffect, useState } from 'react';
import { Button, Input, Modal, Popconfirm, Skeleton, Tag } from 'antd';
import {
  DeleteOutlined, EditOutlined, PlusOutlined, SearchOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { IconBtn, RefreshBtn, toastError, toastSuccess } from '../ui';
import { HubSecretMeta, hubApi } from './api';
import { formatDateTime, hubApiPending } from './logic';
import { HubEmpty, HubError } from './shared';

// Bí mật tenant write-only (design §5.2): bảng chỉ metadata
// name|version|updatedBy|updatedAt; giá trị dạng password,
// autocomplete off, xoá khỏi state ngay sau submit kể cả lỗi,
// không bao giờ hiện lại. Kho chưa bật (503) là trạng thái gọn,
// không phải toast lỗi đỏ.

export function SecretsPanel({ identity, canWrite }: {
  identity: Identity; canWrite: boolean;
}) {
  const [items, setItems] = useState<HubSecretMeta[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [unavailable, setUnavailable] = useState(false);
  const [query, setQuery] = useState('');
  const [nonce, setNonce] = useState(0);
  const [editing, setEditing] = useState<
    { name: string; rotate: boolean } | null>(null);
  const [name, setName] = useState('');
  const [value, setValue] = useState('');
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    hubApi.listSecrets(identity)
      .then((loaded) => {
        if (!cancelled) {
          setItems(loaded); setError(null); setUnavailable(false);
          setLoading(false);
        }
      })
      .catch((loadError) => {
        if (cancelled) return;
        setItems([]); setLoading(false);
        if (hubApiPending(loadError)) {
          setUnavailable(true); setError(null);
        } else {
          setUnavailable(false); setError(describeError(loadError));
        }
      });
    return () => { cancelled = true; };
  }, [identity, nonce]);

  const rows = items.filter((item) => !query.trim()
    || item.name.toLowerCase().includes(query.trim().toLowerCase()));
  const reload = () => setNonce((n) => n + 1);
  const open = (secret?: HubSecretMeta) => {
    setEditing({ name: secret?.name ?? '', rotate: Boolean(secret) });
    setName(secret?.name ?? '');
    setValue('');
  };
  const close = () => { setEditing(null); setValue(''); };
  const save = async () => {
    if (!name.trim() || !value || busy) return;
    setBusy(true);
    try {
      await hubApi.putSecret(identity, name.trim(), value);
      toastSuccess(tr('hub.secretSaved'));
      close();
      reload();
    } catch (saveError) {
      toastError(describeError(saveError));
    } finally {
      // Write-only: xoá giá trị khỏi state mọi kết quả.
      setValue('');
      setBusy(false);
    }
  };
  const remove = async (secret: HubSecretMeta) => {
    try {
      await hubApi.deleteSecret(identity, secret.name);
      toastSuccess(tr('hub.secretDeleted'));
      reload();
    } catch (deleteError) {
      toastError(describeError(deleteError));
    }
  };

  return (
    <>
      <div className="hub-filters">
        <Input className="hub-search" value={query}
          disabled={unavailable}
          aria-label={tr('hub.secretSearch')}
          placeholder={tr('hub.secretSearch')}
          prefix={<SearchOutlined aria-hidden />}
          onChange={(event) => setQuery(event.target.value)} />
        {canWrite && (
          <Button type="primary" disabled={unavailable}
            title={unavailable
              ? tr('hub.secretUnavailableHint') : undefined}
            icon={<PlusOutlined aria-hidden />}
            onClick={() => open()}>
            {tr('hub.secretCreate')}
          </Button>
        )}
        {unavailable && !loading && (
          <span className="muted hub-count-note" role="status">
            {tr('hub.secretUnavailableHint')}
          </span>
        )}
        {!unavailable && !loading && items.length > 0 && (
          <span className="muted hub-count-note">
            {tr('hub.secretCount', [items.length])}
          </span>
        )}
        <RefreshBtn label={tr('hub.reload')} onClick={reload} />
      </div>
      <HubError error={error} />
      {loading ? (
        <Skeleton active paragraph={{ rows: 3 }} />
      ) : unavailable ? (
        <div className="hub-list hub-list-empty">
          <HubEmpty text={tr('hub.secretUnavailable')} />
        </div>
      ) : (
        <div className="hub-list">
          {rows.map((secret) => (
            <div key={secret.name} className="hub-row" style={{ flexWrap: 'wrap' }}>
              <div className="hub-row-main hub-row-static" style={{ flex: '1 1 150px' }}>
                <strong>{secret.name}</strong>
                <span className="muted">
                  {secret.updatedBy ?? '—'}
                </span>
              </div>
              <Tag>v{secret.version}</Tag>
              <span className="hub-row-meta muted">
                {formatDateTime(secret.updatedAt)}
              </span>
              {canWrite && (
                <span className="hub-row-actions">
                  <IconBtn label={tr('hub.secretRotate')}
                    onClick={() => open(secret)}>
                    <EditOutlined aria-hidden />
                  </IconBtn>
                  <Popconfirm
                    title={tr('hub.secretDeleteConsequence',
                      [secret.name])}
                    okText={tr('common.delete')}
                    cancelText={tr('common.cancel')}
                    okButtonProps={{ danger: true }}
                    onConfirm={() => { void remove(secret); }}>
                    <span>
                      <IconBtn label={tr('common.delete')} danger>
                        <DeleteOutlined aria-hidden />
                      </IconBtn>
                    </span>
                  </Popconfirm>
                </span>
              )}
            </div>
          ))}
          {rows.length === 0 && !error && (
            <HubEmpty text={tr('hub.secretEmpty')} />
          )}
        </div>
      )}
      <Modal open={editing != null} destroyOnHidden
        title={editing?.rotate
          ? tr('hub.secretRotate') : tr('hub.secretCreate')}
        okText={tr('common.save')} cancelText={tr('common.cancel')}
        confirmLoading={busy}
        okButtonProps={{ disabled: !name.trim() || !value }}
        onOk={() => { void save(); }} onCancel={close}>
        <div className="hub-confirm">
          <Input value={name} disabled={editing?.rotate}
            autoComplete="off"
            aria-label={tr('hub.secretName')}
            placeholder={tr('hub.secretName')}
            onChange={(event) => setName(event.target.value)} />
          <Input.Password value={value} autoComplete="off"
            aria-label={tr('hub.secretValue')}
            placeholder={tr('hub.secretValue')}
            onChange={(event) => setValue(event.target.value)} />
        </div>
      </Modal>
    </>
  );
}
