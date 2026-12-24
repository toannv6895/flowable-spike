import { t as tr } from '../../i18n';
import { ReactElement, useEffect, useState } from 'react';
import {
  ClearOutlined, CloudUploadOutlined, DatabaseOutlined, FileOutlined, InboxOutlined,
  FileTextOutlined, HeartOutlined, SafetyCertificateOutlined,
  TableOutlined, ToolOutlined, UnorderedListOutlined,
  SlidersOutlined, WarningOutlined,
  ClearOutlined, CloudUploadOutlined, DatabaseOutlined, FileOutlined, GlobalOutlined, InboxOutlined,
  FileTextOutlined, LockOutlined, SafetyCertificateOutlined, ToolOutlined,
  UnorderedListOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { HubOverview, hubApi } from './api';
import { toastWarning } from '../ui';
import {
  HUB_SECTION_LABELS, HubSection, canAccessHub, canWriteEnvironment,
  hubHash, resolveHubHash, visibleHubSections,
} from './logic';
import { InstancesPanel } from './InstancesPanel';
import { JobsPanel } from './JobsPanel';
import { DeploymentsPanel } from './DeploymentsPanel';
import { ContentPanel } from './ContentPanel';
import { AuditPanel, IdentityPanel, IndexesPanel } from './AdminPanels';
import { HousekeepingPanel } from './HousekeepingPanel';
import { AppLogsPanel } from './AppLogsPanel';
import { SecurityPanel } from './SecurityPanel';
import {
  DataPanelsPanel, GlobalCommandSearch, HealthPanel,
  IncidentsPanel, TenantVariablesPanel,
} from './ParityPanels';
import { EnvironmentPanel } from './EnvironmentPanel';
import { Btn } from '../../ui';
// Hub shell: sidebar ít chữ (icon + nhãn ngắn), mỗi section một panel
// tập trung. Thiếu access-hub/admin thì panel 403 gọn, backend vẫn
// enforce 403 cho mọi /api/hub/**.

const SECTION_ICONS: Record<HubSection, ReactElement> = {
  health: <HeartOutlined aria-hidden />,
  incidents: <WarningOutlined aria-hidden />,
  'tenant-variables': <SlidersOutlined aria-hidden />,
  panels: <TableOutlined aria-hidden />,
  instances: <InboxOutlined aria-hidden />,
  jobs: <ToolOutlined aria-hidden />,
  deployments: <CloudUploadOutlined aria-hidden />,
  content: <FileOutlined aria-hidden />,
  indexes: <DatabaseOutlined aria-hidden />,
  identity: <SafetyCertificateOutlined aria-hidden />,
  audit: <UnorderedListOutlined aria-hidden />,
  logs: <FileTextOutlined aria-hidden />,
  housekeeping: <ClearOutlined aria-hidden />,
  security: <LockOutlined aria-hidden />,
  environment: <GlobalOutlined aria-hidden />,
};

export function HubShell({ identity }: { identity: Identity }) {
  const sections = visibleHubSections(identity.groups);
  const [section, setSection] = useState<HubSection>(() =>
    resolveHubHash(window.location.hash, sections)?.section
      ?? sections[0] ?? 'instances');
  const [overview, setOverview] = useState<HubOverview | null>(null);
  const allowed = canAccessHub(identity.groups);
  // Mobile: nav một hàng cuộn ngang có cue (bóng mép phải + thanh
  // cuộn mỏng) thay vì quấn 3 hàng đẩy nội dung xuống (S9-H3).
  // Component tự quyết theo bề rộng vì lớp CSS chung do agent khác giữ.
  const [narrow, setNarrow] = useState(
    () => window.matchMedia('(max-width: 900px)').matches);
  useEffect(() => {
    const mq = window.matchMedia('(max-width: 900px)');
    const onChange = () => setNarrow(mq.matches);
    mq.addEventListener('change', onChange);
    return () => mq.removeEventListener('change', onChange);
  }, []);

  // Deep-link: reload/back/share keep the section (wave1b adv-4).
  // Bare #/hub, a section the role cannot read, and a broken
  // section all resolve inside Hub (adv-1/ui-2/ui-6/adv-8): the
  // hash is corrected to the section actually shown and a broken
  // link is reported as a broken link, never as missing
  // permission on Design Home.
  useEffect(() => {
    const applyHash = () => {
      const route = resolveHubHash(window.location.hash,
        visibleHubSections(identity.groups));
      if (!route) return;
      setSection(route.section);
      if (window.location.hash !== route.hash) {
        window.history.replaceState(null, '', route.hash);
      }
      if (route.badLink) toastWarning(tr('hub.badLink'), 10);
    };
    applyHash();
    window.addEventListener('hashchange', applyHash);
    return () => window.removeEventListener('hashchange', applyHash);
  }, [identity.groups]);
  useEffect(() => {
    if (!sections.includes(section) && sections[0]) {
      setSection(sections[0]);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity.groups]);
  const openSection = (value: HubSection) => {
    setSection(value);
    if (window.location.hash !== hubHash(value)) {
      window.history.pushState(null, '', hubHash(value));
    }
  };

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
        <strong>{tr('hub.forbiddenTitle')}</strong>
        <span className="muted">{tr('hub.forbiddenHint')}</span>
      </div>
    );
  }

  // One badge semantics (ui-9): needs attention. Only dead-letter
  // jobs qualify; section totals live inside each section, not as
  // look-alike badges with four different meanings. Hidden at 0.
  const badge = (value: HubSection): number | null => {
    if (value !== 'jobs' || !overview) return null;
    const deadletter = overview.jobs?.deadletter ?? 0;
    return deadletter > 0 ? deadletter : null;
  };

  return (
    <div data-region="hub.shell" className="hub-shell">
      <nav className="hub-sidebar" aria-label={tr('common.hub')}
        style={narrow ? {
          flexWrap: 'nowrap', overflowX: 'auto', scrollbarWidth: 'thin',
          paddingBottom: 4,
          boxShadow: 'inset -16px 0 12px -12px rgba(36,49,58,.35)',
        } : { alignSelf: 'start' }}>
        <GlobalCommandSearch identity={identity} />
        {sections.map((value) => {
          const count = badge(value);
          return (
            <Btn variant="ghost" key={value} type="button"
              className={`hub-nav${section === value ? ' active' : ''}`}
              style={narrow
                ? { flex: '0 0 auto', whiteSpace: 'nowrap', width: 'auto' }
                : undefined}
              aria-current={section === value ? 'page' : undefined}
              onClick={() => openSection(value)}>
              {SECTION_ICONS[value]}
              <span>{HUB_SECTION_LABELS[value]}</span>
              {count != null && (
                <span className="hub-badge danger"
                  title={tr('hub.badgeNeedsAttention')}>
                  {count}
                </span>
              )}
            </Btn>
          );
        })}
      </nav>
      {/* Ít mục: khung chính ôm nội dung, không kéo viền tới đáy
          màn hình để lại khoảng trống chết trong khung (S9-H1). */}
      <main className="hub-main" style={{ alignSelf: 'start', width: '100%' }}>
        {section === 'health' && <HealthPanel identity={identity} />}
        {section === 'incidents' && (
          <IncidentsPanel identity={identity} />
        )}
        {section === 'tenant-variables' && (
          <TenantVariablesPanel identity={identity} />
        )}
        {section === 'panels' && (
          <DataPanelsPanel identity={identity} />
        )}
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
        {section === 'security' && <SecurityPanel identity={identity} />}
        {section === 'environment' && (
          <EnvironmentPanel identity={identity}
            canWrite={canWriteEnvironment(identity.groups)} />
        )}
      </main>
    </div>
  );
}
