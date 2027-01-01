import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const css = readFileSync('src/styles.css', 'utf8');
const blockStart = css.indexOf('Approve button variant 2026-12-24');
const blockEnd = css.indexOf('/* =====', blockStart + 10);
const block = css.slice(blockStart, blockEnd === -1 ? undefined : blockEnd);
const panel = readFileSync(
  'src/components/hub/RolesPanel.tsx', 'utf8');
const rule = readFileSync(
  '../tools/ui-gate/disabled-primary-rule.js', 'utf8');

/** Regression: Phê duyệt disabled (tự yêu cầu) trắng/xám như nút phụ,
 *  cạnh Phê duyệt primary teal của thẻ khác gây hiểu nhầm variant. */
describe('approve button variant gate', () => {
  it('block nằm cuối styles.css để thắng rule disabled cũ', () => {
    expect(block.length).toBeGreaterThan(300);
    expect(css.indexOf('Approve button variant 2026-12-24'))
      .toBeGreaterThan(css.indexOf('body .ant-btn:disabled'));
  });

  it('disabled primary giữ tint + chữ primary, danger giữ tint đỏ', () => {
    expect(block).toContain('body .ant-btn-primary:disabled,');
    expect(block).toContain('background:var(--ds-primary-tint-solid)');
    expect(block).toContain('color:var(--ds-primary)');
    expect(block).toContain('body .ant-btn-dangerous:disabled,');
    expect(block).not.toContain('background:var(--surface-2)');
  });

  it('lý do tự duyệt qua Tooltip, không title native', () => {
    expect(panel).toContain("tr('hub.approvalSelf')");
    expect(panel).toContain('<Tooltip title={self');
    expect(panel).not.toContain(
      "title={self ? tr('hub.approvalSelf')");
  });

  it('tự yêu cầu thì nút đỏ là Huỷ yêu cầu, không phải Từ chối', () => {
    expect(panel).toContain("tr('hub.approvalCancelRequest')");
    expect(panel).toContain("'hub.approvalCancelTitle'");
  });

  it('linter rule bắt disabled primary/danger trắng xám', () => {
    expect(rule).toContain('disabled-primary-variant');
    expect(rule).toContain('disabled-danger-variant');
    expect(rule).toContain('UIGateDisabledPrimaryLint');
  });
});
