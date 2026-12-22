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
    // Round4: nút đăng nhập lại App vào antd Button primary chung,
    // không còn button thô class btn + style inline cỡ chữ lẻ.
    expect(read('./App.tsx')).toContain(
      '<Button type="primary" block size="large"');
    expect(read('./App.tsx')).not.toContain('className="btn"');
    const identity = read('./components/IdentityBar.tsx');
    // Trigger avatar là nút icon 36x36 riêng, không phải btn chữ;
    // các nút hành động trong popover mới vào hệ btn chung.
    expect(identity).toContain('className="identity-avatar"');
    expect(identity).toContain('style={{ width: 36, height: 36, flexShrink: 0 }}');
    expect(identity).toContain('className="btn"\n            aria-label=');
    expect(identity).toContain('className="btn secondary"');
    // Việc tiếp theo: primary gọn nhãn ngắn + mũi tên, không rocket.
    // Refresh icon-only + tooltip/aria-label, không chữ (Olivia 20:53).
    const work = read('./components/WorkPanel.tsx');
    expect(work).toContain('className="btn work-get-next"');
    expect(work).toContain("tr('work.getNextShort')");
    expect(work).toContain('<RefreshBtn className="work-refresh"');
    expect(work).not.toContain("tr('common.refresh')}");
    expect(read('./components/ui.tsx')).toContain('export function RefreshBtn');
    expect(styles).toContain('.refresh-btn{width:36px;height:36px;flex:0 0 36px}');
    for (const hub of ['AdminPanels', 'AppLogsPanel', 'ContentPanel',
      'DeploymentsPanel', 'HousekeepingPanel', 'InstancesPanel', 'JobsPanel']) {
      const src = read(`./components/hub/${hub}.tsx`);
      expect(src).toContain('<RefreshBtn');
      expect(src).not.toContain('hub-refresh');
    }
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
    const git = segment('git', 'roles');
    expect(primaries(git)).toBe(1);
    expect(git).toContain("tr('gov.commit')");
    expect(gov).not.toContain("branch.current ? 'primary'");
    expect(git).toContain(
      'icon={branch.current ? <CheckOutlined /> : undefined}');
    expect(git).not.toContain('disabled={busy || branch.current');
    // Vai trò: Thêm vai trò primary, Gán vai trò default.
    const roles = segment('roles');
    expect(primaries(roles)).toBe(1);
    expect(roles).toContain("tr('gov.addRole')");
    // Tổng toàn panel: 3 primary tĩnh + cặp động bù nhau ở tab Duyệt.
    expect(primaries(gov)).toBe(5);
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
    // Nút bật tay vẫn còn, aria-pressed theo trạng thái tay.
    expect(form).toContain('aria-pressed={showGrid}');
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
      'background:var(--ds-primary-tint-solid,#e6f2f5);');
    expect(round4).toContain('border-color:var(--ds-primary,#0e7490)');
  });

  it('DC-6: không còn font-size 15/.5 trong styles.css', () => {
    expect(styles).not.toMatch(/font-size:\s*(10\.5|11\.5|12\.5|13\.5|15)px/);
    expect(styles).toContain(
      '.work-case-summary-item strong{font-size:14px');
    expect(styles).toContain(
      '.toolbar-overflow-menu button .anticon{flex:0 0 auto;font-size:16px}');
  });
});
