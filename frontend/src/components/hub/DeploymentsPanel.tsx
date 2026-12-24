import { t as tr } from '../../i18n';
import { useCallback, useEffect, useState } from 'react';
import { Button, Checkbox, Drawer, Input, Select, Tag } from 'antd';
import {
  CodeOutlined, DeleteOutlined, PauseCircleOutlined,
  PlayCircleOutlined, SearchOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { IconBtn, toastError, toastSuccess, RefreshBtn } from '../ui';
import { HubDeployment, hubApi } from './api';
import { formatDateTime, hasHubPermission, shortTechId } from './logic';
import {
  HubEmpty, HubError, HubPager, MetaRow, confirmWithReason,
} from './shared';
import { Btn } from '../../ui';
const PER_PAGE = 20;

function deploymentTitle(deployment: HubDeployment): string {
  return deployment.name?.trim()
    || deployment.definitions?.[0]?.name?.trim()
    || deployment.definitions?.[0]?.key
    || 'Deployment';
}

export function DeploymentsPanel({ identity }: { identity: Identity }) {
  const canWrite = hasHubPermission(identity.groups, 'hub:deployment:delete');
  const [engine, setEngine] = useState('');
  const [query, setQuery] = useState('');
  const [page, setPage] = useState(0);
  const [items, setItems] = useState<HubDeployment[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [detail, setDetail] = useState<HubDeployment | null>(null);
  const [resource, setResource] = useState<
    { name: string; content: string } | null>(null);
  const [nonce, setNonce] = useState(0);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const result = await hubApi.listDeployments(identity, {
        engine: engine || undefined, q: query.trim() || undefined,
        page, perPage: PER_PAGE,
      });
      setItems(result.items);
      setTotal(result.total);
      setError(null);
    } catch (loadError) {
      setError(describeError(loadError));
    } finally {
      setLoading(false);
    }
  }, [identity, engine, query, page]);

  useEffect(() => {
    const timer = setTimeout(() => { void load(); }, 250);
    return () => clearTimeout(timer);
  }, [load, nonce]);

  const openDetail = async (deployment: HubDeployment) => {
    try {
      setResource(null);
      setDetail(await hubApi.deploymentDetail(
        identity, deployment.engine, deployment.id));
    } catch (detailError) {
      toastError(describeError(detailError));
    }
  };

  const openResource = async (deployment: HubDeployment, name?: string) => {
    try {
      setResource(await hubApi.deploymentResource(
        identity, deployment.engine, deployment.id, name));
    } catch (resourceError) {
      toastError(describeError(resourceError));
    }
  };

  const deleteDeployment = (deployment: HubDeployment) => {
    let cascade = false;
    confirmWithReason({
      title: `Delete ${deploymentTitle(deployment)}?`,
      danger: true,
      okText: tr('common.deleteb1cb'),
      extra: (
        <Checkbox onChange={(event) => { cascade = event.target.checked; }}>
          {tr('hub.cascadeInstances')}
        </Checkbox>
      ),
      onOk: async (reason) => {
        try {
          await hubApi.deploymentDelete(identity, deployment.engine,
            deployment.id, cascade, reason || undefined);
          toastSuccess(tr('hub.delete'));
          setDetail(null);
          setNonce((n) => n + 1);
        } catch (actionError) {
          toastError(describeError(actionError));
          throw actionError;
        }
      },
    });
  };

  const definitionAction = async (definitionId: string, action: string) => {
    try {
      await hubApi.definitionAction(identity, definitionId, action);
      toastSuccess(`${action}`);
      if (detail) await openDetail(detail);
      setNonce((n) => n + 1);
    } catch (actionError) {
      toastError(describeError(actionError));
    }
  };

  return (
    <section data-region="hub.deployments" className="hub-panel" aria-label={tr('hub.deployments')}>
      <div className="hub-filters">
        <Select className="hub-filter" value={engine} aria-label={tr('common.engine')}
          options={[
            { value: '', label: tr('common.engine') },
            { value: 'bpmn', label: 'BPMN' },
            { value: 'cmmn', label: 'CMMN' },
          ]}
          onChange={(value) => { setEngine(value); setPage(0); }} />
        <Input className="hub-search" placeholder={tr('hub.searchDeployments')} aria-label={tr('hub.searchDeployments')}
          prefix={<SearchOutlined aria-hidden />} value={query}
          onChange={(event) => { setQuery(event.target.value); setPage(0); }} />
        <RefreshBtn label={tr('hub.reload')} onClick={() => setNonce((n) => n + 1)} />
      </div>
      <HubError error={error} />
      <div className="hub-list" aria-busy={loading}>
        {items.map((deployment) => (
          <div key={`${deployment.engine}-${deployment.id}`} className="hub-row" data-row="true">
            <Btn variant="ghost" type="button" className="hub-row-main"
              onClick={() => { void openDetail(deployment); }}>
              <strong>{deploymentTitle(deployment)}</strong>
              <span className="muted">
                {(deployment.definitions ?? [])
                  .map((d) => `${d.key} v${d.version}`).join(' · ') || '—'}
              </span>
            </Btn>
            <span className="hub-row-meta muted">
              {formatDateTime(deployment.deploymentTime)}
            </span>
            <Tag>{deployment.engine.toUpperCase()}</Tag>
            <span className="hub-row-actions">
              <IconBtn label="XML"
                onClick={() => {
                  void openDetail(deployment)
                    .then(() => openResource(deployment));
                }}>
                <CodeOutlined aria-hidden />
              </IconBtn>
              {canWrite && (
              <IconBtn label={tr('common.deleteb1cb')} danger
                onClick={() => deleteDeployment(deployment)}>
                <DeleteOutlined aria-hidden />
              </IconBtn>)}
            </span>
          </div>
        ))}
        {!loading && items.length === 0 && <HubEmpty text="—" />}
      </div>
      <HubPager page={page} perPage={PER_PAGE} total={total}
        onPage={setPage} />

      <Drawer open={detail != null} onClose={() => setDetail(null)}
        width="min(640px, 100vw)"
        title={detail ? deploymentTitle(detail) : ''}>
        {detail && (
          <div className="hub-detail">
            <div className="hub-detail-head">
              <Tag>{detail.engine.toUpperCase()}</Tag>
              <span className="muted">
                {formatDateTime(detail.deploymentTime)}
              </span>
              <span className="hub-row-actions">
                <Button size="small" icon={<CodeOutlined aria-hidden />}
                  onClick={() => { void openResource(detail); }}>
                  XML
                </Button>
                {canWrite && (
                <Button size="small" danger
                  icon={<DeleteOutlined aria-hidden />}
                  onClick={() => deleteDeployment(detail)}>
                  {tr('common.deleteb1cb')}
                </Button>)}
              </span>
            </div>
            <MetaRow label={tr('common.running')}>{detail.runningInstances ?? 0}</MetaRow>
            <h4>{tr('hub.definitions')}</h4>
            {(detail.definitions ?? []).map((definition) => (
              <div key={definition.id} className="hub-mini-row">
                <span>
                  {definition.name ?? definition.key}
                  {' '}<span className="muted">
                    {definition.key} v{definition.version}
                  </span>
                </span>
                {definition.suspended && <Tag color="gold">{tr('common.suspended')}</Tag>}
                {canWrite && detail.engine === 'bpmn' && (
                  <IconBtn
                    label={definition.suspended ? 'Activate' : 'Suspend'}
                    onClick={() => {
                      void definitionAction(definition.id,
                        definition.suspended ? 'activate' : 'suspend');
                    }}>
                    {definition.suspended
                      ? <PlayCircleOutlined aria-hidden />
                      : <PauseCircleOutlined aria-hidden />}
                  </IconBtn>
                )}
              </div>
            ))}
            {(detail.resources?.length ?? 0) > 0 && (
              <>
                <h4>{tr('hub.resources')}</h4>
                <div className="hub-chips">
                  {detail.resources!.map((name) => (
                    <Btn variant="ghost" key={name} className="hub-chip"
                      onClick={() => { void openResource(detail, name); }}>
                      {name}
                    </Btn>
                  ))}
                </div>
              </>
            )}
            {resource && (
              <>
                <h4>{resource.name}</h4>
                <pre className="hub-code">{resource.content}</pre>
              </>
            )}
            <details className="hub-tech">
              <summary>{tr('hub.deploymentID')}</summary>
              <code>{shortTechId(detail.id)}</code>
            </details>
          </div>
        )}
      </Drawer>
    </section>
  );
}
