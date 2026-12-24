import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { DS_TOKENS } from '../designSystem';

// Regression wave1 vòng 2 (work-tasks-regression-qa-ui-1/2,
// work-tasks-regression-qa-adversarial-1): khóa contract ở mức source,
// kiểm chứng DOM thật bằng Chromium + đo bounding box trong báo cáo dev.
const panel = readFileSync(new URL('./WorkPanel.tsx', import.meta.url), 'utf8');
const detailPanel = readFileSync(
  new URL('./TaskDetailPanel.tsx', import.meta.url), 'utf8');
const workActions = readFileSync(
  new URL('./modeltypes/WorkActions.tsx', import.meta.url), 'utf8');
const formPane = readFileSync(
  new URL('./WorkFormPane.tsx', import.meta.url), 'utf8');
const styles = readFileSync(new URL('../styles.css', import.meta.url), 'utf8');

describe('work detail column frame (ui-1)', () => {
  it('detail column is bounded to the same frame as sidebar/list', () => {
    expect(styles).toContain(
      '.work-detailcol{position:sticky;top:56px;'
      + 'height:calc(100vh - 72px);display:flex;'
      + 'flex-direction:column;min-height:0}');
    expect(styles).toContain(
      '.work-detailcol>.card,.work-detailcol>section.card'
      + '{flex:1 1 auto;min-height:0;overflow:hidden}');
  });

  it('tab content scrolls inside the panel, not the page', () => {
    expect(styles).toContain(
      '.work-detail-tabs .ant-tabs-body-holder{overflow-y:auto;');
  });

  it('mobile returns to page scroll', () => {
    expect(styles).toContain(
      '.work-detailcol{position:static;height:auto;display:block}');
    expect(styles).toContain(
      '.work-detail-tabs .ant-tabs-body-holder{overflow-y:visible}');
  });
});

describe('work empty state single owner (ui-2/adversarial-1)', () => {
  it('list column shows contextual empty text, not a blank column', () => {
    // Wave1 ui-1 (bộ vote mới): Completed(0) cột list trắng trơn
    // là finding — list hiện vì sao trống theo filter, detail giữ
    // hành động tiếp theo, không lặp cùng câu.
    expect(panel).toContain(
      '{listEmpty && !listLoading && !listSearch');
    expect(panel).toContain('emptyTaskHint(taskFilter)');
  });

  it('detail empty không trùng Tạo mới ở Completed/Chưa giao', () => {
    expect(panel).toContain('canCreateFromTaskEmpty(taskFilter)');
    expect(panel).toContain('work.viewOpenTasks');
  });

  it('search-empty has a single owner: the list column', () => {
    // Regression vòng 2 (qa-runtime-1/adv-2): không kết quả tìm
    // kiếm chỉ hiện một empty state ở cột list; detail là
    // placeholder yên tĩnh, không lặp noResultsFor/Xoá tìm kiếm.
    expect(panel.match(/work\.noResultsFor/g)).toHaveLength(1);
    expect(panel).toContain('work-empty-quiet');
    expect(panel.match(/searchEmptyDetail/g)).toHaveLength(4);
  });
});

describe('work round2 reopen/regression findings', () => {
  it('runtime-2: form pane gated on detail of the current task', () => {
    // Hash-switch filter+id: detail/loading của task cũ còn trong
    // render đầu, gate phải theo task id chứ không theo loading.
    expect(detailPanel).toContain('detailFor !== task.taskId');
    expect(detailPanel).toContain('setDetailFor(task.taskId)');
    expect(detailPanel).not.toContain(
      'children: loading && !detail');
  });

  it('regression-adv-2: actions menu closes on context change', () => {
    expect(workActions).toContain('open={menuOpen}');
    expect(workActions).toContain('onOpenChange={setMenuOpen}');
    expect(workActions).toContain(
      "window.addEventListener('hashchange', close)");
    expect(workActions).toContain(
      "window.addEventListener('resize', close)");
  });

  it('adv-3: mobile list region leaves detail in first screen', () => {
    expect(styles).toContain('.work-listcards{max-height:16dvh;margin-top:8px}');
  });
});

describe('wave1 vote set ui-1/2/3/4', () => {
  it('ui-1: đổi filter gỡ ghim task vừa claim, auto-select list mới', () => {
    expect(panel).toContain('const changeTaskFilter');
    expect(panel).toContain('changeTaskFilter(filter.value)');
    const handler = panel.slice(panel.indexOf('const changeTaskFilter'),
      panel.indexOf('const changeTaskFilter') + 320);
    expect(handler).toContain('setPinnedKey(null)');
    expect(handler).toContain('setExtraTask(null)');
    expect(handler).toContain('setForceTaskSelection(true)');
  });

  it('ui-2: sidebar không trùng lối tạo hồ sơ vay, nhãn Thao tác khác', () => {
    expect(panel).toContain("excludeKeys={['createLoanCaseAction']}");
    expect(workActions).toContain("tr('work.moreActions')");
  });

  it('ui-3/4: progress/badge teal duy nhất, stage gọn theo nội dung', () => {
    expect(styles).toContain(
      '.work-form-pane .ant-progress-track{background:var(--ds-primary)}');
    expect(styles).toContain('.work-stage{flex:1 1 0;max-width:240px}');
  });
});

describe('no-form task detail không trống nửa panel (adversarial-8)', () => {
  it('card giãn hết cột tới mốc đáy như case (wave1b runtime-1)', () => {
    // Vote wave1b thay quyết định compact cũ: nửa dưới cột detail
    // là nền xám trống không khung là finding (§5.3/§8.3); vùng
    // tab + hộp tóm tắt giãn theo card thay vì card co lại.
    expect(detailPanel).toContain(
      '<section className="card work-detail-card"');
    expect(detailPanel).not.toContain('work-detail-compact');
    expect(styles).toContain(
      '.work-detailcol>.card,.work-detailcol>section.card'
      + '{flex:1 1 auto;min-height:0;overflow:hidden}');
  });

  it('empty state nói hành động tiếp theo theo trạng thái task', () => {
    expect(panel).toContain('work.noFormCompleteHint');
    expect(panel).toContain('work.noFormClaimHint');
    // Delegate PENDING: nút chính là Trả việc, hint phải khớp
    // (regression qa-runtime-1/qa-ui-1/adversarial-2).
    expect(panel).toContain("detailTask.delegationState === 'PENDING'");
    expect(panel).toContain('work.noFormResolveHint');
    expect(formPane).toContain('noFormHint ?? tr(\'work.noFormHint\')');
    expect(formPane).toContain(
      'className="work-empty-state work-no-form" role="status"');
  });
});

describe('wave1 dev round1 vote7 UI', () => {
  it('ui-6/adversarial-1: một câu empty; Tạo mới sidebar + CTA empty', () => {
    expect(panel.match(/work\.noWorkHint/g)).toHaveLength(1);
    // UI Gate 2026-12-24: sidebar 1 + CTA empty detail 2 nhánh
    // (Work/Tasks, loại trừ nhau theo section, chỉ khi không có
    // app) — panel trống không còn khoảng trắng không CTA.
    expect(panel.match(/work\.createNew/g)).toHaveLength(3);
    expect(panel.match(/work-empty-cta/g)).toHaveLength(2);
    expect(panel).toContain('apps.length === 0');
  });
  it('adversarial-2: refresh có nhãn ở cuối hàng lọc', () => {
    expect(panel).toContain('work-refresh');
    expect(panel.indexOf('work-sla-filter'))
      .toBeLessThan(panel.indexOf('work-refresh'));
  });
  it('ui-5: case detail không compact, giãn hết cột', () => {
    const casePanel = readFileSync(
      new URL('./CaseViewPanel.tsx', import.meta.url), 'utf8');
    expect(casePanel).not.toContain('work-detail-compact');
  });
});

describe('work SLA filter label (regression-runtime-2)', () => {
  it('desktop SLA select keeps room for the full label', () => {
    expect(styles).toContain(
      '.work-list-sortrow .work-sla-filter'
      + '{flex:0 0 122px;min-width:122px}');
    expect(styles).toContain(
      '.work-columns{grid-template-columns:344px minmax(0,1fr)}');
  });
});

describe('wave1b dev round1 vote UI', () => {
  const casePanel = readFileSync(
    new URL('./CaseViewPanel.tsx', import.meta.url), 'utf8');
  const ui = readFileSync(new URL('./ui.tsx', import.meta.url), 'utf8');
  const api = readFileSync(
    new URL('../formspike/api.ts', import.meta.url), 'utf8');

  it('ui-2: menu ⋯ case không trùng Tải lại cạnh icon refresh', () => {
    expect(casePanel).not.toContain("{ key: 'refresh'");
    expect(casePanel).toContain("label={tr('common.refresh')}");
    // Divider chỉ khi có mục phụ phía trên, không đứng đầu menu.
    expect(casePanel).toContain('discretionaryItems.length > 0');
  });

  it('ui-3: chip Work có count như Tasks', () => {
    expect(panel).toContain('instanceFilterCounts[value]');
    // F4C: Chip src/ui nhận active và tự render aria-pressed.
    expect(panel).toContain('active={workFilter === value}');
    expect(api).toContain('body.filterCounts');
  });

  it('adv-3: nút tràn tab có tên truy cập ở cả ba detail', () => {
    expect(ui).toContain('export function tabsMoreProps');
    expect(ui).toContain('className="sr-only"');
    expect(styles).toContain('.sr-only{position:absolute;');
    for (const src of [panel, detailPanel, casePanel]) {
      expect(src).toContain(
        "more={tabsMoreProps(tr('work.tabsMore'))}");
      expect(src).toContain(
        "locale={{ dropdownAriaLabel: tr('work.tabsMore') }}");
    }
  });
});

describe('wave1b fresh vote (work-tasks)', () => {
  const createModal = readFileSync(
    new URL('./CreateNewModal.tsx', import.meta.url), 'utf8');
  const app = readFileSync(new URL('../App.tsx', import.meta.url), 'utf8');

  it('ui-4: Create New only lists creatable definitions, no app pages', () => {
    expect(createModal).toContain('buildCreateItems(definitions, [], locale)');
    expect(createModal).not.toContain("value: 'app'");
  });

  it('ui-6: completing keeps the active search filter', () => {
    expect(panel).not.toContain("setListSearch('');\n          setForceTaskSelection(true);");
    expect(panel).toContain('Giữ nguyên từ khoá lọc sau complete');
  });

  it('ui-7: Work chips mirror Tasks (mine/open/completed/all)', () => {
    expect(panel).toContain("['completed', tr('common.completed')]");
    expect(panel).toContain("['all', tr('common.all')]");
  });

  it('adv-1: bogus task detail 404 clears the phantom placeholder', () => {
    expect(detailPanel).toContain('onNotFound?.(task.taskId)');
    expect(panel).toContain('work.taskNotFoundLink');
  });

  it('runtime-2: bad task link notice shows after Work mounts', () => {
    expect(app).toContain("sessionStorage.setItem('badTaskLinkNotice', '1')");
    expect(panel).toContain("toastWarning(tr('work.badTaskLink'), 10)");
  });

  it('ui-1: header Complete goes through the form outcome submit', () => {
    expect(detailPanel).toContain(
      "'.work-form-pane .flw-outcome-btn.ant-btn-primary:not([disabled])'");
    expect(detailPanel).toContain('outcome.click()');
  });

  it('ui-2/5/8: no-form hugs content, mobile X same row, §13 32px controls', () => {
    expect(styles).toContain(
      '.work-detail-tabs .ant-tabs-content>.work-no-form'
      + '{flex:0 1 auto;justify-content:flex-start}');
    // §13 ds-1/ds-5: Work controls dùng token chung 32px như
    // CMMN/Hub/Inspect, không còn hàng 36px riêng của Work.
    expect(styles).toContain(
      '.work-sidebar .work-create,.work-refresh{height:var(--ds-control-h);');
    expect(styles).toContain(
      '.work-detail-head>.row{flex:0 0 auto;flex-wrap:nowrap;margin-left:auto}');
  });
});

describe('wave1b vote fix (work-tasks)', () => {
  const ui = readFileSync(new URL('./ui.tsx', import.meta.url), 'utf8');

  it('ui-3: ScrollCue fade chỉ khi more && chip, một mục không bị che', () => {
    // Oracle hợp nhất (conflict-shell-locale, bản đợt 2): fade + chip là
    // một cue; nơi chip=false đã có pager/tải thêm + scrollbar riêng nên
    // không thêm fade đè card cuối. Một mục (more=false, scrollH=clientH)
    // không có has-more nên fade tắt hẳn (§8.1).
    expect(ui).toContain("more && chip ? ' has-more' : ''");
    expect(ui).toContain('{chip && more && (');
    expect(styles).toContain('.scroll-cue-wrap::after{display:none}');
    expect(styles).toContain(
      '.scroll-cue-wrap.has-more::after{display:block}');
    expect(styles).toContain('.scroll-cue-wrap::after{opacity:0;');
    expect(styles).toContain('.scroll-cue-wrap.has-more::after{opacity:1}');
  });

  it('ui-4: --muted đạt WCAG AA trên nền trắng', () => {
    // F1: --muted là alias của --ds-text-muted, giá trị ở DS_TOKENS
    // (styles.css không còn định nghĩa biến để grep).
    const hex = DS_TOKENS.color.textMuted;
    expect(hex).toBeTruthy();
    const lum = (value: string) => {
      const channels = [1, 3, 5].map(
        (i) => parseInt(value.slice(i, i + 2), 16) / 255)
        .map((c) => (c <= 0.03928 ? c / 12.92
          : ((c + 0.055) / 1.055) ** 2.4));
      return 0.2126 * channels[0] + 0.7152 * channels[1]
        + 0.0722 * channels[2];
    };
    const ratio = (lum('#ffffff') + 0.05) / (lum(hex as string) + 0.05);
    expect(ratio).toBeGreaterThanOrEqual(4.5);
  });

  it('ui-2/adv-5: search theo section, 0 kết quả xoá detail cũ', () => {
    expect(panel).toContain('taskSearch');
    expect(panel).toContain('workSearch');
    expect(panel).toContain('taskDebouncedSearch');
    expect(panel).toContain('workDebouncedSearch');
    expect(panel).toContain('work.searchTasks');
    expect(panel).toContain('work.searchWork');
  });
});

describe('F6 Work chip/primary/thẻ many', () => {
  it('chip lọc wrap, active có class active + dấu check', () => {
    expect(styles).toContain(
      '.work-list-filters{flex-wrap:wrap;overflow-x:visible;'
      + 'overflow-y:visible}');
    expect(panel).toContain("className={taskFilter === filter.value");
    expect(panel).toContain("className={workFilter === value ? 'active'");
    expect(panel.match(/<CanonicalIcon action="check" \/>/g))
      .toHaveLength(2);
  });

  it('một primary chính: Tạo mới/Việc tiếp theo secondary, outcome form hạ cấp', () => {
    expect(panel).toContain(
      '<Btn variant="secondary" className="work-create"');
    expect(panel).toContain(
      '<Btn variant="secondary" className="work-get-next"');
    // Primary duy nhất trong panel là CTA empty (màn trống không
    // có Hoàn thành/Nhận việc cạnh tranh); còn lại ở
    // TaskDetailPanel (Hoàn thành/Nhận việc) khi có việc.
    expect(panel.match(/variant="primary"/g)).toHaveLength(2);
    expect(panel.match(/work-empty-cta/g)).toHaveLength(2);
    expect(detailPanel).toContain('<Btn variant="primary" loading={busy}');
    expect(styles).toContain(
      '.work-form-pane .flw-outcome-btn.ant-btn-primary'
      + ':not(.ant-btn-dangerous){');
  });

  it('thẻ hiện tiêu đề instance 2 dòng thay cắt 1 dòng', () => {
    expect(panel).toContain('className="work-card-instance"');
    expect(panel).toContain('t.parentName !== t.rootName');
    expect(styles).toContain(
      '.work-listcard .work-card-title,'
      + '.work-listcard .work-card-instance{');
    expect(styles).toContain('-webkit-line-clamp:2');
  });
});
