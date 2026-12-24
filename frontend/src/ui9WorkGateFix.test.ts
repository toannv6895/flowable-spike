import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const read = (path: string) => readFileSync(path, 'utf8');
const css = read('src/styles.css');
const block = css.slice(css.indexOf('UI9 Work desktop'));

/** UI9 Work desktop 2026-12-24, baseline main 8e2c3c9, 38 trạng thái. */
describe('UI9 Work gate fix', () => {
  it('block CSS nằm cuối file để thắng rule cũ', () => {
    expect(block.length).toBeGreaterThan(600);
    expect(css.indexOf('UI9 Work desktop'))
      .toBeGreaterThan(css.indexOf('UI Gate desktop 2026-12-24'));
  });

  it('chip lọc Work lưới 3+2 có chủ đích, chip có aria-label', () => {
    expect(block).toContain('UI9 Work desktop vòng 2');
    expect(block).toContain(
      '.tab-scroll-cue-inner.work-list-filters{display:grid;');
    expect(block).toContain('grid-template-columns:repeat(3,minmax(0,1fr))');
    const work = read('src/components/WorkPanel.tsx');
    expect(work).toContain('aria-label={filter.label}');
    expect(work).toContain('aria-label={label}');
  });

  it('SLA Thử lại phân biệt theo mục; Tài liệu Bỏ bộ lọc', () => {
    expect(read('src/components/sla-multilevel/SlaMultilevelPanel.tsx'))
      .toContain("aria-label={`${tr('common.retry')}: ${label}`}");
    expect(read('src/i18n/messages.ts'))
      .toContain("'documents.clearFilters': \"Bỏ bộ lọc\"");
  });

  it('meta Ưu tiên cùng khung control; refresh có khung căn hàng', () => {
    expect(read('src/components/TaskDetailPanel.tsx'))
      .toContain('className="work-priority-meta"');
    expect(block).toContain('.work-priority-meta{display:inline-flex');
    expect(block).toContain('.work-refresh{border:1px solid var(--border)');
  });

  it('widget Tổng quan: sao/làm mới chỉ hover/focus, thanh có rãnh', () => {
    expect(block).toContain('.dashboard-widget-actions{opacity:0');
    expect(block).toContain(
      '.dashboard-widget:focus-within .dashboard-widget-actions{opacity:1}');
    expect(block).toContain('.dashboard-bar-track{flex:1 1 auto');
    const dash = read('src/components/DashboardsPanel.tsx');
    expect(dash).toContain('dashboard-bar-fill');
    // cột toàn rỗng bị ẩn, cột tên luôn giữ
    expect(dash).toContain("c.field === 'name'");
  });

  it('SLA ẩn Mức khẩn 0 cả đa cấp lẫn tình hình, tên có title', () => {
    expect(read('src/components/sla-multilevel/SlaMultilevelPanel.tsx'))
      .toContain('clock.urgency > 0');
    expect(read('src/components/sla-phase1/SlaOverviewPanel.tsx'))
      .toContain('item.urgency > 0');
    expect(read('src/components/sla-multilevel/SlaMultilevelPanel.tsx'))
      .toContain('className="sla9-name" title={name}');
  });

  it('Bình luận: empty căn giữa, danh sách cuộn riêng, live không mồ côi', () => {
    expect(block).toContain('.comments-empty{flex:1 1 auto;justify-content:center}');
    expect(block).toContain('.comments-list{flex:1 1 auto');
    expect(read('src/components/comments/CommentsPanel.tsx'))
      .toContain("{showHeading && <span style={{ flex: '1 1 auto' }} />}");
  });

  it('Tài liệu: Personal/Work/system hiện VI, hint disabled, tìm có phạm vi', () => {
    const logic = read('src/components/documents/logic.ts');
    expect(logic).toContain('export function docDisplayName');
    expect(logic).toContain("tr('documents.scopeWork')");
    const panel = read('src/components/documents/DocumentsPanel.tsx');
    expect(panel).toContain('docDisplayName(item.name)');
    expect(panel).toContain('doc-upload-hint');
    const messages = read('src/i18n/messages.ts');
    expect(messages).toContain("'documents.search': \"Tìm tài liệu\"");
    expect(messages).toContain("'documents.scopeWork': \"Công việc\"");
    expect(messages).toContain("'documents.scopeProcess': \"Quy trình\"");
  });

  it('Tìm kiếm không cắt nửa dòng cuối; Báo cáo 6 thẻ một hàng', () => {
    expect(block).toContain('.gsearch-results{max-height:366px');
    expect(block).toContain('.gsearch-results .reports-item{min-height:61px}');
    expect(block).toContain(
      '.reports-cards{grid-template-columns:repeat(6,minmax(0,1fr))}');
    expect(read('src/components/reports/ReportsPanel.tsx'))
      .toContain("tr('reports.emptyForMetric')");
    expect(read('src/i18n/messages.ts'))
      .toContain("'reports.emptyForMetric': \"Chưa có dữ liệu cho chỉ số này");
  });
});
