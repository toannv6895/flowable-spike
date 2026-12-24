import { useCallback, useEffect, useRef, useState } from 'react';
import { t as tr, useLocale } from '../../i18n';
import {
  recordActionLabel,
  recordActionsApi,
  type RecordActionDefinition,
  type RecordActionResult,
} from '../../api/recordActions';
import { ApiError, type Identity } from '../../api/types';
import { Btn } from '../../ui';

/**
 * Nút hành động tối thiểu cho một bản ghi (core generic GĐ2-A):
 * nạp hành động published khả dụng cho loại đích, mỗi hành động
 * một nút secondary text-only (constitution: một pattern cho cùng
 * nhóm/cấp, không icon trang trí) kèm nút ghost "Chạy thử"
 * (dry-run không ghi). Chưa có màn hình bản ghi để gắn — component
 * sẵn sàng mount khi builder/màn hình bản ghi tới (GĐ6); lỗi hiện
 * thông điệp đã sanitize, không mã lỗi/UUID.
 */
export interface RecordActionButtonsProps {
  identity: Identity;
  targetTypeKey: string;
  targetId: string;
  /** Chỉ hiện hành động này (field recordBinding.actionKey). */
  actionKey?: string;
  rowVersion?: number;
  input?: Record<string, unknown>;
  onDone?: (result: RecordActionResult) => void;
}

export function RecordActionButtons({
  identity,
  targetTypeKey,
  targetId,
  actionKey,
  rowVersion,
  input,
  onDone,
}: RecordActionButtonsProps) {
  const locale = useLocale();
  const [actions, setActions] = useState<RecordActionDefinition[]>([]);
  const [running, setRunning] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  // Khoá idempotency theo ý định bấm: bấm lại sau lỗi mạng dùng
  // lại khoá của lần bấm đó, thành công thì sinh khoá mới.
  const keys = useRef(new Map<string, string>());

  useEffect(() => {
    let cancelled = false;
    recordActionsApi.available(identity, targetTypeKey)
      .then((list) => {
        if (!cancelled) {
          setActions(actionKey
            ? list.filter((item) => item.actionKey === actionKey)
            : list);
        }
      })
      .catch(() => {
        if (!cancelled) setActions([]);
      });
    return () => {
      cancelled = true;
    };
  }, [identity, targetTypeKey, actionKey]);

  const run = useCallback(async (
    definition: RecordActionDefinition,
    dryRun: boolean,
  ) => {
    const body = { targetId, expectedRowVersion: rowVersion, input };
    setRunning(definition.actionKey + (dryRun ? ':dry' : ''));
    setNotice(null);
    setError(null);
    try {
      const result = dryRun
        ? await recordActionsApi.dryRun(identity, definition.actionKey, body)
        : await recordActionsApi.execute(
          identity,
          definition.actionKey,
          body,
          keys.current.get(definition.actionKey)
            ?? (() => {
              const key = crypto.randomUUID();
              keys.current.set(definition.actionKey, key);
              return key;
            })(),
        );
      if (!dryRun) keys.current.delete(definition.actionKey);
      setNotice(tr(dryRun ? 'recordAction.dryRunDone' : 'recordAction.done'));
      onDone?.(result);
    } catch (e) {
      setError(e instanceof ApiError
        ? e.message
        : tr('recordAction.failed'));
    } finally {
      setRunning(null);
    }
  }, [identity, targetId, rowVersion, input, onDone]);

  if (actions.length === 0) return null;

  return (
    <div>
      {actions.map((definition) => (
        <span key={definition.actionKey}>
          <Btn
            variant="secondary"
            loading={running === definition.actionKey}
            disabled={running !== null}
            onClick={() => void run(definition, false)}
          >
            {recordActionLabel(definition, locale)}
          </Btn>
          <Btn
            variant="ghost"
            loading={running === definition.actionKey + ':dry'}
            disabled={running !== null}
            onClick={() => void run(definition, true)}
          >
            {tr('recordAction.dryRun')}
          </Btn>
        </span>
      ))}
      {notice && <div role="status">{notice}</div>}
      {error && <div role="alert">{error}</div>}
    </div>
  );
}
