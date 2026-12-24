import { useCallback, useEffect, useRef, useState } from 'react';
import { Modal } from 'antd';
import { t as tr, useLocale } from '../../i18n';
import {
  recordActionLabel,
  recordActionsApi,
  type RecordActionDefinition,
  type RecordActionResult,
} from '../../api/recordActions';
import { ApiError, type Identity } from '../../api/types';
import {
  resolveLabel, type LocalizedText, type RecordBindingInput,
} from '../../formspike/schema';
import { Btn, TextField } from '../../ui';

/**
 * Nút hành động tối thiểu cho một bản ghi (core generic GĐ2-A):
 * nạp hành động published khả dụng cho loại đích, mỗi hành động
 * một nút secondary text-only (constitution: một pattern cho cùng
 * nhóm/cấp, không icon trang trí) kèm nút ghost "Chạy thử"
 * (dry-run không ghi). Lỗi hiện thông điệp đã sanitize, không mã
 * lỗi/UUID.
 *
 * Khi element khai inputs/confirm (recordBinding.inputs + confirm
 * của nút), ô nhập hiện ngay cạnh nút, validation (bắt buộc/min/
 * max/pattern) chặn trước khi gọi server và hộp xác nhận hiện
 * trước khi chạy thật (dry-run không hỏi).
 */
export interface RecordActionButtonsProps {
  identity: Identity;
  targetTypeKey: string;
  targetId: string;
  /** Chỉ hiện hành động này (field recordBinding.actionKey). */
  actionKey?: string;
  rowVersion?: number;
  input?: Record<string, unknown>;
  /** Đầu vào khai kèm element; giá trị nhập thắng input tĩnh. */
  inputs?: RecordBindingInput[];
  /** Hộp xác nhận trước khi chạy thật. */
  confirm?: { title?: LocalizedText; message?: LocalizedText };
  /** Nhãn nút theo element khi chỉ hiện một hành động. */
  label?: string;
  disabled?: boolean;
  onDone?: (result: RecordActionResult) => void;
}

export function RecordActionButtons({
  identity,
  targetTypeKey,
  targetId,
  actionKey,
  rowVersion,
  input,
  inputs,
  confirm,
  label,
  disabled,
  onDone,
}: RecordActionButtonsProps) {
  const locale = useLocale();
  const [actions, setActions] = useState<RecordActionDefinition[]>([]);
  const [running, setRunning] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [inputValues, setInputValues] = useState<Record<string, string>>({});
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

  // Không khai inputs ở element: lấy inputs của chính hành động
  // (vd receive_stock.qty) để luôn có form số lượng.
  const derivedInputs: RecordBindingInput[] = inputs?.length
    ? inputs
    : [...new Map(actions.flatMap((action) => action.inputs ?? [])
      .map((item) => [item.name, item])).values()]
      .map((item) => ({
        name: item.name,
        required: item.required,
        label: item.name === 'qty'
          ? { vi: 'Số lượng', en: 'Quantity' }
          : item.name === 'days'
            ? { vi: 'Số ngày', en: 'Days' } : item.name,
        validations: [{ type: 'min' as const, value: 0.000001,
          message: { vi: 'Phải lớn hơn 0', en: 'Must be positive' } }],
      }));

  /** Kiểm inputs khai kèm; trả payload hoặc null kèm lỗi đã hiện. */
  const collectInputs = useCallback((): Record<string, unknown> | null => {
    if (!derivedInputs.length) return { ...(input ?? {}) };
    const payload: Record<string, unknown> = { ...(input ?? {}) };
    for (const field of derivedInputs) {
      const raw = (inputValues[field.name] ?? '').trim();
      if (!raw) {
        if (field.required) {
          setError(tr('recordAction.inputRequired'));
          return null;
        }
        continue;
      }
      const numeric = (field.validations ?? []).some(
        (rule) => rule.type === 'min' || rule.type === 'max');
      const value: unknown = numeric && Number.isFinite(Number(raw))
        ? Number(raw) : raw;
      for (const rule of field.validations ?? []) {
        const message = resolveLabel(rule.message, locale)
          || tr('recordAction.inputRequired');
        if (rule.type === 'min' && typeof value === 'number'
          && rule.value != null && value < rule.value) {
          setError(message);
          return null;
        }
        if (rule.type === 'max' && typeof value === 'number'
          && rule.value != null && value > rule.value) {
          setError(message);
          return null;
        }
        if (rule.type === 'pattern' && rule.pattern) {
          let ok = true;
          try {
            ok = new RegExp(rule.pattern).test(raw);
          } catch {
            ok = false;
          }
          if (!ok) {
            setError(message);
            return null;
          }
        }
      }
      payload[field.name] = value;
    }
    return payload;
  }, [derivedInputs, input, inputValues, locale]);

  const run = useCallback(async (
    definition: RecordActionDefinition,
    dryRun: boolean,
  ) => {
    const payload = collectInputs();
    if (payload === null) return;
    const body = { targetId, expectedRowVersion: rowVersion, input: payload };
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
  }, [identity, targetId, rowVersion, collectInputs, onDone]);

  const start = useCallback((
    definition: RecordActionDefinition,
    dryRun: boolean,
  ) => {
    if (!dryRun && confirm) {
      // Validation inputs chạy trước hộp xác nhận: thiếu/sai thì
      // báo lỗi ngay, không mở hộp rồi mới chặn.
      if (collectInputs() === null) return;
      Modal.confirm({
        title: resolveLabel(confirm.title, locale)
          || tr('common.confirm'),
        content: resolveLabel(confirm.message, locale) || undefined,
        okText: tr('form.oK'),
        cancelText: tr('common.cancel'),
        onOk: () => run(definition, false),
      });
      return;
    }
    void run(definition, dryRun);
  }, [confirm, collectInputs, locale, run]);

  if (actions.length === 0) return null;

  return (
    <div>
      {derivedInputs.map((field) => {
        const numeric = (field.validations ?? []).some(
          (rule) => rule.type === 'min' || rule.type === 'max');
        const fieldLabel = resolveLabel(field.label, locale) || field.name;
        return (
          <div key={field.name} style={{ maxWidth: 280, marginBottom: 8 }}>
            <TextField label={fieldLabel} aria-label={fieldLabel}
              type={numeric ? 'number' : 'text'}
              required={field.required}
              value={inputValues[field.name] ?? ''}
              disabled={disabled || running !== null}
              onChange={(e) => setInputValues((prev) => ({
                ...prev, [field.name]: e.target.value,
              }))} />
          </div>
        );
      })}
      {actions.map((definition) => (
        <span key={definition.actionKey}>
          <Btn
            variant="secondary"
            loading={running === definition.actionKey}
            disabled={disabled || running !== null}
            onClick={() => start(definition, false)}
          >
            {label && actions.length === 1
              ? label : recordActionLabel(definition, locale)}
          </Btn>
          <Btn
            variant="ghost"
            loading={running === definition.actionKey + ':dry'}
            disabled={disabled || running !== null}
            onClick={() => start(definition, true)}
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
