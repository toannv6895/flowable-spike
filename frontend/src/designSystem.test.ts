// @ts-expect-error @types/node chưa cài; vitest chạy bằng Node thật.
import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import {
  DS_ANTD_THEME, DS_CONTROL_HEIGHT, DS_CONTROL_HEIGHT_SM, DS_DANGER,
  DS_PRIMARY, DS_RADIUS,
} from './designSystem';
import { friendlyErrorText } from './components/errorText';

// Regression vĩnh viễn §13 wave1b ds-1/ds-2 (major) + ds-3..ds-8:
// khóa token/selector ở tầng chung để ba hệ button/focus một phần
// không quay lại. Đọc source như các regression test wave1 khác.
const styles = readFileSync(new URL('./styles.css', import.meta.url), 'utf8');
const layer = styles.slice(styles.indexOf('§13 design system chung'));
const read = (rel: string) =>
  readFileSync(new URL(rel, import.meta.url), 'utf8');

function contrast(fg: string, bg: string): number {
  const lum = (hex: string) => {
    const channels = [1, 3, 5].map(
      (i) => parseInt(hex.slice(i, i + 2), 16) / 255)
      .map((c) => (c <= 0.03928 ? c / 12.92
        : ((c + 0.055) / 1.055) ** 2.4));
    return 0.2126 * channels[0] + 0.7152 * channels[1]
      + 0.0722 * channels[2];
  };
  const [a, b] = [lum(fg), lum(bg)];
  return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
}

describe('§13 ds-1 một hệ button/token chung', () => {
  it('token antd khớp token CSS: primary/height/radius/danger', () => {
    expect(DS_PRIMARY).toBe('#0e7490');
    expect(DS_ANTD_THEME.token.colorPrimary).toBe(DS_PRIMARY);
    expect(DS_ANTD_THEME.token.controlHeight).toBe(DS_CONTROL_HEIGHT);
    expect(DS_ANTD_THEME.token.controlHeightSM)
      .toBe(DS_CONTROL_HEIGHT_SM);
    expect(DS_ANTD_THEME.token.borderRadius).toBe(DS_RADIUS);
    expect(DS_ANTD_THEME.token.colorError).toBe(DS_DANGER);
    expect(layer).toContain('--ds-primary:#0e7490');
    expect(layer).toContain('--ds-control-h:32px');
    expect(layer).toContain('--ds-control-h-sm:28px');
    expect(layer).toContain('--ds-radius:6px');
  });

  it('.btn và .ui-btn cùng variant primary/secondary/ghost/danger/link', () => {
    expect(layer).toContain('.btn,.ui-btn{');
    expect(layer).toContain('.btn.secondary,.ui-btn,.ui-btn.secondary{');
    expect(layer).toContain('.btn.ghost,.ui-btn.ghost{');
    expect(layer).toContain('.btn.danger,.ui-btn.danger');
    expect(layer).toContain('.btn.link,.ui-btn.link');
    expect(layer).toContain('.btn:disabled,.ui-btn:disabled');
    expect(layer).toContain('body .ant-btn-primary{');
    expect(layer).toContain('body .ant-btn-default{');
  });

  it('không còn teal thứ hai/blue primary trong styles.css', () => {
    expect(styles).not.toContain('#0f766e');
    expect(styles).not.toContain('#2563eb');
    expect(layer).toContain(
      '.work-chip.active,.hub-chip.active,button.hub-chip.selected{');
  });

  it('mọi ConfigProvider dùng DS_ANTD_THEME chung', () => {
    for (const rel of ['./App.tsx', './components/AntdFormView.tsx',
      './components/AntdDisplay.tsx']) {
      expect(read(rel)).toContain('DS_ANTD_THEME');
      expect(read(rel)).not.toContain("colorPrimary: '#0e7490', borderRadius: 4");
    }
  });
});

describe('§13 ds-2 focus-visible chung', () => {
  it('một rule 2px teal phủ button/tab/nav/chip/input/antd', () => {
    expect(layer).toContain(
      ':focus-visible{outline:2px solid var(--ds-primary)');
    expect(layer).toContain('input:focus-visible,select:focus-visible');
    expect(layer).toContain('body .ant-btn:focus-visible');
    expect(layer).toContain('body .ant-tabs-tab-btn:focus-visible');
    expect(layer).toContain('.ant-checkbox-input:focus-visible');
    expect(layer).toContain('.ant-switch:focus-visible');
  });
});

describe('§13 ds-3..ds-7 token phụ', () => {
  it('scrollbar một độ rộng/màu, topbar hiện scrollbar', () => {
    expect(layer).toContain('*::-webkit-scrollbar{width:10px!important');
    expect(layer).toContain('scrollbar-color:var(--ds-scroll-thumb)');
    expect(layer).toContain(
      '.topbar-nav::-webkit-scrollbar{display:block');
  });

  it('input/select/checkbox/radio/switch cùng token', () => {
    expect(layer).toContain('input[type="checkbox"],input[type="radio"]');
    expect(layer).toContain('accent-color:var(--ds-primary)');
    expect(layer).toContain('body .ant-checkbox-inner{width:16px');
    expect(layer).toContain('.locale-select{height:var(--ds-control-h)');
  });

  it('tab/segmented/badge/pager/menu/tooltip/modal một pattern', () => {
    expect(layer).toContain('.builder-mode-toggle,.inspect-view-tabs{');
    expect(layer).toContain('.badge,.task-badge,.inspect-chip{');
    expect(layer).toContain('.pager,.hub-pager,.inspect-pager{');
    expect(layer).toContain('body .ant-dropdown-menu');
    expect(layer).toContain('body .ant-tooltip-inner{');
    expect(layer).toContain('body .ant-modal-content{');
    expect(layer).toContain('.inspect-confirm{border-radius:var(--ds-radius)}');
  });

  it('suspended/danger/primary đạt AA 4.5:1', () => {
    expect(contrast('#7a5f00', '#fff4d6')).toBeGreaterThanOrEqual(4.5);
    expect(contrast(DS_DANGER, '#fff5f5')).toBeGreaterThanOrEqual(4.5);
    expect(contrast(DS_DANGER, '#ffffff')).toBeGreaterThanOrEqual(4.5);
    expect(contrast('#ffffff', DS_PRIMARY)).toBeGreaterThanOrEqual(4.5);
    expect(styles).not.toContain('#8a6d00');
    expect(styles).not.toContain('#d64545');
  });
});

describe('§13 ds-4/ds-8 button thô + mã lỗi Org', () => {
  it('App/IdentityBar/AccessPanel vào hệ btn chung', () => {
    expect(read('./App.tsx')).toContain('className="btn" onClick=');
    const identity = read('./components/IdentityBar.tsx');
    expect(identity).toContain('className="btn" aria-label=');
    expect(identity).toContain('className="btn secondary"');
    const access = read('./components/AccessPanel.tsx');
    expect(access.match(/className="btn secondary"/g)).toHaveLength(7);
    expect(access).not.toContain('<button type="button" onClick=');
  });

  it('Org reason qua lớp làm sạch i18n, không render mã thô', () => {
    expect(read('./components/org/OrgPanel.tsx'))
      .toContain('{friendlyErrorText(reason)}');
    for (const raw of [
      'APPROVER_NOT_FOUND: olivia',
      'SEGREGATION_OF_DUTIES: approver must differ from initiator',
      'NO_POSITION_COVERS_AMOUNT: no position limit covers 100',
      'LIMIT_EXCEEDED: amount 10 exceeds authority limit 5 of lan',
    ]) {
      const out = friendlyErrorText(raw);
      expect(out).not.toMatch(/[A-Z][A-Z0-9]*(_[A-Z0-9]+)+/);
      expect(out.length).toBeGreaterThan(5);
    }
    expect(friendlyErrorText('APPROVER_NOT_FOUND: olivia'))
      .toBe('Không tìm thấy người duyệt.');
  });
});
