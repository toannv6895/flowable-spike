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

describe('DC design-critic 2026-12-22 (DC-1/2/4/5/6/7/8/12)', () => {
  const dc = styles.slice(styles.indexOf('DC-1/2/4/5/6/7/8/12'));

  it('DC-1 placeholder token đạt AA, antd + CSS cùng màu', () => {
    expect(DS_ANTD_THEME.token.colorTextPlaceholder).toBe('#52616c');
    expect(contrast('#52616c', '#ffffff')).toBeGreaterThanOrEqual(4.5);
    expect(dc).toContain('body .ant-select .ant-select-placeholder');
    expect(dc).toContain('color:var(--ds-placeholder);opacity:1');
    // Input lồng antd 6 không vẽ viền thứ hai đè nhãn/placeholder.
    expect(dc).toContain('body .ant-select .ant-select-input');
    expect(dc).toContain('body .ant-picker .ant-picker-input>input');
  });

  it('DC-2/DC-5 vùng chạm >=24, thang control 28/32/36', () => {
    expect(DS_ANTD_THEME.token.controlHeightLG).toBe(36);
    expect(layer).toContain('--ds-control-h-lg:36px');
    expect(dc).toContain('.org-tree-toggle{width:var(--ds-control-h-sm)');
    expect(dc).toContain('body .ant-tabs-tab{min-height:var(--ds-control-h)');
    expect(dc).toContain('body .ant-checkbox-wrapper{min-width:var(--ds-control-h-sm)');
    expect(dc).toContain('.org-tabs .tab{height:var(--ds-control-h-lg)');
    expect(dc).toContain('.work-sidebar .work-nav{min-height:var(--ds-control-h-lg)');
  });

  it('DC-4 badge Hub teal, không blue trong code Hub', () => {
    expect(dc).toContain('body .ant-tag.ant-tag-blue');
    expect(dc).toContain('color:var(--ds-primary)');
    expect(contrast('#0e7490', '#e6f2f5')).toBeGreaterThanOrEqual(4.5);
    for (const rel of ['./components/hub/logic.ts',
      './components/hub/InstancesPanel.tsx', './components/hub/JobsPanel.tsx',
      './components/hub/HousekeepingPanel.tsx',
      './components/hub/AppLogsPanel.tsx']) {
      expect(read(rel)).not.toContain("'blue'");
      expect(read(rel)).not.toContain('"blue"');
    }
    expect(read('./components/hub/logic.ts')).toContain('return DS_PRIMARY');
  });

  it('DC-6 thang chữ bỏ 12.5/15 và cỡ lẻ .5, 3 độ đậm', () => {
    expect(styles).not.toMatch(/font-size:\s*(10\.5|11\.5|12\.5|13\.5|15)px/);
    expect(styles).not.toMatch(/font-weight:\s*(500|650|800)\b/);
    expect(DS_ANTD_THEME.token.fontSize).toBe(13);
    expect(DS_ANTD_THEME.token.fontSizeSM).toBe(12);
    expect(layer).toContain('--ds-font-sm:12px');
  });

  it('DC-7/DC-8 lưới Org + hàng lọc Hub refresh có nhãn', () => {
    expect(dc).toContain('.org-panel .card{padding:16px}');
    expect(dc).toContain('.hub-filters .hub-refresh{flex:0 0 auto;margin-left:auto');
    expect(read('./components/hub/InstancesPanel.tsx'))
      .toContain('className="btn secondary hub-refresh"');
    expect(read('./components/hub/logic.ts'))
      .toContain("tr('common.status')}: ${tr('common.all')}");
  });

  it('DC-12 mobile Work lưới 2 cột, search/nav/chip cao 40', () => {
    expect(dc).toContain('.work-sidebar{display:grid;grid-template-columns:1fr 1fr');
    expect(dc).toContain('.work-sidebar .work-create{grid-column:1/-1');
    expect(dc).toContain('.work-list-search .ant-input-affix-wrapper{height:40px');
    expect(dc).toContain('.work-chip,.hub-chip{min-height:40px');
  });
});

describe('DC-2/DC-5 loop2 design-critic 2026-12-22 (reopen vòng 1)', () => {
  const dc2 = styles.slice(styles.indexOf('DC-2/DC-5 loop2'));

  it('DC-5 button mặc định Danh tính 25 -> 32 vào hệ .btn chung', () => {
    const identity = read('./components/IdentityAdminPanel.tsx');
    // 3 secondary (Kiểm tra/Xem thử/Đồng bộ) + 1 primary (Kích hoạt),
    // không còn button thô/class .primary cũ cao 25px.
    expect(identity.match(/className="btn secondary"/g)).toHaveLength(3);
    expect(identity).toContain('className="btn" disabled={busy}');
    expect(identity).not.toContain('className="primary"');
    expect(identity).not.toMatch(/<button type="button" disabled=/);
    // Lưới an toàn CSS cho button thô còn sót trong .identity-admin.
    expect(dc2).toContain(
      '.identity-admin button:not(.btn):not(.icon-btn)');
    expect(dc2).toContain('min-height:var(--ds-control-h);padding:5px 12px');
    expect(dc2).toContain('.identity-admin button.primary:not(.btn){');
  });

  it('DC-5 nav Hub 37 -> 36, tab editor 37 -> 36, avatar 34 -> 32', () => {
    expect(dc2).toContain(
      '.hub-nav{min-height:var(--ds-control-h-lg);padding:6px 10px;');
    expect(dc2).toContain(
      '.design-model-tab>button{min-height:var(--ds-control-h-lg);');
    expect(dc2).toContain(
      '.design-model-tab>button:last-child{min-width:var(--ds-control-h);');
    expect(dc2).toContain(
      '.identity-avatar{width:var(--ds-control-h);height:var(--ds-control-h)}');
  });

  it('DC-2 panel phải editor: xoá 28x28, switch/checkbox wrapper >=28', () => {
    expect(dc2).toContain('.assignment-clear{display:inline-flex;');
    expect(dc2).toContain('width:var(--ds-control-h-sm);');
    expect(dc2).toContain('min-height:var(--ds-control-h-sm);padding:0;');
    expect(dc2).toContain('.assignment-add-fallback{min-height:var(--ds-control-h-sm);');
    // Switch AuthorityFields: label .authority-check là wrapper chạm.
    expect(dc2).toContain('.authority-check{min-height:var(--ds-control-h-sm);');
    // Checkbox thô Lifecycle/BPMN/builder properties: label wrapper 28.
    expect(dc2).toContain(
      '.lifecycle-panel .field.lifecycle-check>label{');
    expect(dc2).toContain(
      '.bpmn-properties label:has(>input[type="checkbox"]),');
    expect(dc2).toContain(
      '.builder-properties label:has(>input[type="checkbox"]),');
    // Checkbox antd (SecurityPolicy) giữ wrapper 28 từ vòng 1.
    expect(styles).toContain(
      'body .ant-checkbox-wrapper{min-width:var(--ds-control-h-sm)');
  });
});
