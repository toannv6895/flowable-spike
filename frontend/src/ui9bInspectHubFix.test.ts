import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import {
  canWriteDesignGroups, canWriteInspectGroups, legacyAreaAllowed,
} from './api/rbacPermissions';
import { hasHubPermission, shortTechId } from './components/hub/logic';
import { DS_ANTD_THEME } from './designSystem';

const read = (rel: string) =>
  readFileSync(new URL(rel, import.meta.url), 'utf8');

describe('UI9B cụm D Inspect/Hub/Governance/Org', () => {
  it('readonly semantics mirror backend', () => {
    // Inspect ghi = access-inspect/admin; access-design chỉ đọc.
    expect(canWriteInspectGroups('access-design,access-hub-readonly'))
      .toBe(false);
    expect(canWriteInspectGroups('access-inspect')).toBe(true);
    expect(canWriteInspectGroups('admin')).toBe(true);
    // Org/Design ghi = access-modeling-write/admin.
    expect(canWriteDesignGroups('access-design')).toBe(false);
    expect(canWriteDesignGroups('access-modeling-write')).toBe(true);
    // Hub reader không ghi được job/deployment/content/housekeeping.
    for (const perm of ['hub:job:execute', 'hub:deployment:delete',
      'hub:content:delete', 'hub:instance:housekeeping:update']) {
      expect(hasHubPermission('access-hub-readonly', perm)).toBe(false);
      expect(hasHubPermission('access-hub', perm)).toBe(true);
    }
    // access-design thấy khu Inspect (đọc) trên menu.
    expect(legacyAreaAllowed(
      { tenant: 't', user: 'u', groups: 'access-design' }, 'inspect'))
      .toBe(true);
  });
  it('không UUID thô ở Hub, mã gọn + sao chép', () => {
    expect(shortTechId('df5a2e7f-ff4d-11f1-8a90-723fecd13219'))
      .toBe('…ecd13219');
    expect(shortTechId('phe-duyet:1:df3f0643-ff4d-11f1-8a90-723fecd13219'))
      .toBe('phe-duyet:1 · …ecd13219');
    expect(shortTechId('abc')).toBe('abc');
    for (const rel of ['./components/hub/InstancesPanel.tsx',
      './components/hub/JobsPanel.tsx',
      './components/hub/DeploymentsPanel.tsx',
      './components/hub/ContentPanel.tsx',
      './components/audit/AuditSearchPanel.tsx']) {
      expect(read(rel)).toContain('shortTechId(');
      expect(read(rel)).not.toContain('<code>{detail.id}</code>');
    }
  });
  it('contrast disabled/placeholder token AA', () => {
    expect(DS_ANTD_THEME.token.colorTextDisabled)
      .toBe(DS_ANTD_THEME.token.colorTextPlaceholder);
    expect(read('./styles.css')).toContain('body .ant-btn:disabled');
  });
  it('Inspect sơ đồ trước công cụ, readonly ẩn nút ghi', () => {
    const shell = read('./components/inspect/InspectShell.tsx');
    expect(shell.indexOf('inspect-diagram-card'))
      .toBeLessThan(shell.indexOf('<InstanceToolsPanel'));
    expect(shell).toContain('canWriteInspectGroups(identity.groups)');
    expect(shell).toContain('{canWrite && detail.canPause');
    expect(read('./components/org/OrgPanel.tsx'))
      .toContain('canWriteDesignGroups(identity.groups)');
    expect(read('./components/AccessPanel.tsx'))
      .toContain('readOnly');
  });
  it('Governance mở từ tile Trang chủ Design', () => {
    const design = read('./components/DesignShell.tsx');
    expect(design).toContain("aria-label={tr('gov.title')}");
    expect(design).toContain('setGovernanceOpen(true)');
  });
});
