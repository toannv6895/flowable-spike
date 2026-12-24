import { t as tr } from '../../i18n';
import { useEffect, useState } from 'react';
import { Button, Input, Popconfirm, Select, Tag } from 'antd';
import {
  CheckCircleOutlined, SwapOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { sanitizeApiErrorMessage } from '../../api/errorSanitize';
import { describeError } from '../../formspike/api';
import { toastError, toastSuccess } from '../ui';
import {
  HubDefinition, HubInstanceDetail, HubMigrationValidate, hubApi,
} from './api';
import { migrationTargets } from './logic';

// Chuyển phiên bản phiên chạy (Hồ sơ/quy trình): chọn phiên bản
// đích cùng key từ bản triển khai, kiểm tra khô (validate) rồi
// mới chuyển; backend tự kiểm tra lại khi chuyển. Lỗi kiểm tra
// hiện câu đã sanitize, không mã/UUID thô.

export function MigrationPanel({ identity, detail, onMigrated }: {
  identity: Identity;
  detail: HubInstanceDetail;
  onMigrated: () => void;
}) {
  const [targets, setTargets] = useState<HubDefinition[]>([]);
  const [targetId, setTargetId] = useState<string | undefined>();
  const [result, setResult] = useState<HubMigrationValidate | null>(null);
  const [busy, setBusy] = useState(false);
  const [reason, setReason] = useState('');

  useEffect(() => {
    let cancelled = false;
    setResult(null);
    setReason('');
    setTargetId(undefined);
    hubApi.listDeployments(identity, { perPage: 100 })
      .then((page) => {
        if (!cancelled) {
          setTargets(migrationTargets(page.items, detail));
        }
      })
      .catch(() => { if (!cancelled) setTargets([]); });
    return () => { cancelled = true; };
  }, [identity, detail.id, detail.type, detail.definitionId,
    detail.definitionKey]);

  if (detail.type === 'task') return null;

  const validate = async () => {
    if (!targetId || busy) return;
    setBusy(true);
    try {
      setResult(await hubApi.migrationValidate(
        identity, detail.type, detail.id, targetId));
    } catch (validateError) {
      setResult(null);
      toastError(describeError(validateError));
    } finally {
      setBusy(false);
    }
  };

  const migrate = async () => {
    if (!targetId || result?.valid !== true || !reason.trim() || busy) {
      return;
    }
    setBusy(true);
    try {
      await hubApi.migrationMigrate(
        identity, detail.type, detail.id, targetId, reason.trim());
      toastSuccess(tr('hub.migrationDone'));
      setResult(null);
      setReason('');
      onMigrated();
    } catch (migrateError) {
      toastError(describeError(migrateError));
    } finally {
      setBusy(false);
    }
  };

  return (
    <>
      <h4>{tr('hub.migration')}</h4>
      {targets.length === 0 ? (
        <p className="muted">{tr('hub.migrationNoTarget')}</p>
      ) : (
        <>
          <div className="hub-filters">
            <Select value={targetId} style={{ flex: '1 1 160px', minWidth: 0 }}
              aria-label={tr('hub.migrationTarget')}
              placeholder={tr('hub.migrationTarget')}
              options={targets.map((target) => ({
                value: target.id,
                label: `${target.name ?? target.key} v${target.version}`,
              }))}
              onChange={(value) => {
                setTargetId(value); setResult(null);
              }} />
            <Button icon={<CheckCircleOutlined aria-hidden />}
              loading={busy} disabled={!targetId || busy}
              onClick={() => { void validate(); }}>
              {tr('hub.migrationValidate')}
            </Button>
            <Input value={reason} style={{ flex: '1 1 140px', minWidth: 0 }}
              aria-label={tr('hub.migrationReason')}
              placeholder={tr('hub.migrationReason')}
              onChange={(event) => setReason(event.target.value)} />
            <Popconfirm title={tr('hub.migrationConfirm')}
              okText={tr('hub.migrationRun')}
              cancelText={tr('common.cancel')}
              disabled={!targetId || busy || result?.valid !== true
                || !reason.trim()}
              onConfirm={() => { void migrate(); }}>
              <span>
                <Button type="primary"
                  icon={<SwapOutlined aria-hidden />}
                  loading={busy}
                  disabled={!targetId || busy || result?.valid !== true
                    || !reason.trim()}>
                  {tr('hub.migrationRun')}
                </Button>
              </span>
            </Popconfirm>
          </div>
          {result && (
            <div>
              <Tag color={result.valid ? 'green' : 'red'}>
                {result.valid
                  ? tr('hub.migrationValid')
                  : tr('hub.migrationInvalid')}
              </Tag>
              {(result.errors ?? []).map((item, index) => (
                <p key={index} className="hub-error">
                  {sanitizeApiErrorMessage(item.message)}
                </p>
              ))}
            </div>
          )}
        </>
      )}
    </>
  );
}
