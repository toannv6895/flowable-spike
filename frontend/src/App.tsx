import { lazy, Suspense, useEffect, useState } from 'react';
import { Identity } from './api/types';
import { DesignShell } from './components/DesignShell';
import { IdentityBar } from './components/IdentityBar';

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
          <h1>Orchestrate Studio</h1>
          <p>Thiết kế quy trình, form, dịch vụ và SLA trong Design; vận hành task/case trong Work</p>
        </div>
        <IdentityBar identity={identity} onChange={setIdentity} />
      </header>

      <nav className="tabs" aria-label="Khu vực chính">
        <button type="button" className={`tab${area === 'design' ? ' active' : ''}`}
          onClick={() => setArea('design')}>
          Design
        </button>
        <button type="button" className={`tab${area === 'work' ? ' active' : ''}`}
          onClick={() => setArea('work')}>
          Work
        </button>
      </nav>

      {area === 'design' && <DesignShell identity={identity} />}
      {area === 'work' && (
        <Suspense fallback={<p className="muted">Loading work…</p>}>
          <WorkPanel identity={identity} />
        </Suspense>
      )}
    </div>
  );
}
