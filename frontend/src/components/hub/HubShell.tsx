import { t as tr } from '../../i18n';
import { ReactElement, useEffect, useState } from 'react';
import {
  ClearOutlined, CloudUploadOutlined, DatabaseOutlined, FileOutlined, InboxOutlined,
  FileTextOutlined, SafetyCertificateOutlined, ToolOutlined,
  UnorderedListOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { HubOverview, hubApi } from './api';
import {
  HUB_SECTIONS, HUB_SECTION_LABELS, HubSection, canAccessHub,
} from './logic';
import { InstancesPanel } from './InstancesPanel';
import { JobsPanel } from './JobsPanel';
import { DeploymentsPanel } from './DeploymentsPanel';
import { ContentPanel } from './ContentPanel';
import { AuditPanel, IdentityPanel, IndexesPanel } from './AdminPanels';
import { HousekeepingPanel } from './HousekeepingPanel';
import { AppLogsPanel } from './AppLogsPanel';

// Hub shell: sidebar ít chữ (icon + nhãn ngắn), mỗi section một panel
// tập trung. Thiếu access-hub/admin thì panel 403 gọn, backend vẫn
// enforce 403 cho mọi /api/hub/**.

const SECTION_ICONS: Record<HubSection, ReactElement> = {
  instances: <InboxOutlined aria-hidden />,
  jobs: <ToolOutlined aria-hidden />,
  deployments: <CloudUploadOutlined aria-hidden />,
  content: <FileOutlined aria-hidden />,
  indexes: <DatabaseOutlined aria-hidden />,
  identity: <SafetyCertificateOutlined aria-hidden />,
  audit: <UnorderedListOutlined aria-hidden />,
  logs: <FileTextOutlined aria-hidden />,
  housekeeping: <ClearOutlined aria-hidden />,
};

export function HubShell({ identity }: { identity: Identity }) {
  const [section, setSection] = useState<HubSection>('instances');
  const [overview, setOverview] = useState<HubOverview | null>(null);
  const allowed = canAccessHub(identity.groups);

  useEffect(() => {
    if (!allowed) {
      setOverview(null);
      return undefined;
    }
    let cancelled = false;
    hubApi.overview(identity)
      .then((loaded) => { if (!cancelled) setOverview(loaded); })
      .catch(() => { if (!cancelled) setOverview(null); });
    return () => { cancelled = true; };
  }, [identity, allowed, section]);

  if (!allowed) {
    return (
      <div className="hub-forbidden" role="alert">
        <SafetyCertificateOutlined aria-hidden />
        <strong>403</strong>
        <span className="muted">{tr('hub.accessHub')}</span>
      </div>
    );
  }

  const badge = (value: HubSection): number | null => {
    if (!overview) return null;
    switch (value) {
      case 'instances':
        return overview.instances.cases + overview.instances.processes;
      case 'jobs':
        return overview.jobs.deadletter ?? 0;
      case 'deployments':
        return overview.deployments;
      case 'content':
        return overview.contentItems;
      case 'indexes':
        return overview.index.total;
      default:
        return null;
    }
  };

  return (
    <div className="hub-shell">
      <nav className="hub-sidebar" aria-label={tr('common.hub')}>
        {HUB_SECTIONS.map((value) => {
          const count = badge(value);
          return (
            <button key={value} type="button"
              className={`hub-nav${section === value ? ' active' : ''}`}
              aria-current={section === value ? 'page' : undefined}
              onClick={() => setSection(value)}>
              {SECTION_ICONS[value]}
              <span>{HUB_SECTION_LABELS[value]}</span>
              {count != null && (
                <span className={`hub-badge${value === 'jobs' && count > 0
                  ? ' danger' : ''}`}>
                  {count}
                </span>
              )}
            </button>
          );
        })}
      </nav>
      <main className="hub-main">
        {section === 'instances' && <InstancesPanel identity={identity} />}
        {section === 'jobs' && <JobsPanel identity={identity} />}
        {section === 'deployments' && (
          <DeploymentsPanel identity={identity} />
        )}
        {section === 'content' && <ContentPanel identity={identity} />}
        {section === 'indexes' && <IndexesPanel identity={identity} />}
        {section === 'identity' && <IdentityPanel identity={identity} />}
        {section === 'audit' && <AuditPanel identity={identity} />}
        {section === 'logs' && <AppLogsPanel identity={identity} />}
        {section === 'housekeeping' && (
          <HousekeepingPanel identity={identity} />
        )}
      </main>
    </div>
  );
}
