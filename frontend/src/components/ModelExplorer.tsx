import { formatDate, t as tr, useLocale } from '../i18n';
import { ReactNode, useMemo, useState } from 'react';
import { Segmented, Select } from 'antd';
import {
  HistoryOutlined, LockOutlined, StarFilled, StarOutlined,
  UnlockOutlined,
} from '@ant-design/icons';
import { DesignModel, MODEL_TYPES } from '../api/design';
import { IconBtn, Pager } from './ui';
import { PAGE_SIZE, clampPage, pageSlice } from './pagination';

// Model explorer + app overview by status [bundle: 7 tabs
// all/main/starred/modified/lastUpdatedByMe/locked/invalid +
// configurable-column table]. Columns are fixed here (name/type/
// status/version/updatedBy/updated) with sort; star/lock are real
// backend state, deploy status derives from the package manifest.

export type OverviewTab = 'all' | 'main' | 'starred' | 'modified'
  | 'byMe' | 'locked' | 'invalid';

export function overviewFilter(
  models: DesignModel[], tab: OverviewTab, user: string,
): DesignModel[] {
  switch (tab) {
    case 'main': return models.filter((m) => m.main);
    case 'starred': return models.filter((m) => m.starred);
    case 'modified': return models.filter((m) => m.status === 'modified');
    case 'byMe': return models.filter((m) => m.updatedBy === user);
    case 'locked': return models.filter((m) => m.lockedBy);
    case 'invalid': return models.filter((m) => m.invalid);
    default: return models;
  }
}

const TABS: OverviewTab[] = ['all', 'main', 'starred', 'modified',
  'byMe', 'locked', 'invalid'];

export function ModelExplorer({ models, user, typeIcon, onOpen,
  onToggleStar, onToggleLock, onHistory }: {
  models: DesignModel[];
  user: string;
  typeIcon: (model: DesignModel) => ReactNode;
  onOpen: (model: DesignModel) => void;
  onToggleStar: (model: DesignModel) => void;
  onToggleLock: (model: DesignModel) => void;
  onHistory?: (model: DesignModel) => void;
}) {
  useLocale(); // re-render labels/dates on locale switch
  const [tab, setTab] = useState<OverviewTab>('all');
  const [sort, setSort] = useState('updated');
  const [page, setPage] = useState(0);
  const visible = useMemo(() => {
    const filtered = overviewFilter(models, tab, user);
    return [...filtered].sort((a, b) => {
      switch (sort) {
        case 'name': return a.name.localeCompare(b.name);
        case 'type': return a.type.localeCompare(b.type)
          || a.name.localeCompare(b.name);
        case 'version': return b.version - a.version;
        default:
          return (Date.parse(b.updatedAt) || 0)
            - (Date.parse(a.updatedAt) || 0);
      }
    });
  }, [models, tab, user, sort]);
  const safePage = clampPage(page, visible.length, PAGE_SIZE);
  const paged = pageSlice(visible, safePage, PAGE_SIZE);
  const typeLabel = (model: DesignModel) =>
    MODEL_TYPES.find((t) => t.type === model.type)?.label ?? model.type;
  const statusLabel = (model: DesignModel) => model.status === 'deployed'
    ? tr('editorDepth.deployed')
    : model.status === 'invalid'
      ? tr('editorDepth.invalid') : tr('editorDepth.modified');

  return (
    <div aria-label={tr('editorDepth.explorer')}>
      <div className="row explorer-toolbar">
        <Segmented aria-label={tr('editorDepth.explorer')} value={tab}
          options={TABS.filter((value) => {
            // Hide filters that cannot distinguish anything: empty, or
            // covering every model just like "all" (ui-5).
            if (value === 'all' || value === tab) return true;
            const count = overviewFilter(models, value, user).length;
            return count > 0 && count < models.length;
          }).map((value) => ({
            value,
            label: `${tr(`editorDepth.${value}` as never)} (${
              overviewFilter(models, value, user).length})`,
          }))}
          onChange={(value) => { setTab(value as OverviewTab); setPage(0); }} />
        <Select aria-label={tr('editorDepth.sortBy')} value={sort}
          style={{ width: 150 }}
          options={[
            { value: 'updated', label: tr('editorDepth.updated') },
            { value: 'name', label: tr('editorDepth.name') },
            { value: 'type', label: tr('editorDepth.type') },
            { value: 'version', label: tr('editorDepth.version') },
          ]}
          onChange={(v) => { setSort(v); setPage(0); }} />
      </div>
      <div className="explorer-table design-model-scroll" role="table"
        aria-label={tr('editorDepth.explorer')}>
        <div className="explorer-row explorer-head" role="row">
          <span>{tr('editorDepth.name')}</span>
          <span>{tr('editorDepth.type')}</span>
          <span>{tr('editorDepth.status')}</span>
          <span>{tr('editorDepth.version')}</span>
          <span>{tr('editorDepth.updatedBy')}</span>
          <span>{tr('editorDepth.updated')}</span>
          <span />
        </div>
        {visible.length === 0 && (
          <p className="muted">{tr('editorDepth.noModelsInTab')}</p>
        )}
        {paged.map((model) => (
          <div className="explorer-row" role="row"
            key={`${model.type}/${model.key}`}>
            <button type="button" className="explorer-open"
              aria-label={`${tr('editorDepth.openEditor')} ${model.name}`}
              title={model.name}
              onClick={() => onOpen(model)}>
              <span className="def-icon" aria-hidden>
                {typeIcon(model)}
              </span>
              <span className="explorer-name">
                {model.name}
              </span>
            </button>
            <span>{typeLabel(model)}</span>
            <span>
              {model.status === 'invalid' ? (
                <span className="badge status-invalid">
                  {statusLabel(model)}
                </span>
              ) : (
                <span className={`status-dot ${model.status ?? 'modified'}`}
                  role="img" aria-label={statusLabel(model)}
                  title={statusLabel(model)} />
              )}
              {model.lockedBy && (
                <span className="badge">
                  {tr('editorDepth.locked')} · {model.lockedBy}
                </span>
              )}
            </span>
            <span>v{model.version}
              {model.deployedVersion != null
                ? ` / v${model.deployedVersion}` : ''}</span>
            <span>{model.updatedBy ?? '—'}</span>
            <span>{model.updatedAt
              ? formatDate(model.updatedAt) : '—'}</span>
            <span className="row" style={{ gap: 2, flexWrap: 'nowrap' }}>
              <IconBtn
                label={`${model.starred
                  ? tr('editorDepth.unstar') : tr('editorDepth.star')} ${model.name}`}
                onClick={() => onToggleStar(model)}>
                {model.starred ? <StarFilled /> : <StarOutlined />}
              </IconBtn>
              {onHistory && (
                <IconBtn label={`${tr('gov.diff')} ${model.name}`}
                  onClick={() => onHistory(model)}>
                  <HistoryOutlined />
                </IconBtn>
              )}
              <IconBtn
                label={`${model.lockedBy
                  ? tr('editorDepth.unlock') : tr('editorDepth.lock')} ${model.name}`}
                onClick={() => onToggleLock(model)}>
                {model.lockedBy ? <LockOutlined /> : <UnlockOutlined />}
              </IconBtn>
            </span>
          </div>
        ))}
      </div>
      <div className="explorer-pager">
        <Pager page={safePage} perPage={PAGE_SIZE} total={visible.length} onPage={setPage} />
      </div>
    </div>
  );
}
