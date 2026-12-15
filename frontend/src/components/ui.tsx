import type { ReactNode } from 'react';
import { Tooltip } from 'antd';
import {
  CodeOutlined, DragOutlined, MenuFoldOutlined, MenuUnfoldOutlined,
  QuestionCircleOutlined,
} from '@ant-design/icons';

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

export type CanvasZoom = 'fit' | 0.5 | 0.75 | 1 | 1.25;

/** Điều khiển canvas dùng chung form/page builder: thu gọn panel + zoom. */
export function BuilderCanvasControls({ leftCollapsed, rightCollapsed,
  onToggleLeft, onToggleRight, zoom, onZoom }: {
  leftCollapsed: boolean;
  rightCollapsed: boolean;
  onToggleLeft: () => void;
  onToggleRight: () => void;
  zoom: CanvasZoom;
  onZoom: (zoom: CanvasZoom) => void;
}) {
  return (
    <span className="builder-canvas-controls">
      <IconBtn label={leftCollapsed ? 'Mở panel trái' : 'Thu gọn panel trái'}
        active={leftCollapsed} onClick={onToggleLeft}>
        {leftCollapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
      </IconBtn>
      <IconBtn label={rightCollapsed ? 'Mở panel phải' : 'Thu gọn panel phải'}
        active={rightCollapsed} onClick={onToggleRight}>
        {rightCollapsed ? <MenuFoldOutlined /> : <MenuUnfoldOutlined />}
      </IconBtn>
      <label className="builder-zoom-label">
        Zoom
        <select aria-label="Zoom canvas" value={String(zoom)}
          onChange={(event) => onZoom(event.target.value === 'fit'
            ? 'fit' : Number(event.target.value) as CanvasZoom)}>
          <option value="fit">Fit</option>
          <option value="0.5">50%</option>
          <option value="0.75">75%</option>
          <option value="1">100%</option>
          <option value="1.25">125%</option>
        </select>
      </label>
    </span>
  );
}

/** Rail hẹp khi panel thu gọn: một icon để mở lại, canvas giãn ra. */
export function BuilderPanelRail({ label, onExpand }: {
  label: string;
  onExpand: () => void;
}) {
  return (
    <div className="builder-panel-rail">
      <IconBtn label={label} onClick={onExpand}><MenuUnfoldOutlined /></IconBtn>
    </div>
  );
}

/** Toggle Kéo-thả | JSON dạng segmented trên toolbar editor. */
export function BuilderModeToggle({ mode, onMode }: {
  mode: 'drag' | 'json';
  onMode: (mode: 'drag' | 'json') => void;
}) {
  return (
    <span className="builder-mode-toggle" role="group" aria-label="Chế độ sửa">
      <button type="button" aria-pressed={mode === 'drag'}
        className={mode === 'drag' ? 'active' : ''}
        onClick={() => onMode('drag')}>
        <DragOutlined aria-hidden /> Kéo-thả
      </button>
      <button type="button" aria-pressed={mode === 'json'}
        className={mode === 'json' ? 'active' : ''}
        onClick={() => onMode('json')}>
        <CodeOutlined aria-hidden /> JSON
      </button>
    </span>
  );
}
