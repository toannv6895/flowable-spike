import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const read = (rel: string) =>
  readFileSync(new URL(rel, import.meta.url), 'utf8');

describe('UI Gate Inspect/Hub/Admin fix', () => {
  it('hub row can trai, inspect evaluate khong phinh chieu cao', () => {
    const css = read('./styles.css');
    expect(css).toContain('.ds-btn.hub-row-main{align-items:flex-start');
    expect(css).toContain('.inspect-evaluate>.ds-field{flex:1 1 160px');
    expect(css).toContain('.inspect-evaluate input{flex:none');
  });
  it('icon dung nghia: luu/nhap/xem thu/thu lai', () => {
    const access = read('./components/AccessPanel.tsx');
    expect(access).not.toContain("PlusOutlined aria-hidden /> {tr('common.save')}");
    expect(access).toContain("UploadOutlined aria-hidden /> {tr('common.import')}");
    expect(read('./components/IdentityAdminPanel.tsx'))
      .toContain("EyeOutlined aria-hidden /> {tr('common.preview')}");
    expect(read('./components/ui.tsx')).toContain('RedoOutlined');
  });
  it('org empty CTA secondary, mot primary inspect', () => {
    expect(read('./components/org/OrgPanel.tsx'))
      .toContain('<Btn variant="secondary" size="sm" type="button" onClick={onAction}>');
    const inspect = read('./components/inspect/InspectShell.tsx');
    expect(inspect).toContain('disabled={!expression.trim()}');
  });
});
