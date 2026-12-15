import type { ReactNode } from 'react';
import { Tooltip } from 'antd';
import { QuestionCircleOutlined } from '@ant-design/icons';

/** Icon button gọn: tooltip + aria-label thay chữ dài trên toolbar. */
export function IconBtn({ label, active, danger, disabled, onClick, children }: {
  label: string;
  active?: boolean;
  danger?: boolean;
  disabled?: boolean;
  onClick?: () => void;
  children: ReactNode;
}) {
  return (
    <Tooltip title={label}>
      <button type="button" aria-label={label} title={label} disabled={disabled}
        aria-pressed={active === undefined ? undefined : active}
        className={`icon-btn${active ? ' active' : ''}${danger ? ' danger' : ''}`}
        onClick={onClick}>
        {children}
      </button>
    </Tooltip>
  );
}

/** Hint dài nằm trong tooltip icon ? thay đoạn text giải thích. */
export function Hint({ text }: { text: string }) {
  return (
    <Tooltip title={text}>
      <span className="hint-icon" role="img" aria-label={text} title={text}>
        <QuestionCircleOutlined />
      </span>
    </Tooltip>
  );
}
