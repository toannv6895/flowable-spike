import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const read = (rel: string) =>
  readFileSync(new URL(rel, import.meta.url), 'utf8');

describe('UI9 Inspect/Hub/Admin desktop fix', () => {
  it('hang Hub/Audit/Org co data-row scope + title khi cat ten', () => {
    expect(read('./components/hub/InstancesPanel.tsx'))
      .toContain('data-row="true"');
    expect(read('./components/hub/InstancesPanel.tsx'))
      .toContain('title={instanceTitle(item)}');
    expect(read('./components/audit/AuditSearchPanel.tsx'))
      .toContain('data-row="true"');
    expect(read('./components/org/OrgPanel.tsx'))
      .toContain('<span title={node.name}');
    expect(read('./components/inspect/InspectShell.tsx'))
      .toContain('title={instance.name ?? instance.definitionKey');
  });
  it('404/503 Bao mat/Moi truong la trang thai trung tinh, khong loi do', () => {
    for (const rel of ['./components/hub/RolesPanel.tsx',
      './components/hub/EnvironmentPanel.tsx']) {
      const src = read(rel);
      expect(src).toContain('hubApiPending(loadError)');
      expect(src).toContain("tr('common.unavailable')");
    }
  });
  it('icon dung nghia + mot primary Inspect + primary Identity khong bi de', () => {
    expect(read('./components/hub/HubShell.tsx'))
      .toContain('deployments: <RocketOutlined');
    expect(read('./components/hub/HousekeepingPanel.tsx'))
      .not.toContain('ThunderboltOutlined');
    expect(read('./components/inspect/ParityPanels.tsx'))
      .toContain('<Btn variant="secondary" onClick={start}>');
    expect(read('./styles.css'))
      .toContain('.identity-admin button:not(.btn):not(.ds-btn)');
  });
  it('thuat ngu VI Identity/Org/Audit', () => {
    const messages = read('./i18n/messages.ts');
    expect(messages).toContain("'identity.saveDraft': \"Lưu bản nháp\"");
    expect(messages).toContain("'org.sourceLive': \"Đã kết nối\"");
    expect(messages).toContain("'audit.tokProcess': \"Quy trình\"");
    expect(read('./components/org/OrgPanel.tsx'))
      .not.toContain("? 'API' : 'seed'");
  });
});
