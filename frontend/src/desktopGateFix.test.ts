import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const read = (path: string) => readFileSync(path, 'utf8');
const css = read('src/styles.css');
const block = css.slice(css.indexOf('UI Gate desktop 2026-12-24'));

/** Finding desktop 2026-12-24 (38 trạng thái, main 6d48088). */
describe('UI Gate desktop fix', () => {
  it('block CSS nằm cuối file để thắng rule cũ', () => {
    expect(block.length).toBeGreaterThan(800);
    expect(css.indexOf('UI Gate desktop 2026-12-24'))
      .toBeGreaterThan(css.indexOf('UI Gate filter-create fix 2026-12-24'));
  });

  it('focus ring chỉ ở wrapper, không hộp lồng hộp trong affix', () => {
    expect(block).toContain(
      'body .ant-input-affix-wrapper>.ant-input:focus-visible');
    expect(block).toContain('outline:none!important;box-shadow:none!important');
  });

  it('nút primary disabled đọc được (không rgba .25 trên nền .04)', () => {
    expect(block).toContain('body .ant-btn-primary:disabled');
    expect(block).toContain('color:var(--muted);background:var(--surface-2)');
  });

  it('chip Cuộn xuống có dải riêng, không đè thẻ cuối khung', () => {
    expect(block).toContain(
      '.scroll-cue-wrap.has-more{padding-bottom:40px;box-sizing:border-box}');
    expect(block).toContain('.scroll-cue-wrap.has-more::after{bottom:40px}');
  });

  it('hàng lọc Báo cáo một thang chiều cao control', () => {
    expect(block).toContain('.reports-filters .ant-segmented');
    expect(block).toContain('height:var(--ds-control-h);min-height:var(--ds-control-h)');
  });

  it('panel Tài liệu/Báo cáo lấp chiều cao, danh sách cuộn trong', () => {
    expect(block).toContain('.doc-panel,.reports-panel{');
    expect(block).toContain('min-height:calc(100dvh - 88px)');
    expect(block).toContain('.doc-list-scroll{flex:1 1 auto;max-height:none');
  });

  it('tab Work hẹp không bị Thêm tab đè; SLA list cuộn riêng', () => {
    expect(block).toContain('body .ant-tabs-nav-wrap{min-width:0}');
    expect(block).toContain('body .ant-tabs-extra-content{flex:0 0 auto}');
    expect(block).toContain('.sla9-clock-list{display:grid;gap:8px;max-height:600px');
  });

  it('Tìm kiếm không hiện mã định nghĩa thô, footer/noresult rõ', () => {
    const logic = read('src/components/reports/logic.ts');
    const subtitle = logic.slice(logic.indexOf('export function itemSubtitle'));
    expect(subtitle.slice(0, 400)).not.toContain('parts.push(item.definitionKey)');
    const search = read('src/components/reports/GlobalSearch.tsx');
    expect(search).toContain("tr('work.noResultsFor', [q.trim()])");
    expect(search).toContain("tr('common.result').toLowerCase()");
    expect(search).toContain('title={itemTitle(item)}');
  });

  it('Báo cáo: icon dựng chỉ mục khác Tải lại, nhãn lọc phân biệt', () => {
    const panel = read('src/components/reports/ReportsPanel.tsx');
    expect(panel).toContain('<DatabaseOutlined spin={rebuilding} />');
    expect(panel).not.toContain('SyncOutlined');
    expect(panel).toContain("placeholder={tr('common.definitionKey')}");
    expect(panel).toContain("placeholder={tr('reports.stateFilter')}");
    const messages = read('src/i18n/messages.ts');
    expect(messages).toContain("'reports.rebuildIndex': \"Dựng lại chỉ mục\"");
    expect(messages).toContain("'reports.stateFilter': \"Lọc trạng thái\"");
    expect(messages).toContain("'reports.stateFilter': \"Filter state\"");
  });

  it('Work ẩn chip Mức khẩn 0; Tổng quan trạng thái là badge', () => {
    expect(read('src/components/WorkPanel.tsx'))
      .toContain('t.urgency?.score != null && t.urgency.score > 0');
    const dash = read('src/components/DashboardsPanel.tsx');
    expect(dash).toContain('const statusTone');
    expect(dash).toContain("className={`badge ${statusTone(row[c.field])}`}");
  });
});
