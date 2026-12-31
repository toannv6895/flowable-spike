import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import {
  applyDesignTokens, DS_ANTD_THEME, DS_CONTROL_HEIGHT,
  DS_CONTROL_HEIGHT_SM, DS_DANGER, DS_LEGACY_ALIASES, DS_PRIMARY,
  DS_RADIUS, DS_TOKENS, dsCssVars,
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
    // F1: token CSS sinh từ DS_TOKENS, không còn chép trong CSS.
    const vars = dsCssVars();
    expect(vars['--ds-primary']).toBe('#0e7490');
    expect(vars['--ds-control-h']).toBe('32px');
    expect(vars['--ds-control-h-sm']).toBe('28px');
    expect(vars['--ds-radius']).toBe('6px');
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
      ':focus-visible{outline:var(--ds-focus-width) solid var(--ds-focus-ring)');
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
    // F4C: nút đăng nhập lại App qua primitive src/ui Btn primary,
    // không còn button thô class btn + style inline cỡ chữ lẻ.
    expect(read('./App.tsx')).toContain('<Btn variant="primary" size="lg"');
    expect(read('./App.tsx')).not.toContain('className="btn"');
    const identity = read('./components/IdentityBar.tsx');
    // Trigger avatar là nút icon 36x36 riêng, không phải btn chữ;
    // các nút hành động trong popover mới vào hệ btn chung.
    expect(identity).toContain('className="identity-avatar"');
    expect(identity).toContain('style={{ width: 36, height: 36, flexShrink: 0 }}');
    // F4D: nút hành động qua primitive src/ui Btn (variant thay class btn).
    expect(identity).toContain('<Btn variant="primary" type="button"\n            aria-label=');
    expect(identity).toContain('<Btn variant="secondary" type="button"');
    // Việc tiếp theo: secondary gọn nhãn ngắn + mũi tên, không rocket
    // (F6: primary chính duy nhất của Work là Hoàn thành ở detail).
    // Refresh icon-only + tooltip/aria-label, không chữ (Olivia 20:53).
    const work = read('./components/WorkPanel.tsx');
    expect(work).toContain(
      '<Btn variant="secondary" className="work-get-next"');
    expect(work).toContain("tr('work.getNextShort')");
    // F4C: refresh qua IconBtn src/ui (label = aria-label/tooltip,
    // không chữ hiển thị), dataIcon canonical cho linter.
    expect(work).toContain('dataIcon="refresh" className="work-refresh"');
    expect(read('./components/ui.tsx')).toContain('export function RefreshBtn');
    expect(styles).toContain('.refresh-btn{width:36px;height:36px;flex:0 0 36px}');
    for (const hub of ['AdminPanels', 'AppLogsPanel', 'ContentPanel',
      'DeploymentsPanel', 'HousekeepingPanel', 'InstancesPanel', 'JobsPanel']) {
      const src = read(`./components/hub/${hub}.tsx`);
      expect(src).toContain('<RefreshBtn');
      expect(src).not.toContain('hub-refresh');
    }
    const access = read('./components/AccessPanel.tsx');
    expect(access.match(/<Btn variant="secondary"/g)).toHaveLength(7);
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
    expect(dsCssVars()['--ds-control-h-lg']).toBe('36px');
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
    expect(dsCssVars()['--ds-font-sm']).toBe('12px');
  });

  it('DC-7/DC-8 lưới Org + hàng lọc Hub refresh icon-only', () => {
    expect(dc).toContain('.org-panel .card{padding:16px}');
    expect(styles).toContain('.hub-filters .refresh-btn{flex:0 0 auto;margin-left:auto');
    expect(read('./components/hub/InstancesPanel.tsx'))
      .toContain("<RefreshBtn label={tr('hub.reload')}");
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
    expect(identity.match(/<Btn variant="secondary"/g)).toHaveLength(3);
    expect(identity).toContain('<Btn variant="primary" type="button" disabled={busy}');
    expect(identity).not.toContain('className="primary"');
    expect(identity).not.toMatch(/<button type="button" disabled=/);
    // Lưới an toàn CSS cho button thô còn sót trong .identity-admin.
    // UI9 inspect/hub: loai them .ds-btn de primary teal khong bi de.
    expect(dc2).toContain(
      '.identity-admin button:not(.btn):not(.ds-btn):not(.icon-btn)');
    expect(dc2).toContain('min-height:var(--ds-control-h);padding:5px 12px');
    expect(dc2).toContain('.identity-admin button.primary:not(.btn):not(.ds-btn){');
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

describe('score-9 baseline quang học tag/chip', () => {
  const score9 = styles.slice(styles.indexOf('Score-9 design critic'));
  it('badge/tag căn giữa quang học, icon không tạo baseline riêng', () => {
    expect(score9).toContain('.badge,.task-badge,.inspect-chip,body .ant-tag{vertical-align:middle}');
    expect(score9).toContain('.work-listcard>span{display:flex;align-items:center;gap:6px;');
    expect(score9).toContain('.badge .anticon svg');
  });
});

describe('UI-army dev fix 2026-12-22 lớp chung (QA-verify accept)', () => {
  const uiLayer = styles.slice(styles.indexOf('UI-army dev fix 2026-12-22'));
  it('một hệ pill 20px phủ ant-tag/sla-chip/hub-badge/sync-count', () => {
    expect(uiLayer).toContain('.identity-sync-count,.org-chip');
    expect(uiLayer).toContain('body .ant-tag{display:inline-flex');
    expect(uiLayer).toContain('height:20px;min-height:20px');
  });
  it('cue cuộn có điều kiện, bỏ mask/shadow vô điều kiện', () => {
    expect(uiLayer).toContain('.tab-scroll-cue.has-right::after{opacity:1}');
    expect(uiLayer).toContain('.work-list-filters{mask-image:none');
    expect(uiLayer).toContain('.sla-editor-tabs .ant-tabs-nav-wrap{box-shadow:none}');
    expect(read('./components/ui.tsx')).toContain('export function TabScrollCue');
    expect(read('./components/ui.tsx')).toContain('scrollIntoView');
  });
  it('màu trạng thái AA + count chip không opacity', () => {
    expect(contrast('#92400e', '#ffffff')).toBeGreaterThanOrEqual(4.5);
    expect(contrast('#157347', '#ffffff')).toBeGreaterThanOrEqual(4.5);
    expect(contrast('#52616c', '#ffffff')).toBeGreaterThanOrEqual(4.5);
    expect(uiLayer).toContain('.work-chip.active .work-chip-count{opacity:1');
    const caseView = read('./components/CaseViewPanel.tsx');
    expect(caseView).not.toContain("available: '#d48806'");
    expect(caseView).not.toContain("completed: '#389e0d'");
  });
  it('disclosure chevron, modal select không tràn, mobile 40', () => {
    expect(uiLayer).toContain('details.ds-disclosure[open]>summary::after');
    expect(uiLayer).toContain('body .ant-modal .ant-select');
    expect(uiLayer).toContain('min-width:0!important;max-width:100%');
    expect(uiLayer).toContain('.btn,.ui-btn,body .ant-btn{min-height:40px}');
    expect(uiLayer).toContain('.hub-sidebar{flex-direction:row;flex-wrap:nowrap');
  });
  it('bảng mobile/sticky + empty-state + khung ít mục', () => {
    expect(uiLayer).toContain('.dmn-editor .dmn-table thead th{position:sticky');
    expect(uiLayer).toContain('.ds-table th{white-space:normal');
    expect(uiLayer).toContain('.hub-shell{min-height:0;align-items:start}');
    expect(read('./components/reports/GlobalSearch.tsx'))
      .not.toContain("'Loading…'");
    expect(read('./components/DashboardsPanel.tsx'))
      .not.toContain('message.error(String(e))');
  });
});

describe('UI-army round3: TabScrollCue nối host thật + Governance một primary/tab', () => {
  const ui = read('./components/ui.tsx');
  const work = read('./components/WorkPanel.tsx');
  const caseView = read('./components/CaseViewPanel.tsx');
  const gov = read('./components/GovernancePanel.tsx');
  const inspect = read('./components/inspect/InspectShell.tsx');
  const count = (src: string, needle: string) =>
    src.split(needle).length - 1;

  it('cue có điều kiện theo scroll thật, active ẩn ngang mới scrollIntoView', () => {
    // Bóng mép chỉ phía còn nội dung ẩn, không mask/shadow vô điều kiện.
    expect(ui).toContain('const left = el.scrollLeft > 8;');
    expect(ui).toContain(
      'el.scrollWidth - el.scrollLeft - el.clientWidth > 8');
    expect(ui).toContain("edges.left ? ' has-left' : ''");
    expect(ui).toContain("edges.right ? ' has-right' : ''");
    expect(ui).not.toContain('maskImage');
    // Active đổi + ẩn ngang mới kéo; render lại không giật hàng tab.
    expect(ui).toContain('active !== activeRef.current');
    expect(ui).toContain('a.left < s.left - 1 || a.right > s.right + 1');
    expect(ui).toContain(
      "active.scrollIntoView({ block: 'nearest', inline: 'nearest' })");
    // Host antd: cue bám vùng cuộn con .ant-tabs-nav-wrap qua
    // renderTabBar, lớp trong không cuộn thêm phủ tabpane.
    expect(ui).toContain('export const cueTabBar');
    expect(ui).toContain('targetSelector=".ant-tabs-nav-wrap"');
    expect(ui).toContain("overflowX: 'visible'");
  });

  it('host Work chip/tab Quy trình, tab Hồ sơ, modal Governance, tab Inspect đều nối cue', () => {
    // Chip lọc Work + Việc: hai hàng, không còn div trần.
    expect(count(work, '<TabScrollCue className="work-list-filters">'))
      .toBe(2);
    expect(work).not.toContain('<div className="work-list-filters">');
    // Tab antd qua renderTabBar chung.
    expect(count(work, 'renderTabBar={cueTabBar}')).toBe(1);
    expect(count(caseView, 'renderTabBar={cueTabBar}')).toBe(1);
    expect(count(gov, 'renderTabBar={cueTabBar}')).toBe(1);
    // Inspect: hai hàng tab giữ role tablist, bỏ bóng inset vô điều kiện.
    expect(count(inspect,
      '<TabScrollCue className="inspect-view-tabs" role="tablist"'))
      .toBe(2);
    expect(inspect).not.toContain('TAB_CUE_STYLE');
    expect(inspect).not.toContain('inset -16px');
    for (const src of [work, caseView, gov, inspect]) {
      expect(src).not.toContain('maskImage');
      expect(src).not.toContain('mask-image');
    }
  });

  it('UI-GOV-20: mỗi tab Governance đúng một primary, còn lại hạ cấp', () => {
    const segment = (from: string, to?: string) => {
      const start = gov.indexOf(`key: '${from}'`);
      expect(start).toBeGreaterThanOrEqual(0);
      const end = to ? gov.indexOf(`key: '${to}'`, start) : gov.length;
      return gov.slice(start, end);
    };
    const primaries = (src: string) =>
      (src.match(/type="primary"|\? 'primary' : 'default'/g) ?? []).length;
    // So sánh: hành động duy nhất Chụp phiên bản là primary.
    const diff = segment('diff', 'approvals');
    expect(primaries(diff)).toBe(1);
    expect(diff).toContain("tr('gov.capture')");
    // Duyệt: một primary động theo hành động kế tiếp (Duyệt khi
    // quyết được, còn lại Gửi duyệt) — hai biểu thức bù nhau.
    const approvals = segment('approvals', 'git');
    expect(primaries(approvals)).toBe(2);
    expect(gov).toContain('const approvalsPrimary = selectedApproval');
    expect(gov).toContain(
      'canDecide(selectedApproval, identity.user, myPermissions)');
    expect(approvals).toContain("approvalsPrimary === 'submit'");
    expect(approvals).toContain("approvalsPrimary === 'approve'");
    expect(approvals).toContain('<Button danger');
    // Bộ lọc phạm vi là trạng thái chọn (Segmented), không phải primary.
    expect(approvals).toContain('<Segmented');
    expect(gov).not.toContain("scope === key ? 'primary'");
    // Kho phiên bản: Commit primary; nhánh hiện tại là trạng thái
    // (icon check + aria-pressed), không primary, không disabled xám.
    const git = segment('git', 'environments');
    expect(primaries(git)).toBe(1);
    expect(git).toContain("tr('gov.commit')");
    expect(gov).not.toContain("branch.current ? 'primary'");
    expect(git).toContain(
      'icon={branch.current ? <CheckOutlined /> : undefined}');
    expect(git).not.toContain('disabled={busy || branch.current');
    // Môi trường: Promote sang instance đích primary; duyệt/
    // từ chối/hoàn tác gói đến là hành động phụ trên từng gói.
    const environments = segment('environments', 'roles');
    expect(primaries(environments)).toBe(1);
    expect(environments).toContain("tr('gov.envPromoteDirect')");
    // Vai trò: Thêm vai trò primary, Gán vai trò default.
    const roles = segment('roles');
    expect(primaries(roles)).toBe(1);
    expect(roles).toContain("tr('gov.addRole')");
    // Tổng toàn panel: 4 primary tĩnh + cặp động bù nhau ở tab Duyệt.
    expect(primaries(gov)).toBe(6);
  });
});

describe('UI-army round4 phần C: FP-03/CMMN DOM/sidebar cue/tint gov', () => {
  const form = read('./components/FormBuilder.tsx');
  const lifecycle = read('./components/cmmn/LifecycleView.tsx');
  const work = read('./components/WorkPanel.tsx');
  const gov = read('./components/GovernancePanel.tsx');
  const ui = read('./components/ui.tsx');
  const round4 = styles.slice(styles.indexOf('UI-army round4 phần C'));

  it('FP-03: lưới Form/Page mặc định tắt, tự hiện khi kéo/thả/resize', () => {
    expect(form).toContain('const [showGrid, setShowGrid] = useState(false);');
    expect(form).not.toContain('useState(true);\n  const [leftCollapsed');
    expect(form).toContain('showGrid={showGrid || dragPayload !== null');
    expect(form).toContain('|| dropTarget !== null || gridHighlight !== null}');
    // Nút bật tay vẫn còn: F4A di trú sang DsIconBtn src/ui,
    // active={showGrid} là nguồn aria-pressed (ui.test.tsx khóa render).
    expect(form).toContain('active={showGrid}');
    expect(form).toContain('dataIcon="domain:grid"');
    expect(round4).toContain('.builder-grid-label{font-size:11px}');
  });

  it('UI-CMMN-01: một stage một khối DOM chevron+cột, +Stage cuối', () => {
    expect(lifecycle).toContain('className="lifecycle-stages" role="list"');
    expect(lifecycle).toContain('className="lifecycle-stage"');
    expect(lifecycle).toContain('{stageColumn(stage)}');
    expect(lifecycle).toContain(
      'className="lifecycle-stage lifecycle-stage-add"');
    // Hai hàng DOM riêng cũ không quay lại.
    expect(lifecycle).not.toContain('lifecycle-chevrons');
    expect(lifecycle).not.toContain('lifecycle-cols');
    // Chevron đầu phẳng trái theo stage đang thấy, không :first-child
    // (mọi chevron đều là con đầu của khối stage của nó).
    expect(lifecycle).toContain("stage === visiblePrimary[0] ? ' first'");
    expect(round4).toContain('.lifecycle-stages .lifecycle-chevron.first{');
    // Mobile xếp dọc một cột, chevron kề cột, board không ép rộng.
    expect(round4).toContain(
      '.lifecycle-stages{grid-template-columns:minmax(0,1fr)!important;');
    expect(round4).toContain('.lifecycle-board-inner{width:100%;min-width:0!important}');
  });

  it('sidebar Work mobile cue điều kiện, desktop giữ cột dọc', () => {
    expect(work).toContain(
      '<TabScrollCue className="work-sidebar" label={tr(\'common.work\')}>');
    expect(work).not.toContain('<aside className="work-sidebar"');
    // Cue chỉ kéo active khi hàng thật cuộn ngang (desktop cột dọc
    // không giật trang), bóng mép theo scroll thật như round3.
    expect(ui).toContain('el.scrollWidth - el.clientWidth > 8');
    expect(round4).toContain(
      '.work-shell>.tab-scroll-cue>.work-sidebar{position:static;');
    expect(round4).toContain('overflow-x:hidden;overflow-y:auto}');
    expect(round4).toContain('@media (min-width:901px){');
    expect(round4).toContain('@media (max-width:900px){');
  });

  it('UI-GOV-20: nhánh hiện tại tint teal, không primary/disabled', () => {
    expect(gov).toContain("? 'gov-branch-current' : undefined}");
    expect(gov).toContain('aria-pressed={branch.current}');
    expect(round4).toContain('.gov-branch-current.ant-btn{');
    expect(round4).toContain(
      'background:var(--ds-primary-tint-solid);');
    expect(round4).toContain('border-color:var(--ds-primary)');
  });

  it('DC-6: không còn font-size 15/.5 trong styles.css', () => {
    expect(styles).not.toMatch(/font-size:\s*(10\.5|11\.5|12\.5|13\.5|15)px/);
    expect(styles).toContain(
      '.work-case-summary-item strong{font-size:14px');
    expect(styles).toContain(
      '.toolbar-overflow-menu button .anticon{flex:0 0 auto;font-size:16px}');
  });
});

describe('F1 token một nguồn: alias giữ nguyên giá trị hiệu lực', () => {
  const vars = dsCssVars();
  // Giải alias var(--x) một/chuỗi bước về giá trị cuối, như computed
  // style trên <html> sau applyDesignTokens().
  const resolve = (name: string): string => {
    let value = vars[name];
    for (let i = 0; i < 5; i += 1) {
      const m = /^var\((--[a-z0-9-]+)\)$/.exec(value ?? '');
      if (!m) return value;
      value = vars[m[1]];
    }
    return value;
  };

  it('legacy alias trỏ token mới, giá trị cuối bằng giá trị thắng cascade cũ', () => {
    // Oracle: khối sáng dòng 621-632 cũ (thắng khối tối) + --danger
    // lặp lại ở lớp §13 cùng #c62f3b.
    const legacy: Record<string, string> = {
      '--bg': '#f2f4f5', '--surface': '#ffffff',
      '--surface-2': '#f7f9fa', '--border': '#8496a1',
      '--text': '#24313a', '--muted': '#52616c',
      '--accent': '#0e7490', '--accent-2': '#0e7490',
      '--success': '#1a9e54', '--danger': '#c62f3b',
      '--warning': '#d9930d', '--radius': '6px',
    };
    expect(Object.keys(DS_LEGACY_ALIASES).sort())
      .toEqual(Object.keys(legacy).sort());
    for (const [name, value] of Object.entries(legacy)) {
      expect(DS_LEGACY_ALIASES[name]).toMatch(/^var\(--ds-[a-z0-9-]+\)$/);
      expect(resolve(name)).toBe(value);
    }
  });

  it('khung #8496a1 tách khỏi viền nhạt #dde3e6, fill tách khỏi text', () => {
    expect(vars['--ds-frame']).toBe('#8496a1');
    expect(vars['--ds-border-subtle']).toBe('#dde3e6');
    // --ds-border cũ mang màu khung và có lượt dùng thật: alias giữ
    // nguyên, không lặng lẽ nhạt đi về border-subtle.
    expect(resolve('--ds-border')).toBe('#8496a1');
    expect(DS_ANTD_THEME.token.colorBorder).toBe('#dde3e6');
    expect(vars['--ds-success-fill']).toBe('#1a9e54');
    expect(vars['--ds-success']).toBe('#157347');
    expect(vars['--ds-danger-fill']).toBe('#c62f3b');
    expect(vars['--ds-danger']).toBe('#b42318');
    expect(vars['--ds-warning-fill']).toBe('#d9930d');
    expect(vars['--ds-warning']).toBe('#92400e');
  });

  it('mọi biến --ds-* cũ giữ nguyên giá trị hiệu lực', () => {
    // Oracle: ba khối :root --ds-* cũ (dòng 3622/4173/4344).
    // Ngoại lệ duy nhất có chủ đích: --ds-frame cũ là shorthand
    // `1px solid var(--ds-border)` với 0 lượt dùng lúc F1 (grep toàn
    // src), nay là màu khung; nơi dùng mới viết
    // `1px solid var(--ds-frame)`.
    const before: Record<string, string> = {
      '--ds-primary': '#0e7490', '--ds-primary-hover': '#155e75',
      '--ds-primary-active': '#164e63',
      // UI9 2026-12-24: tint chốt về màu palette đặc (color-mix cũ
      // ngoài palette -> token-drift); ngoại lệ có chủ đích thứ hai.
      '--ds-primary-tint': '#e6f2f5',
      '--ds-primary-tint-solid': '#e6f2f5',
      '--ds-danger': '#b42318', '--ds-danger-hover': '#912018',
      '--ds-danger-bg': '#fff5f5', '--ds-danger-border': '#f0b4b4',
      '--ds-success': '#157347', '--ds-success-strong': '#157347',
      '--ds-success-bg': '#eef7f1', '--ds-success-border': '#a3cbb2',
      '--ds-warning': '#92400e', '--ds-warning-strong': '#92400e',
      '--ds-warning-bg': '#fffbeb', '--ds-warning-border': '#f0d48a',
      '--ds-control-h': '32px', '--ds-control-h-sm': '28px',
      '--ds-control-h-lg': '36px', '--ds-radius': '6px',
      '--ds-radius-sm': '4px', '--ds-radius-lg': '8px',
      '--ds-font': '13px', '--ds-font-sm': '12px',
      '--ds-font-xs': '11px', '--ds-font-md': '14px',
      '--ds-font-lg': '16px', '--ds-placeholder': '#52616c',
      '--ds-text-muted': '#52616c',
      '--ds-scroll-thumb': 'rgba(82,97,108,.55)',
      '--ds-scroll-thumb-hover': 'rgba(82,97,108,.8)',
      '--ds-space-1': '4px', '--ds-space-2': '8px',
      '--ds-space-3': '12px', '--ds-space-4': '16px',
      '--ds-space-6': '24px', '--ds-border': '#8496a1',
      '--ds-border-strong': '#64748b',
    };
    for (const [name, value] of Object.entries(before)) {
      expect(resolve(name), name).toBe(value);
    }
  });

  it('chart palette khai báo đủ 8 màu hiện tại, tím/hồng là debt F5', () => {
    expect([...DS_TOKENS.chart]).toEqual([
      '#0e7490', '#d97706', '#65a30d', '#7c3aed',
      '#dc2626', '#0891b2', '#db2777', '#52616c',
    ]);
    DS_TOKENS.chart.forEach((color, i) => {
      expect(vars[`--ds-chart-${i + 1}`]).toBe(color);
    });
  });

  it('styles.css không còn định nghĩa biến ngoài --wa-* runtime', () => {
    const defs = [...styles.matchAll(/(--[a-z0-9-]+)\s*:/g)]
      .map((m) => m[1]);
    expect(defs.length).toBeGreaterThan(0);
    expect(defs.every((name) => name.startsWith('--wa-'))).toBe(true);
    // font-family chỉ có ở khối :root đầu tiên cũ: không được mất.
    expect(styles).toContain(
      "font-family: Inter, system-ui, -apple-system, 'Segoe UI', Roboto, sans-serif;");
    // Không fallback hex trong token sinh ra (cấm chép token lần hai).
    for (const value of Object.values(vars)) {
      expect(value).not.toMatch(/var\(--[a-z0-9-]+,/);
    }
  });

  it('applyDesignTokens bơm đủ biến; main.tsx gọi trước render', () => {
    const set = new Map<string, string>();
    const el = {
      style: {
        setProperty: (name: string, value: string) => set.set(name, value),
      },
    } as unknown as HTMLElement;
    applyDesignTokens(el);
    expect(Object.fromEntries(set)).toEqual(vars);
    const main = read('./main.tsx');
    expect(main.indexOf('applyDesignTokens()')).toBeGreaterThanOrEqual(0);
    expect(main.indexOf('applyDesignTokens()'))
      .toBeLessThan(main.indexOf('createRoot('));
  });

  it('theme antd suy từ DS_TOKENS, không đổi khóa/giá trị cũ', () => {
    expect(DS_ANTD_THEME.token).toEqual({
      colorPrimary: DS_TOKENS.color.primary,
      colorPrimaryHover: DS_TOKENS.color.primaryHover,
      colorPrimaryActive: DS_TOKENS.color.primaryActive,
      colorLink: DS_TOKENS.color.primary,
      colorLinkHover: DS_TOKENS.color.primaryHover,
      colorError: DS_TOKENS.color.danger,
      colorInfo: DS_TOKENS.color.primary, // UI9: bỏ họ xanh antd mặc định
      colorText: DS_TOKENS.color.text,
      colorTextSecondary: DS_TOKENS.color.textMuted,
      colorTextPlaceholder: DS_TOKENS.color.placeholder,
      colorTextDisabled: DS_TOKENS.color.placeholder,
      colorBorder: DS_TOKENS.color.borderSubtle,
      borderRadius: DS_TOKENS.radius.md,
      controlHeight: DS_TOKENS.control.md,
      controlHeightSM: DS_TOKENS.control.sm,
      controlHeightLG: DS_TOKENS.control.lg,
      fontSize: DS_TOKENS.font.base,
      fontSizeSM: DS_TOKENS.font.sm,
      fontSizeLG: DS_TOKENS.font.md,
    });
  });
});
