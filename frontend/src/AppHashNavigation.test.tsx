// @vitest-environment jsdom
import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import App from './App';
import { resolveHashArea } from './components/workspaceapp/logic';

(globalThis as Record<string, unknown>).IS_REACT_ACT_ENVIRONMENT = true;

for (const key of ['localStorage', 'sessionStorage'] as const) {
  const data = new Map<string, string>();
  const storage: Storage = {
    get length() { return data.size; },
    clear: () => data.clear(),
    getItem: (k) => (data.has(k) ? data.get(k)! : null),
    key: (i) => Array.from(data.keys())[i] ?? null,
    removeItem: (k) => { data.delete(k); },
    setItem: (k, v) => { data.set(k, String(v)); },
  };
  Object.defineProperty(globalThis, key, { configurable: true, value: storage });
}

vi.mock('./api/identitySession', () => ({
  loadIdentitySession: vi.fn(async () => ({ mode: 'dev', authenticated: true })),
  loginRedirectFor: vi.fn(() => null),
  startLogin: vi.fn(),
  startSamlLogin: vi.fn(),
}));

vi.mock('./api/rbacPermissions', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./api/rbacPermissions')>()),
  useMyPermissions: () => ({ status: 'ready', permissions: new Set<string>() }),
  visibleAreas: () => ({ design: true, work: true, hub: true, inspect: true }),
  visibleDesignViews: () => [
    'models', 'records', 'graphs', 'org', 'identity', 'ledger', 'logs', 'import',
  ],
  visibleWorkSections: () => ['inbox', 'documents'],
}));

vi.mock('./components/DesignShell', () => ({
  DesignShell: (props: { onOpenDocument: (item: unknown) => void }) => (
    <div data-testid="design-shell">
      <button type="button" data-testid="open-doc"
        onClick={() => props.onOpenDocument({ id: 'doc-1' })}>
        open
      </button>
    </div>
  ),
}));

vi.mock('./components/WorkPanel', () => ({
  WorkPanel: () => <div data-testid="work-shell" />,
}));

vi.mock('./components/IdentityBar', () => ({
  IdentityBar: () => <div />,
}));

vi.mock('./components/EnvironmentPanel', () => ({
  EnvironmentBanner: () => null,
}));

let container: HTMLDivElement;
let root: Root | null = null;

async function mountAt(hash: string) {
  window.history.replaceState(null, '', hash);
  await act(async () => {
    root = createRoot(container);
    root.render(<App />);
  });
}

async function click(el: Element) {
  await act(async () => {
    (el as HTMLButtonElement).click();
  });
}

beforeEach(() => {
  localStorage.clear();
  container = document.createElement('div');
  document.body.appendChild(container);
});

afterEach(async () => {
  await act(async () => { root?.unmount(); });
  root = null;
  container.remove();
});

describe('App hash navigation', () => {
  it('writes a design hash when the Design tab takes the screen from Work', async () => {
    await mountAt('#/work');
    expect(container.querySelector('[data-testid="work-shell"]')).not.toBeNull();

    await click(container.querySelector('.design-menu-wrap > button.tab')!);

    expect(container.querySelector('[data-testid="design-shell"]')).not.toBeNull();
    expect(resolveHashArea(window.location.hash)?.area).toBe('design');
  });

  it('replaces a model deep link hash when a Design utility is chosen', async () => {
    await mountAt('#/design/bpmn/Order');
    await click(container.querySelector('.design-menu-wrap > button.tab')!);
    const items = Array.from(
      container.querySelectorAll<HTMLButtonElement>('[role="menuitem"]'),
    );
    const orgItem = items.find((b) => !b.classList.contains('active'))!;
    await click(orgItem);

    expect(container.querySelector('[data-testid="design-shell"]')).not.toBeNull();
    expect(window.location.hash).toBe('#/design');
  });

  it('writes a work hash when opening a document from Design', async () => {
    await mountAt('#/design/recordType/Order');
    await click(container.querySelector('[data-testid="open-doc"]')!);

    expect(container.querySelector('[data-testid="work-shell"]')).not.toBeNull();
    expect(resolveHashArea(window.location.hash)?.area).toBe('work');
  });
});
