import { t as tr } from '../../i18n';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Modal, Segmented } from 'antd';
import {
  CheckSquareOutlined, InboxOutlined, RocketOutlined,
  SearchOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { friendlyError } from '../errorText';
import { Btn, CheckboxField, TextField } from '../../ui';
import { HubEmpty, HubError, HubPager, MetaRow, StatusTag }
  from './shared';
import {
  GlobalSearchItem, HubBatch, HubIncident, HubPanelItem,
  HubPanelKind, HubSystemInfo, TenantVariable, hubParityApi,
} from './parityApi';
import {
  displayName, healthTone, isTenantVarKey, isUnavailable,
} from './parityLogic';
import {
  can, hasPermission, hubSearchTypeVisible, usePermissions,
} from '../../api/rbacPermissions';

// Panel Hub parity 2026-12-24: API chưa hợp nhất -> empty trung
// tính (không fake row, không raw error/HTTP/UUID).

function useLoad<T>(load: () => Promise<T>, deps: unknown[]) {
  const [data, setData] = useState<T | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [unavailable, setUnavailable] = useState(false);
  const [loading, setLoading] = useState(true);
  const seq = useRef(0);
  const reload = useCallback(() => {
    const token = ++seq.current;
    setLoading(true);
    load().then((value) => {
      if (seq.current !== token) return;
      setData(value); setError(null); setUnavailable(false);
    }).catch((e) => {
      if (seq.current !== token) return;
      setData(null);
      setUnavailable(isUnavailable(e));
      setError(isUnavailable(e) ? null : friendlyError(e));
    }).finally(() => {
      if (seq.current === token) setLoading(false);
    });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, deps);
  useEffect(reload, [reload]);
  return { data, error, unavailable, loading, reload };
}

export function HealthPanel({ identity }: { identity: Identity }) {
  const { data, error, unavailable, loading, reload } =
    useLoad<HubSystemInfo>(
      () => hubParityApi.systemInfo(identity), [identity]);
  const counts = data?.counts ?? {};
  const sum = (...values: (number | undefined)[]) =>
    values.every((v) => v === undefined)
      ? undefined
      : values.reduce<number>((total, v) => total + (v ?? 0), 0);
  const cards: [string, number | undefined][] = [
    [tr('hub.healthInstances'),
      sum(counts.instances?.cases, counts.instances?.processes)],
    [tr('hub.healthJobs'),
      sum(counts.jobs?.executable, counts.jobs?.timer,
        counts.jobs?.suspended, counts.jobs?.deadletter)],
    [tr('hub.healthDeadLetter'), counts.deadLetter],
    [tr('hub.healthDeployments'), counts.deployments],
  ];
  const health: [string, string | undefined][] = [
    [tr('hub.healthDb'), data?.health?.db],
    [tr('hub.healthEngine'), data?.health?.engine],
    [tr('hub.healthIndex'), data?.health?.index],
  ];
  return (
    <section className="hub-panel" aria-label={tr('hub.healthTitle')}>
      <div className="hub-filters">
        <strong>{tr('hub.healthTitle')}</strong>
        <Btn variant="secondary" size="sm" onClick={reload}>
          {tr('common.refresh')}
        </Btn>
      </div>
      <HubError error={error} />
      {loading && <p className="muted">{tr('common.loading')}…</p>}
      {!loading && (unavailable || !data) && !error && (
        <HubEmpty text={tr('hub.healthEmpty')} />
      )}
      {data && (
        <>
          <div className="hub-cards">
            {cards.map(([label, value]) => (
              <div className="hub-card" key={label}>
                <span className="muted">{label}</span>
                <strong>{value ?? '—'}</strong>
              </div>
            ))}
          </div>
          <div className="hub-detail">
            {health.map(([label, value]) => (
              <MetaRow key={label} label={label}>
                <span className="inspect-chip">
                  {healthTone(value) === 'ok' ? tr('hub.healthOk')
                    : healthTone(value) === 'bad'
                      ? tr('hub.healthDegraded')
                      : tr('hub.healthUnknown')}
                </span>
              </MetaRow>
            ))}
            {data.version && (
              <MetaRow label={tr('hub.healthVersion')}>
                {data.version}
              </MetaRow>
            )}
            {data.startedAt && (
              <MetaRow label={tr('hub.healthStarted')}>
                {new Date(data.startedAt).toLocaleString()}
              </MetaRow>
            )}
          </div>
        </>
      )}
    </section>
  );
}

export function TenantVariablesPanel(
    { identity }: { identity: Identity }) {
  const { permissions } = usePermissions(identity);
  const canWrite = can(permissions, 'hubTenantVariableWrite');
  const [key, setKey] = useState('');
  const [value, setValue] = useState('');
  const [sensitive, setSensitive] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const { data, error, unavailable, loading, reload } =
    useLoad<TenantVariable[]>(
      () => hubParityApi.listTenantVariables(identity), [identity]);
  const save = async () => {
    if (!isTenantVarKey(key)) {
      setNotice(tr('hub.tenantVarInvalidKey'));
      return;
    }
    try {
      await hubParityApi.putTenantVariable(
        identity, key.trim(), value, sensitive);
      setKey(''); setValue(''); setSensitive(false);
      setNotice(tr('hub.tenantVarSaved'));
      reload();
    } catch (e) {
      setNotice(isUnavailable(e)
        ? tr('common.unavailable') : friendlyError(e));
    }
  };
  const remove = (item: TenantVariable) => {
    Modal.confirm({
      title: tr('hub.tenantVarDeleteConfirm', [item.key]),
      okButtonProps: { danger: true },
      onOk: async () => {
        await hubParityApi.deleteTenantVariable(identity, item.key);
        reload();
      },
    });
  };
  return (
    <section className="hub-panel"
      aria-label={tr('hub.sectionTenantVariables')}>
      <HubError error={error} />
      {notice && <p className="muted" role="status">{notice}</p>}
      {canWrite && (
        <div className="hub-filters">
          <TextField value={key} placeholder={tr('hub.tenantVarKey')}
            aria-label={tr('hub.tenantVarKey')}
            onChange={(e) => setKey(e.target.value)} />
          <TextField value={value} type={sensitive ? 'password' : 'text'}
            placeholder={tr('hub.tenantVarValue')}
            aria-label={tr('hub.tenantVarValue')}
            onChange={(e) => setValue(e.target.value)} />
          <CheckboxField label={tr('hub.tenantVarSensitive')}
            checked={sensitive}
            onChange={(e) => setSensitive(e.target.checked)} />
          <Btn variant="primary" disabled={!key.trim()} onClick={save}>
            {tr('hub.tenantVarSave')}
          </Btn>
        </div>
      )}
      {loading && <p className="muted">{tr('common.loading')}…</p>}
      {!loading && (!data || data.length === 0) && !error && (
        <HubEmpty text={unavailable
          ? tr('common.unavailable') : tr('hub.tenantVarEmpty')} />
      )}
      <div className="hub-list">
        {(data ?? []).map((item) => (
          <div className="hub-row" key={item.key}>
            <div className="hub-row-main hub-row-static">
              <strong>{item.key}</strong>
              <span className="muted">
                {item.sensitive ? tr('hub.tenantVarMasked')
                  : (item.value ?? '—')}
                {item.updatedBy
                  ? ` · ${tr('hub.tenantVarUpdatedBy')} ${item.updatedBy}`
                  : ''}
              </span>
            </div>
            {canWrite && (
              <Btn variant="danger" size="sm"
                onClick={() => remove(item)}>
                {tr('hub.actionDelete')}
              </Btn>
            )}
          </div>
        ))}
      </div>
    </section>
  );
}

const PANEL_LABELS: Record<HubPanelKind, () => string> = {
  decisions: () => tr('hub.panelDecisions'),
  'master-data': () => tr('hub.panelMasterData'),
  'form-instances': () => tr('hub.panelFormInstances'),
  'action-instances': () => tr('hub.panelActionInstances'),
  'sequence-values': () => tr('hub.panelSequenceValues'),
  'sla-audit': () => tr('hub.panelSlaAudit'),
};

export function DataPanelsPanel({ identity }: { identity: Identity }) {
  const { permissions } = usePermissions(identity);
  // Panel con: grant tường minh trong groups, hoặc proxy
  // reader/hub-admin (content+batch) thấy mọi panel như backend
  // reader/operator. Registry chưa có hub:panel:*.
  const groupPanels = identity.groups.split(',')
    .map((g) => g.trim())
    .filter((g) => /^hub:panel:[a-z-]+:read$/.test(g))
    .map((g) => g.split(':')[2]);
  const proxyPanels = hasPermission(permissions, 'hub:content:read')
    && hasPermission(permissions, 'hub:batch:read');
  const panels = (['decisions', 'master-data', 'form-instances',
    'action-instances', 'sequence-values', 'sla-audit'] as const)
    .filter((panel) => (proxyPanels
      || groupPanels.includes(panel))
      // Panel kiểm toán SLA cần quyền SLA như cổng backend.
      && (panel !== 'sla-audit'
        || hasPermission(permissions, 'sla:sla:view'))
    ) as HubPanelKind[];
  const [panel, setPanel] = useState<HubPanelKind>(
    panels[0] ?? 'decisions');
  const active = panels.includes(panel) ? panel : panels[0];
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);
  const [selected, setSelected] = useState<HubPanelItem | null>(null);
  const { data, error, unavailable, loading } = useLoad(
    () => active
      ? hubParityApi.panel(identity, active,
          { q: q.trim() || undefined, page, perPage: 20 })
      : Promise.resolve(null),
    [identity, active, q, page]);
  if (!active) return <HubEmpty text={tr('common.unavailable')} />;
  return (
    <section className="hub-panel" aria-label={tr('hub.sectionPanels')}>
      <div style={{ overflowX: 'auto', marginBottom: 12 }}>
        <Segmented value={active} aria-label={tr('hub.sectionPanels')}
          onChange={(v) => {
            setPanel(v as HubPanelKind); setPage(0); setSelected(null);
          }}
          options={panels.map((p) => ({
            value: p, label: PANEL_LABELS[p](),
          }))} />
      </div>
      <div className="hub-filters">
        <TextField value={q} placeholder={tr('hub.panelSearch')}
          aria-label={tr('hub.panelSearch')}
          onChange={(e) => { setQ(e.target.value); setPage(0); }} />
      </div>
      <HubError error={error} />
      {loading && <p className="muted">{tr('common.loading')}…</p>}
      {!loading && !error && (unavailable
          || data?.sourceAvailable === false) && (
        <HubEmpty text={tr('hub.panelSourceUnavailable')} />
      )}
      {!loading && !error && !unavailable
          && data?.sourceAvailable !== false
          && (data?.items.length ?? 0) === 0 && (
        <HubEmpty text={tr('hub.panelEmpty')} />
      )}
      <div className="hub-list">
        {(data?.items ?? []).map((item) => (
          <div className="hub-row" key={item.id}>
            <button type="button" className="hub-row-main"
              onClick={() => setSelected(item)}>
              <strong>{displayName(item.name)}</strong>
              <span className="muted">
                {item.createdAt
                  ? new Date(item.createdAt).toLocaleString() : ''}
              </span>
            </button>
            {item.status && <StatusTag status={item.status} />}
          </div>
        ))}
      </div>
      {data && (
        <HubPager page={page} perPage={20} total={data.total}
          onPage={setPage} />
      )}
      <Modal open={Boolean(selected)} footer={null}
        title={tr('hub.panelDetail')}
        onCancel={() => setSelected(null)}>
        {selected && (
          <div className="hub-detail">
            <MetaRow label={PANEL_LABELS[active]()}>
              {displayName(selected.name)}
            </MetaRow>
            {selected.status && (
              <MetaRow label={tr('hub.businessStatus')}>
                <StatusTag status={selected.status} />
              </MetaRow>
            )}
            {Object.entries(selected.detail ?? {})
              .filter(([k]) => !/id$|uuid/i.test(k))
              .slice(0, 12)
              .map(([k, v]) => (
                <MetaRow key={k} label={k}>
                  {typeof v === 'object'
                    ? JSON.stringify(v) : String(v ?? '—')}
                </MetaRow>
              ))}
          </div>
        )}
      </Modal>
    </section>
  );
}

export function IncidentsPanel({ identity }: { identity: Identity }) {
  const [tab, setTab] = useState<'incidents' | 'batches'>('incidents');
  const [page, setPage] = useState(0);
  const incidents = useLoad(
    () => hubParityApi.incidents(identity, { page, perPage: 20 }),
    [identity, page]);
  const batches = useLoad(
    () => hubParityApi.batches(identity, { page, perPage: 20 }),
    [identity, page]);
  const current = tab === 'incidents' ? incidents : batches;
  return (
    <section className="hub-panel"
      aria-label={tr('hub.sectionIncidents')}>
      <div style={{ overflowX: 'auto', marginBottom: 12 }}>
        <Segmented value={tab} aria-label={tr('hub.sectionIncidents')}
          onChange={(v) => {
            setTab(v as typeof tab); setPage(0);
          }}
          options={[
            { value: 'incidents', label: tr('hub.sectionIncidents') },
            { value: 'batches', label: tr('hub.batches') },
          ]} />
      </div>
      <HubError error={current.error} />
      {current.loading && (
        <p className="muted">{tr('common.loading')}…</p>
      )}
      {!current.loading && !current.error
          && (current.data?.items.length ?? 0) === 0 && (
        <HubEmpty text={current.unavailable
          ? tr('common.unavailable')
          : tab === 'incidents'
            ? tr('hub.incidentsEmpty') : tr('hub.batchesEmpty')} />
      )}
      <div className="hub-list">
        {tab === 'incidents'
          && (incidents.data?.items ?? []).map(
            (item: HubIncident) => (
              <div className="hub-row" key={item.id}>
                <div className="hub-row-main hub-row-static">
                  <strong>{displayName(item.name)}</strong>
                  <span className="muted">
                    {item.source === 'dead-letter'
                      ? tr('hub.incidentSourceDead')
                      : tr('hub.incidentSourceFailed')}
                    {item.exception ? ` · ${item.exception}` : ''}
                  </span>
                </div>
                {item.status && <StatusTag status={item.status} />}
              </div>
            ))}
        {tab === 'batches'
          && (batches.data?.items ?? []).map((item: HubBatch) => (
            <div className="hub-row" key={item.id}>
              <div className="hub-row-main hub-row-static">
                <strong>{displayName(item.name)}</strong>
                <span className="muted">
                  {item.completed != null && item.total != null
                    ? `${item.completed}/${item.total}` : ''}
                </span>
              </div>
              {item.status && <StatusTag status={item.status} />}
            </div>
          ))}
      </div>
      {current.data && (
        <HubPager page={page} perPage={20}
          total={current.data.total} onPage={setPage} />
      )}
    </section>
  );
}

const SEARCH_ICONS: Record<string, React.ReactNode> = {
  case: <InboxOutlined aria-hidden />,
  process: <RocketOutlined aria-hidden />,
  task: <CheckSquareOutlined aria-hidden />,
};

/** Cmd-K / Ctrl-K toàn cục trong Hub + Inspect; Work đã có Ctrl-K. */
export function GlobalCommandSearch(
    { identity }: { identity: Identity }) {
  const { permissions } = usePermissions(identity);
  const [open, setOpen] = useState(false);
  const [q, setQ] = useState('');
  const [items, setItems] = useState<GlobalSearchItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        setOpen((v) => !v);
      }
    };
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, []);
  useEffect(() => {
    if (!open) return undefined;
    setLoading(true);
    const timer = setTimeout(() => {
      hubParityApi.globalSearch(identity, q.trim())
        .then((page) => { setItems(page.items ?? []); setFailed(false); })
        .catch(() => { setItems([]); setFailed(true); })
        .finally(() => setLoading(false));
    }, 250);
    return () => clearTimeout(timer);
  }, [identity, open, q]);
  // Kết quả thuộc section không có quyền Xem bị ẩn hoàn toàn.
  const visibleItems = items.filter((item) =>
    hubSearchTypeVisible(permissions, item.type, identity.groups));
  const openItem = (item: GlobalSearchItem) => {
    setOpen(false);
    // Mục từ /api/hub/search mở đúng section Hub của nó.
    const hubSection: Record<string, string> = {
      'tenant-variables': 'tenant-variables',
      incidents: 'incidents',
      decisions: 'panels', 'master-data': 'panels',
      'form-instances': 'panels', 'sla-audit': 'panels',
    };
    if (hubSection[item.type]) {
      window.location.hash = `#/hub/${hubSection[item.type]}`;
      return;
    }
    const type = item.type === 'case' ? 'case' : 'process';
    window.location.hash = item.type === 'task'
      ? '#/work' : `#/inspect/${type}/${encodeURIComponent(item.id)}`;
  };
  const itemKindLabel = (item: GlobalSearchItem): string => {
    const labels: Record<string, string> = {
      case: tr('common.case'), task: tr('common.task'),
      process: tr('common.process'),
      'tenant-variables': tr('hub.sectionTenantVariables'),
      incidents: tr('hub.sectionIncidents'),
      decisions: tr('hub.panelDecisions'),
      'master-data': tr('hub.panelMasterData'),
      'form-instances': tr('hub.panelFormInstances'),
      'sla-audit': tr('hub.panelSlaAudit'),
    };
    return labels[item.type] ?? tr('hub.globalSearch');
  };
  return (
    <>
      <Btn variant="ghost" size="sm"
        aria-label={tr('hub.globalSearchOpen')}
        title={`${tr('hub.globalSearchOpen')} (⌘K)`}
        onClick={() => setOpen(true)}>
        <SearchOutlined aria-hidden /> ⌘K
      </Btn>
      <Modal open={open} footer={null} width={640}
        title={tr('hub.globalSearch')}
        onCancel={() => setOpen(false)} destroyOnHidden>
        <TextField autoFocus value={q}
          placeholder={tr('hub.globalSearchHint')}
          aria-label={tr('hub.globalSearch')}
          onChange={(e) => setQ(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === 'Enter' && visibleItems[0]) openItem(visibleItems[0]);
          }} />
        <div className="gsearch-results" role="listbox"
          aria-label={tr('hub.globalSearch')}>
          {visibleItems.map((item) => (
            <Btn variant="ghost" key={`${item.type}-${item.id}`}
              role="option" aria-selected={false}
              className="reports-item" onClick={() => openItem(item)}>
              <span className="gsearch-icon">
                {SEARCH_ICONS[item.type]
                  ?? <SearchOutlined aria-hidden />}
              </span>
              <span className="reports-item-main">
                <strong>
                  {displayName(item.name ?? item.title
                    ?? item.definitionName)}
                </strong>
                <span className="muted">{itemKindLabel(item)}</span>
              </span>
              {item.status === 'sensitive' && (
                <span className="inspect-chip">
                  {tr('hub.tenantVarMasked')}
                </span>
              )}
              {item.status && item.status !== 'plain'
                && item.status !== 'sensitive'
                && <StatusTag status={item.status} />}
            </Btn>
          ))}
          {!loading && visibleItems.length === 0 && (
            <HubEmpty text={failed
              ? tr('common.unavailable')
              : tr('hub.globalSearchEmpty')} />
          )}
          {loading && <p className="muted">{tr('common.loading')}…</p>}
        </div>
      </Modal>
    </>
  );
}
