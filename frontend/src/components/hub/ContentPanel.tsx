import { t as tr } from '../../i18n';
import { useCallback, useEffect, useState } from 'react';
import { Button, Drawer, Input, Select } from 'antd';
import {
  DeleteOutlined, DownloadOutlined, FileOutlined,
  SearchOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { IconBtn, toastError, toastSuccess, RefreshBtn } from '../ui';
import { cachedBlobUrl, saveBlob } from '../documents/blob';
import { HubContentItem, hubApi } from './api';
import { formatBytes, formatDateTime, hasHubPermission, shortTechId, typeLabel } from './logic';
import {
  HubEmpty, HubError, HubPager, MetaRow, confirmWithReason,
} from './shared';
import { Btn } from '../../ui';
const PER_PAGE = 20;
const SCOPE_OPTIONS = [
  { value: '', get label() { return tr('common.scope'); } },
  { value: 'user', get label() { return tr('hub.personal'); } },
  { value: 'cmmn', get label() { return tr('common.case'); } },
  { value: 'bpmn', get label() { return tr('common.process'); } },
  { value: 'task', get label() { return tr('common.task'); } },
];

export function ContentPanel({ identity }: { identity: Identity }) {
  const canWrite = hasHubPermission(identity.groups, 'hub:content:delete');
  const [query, setQuery] = useState('');
  const [scopeType, setScopeType] = useState('');
  const [mimeType, setMimeType] = useState('');
  const [page, setPage] = useState(0);
  const [items, setItems] = useState<HubContentItem[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [detail, setDetail] = useState<HubContentItem | null>(null);
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [nonce, setNonce] = useState(0);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const result = await hubApi.listContent(identity, {
        q: query.trim() || undefined,
        scopeType: scopeType || undefined,
        mimeType: mimeType.trim() || undefined,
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
  }, [identity, query, scopeType, mimeType, page]);

  useEffect(() => {
    const timer = setTimeout(() => { void load(); }, 250);
    return () => clearTimeout(timer);
  }, [load, nonce]);

  const openDetail = async (item: HubContentItem) => {
    try {
      const loaded = await hubApi.contentDetail(identity, item.id);
      setDetail(loaded);
      setPreviewUrl(null);
      if (loaded.previewAvailable) {
        cachedBlobUrl(identity, hubApi.contentPreviewUrl(loaded.id))
          .then(setPreviewUrl)
          .catch(() => setPreviewUrl(null));
      }
    } catch (detailError) {
      toastError(describeError(detailError));
    }
  };

  const download = async (item: HubContentItem) => {
    try {
      saveBlob(await hubApi.contentDownload(identity, item.id), item.name);
    } catch (downloadError) {
      toastError(describeError(downloadError));
    }
  };

  const deleteItem = (item: HubContentItem) => {
    confirmWithReason({
      title: `${tr('common.deleteb1cb')} ${item.name}?`,
      danger: true,
      okText: tr('common.deleteb1cb'),
      onOk: async (reason) => {
        try {
          await hubApi.contentDelete(identity, item.id, reason || undefined);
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

  return (
    <section data-region="hub.content" className="hub-panel" aria-label={tr('common.content')}>
      <div className="hub-filters">
        <Select className="hub-filter" value={scopeType} aria-label={tr('common.scope')}
          options={SCOPE_OPTIONS.map((o) => ({ ...o }))}
          onChange={(value) => { setScopeType(value); setPage(0); }} />
        <Input className="hub-filter" placeholder={tr('common.type')} aria-label={tr('common.type')}
          value={mimeType}
          onChange={(event) => { setMimeType(event.target.value); setPage(0); }} />
        <Input className="hub-search" placeholder={tr('hub.searchContent')} aria-label={tr('hub.searchContent')}
          prefix={<SearchOutlined aria-hidden />} value={query}
          onChange={(event) => { setQuery(event.target.value); setPage(0); }} />
        <RefreshBtn label={tr('hub.reload')} onClick={() => setNonce((n) => n + 1)} />
      </div>
      <HubError error={error} />
      <div className="hub-list" aria-busy={loading}>
        {items.map((item) => (
          <div key={item.id} className="hub-row" data-row="true">
            <FileOutlined aria-hidden />
            <Btn variant="ghost" type="button" className="hub-row-main"
              onClick={() => { void openDetail(item); }}>
              <strong>{item.name}</strong>
              <span className="muted">
                {item.scopeType ? typeLabel(item.scopeType === 'cmmn'
                  ? 'case' : item.scopeType === 'bpmn' ? 'process'
                    : item.scopeType) : '—'} · {item.createdBy ?? '—'}
                {' · v'}{item.version ?? 1}
              </span>
            </Btn>
            <span className="hub-row-meta muted">
              {formatBytes(item.size)} · {formatDateTime(item.lastModifiedAt)}
            </span>
            <span className="hub-row-actions">
              <IconBtn label={tr('common.download')} onClick={() => { void download(item); }}>
                <DownloadOutlined aria-hidden />
              </IconBtn>
              {canWrite && (
              <IconBtn label={tr('common.deleteb1cb')} danger onClick={() => deleteItem(item)}>
                <DeleteOutlined aria-hidden />
              </IconBtn>)}
            </span>
          </div>
        ))}
        {!loading && items.length === 0 && (() => {
          const filtered = Boolean(query.trim() || scopeType
            || mimeType.trim());
          return (
            <HubEmpty
              text={tr(filtered
                ? 'hub.emptyContentFiltered' : 'hub.emptyContent')}
              actionLabel={filtered
                ? tr('hub.clearFilters') : undefined}
              onAction={filtered ? () => {
                setQuery(''); setScopeType(''); setMimeType('');
                setPage(0); setNonce((n) => n + 1);
              } : undefined} />
          );
        })()}
      </div>
      <HubPager page={page} perPage={PER_PAGE} total={total}
        onPage={setPage} />

      <Drawer open={detail != null} onClose={() => setDetail(null)}
        width="min(560px, 100vw)" title={detail?.name ?? ''}>
        {detail && (
          <div className="hub-detail">
            <div className="hub-detail-head">
              <span className="muted">
                {detail.mimeType ?? '—'} · {formatBytes(detail.size)}
              </span>
              <span className="hub-row-actions">
                <Button size="small" icon={<DownloadOutlined aria-hidden />}
                  onClick={() => { void download(detail); }}>
                  {tr('common.download')}
                </Button>
                {canWrite && (
                <Button size="small" danger
                  icon={<DeleteOutlined aria-hidden />}
                  onClick={() => deleteItem(detail)}>
                  {tr('common.deleteb1cb')}
                </Button>)}
              </span>
            </div>
            {previewUrl && (
              <img className="doc-preview" src={previewUrl}
                alt={detail.name} />
            )}
            <MetaRow label={tr('common.scope')}>
              {detail.scopeType ? typeLabel(detail.scopeType === 'cmmn'
                ? 'case' : detail.scopeType === 'bpmn' ? 'process'
                  : detail.scopeType) : '—'}
            </MetaRow>
            <MetaRow label={tr('hub.created')}>
              {formatDateTime(detail.createdAt)}
              {detail.createdBy ? ` · ${detail.createdBy}` : ''}
            </MetaRow>
            {detail.description && (
              <MetaRow label={tr('common.description')}>{detail.description}</MetaRow>
            )}
            <h4>{tr('common.versions')}</h4>
            {(detail.versions ?? []).map((version) => (
              <div key={version.id} className="hub-mini-row">
                <span>v{version.version ?? 1}</span>
                <span className="muted">
                  {formatBytes(version.size)}
                  {' · '}{formatDateTime(version.createdAt)}
                  {version.createdBy ? ` · ${version.createdBy}` : ''}
                </span>
              </div>
            ))}
            {(detail.renditions?.length ?? 0) > 0 && (
              <>
                <h4>{tr('hub.renditions')}</h4>
                {detail.renditions!.map((rendition) => (
                  <div key={rendition.id} className="hub-mini-row">
                    <span>{rendition.kind}</span>
                    <span className="muted">
                      {rendition.mimeType ?? ''} · {formatBytes(rendition.size)}
                    </span>
                  </div>
                ))}
              </>
            )}
            <details className="hub-tech">
              <summary>{tr('hub.contentID')}</summary>
              <code>{shortTechId(detail.id)}</code>
              {detail.definitionId && <code>{shortTechId(detail.definitionId)}</code>}
            </details>
          </div>
        )}
      </Drawer>
    </section>
  );
}
