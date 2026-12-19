import { t as tr } from '../../i18n';
import { ReactNode, useState } from 'react';
import { Input, Modal, Tag } from 'antd';
import {
  DeleteOutlined, LeftOutlined, PauseCircleOutlined,
  PlayCircleOutlined, ReloadOutlined, RightOutlined, StopOutlined,
} from '@ant-design/icons';
import { IconBtn } from '../ui';
import { pageCount, statusColor, statusLabel } from './logic';

// Mảnh UI dùng chung Hub: pager, tag trạng thái, confirm có reason.

export function StatusTag({ status }: { status?: string | null }) {
  return <Tag color={statusColor(status)}>{statusLabel(status)}</Tag>;
}

export function HubPager({ page, perPage, total, onPage }: {
  page: number; perPage: number; total: number;
  onPage: (page: number) => void;
}) {
  const pages = pageCount(total, perPage);
  if (total <= perPage) {
    return total > 0
      ? <div className="hub-pager"><span className="muted">{total}</span></div>
      : null;
  }
  return (
    <div className="hub-pager">
      <IconBtn label={tr('common.previousPage')} disabled={page <= 0}
        onClick={() => onPage(page - 1)}>
        <LeftOutlined aria-hidden />
      </IconBtn>
      <span>{page + 1}/{pages} · {total}</span>
      <IconBtn label={tr('common.trangSau')} disabled={page + 1 >= pages}
        onClick={() => onPage(page + 1)}>
        <RightOutlined aria-hidden />
      </IconBtn>
    </div>
  );
}

export function HubEmpty({ text }: { text: string }) {
  return <p className="muted hub-empty">{text}</p>;
}

export function HubError({ error }: { error: string | null }) {
  return error ? <p className="hub-error" role="alert">{error}</p> : null;
}

export function MetaRow({ label, children }: {
  label: string; children: ReactNode;
}) {
  return (
    <div className="hub-meta-row">
      <span className="muted">{label}</span>
      <span className="hub-meta-value">{children}</span>
    </div>
  );
}

/**
 * Confirm vận hành có ô reason tuỳ chọn. Reason đi vào audit detail
 * ở backend; huỷ thì không gọi gì.
 */
export function confirmWithReason(options: {
  title: string;
  danger?: boolean;
  okText?: string;
  extra?: ReactNode;
  onOk: (reason: string) => Promise<void> | void;
}): void {
  let reason = '';
  Modal.confirm({
    title: options.title,
    okText: options.okText ?? 'OK',
    cancelText: tr('common.cancela4b6'),
    okButtonProps: options.danger ? { danger: true } : undefined,
    content: (
      <div className="hub-confirm">
        {options.extra}
        <Input placeholder={tr('common.reason')} aria-label={tr('common.reason')}
          onChange={(event) => { reason = event.target.value; }} />
      </div>
    ),
    onOk: () => options.onOk(reason.trim()),
  });
}

export const ACTION_ICONS: Record<string, ReactNode> = {
  suspend: <PauseCircleOutlined aria-hidden />,
  activate: <PlayCircleOutlined aria-hidden />,
  terminate: <StopOutlined aria-hidden />,
  delete: <DeleteOutlined aria-hidden />,
  execute: <PlayCircleOutlined aria-hidden />,
  retry: <ReloadOutlined aria-hidden />,
};

export const ACTION_LABELS: Record<string, string> = {
  get suspend() { return tr('hub.actionSuspend'); },
  get activate() { return tr('hub.actionActivate'); },
  get terminate() { return tr('hub.actionTerminate'); },
  get delete() { return tr('hub.actionDelete'); },
  get execute() { return tr('hub.actionExecute'); },
  get retry() { return tr('hub.actionRetry'); },
  get reschedule() { return tr('hub.actionReschedule'); },
};

/** Input ngày-giờ gọn cho reschedule timer. */
export function DueDateInput({ onChange }: {
  onChange: (iso: string) => void;
}) {
  const [value, setValue] = useState('');
  return (
    <input type="datetime-local" className="hub-datetime" value={value}
      aria-label={tr('common.dueDate')}
      onChange={(event) => {
        setValue(event.target.value);
        const date = new Date(event.target.value);
        onChange(Number.isNaN(date.getTime()) ? '' : date.toISOString());
      }} />
  );
}
