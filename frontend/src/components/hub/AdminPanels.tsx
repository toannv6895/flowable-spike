import { t as tr } from '../../i18n';
import { useEffect, useState } from 'react';
import { Button, Input, Tag } from 'antd';
import {
  ClearOutlined, SearchOutlined, SyncOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { can, usePermissions } from '../../api/rbacPermissions';
import { describeError } from '../../formspike/api';
import {
  Pager, toastError, toastSuccess, toastWarning, RefreshBtn,
} from '../ui';
import { PAGE_SIZE, clampPage, pageSlice } from '../pagination';
import {
  HubIdentity, HubIndexStatus, HubVariableExtractor, hubApi,
} from './api';
import { AuditSearchPanel } from '../audit/AuditSearchPanel';
import {
  formatDateTime, groupLabel, statusLabel, typeLabel,
} from './logic';
import { HubEmpty, HubError, MetaRow, confirmWithReason } from './shared';

// Indexes / Identity (read-only) / Audit của Hub.

const EXTRACTOR_EXTENDS_LABEL: Record<string, string> = {
  tasks: 'variableExtractor.extendsTasks',
  'case-instances': 'variableExtractor.extendsCaseInstances',
  'process-instances': 'variableExtractor.extendsProcessInstances',
  work: 'variableExtractor.extendsWork',
};
const extractorExtendsLabel = (value: string) =>
  EXTRACTOR_EXTENDS_LABEL[value]
    ? tr(EXTRACTOR_EXTENDS_LABEL[value] as never) : value;

export function IndexesPanel({ identity }: { identity: Identity }) {
  const [status, setStatus] = useState<HubIndexStatus | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [rebuilding, setRebuilding] = useState(false);
  const [purging, setPurging] = useState(false);
  const { permissions } = usePermissions(identity);
  const canRebuild = can(permissions, 'hubIndexRebuild');
  const [nonce, setNonce] = useState(0);
  // null = chưa tải xong; 'unavailable' = quyền Hub không đọc được
  // danh sách qua Design (chưa có endpoint Hub riêng).
  const [extractors, setExtractors] = useState<
    HubVariableExtractor[] | 'unavailable' | null>(null);

  useEffect(() => {
    let cancelled = false;
    hubApi.variableExtractors(identity)
      .then((loaded) => { if (!cancelled) setExtractors(loaded); })
      .catch(() => { if (!cancelled) setExtractors('unavailable'); });
    return () => { cancelled = true; };
  }, [identity, nonce]);

  useEffect(() => {
    let cancelled = false;
    hubApi.indexStatus(identity)
      .then((loaded) => { if (!cancelled) { setStatus(loaded); setError(null); } })
      .catch((loadError) => {
        if (!cancelled) setError(describeError(loadError));
      });
    return () => { cancelled = true; };
  }, [identity, nonce]);

  const rebuild = () => {
    confirmWithReason({
      title: tr('hub.rebuildIndex'),
      okText: tr('hub.rebuild'),
      onOk: async () => {
        setRebuilding(true);
        try {
          const job = await hubApi.indexRebuild(identity);
          toastSuccess(`${tr('hub.rebuild')} ${job.indexed?.total ?? 0}`);
          setNonce((n) => n + 1);
        } catch (actionError) {
          toastError(describeError(actionError));
          throw actionError;
        } finally {
          setRebuilding(false);
        }
      },
    });
  };

  const purge = () => {
    confirmWithReason({
      title: tr('hub.purgeOrphansConfirm'),
      okText: tr('hub.purgeOrphans'),
      danger: true,
      onOk: async () => {
        setPurging(true);
        try {
          const job = await hubApi.indexPurge(identity);
          const cleaned = (job.purged?.variableRows ?? 0)
            + (job.purged?.participantRows ?? 0);
          toastSuccess(tr('hub.purgeDone', [cleaned]));
          setNonce((n) => n + 1);
        } catch (actionError) {
          if ((actionError as { status?: unknown })?.status === 409) {
            toastWarning(tr('hub.purgeBusy'));
          } else {
            toastError(describeError(actionError));
          }
          throw actionError;
        } finally {
          setPurging(false);
        }
      },
    });
  };

  return (
    <section className="hub-panel" aria-label={tr('hub.indexes')}>
      <div className="hub-filters">
        {canRebuild && (
          <>
            <Button type="primary" data-primary="true" icon={<SyncOutlined aria-hidden />}
              loading={rebuilding} onClick={rebuild}>
              {tr('hub.rebuild')}
            </Button>
            <Button danger icon={<ClearOutlined aria-hidden />}
              loading={purging} onClick={purge}>
              {tr('hub.purgeOrphans')}
            </Button>
          </>
        )}
        <RefreshBtn label={tr('hub.reload')} onClick={() => setNonce((n) => n + 1)} />
      </div>
      <HubError error={error} />
      {status && <h4>{tr('hub.indexCurrent')}</h4>}
      {status && (
        <div className="hub-cards">
          <div className="hub-card">
            <span className="muted">{tr('common.total')}</span>
            {/* Tổng = Việc + Case + Process + Nội dung bên cạnh. */}
            <strong>{status.total + (status.contentItems ?? 0)}</strong>
          </div>
          {Object.entries(status.byType ?? {}).map(([key, value]) => (
            <div key={key} className="hub-card">
              <span className="muted">{typeLabel(key)}</span>
              <strong>{value}</strong>
            </div>
          ))}
          <div className="hub-card">
            <span className="muted">{tr('common.content')}</span>
            <strong>{status.contentItems ?? 0}</strong>
          </div>
        </div>
      )}
      {status && !status.lastRebuild && (
        <p className="muted">{tr('hub.noRebuildYet')}</p>
      )}
      {status?.lastRebuild && (
        <div className="hub-detail">
          <MetaRow label={tr('hub.lastRebuild')}>
            <Tag color={status.lastRebuild.status === 'completed'
              ? 'green' : 'red'}>
              {statusLabel(status.lastRebuild.status)}
            </Tag>
            {' '}{formatDateTime(status.lastRebuild.finishedAt
              ?? status.lastRebuild.startedAt)}
          </MetaRow>
          <MetaRow label={tr('hub.indexLastRebuildCounts')}>
            {tr('common.case')}: {status.lastRebuild.indexed?.case ?? 0}
            {' · '}{tr('common.process')}:{' '}
            {status.lastRebuild.indexed?.process ?? 0}
            {' · '}{tr('common.task')}:{' '}
            {status.lastRebuild.indexed?.task ?? 0}
            {' · '}{tr('common.total')}:{' '}
            {status.lastRebuild.indexed?.total ?? 0}
          </MetaRow>
          {status.lastRebuild.error && (
            <MetaRow label={tr('common.error')}>{status.lastRebuild.error}</MetaRow>
          )}
        </div>
      )}
      <h4>{tr('hub.variableExtractors')}</h4>
      {status && (
        <p>
          <Tag color={status.extractorStale ? 'orange' : 'green'}>
            {tr(status.extractorStale
              ? 'hub.extractorStale' : 'hub.extractorUpToDate')}
          </Tag>
        </p>
      )}
      {extractors === 'unavailable' && (
        <p className="muted">
          {tr('hub.extractorsUnavailable')}{' '}
          <a href="#/design">{tr('hub.openDesign')}</a>
        </p>
      )}
      {Array.isArray(extractors) && extractors.length === 0 && (
        <p className="muted">{tr('hub.noVariableExtractors')}</p>
      )}
      {Array.isArray(extractors) && extractors.length > 0 && (
        <div className="hub-list">
          {extractors.map((extractor) => (
            <div key={extractor.key} className="hub-row" data-row="true">
              <div className="hub-row-main hub-row-static">
                <strong>{extractor.name}</strong>
                <span className="muted">{extractor.key}</span>
              </div>
              {extractor.extends && (
                <span className="hub-chip">
                  {extractorExtendsLabel(extractor.extends)}
                </span>
              )}
              <span className="muted">
                {tr('hub.extractorRules', [extractor.ruleCount])}
              </span>
            </div>
          ))}
        </div>
      )}
      {status && Object.keys(status.byStatus ?? {}).length > 0 && (
        <>
        <h4>{tr('hub.indexByStatus')}</h4>
        <div className="hub-chips">
          {Object.entries(status.byStatus ?? {}).map(([key, value]) => (
            <span key={key} className="hub-chip">
              {statusLabel(key)} {value}
            </span>
          ))}
        </div>
        </>
      )}
    </section>
  );
}

export function IdentityPanel({ identity }: { identity: Identity }) {
  const [data, setData] = useState<HubIdentity | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [query, setQuery] = useState('');
  const [nonce, setNonce] = useState(0);
  const [userPage, setUserPage] = useState(0);
  const [groupPage, setGroupPage] = useState(0);

  useEffect(() => {
    let cancelled = false;
    hubApi.identity(identity)
      .then((loaded) => { if (!cancelled) { setData(loaded); setError(null); } })
      .catch((loadError) => {
        if (!cancelled) setError(describeError(loadError));
      });
    return () => { cancelled = true; };
  }, [identity, nonce]);

  const needle = query.trim().toLowerCase();
  const users = (data?.users ?? []).filter((user) => !needle
    || `${user.id} ${user.label ?? ''} ${user.email ?? ''}`
      .toLowerCase().includes(needle));
  const groups = (data?.groups ?? []).filter((group) => !needle
    || `${group.id} ${group.label ?? ''}`.toLowerCase().includes(needle));
  const safeUserPage = clampPage(userPage, users.length, PAGE_SIZE);
  const safeGroupPage = clampPage(groupPage, groups.length, PAGE_SIZE);

  return (
    <section className="hub-panel" aria-label={tr('common.identity')}>
      <div className="hub-filters">
        <Input className="hub-search" placeholder={tr('hub.searchIdentity')} aria-label={tr('hub.searchIdentity')}
          prefix={<SearchOutlined aria-hidden />} value={query}
          onChange={(event) => { setQuery(event.target.value); setUserPage(0); setGroupPage(0); }} />
        <RefreshBtn label={tr('hub.reload')} onClick={() => setNonce((n) => n + 1)} />
      </div>
      <HubError error={error} />
      {data && (
        <>
          <div className="hub-chips hub-tenants">
            {data.tenants.map((tenant) => (
              <span key={tenant.id} className="hub-chip">{tenant.label}</span>
            ))}
          </div>
          <h4>{tr('common.users')}</h4>
          <div className="hub-list hub-list-half">
            {pageSlice(users, safeUserPage, PAGE_SIZE).map((user) => (
              <div key={user.id} className="hub-row" data-row="true">
                <div className="hub-row-main hub-row-static">
                  <strong>{user.label ?? user.id}</strong>
                  <span className="muted">
                    {user.id}{user.email ? ` · ${user.email}` : ''}
                  </span>
                </div>
                <span className="hub-chips">
                  {(user.groups ?? []).slice(0, 4).map((group) => (
                    <span key={group} className="hub-chip">
                      {groupLabel(group)}
                    </span>
                  ))}
                  {(user.groups?.length ?? 0) > 4 && (
                    <span className="hub-chip">+{(user.groups?.length ?? 0) - 4}</span>
                  )}
                </span>
                {user.active === false && <Tag color="red">{tr('hub.inactive')}</Tag>}
              </div>
            ))}
            {users.length === 0 && (
              <HubEmpty
                text={tr(needle
                  ? 'hub.emptyUsersFiltered' : 'hub.emptyUsers')}
                actionLabel={needle
                  ? tr('hub.clearFilters') : undefined}
                onAction={needle ? () => setQuery('') : undefined} />
            )}
          </div>
          <Pager page={safeUserPage} perPage={PAGE_SIZE} total={users.length} onPage={setUserPage} />
          <h4>{tr('common.groups')}</h4>
          <div className="hub-list hub-list-half">
            {pageSlice(groups, safeGroupPage, PAGE_SIZE).map((group) => (
              <div key={`${group.kind ?? ''}-${group.id}`} className="hub-row" data-row="true">
                <div className="hub-row-main hub-row-static">
                  {/* Nhóm quyền access-*: nhãn theo locale, không
                      id kỹ thuật / nhãn EN thô ("Access forms"). */}
                  <strong>{group.id.startsWith('access-')
                    || group.id === 'admin'
                    ? groupLabel(group.id)
                    : group.label ?? group.id}</strong>
                  {!group.id.startsWith('access-')
                    && group.label && group.label !== group.id && (
                    <span className="muted">{group.id}</span>
                  )}
                </div>
              </div>
            ))}
            {groups.length === 0 && (
              <HubEmpty
                text={tr(needle
                  ? 'hub.emptyGroupsFiltered' : 'hub.emptyGroups')}
                actionLabel={needle
                  ? tr('hub.clearFilters') : undefined}
                onAction={needle ? () => setQuery('') : undefined} />
            )}
          </div>
          <Pager page={safeGroupPage} perPage={PAGE_SIZE} total={groups.length} onPage={setGroupPage} />
        </>
      )}
    </section>
  );
}

export function AuditPanel({ identity }: { identity: Identity }) {
  return <AuditSearchPanel identity={identity} showIndex />;
}
