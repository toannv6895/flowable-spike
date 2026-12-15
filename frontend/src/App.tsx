import { lazy, Suspense, useEffect, useState } from 'react';
import { Identity } from './api/types';
import { DesignShell } from './components/DesignShell';
import { IdentityBar } from './components/IdentityBar';
import { AppstoreOutlined, InboxOutlined, PartitionOutlined } from '@ant-design/icons';

const WorkPanel = lazy(() =>
  import('./components/WorkPanel').then((m) => ({ default: m.WorkPanel })),
);

// Orchestrate Studio shell: top navigation Design | Work. Design hosts the
// workspace/app/model registry with every existing editor embedded; Work is
// the unchanged operator inbox. Identity bar (tenant/user/groups stand-in
// for OIDC) stays visible in both.

type Area = 'design' | 'work';

const IDENTITY_STORAGE_KEY = 'service-registry-identity';

function loadIdentity(): Identity {
  try {
    const raw = localStorage.getItem(IDENTITY_STORAGE_KEY);
    if (raw) return { tenant: 'default', user: 'olivia', groups: 'access-forms,approvers', ...JSON.parse(raw) };
  } catch {
    // fall through to defaults
  }
  // Mặc định khớp identity seed backend (olivia thuộc access-forms + approvers)
  // để inbox mine/claim thấy task candidateGroups=approvers ngay.
  return { tenant: 'default', user: 'olivia', groups: 'access-forms,approvers' };
}

export default function App() {
  const [identity, setIdentity] = useState<Identity>(loadIdentity);
  const [area, setArea] = useState<Area>('design');

  useEffect(() => {
    localStorage.setItem(IDENTITY_STORAGE_KEY, JSON.stringify(identity));
  }, [identity]);

  return (
    <div className="app">
      <header className="topbar">
        <div className="brand">
          <h1><PartitionOutlined aria-hidden /> Orchestrate Studio</h1>
        </div>
        <nav className="tabs topbar-nav" aria-label="Khu vực chính">
          <button type="button" className={`tab${area === 'design' ? ' active' : ''}`}
            onClick={() => setArea('design')}>
            <AppstoreOutlined aria-hidden /> Design
          </button>
          <button type="button" className={`tab${area === 'work' ? ' active' : ''}`}
            onClick={() => setArea('work')}>
            <InboxOutlined aria-hidden /> Work
          </button>
        </nav>
        <IdentityBar identity={identity} onChange={setIdentity} />
      </header>

      {area === 'design' && <DesignShell identity={identity} />}
      {area === 'work' && (
        <Suspense fallback={<p className="muted">Loading work…</p>}>
          <WorkPanel identity={identity} />
        </Suspense>
      )}
    </div>
  );
}
