import { useCallback, useEffect, useRef, useState } from 'react';
import { Button, Dropdown, Input, Modal, Segmented, Select } from 'antd';
import {
  CloseOutlined, CopyOutlined, DeleteOutlined, DownloadOutlined,
  EditOutlined, EyeOutlined, FilterOutlined, FolderAddOutlined,
  MoreOutlined, ReloadOutlined, SearchOutlined, SortAscendingOutlined,
  SortDescendingOutlined, SwapOutlined, UploadOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import {
  describeError, documentsApi,
  type DocumentDefinition, type DocumentFolder, type DocumentItem,
} from '../../formspike/api';
import {
  DOC_LABELS, DOC_UPLOAD_ACCEPT,
  type DocSortField, type DocSortOrder,
} from '../../formspike/constants';
import { IconBtn, Pager, toastError, toastSuccess } from '../ui';
import { clampPage, pageSlice } from '../pagination';
import { saveBlob } from './blob';
import { DocumentDetailDrawer } from './DocumentDetailDrawer';
import { ItemThumbnail } from './ItemThumbnail';
import {
  buildBreadcrumb, buildSearchPayload, canCreateIn, canDelete, canDownload,
  docDisplayName,
  canEdit, canMoveCopy, canNewVersion, destinationOptions,
  DOC_SEARCH_FILE_TYPES, DOC_SEARCH_SCOPES, EMPTY_SEARCH_FILTERS,
  formatDocDate, formatSize, hasActiveSearch, isFolder,
  normalizeDefinitions, normalizeFolder, normalizeSearchResult, scopeLabel,
  sortItems, versionLabel,
  type DestinationOption, type DocumentSearchFilters,
  type DocumentSearchResult,
} from './logic';
import { Btn, IconBtn as DsIconBtn } from '../../ui';
import { can, usePermissions } from '../../api/rbacPermissions';
// Work Documents: breadcrumb folder browser over the content API, plus
// DOC-10 flat search (own-decision UI; the demo library has no search
// box) and DOC-08 list thumbnails. Icon toolbar, short labels,
// permission-gated actions. Clearing search returns to the folder tree.

type NameModal = { kind: 'createFolder' } | { kind: 'rename'; item: DocumentItem };
type DestModal = { kind: 'move' | 'copy'; item: DocumentItem };

export function DocumentsPanel({ identity, refreshNonce = 0,
  openItem = null, onOpenItemConsumed }: {
  identity: Identity;
  refreshNonce?: number;
  /** Ctrl+K document hit: open its drawer once, then consume. */
  openItem?: DocumentItem | null;
  onOpenItemConsumed?: () => void;
}) {
  const [folder, setFolder] = useState<DocumentFolder | null>(null);
  const [currentId, setCurrentId] = useState('top');
  const [showFolders, setShowFolders] = useState(true);
  const [sort, setSort] = useState<DocSortField>('name');
  const [order, setOrder] = useState<DocSortOrder>('asc');
  const [loading, setLoading] = useState(false);
  const [busy, setBusy] = useState(false);
  const [detail, setDetail] = useState<DocumentItem | null>(null);
  const [nameModal, setNameModal] = useState<NameModal | null>(null);
  const [nameValue, setNameValue] = useState('');
  const [destModal, setDestModal] = useState<DestModal | null>(null);
  const [destOptions, setDestOptions] = useState<DestinationOption[]>([]);
  const [destId, setDestId] = useState<string | undefined>();
  const [filters, setFilters] =
    useState<DocumentSearchFilters>(EMPTY_SEARCH_FILTERS);
  const [filtersOpen, setFiltersOpen] = useState(false);
  const [search, setSearch] = useState<DocumentSearchResult | null>(null);
  const [searchLoading, setSearchLoading] = useState(false);
  const [definitions, setDefinitions] = useState<DocumentDefinition[]>([]);
  const [docPage, setDocPage] = useState(0);
  const uploadInputRef = useRef<HTMLInputElement>(null);
  const versionInputRef = useRef<HTMLInputElement>(null);
  const versionTargetRef = useRef<DocumentItem | null>(null);
  const searchSeqRef = useRef(0);
  const searchActive = hasActiveSearch(filters);
  const extraFiltersActive = Boolean(filters.definitionId || filters.mimeType
    || filters.scopeType || filters.modifiedFrom || filters.modifiedTo);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      let raw: unknown;
      if (currentId === 'top' && showFolders) {
        raw = await documentsApi.top(identity);
      } else {
        try {
          raw = await documentsApi.folder(
            identity, currentId, { showFolders, sort, order });
        } catch (error) {
          if (currentId !== 'top') throw error;
          raw = await documentsApi.top(identity);
        }
      }
      setFolder(normalizeFolder(raw));
    } catch (error) {
      toastError(describeError(error));
    } finally {
      setLoading(false);
    }
  }, [identity, currentId, showFolders, sort, order]);

  useEffect(() => { void load(); }, [load, refreshNonce]);
  // Reset theo identity chạy trước openItem: mount mới từ Ctrl+K
  // (Design -> Work) không được xoá drawer vừa mở.
  useEffect(() => {
    setCurrentId('top');
    setDetail(null);
    setFilters(EMPTY_SEARCH_FILTERS);
    setSearch(null);
  }, [identity]);
  useEffect(() => {
    if (!openItem) return;
    setDetail(openItem);
    onOpenItemConsumed?.();
  }, [openItem, onOpenItemConsumed]);

  const runSearch = useCallback(async (page: number, append: boolean) => {
    const seq = searchSeqRef.current + 1;
    searchSeqRef.current = seq;
    setSearchLoading(true);
    try {
      const result = normalizeSearchResult(await documentsApi.search(
        identity, buildSearchPayload(filters, page, sort, order)));
      if (searchSeqRef.current !== seq) return;
      setSearch((current) => append && current
        ? { ...result, items: [...current.items, ...result.items] }
        : result);
    } catch (error) {
      if (searchSeqRef.current === seq) toastError(describeError(error));
    } finally {
      if (searchSeqRef.current === seq) setSearchLoading(false);
    }
  }, [identity, filters, sort, order]);

  // Debounced flat search; clearing every filter returns to the tree.
  useEffect(() => {
    if (!searchActive) {
      searchSeqRef.current += 1;
      setSearch(null);
      setSearchLoading(false);
      return undefined;
    }
    const timer = setTimeout(() => { void runSearch(0, false); }, 300);
    return () => clearTimeout(timer);
  }, [searchActive, runSearch, refreshNonce]);

  // Content types for the filter select, loaded once per identity.
  useEffect(() => {
    let alive = true;
    documentsApi.definitions(identity)
      .then((raw) => { if (alive) setDefinitions(normalizeDefinitions(raw)); })
      .catch(() => undefined);
    return () => { alive = false; };
  }, [identity]);

  const clearSearch = () => {
    setFilters(EMPTY_SEARCH_FILTERS);
    setFiltersOpen(false);
  };

  const refresh = useCallback(async () => {
    await load();
    if (hasActiveSearch(filters)) await runSearch(0, false);
  }, [load, filters, runSearch]);

  const items = searchActive
    ? (search?.items ?? [])
    : sortItems(
      (folder?.content ?? []).filter((item) => showFolders || !isFolder(item)),
      sort, order);
  const DOC_PAGE_SIZE = 50;
  const safeDocPage = clampPage(docPage, items.length, DOC_PAGE_SIZE);
  const pagedItems = searchActive ? items : pageSlice(items, safeDocPage, DOC_PAGE_SIZE);
  const breadcrumb = buildBreadcrumb(folder);
  const canCreate = canCreateIn(folder) && !searchActive;
  const { permissions } = usePermissions(identity);
  const canWrite = can(permissions, 'documentWrite');

  const run = async (action: () => Promise<void>, success?: string) => {
    setBusy(true);
    try {
      await action();
      if (success) toastSuccess(success);
      await refresh();
    } catch (error) {
      toastError(describeError(error));
    } finally {
      setBusy(false);
    }
  };

  const upload = async (files: FileList) => {
    if (!folder) return;
    setBusy(true);
    let uploaded = 0;
    let lastError: unknown = null;
    for (const file of [...files]) {
      try {
        await documentsApi.upload(identity, file, folder.id);
        uploaded += 1;
      } catch (error) {
        lastError = error;
      }
    }
    setBusy(false);
    if (uploaded > 0) toastSuccess(`${DOC_LABELS.upload} (${uploaded})`);
    if (lastError) toastError(describeError(lastError));
    await load();
  };

  const download = async (item: DocumentItem) => {
    try {
      if (isFolder(item)) {
        saveBlob(await documentsApi.downloadFolderZip(identity, item.id),
          `${item.name}.zip`);
      } else {
        saveBlob(await documentsApi.downloadItem(identity, item.id), item.name);
      }
    } catch (error) {
      toastError(describeError(error));
    }
  };

  const openDestModal = async (modal: DestModal) => {
    setDestModal(modal);
    setDestOptions([]);
    setDestId(undefined);
    try {
      const top = normalizeFolder(await documentsApi.top(identity));
      const roots = (top?.content ?? []).filter(isFolder);
      const subfolders: Record<string, DocumentItem[]> = {};
      await Promise.all(roots.map(async (root) => {
        try {
          const loaded = normalizeFolder(await documentsApi.folder(
            identity, root.id,
            { showFolders: true, sort: 'name', order: 'asc' }));
          subfolders[root.id] = loaded?.content ?? [];
        } catch {
          subfolders[root.id] = [];
        }
      }));
      const options = destinationOptions(roots, subfolders, modal.item.id);
      setDestOptions(options);
      setDestId(options.find((option) => option.id !== currentId)?.id
        ?? options[0]?.id);
    } catch (error) {
      toastError(describeError(error));
    }
  };

  const submitNameModal = () => {
    const name = nameValue.trim();
    if (!name || !nameModal || !folder) return;
    const modal = nameModal;
    setNameModal(null);
    void run(async () => {
      if (modal.kind === 'createFolder') {
        await documentsApi.createFolder(identity, name, folder.id);
      } else {
        await documentsApi.update(identity, modal.item.id, { name });
      }
    }, modal.kind === 'createFolder' ? DOC_LABELS.newFolder : DOC_LABELS.rename);
  };

  const submitDestModal = () => {
    if (!destModal || !destId) return;
    const modal = destModal;
    setDestModal(null);
    void run(async () => {
      if (modal.kind === 'move') {
        await documentsApi.update(
          identity, modal.item.id, { parentFolderId: destId });
      } else {
        await documentsApi.copy(identity, modal.item.id, destId);
      }
    }, modal.kind === 'move' ? DOC_LABELS.move : DOC_LABELS.copy);
  };

  const confirmDelete = (item: DocumentItem) => {
    Modal.confirm({
      title: `${DOC_LABELS.delete} ${item.name}?`,
      okText: DOC_LABELS.delete,
      okButtonProps: { danger: true },
      cancelText: DOC_LABELS.cancel,
      onOk: () => run(
        () => documentsApi.remove(identity, item.id).then(() => undefined),
        DOC_LABELS.delete),
    });
  };

  const menuItems = (item: DocumentItem) => [
    ...(!isFolder(item) ? [{
      key: 'details', icon: <EyeOutlined aria-hidden />,
      label: DOC_LABELS.details,
    }] : []),
    ...(canDownload(item) ? [{
      key: 'download', icon: <DownloadOutlined aria-hidden />,
      label: DOC_LABELS.download,
    }] : []),
    ...(canWrite && canNewVersion(item) ? [{
      key: 'newVersion', icon: <UploadOutlined aria-hidden />,
      label: DOC_LABELS.newVersion,
    }] : []),
    ...(canWrite && canEdit(item) ? [{
      key: 'rename', icon: <EditOutlined aria-hidden />,
      label: DOC_LABELS.rename,
    }] : []),
    ...(canWrite && canMoveCopy(item) ? [
      { key: 'move', icon: <SwapOutlined aria-hidden />, label: DOC_LABELS.move },
      { key: 'copy', icon: <CopyOutlined aria-hidden />, label: DOC_LABELS.copy },
    ] : []),
    ...(canWrite && canDelete(item) ? [{
      key: 'delete', icon: <DeleteOutlined aria-hidden />,
      label: DOC_LABELS.delete, danger: true,
    }] : []),
  ];

  const onMenuClick = (item: DocumentItem, key: string) => {
    if (key === 'details') setDetail(item);
    if (key === 'download') void download(item);
    if (key === 'newVersion') {
      versionTargetRef.current = item;
      versionInputRef.current?.click();
    }
    if (key === 'rename') {
      setNameValue(item.name);
      setNameModal({ kind: 'rename', item });
    }
    if (key === 'move') void openDestModal({ kind: 'move', item });
    if (key === 'copy') void openDestModal({ kind: 'copy', item });
    if (key === 'delete') confirmDelete(item);
  };

  return (
    <section data-region="documents.panel" className="card doc-panel" style={{ marginBottom: 16 }}>
      <div className="doc-toolbar">
        <nav className="doc-breadcrumb" aria-label={DOC_LABELS.title}>
          {breadcrumb.map((entry, index) => (
            <span key={entry.id} className="doc-crumb-wrap">
              {index > 0 && <span className="doc-crumb-sep" aria-hidden>/</span>}
              <Btn variant="ghost" type="button" className="doc-crumb"
                disabled={index === breadcrumb.length - 1}
                onClick={() => setCurrentId(entry.id)}>
                {docDisplayName(entry.name)}
              </Btn>
            </span>
          ))}
        </nav>
        {canWrite && !canCreate && !busy && (
          <span className="muted doc-upload-hint">
            {DOC_LABELS.uploadHint}</span>)}
        <span className="row doc-toolbar-actions">
          {canWrite && (
          <IconBtn label={DOC_LABELS.upload} disabled={!canCreate || busy}
            onClick={() => uploadInputRef.current?.click()}>
            <UploadOutlined />
          </IconBtn>
          )}
          {canWrite && (
          <IconBtn label={DOC_LABELS.newFolder} disabled={!canCreate || busy}
            onClick={() => { setNameValue(''); setNameModal({ kind: 'createFolder' }); }}>
            <FolderAddOutlined />
          </IconBtn>
          )}
          <IconBtn label={DOC_LABELS.downloadAll}
            disabled={searchActive || !folder || folder.id === 'top'
              || items.length === 0 || busy}
            onClick={() => { if (folder) void download(folder); }}>
            <DownloadOutlined />
          </IconBtn>
          <IconBtn label={DOC_LABELS.refresh}
            disabled={loading || searchLoading}
            onClick={() => void refresh()}>
            <ReloadOutlined spin={loading || searchLoading} />
          </IconBtn>
        </span>
      </div>

      <div className="doc-controls">
        <Input
          className="doc-search-input"
          value={filters.nameLike}
          allowClear
          prefix={<SearchOutlined aria-hidden />}
          placeholder={DOC_LABELS.search}
          aria-label={DOC_LABELS.search}
          onChange={(event) => setFilters((current) => ({
            ...current, nameLike: event.target.value,
          }))}
        />
        <span className="row" style={{ gap: 4, flexWrap: 'nowrap' }}>
          <IconBtn label={DOC_LABELS.filters}
            active={filtersOpen || extraFiltersActive}
            onClick={() => setFiltersOpen((open) => !open)}>
            <FilterOutlined />
          </IconBtn>
          {searchActive && (
            <IconBtn label={DOC_LABELS.clearFilters} onClick={clearSearch}>
              <CloseOutlined />
            </IconBtn>
          )}
          {!searchActive && (
            <Segmented
              value={showFolders ? 'folders' : 'flat'}
              onChange={(value) => setShowFolders(value === 'folders')}
              options={[
                { value: 'folders', label: DOC_LABELS.folders },
                { value: 'flat', label: DOC_LABELS.flat },
              ]}
            />
          )}
          <Select<DocSortField>
            value={sort}
            onChange={setSort}
            style={{ width: 104 }}
            aria-label={DOC_LABELS.sortName}
            options={[
              { value: 'name', label: DOC_LABELS.sortName },
              { value: 'lastModified', label: DOC_LABELS.sortDate },
            ]}
          />
          <IconBtn label={order === 'asc' ? 'A → Z' : 'Z → A'}
            onClick={() => setOrder(order === 'asc' ? 'desc' : 'asc')}>
            {order === 'asc' ? <SortAscendingOutlined /> : <SortDescendingOutlined />}
          </IconBtn>
        </span>
      </div>

      {filtersOpen && (
        <div className="doc-filters">
          <Select
            allowClear
            className="doc-filter"
            placeholder={DOC_LABELS.contentType}
            aria-label={DOC_LABELS.contentType}
            value={filters.definitionId}
            onChange={(value) => setFilters((current) => ({
              ...current, definitionId: value,
            }))}
            options={definitions.map((def) => ({
              value: def.id, label: def.name,
            }))}
          />
          <Select
            allowClear
            className="doc-filter"
            placeholder={DOC_LABELS.fileType}
            aria-label={DOC_LABELS.fileType}
            value={filters.mimeType}
            onChange={(value) => setFilters((current) => ({
              ...current, mimeType: value,
            }))}
            options={DOC_SEARCH_FILE_TYPES.map((o) => ({ ...o }))}
          />
          <Select
            allowClear
            className="doc-filter"
            placeholder={DOC_LABELS.scope}
            aria-label={DOC_LABELS.scope}
            value={filters.scopeType}
            onChange={(value) => setFilters((current) => ({
              ...current, scopeType: value,
            }))}
            options={DOC_SEARCH_SCOPES.map((o) => ({ ...o }))}
          />
          <Input
            type="date"
            className="doc-filter"
            aria-label={DOC_LABELS.modifiedFrom}
            title={DOC_LABELS.modifiedFrom}
            value={filters.modifiedFrom ?? ''}
            onChange={(event) => setFilters((current) => ({
              ...current, modifiedFrom: event.target.value || undefined,
            }))}
          />
          <Input
            type="date"
            className="doc-filter"
            aria-label={DOC_LABELS.modifiedTo}
            title={DOC_LABELS.modifiedTo}
            value={filters.modifiedTo ?? ''}
            onChange={(event) => setFilters((current) => ({
              ...current, modifiedTo: event.target.value || undefined,
            }))}
          />
        </div>
      )}

      {searchActive && (
        <p className="muted doc-search-count" role="status">
          {searchLoading && !search
            ? DOC_LABELS.loading
            : `${search?.total ?? 0} ${DOC_LABELS.results}`}
        </p>
      )}

      <div className="doc-row doc-head" aria-hidden>
        <span>{DOC_LABELS.name}</span>
        <span className="doc-col-meta">{DOC_LABELS.size}</span>
        <span className="doc-col-meta">{DOC_LABELS.createdBy}</span>
        <span className="doc-col-meta">{DOC_LABELS.modified}</span>
        <span />
      </div>
      <div className="doc-list-scroll">
      {pagedItems.map((item) => (
        <div key={item.id} className="doc-row" role="button" tabIndex={0}
          onClick={() => isFolder(item) ? setCurrentId(item.id) : setDetail(item)}
          onKeyDown={(event) => {
            if (event.key === 'Enter') {
              if (isFolder(item)) setCurrentId(item.id);
              else setDetail(item);
            }
          }}>
          <span className="doc-name">
            <ItemThumbnail identity={identity} item={item} />
            <span className="doc-name-text" title={docDisplayName(item.name)}>{docDisplayName(item.name)}</span>
            {!isFolder(item) && versionLabel(item) && (
              <span className="badge">{versionLabel(item)}</span>
            )}
            {searchActive && scopeLabel(item.scopeType) && (
              <span className="badge">{scopeLabel(item.scopeType)}</span>
            )}
            {searchActive && item.definitionName && (
              <span className="badge">{item.definitionName}</span>
            )}
          </span>
          <span className="doc-col-meta muted">
            {isFolder(item) ? '—' : formatSize(item.size)}
          </span>
          <span className="doc-col-meta muted doc-ellipsis">
            {docDisplayName(item.createdBy)}
          </span>
          <span className="doc-col-meta muted">
            {formatDocDate(item.lastModified)}
          </span>
          <span onClick={(event) => event.stopPropagation()}>
            <Dropdown trigger={['click']} placement="bottomRight"
              menu={{
                items: menuItems(item),
                onClick: ({ key }) => onMenuClick(item, key),
              }}>
              <DsIconBtn dataIcon="more"
                label={`${DOC_LABELS.actions} ${item.name}`}
                icon={<MoreOutlined aria-hidden />} />
            </Dropdown>
          </span>
        </div>
      ))}
      </div>
      {!searchActive && (
        <Pager page={safeDocPage} perPage={DOC_PAGE_SIZE}
          total={items.length} onPage={setDocPage} />
      )}
      {items.length === 0 && (
        <p className="muted doc-empty">
          {(searchActive ? searchLoading : loading)
            ? DOC_LABELS.loading : DOC_LABELS.empty}
        </p>
      )}
      {searchActive && search && items.length < search.total && (
        <div className="doc-load-more">
          <Button loading={searchLoading}
            onClick={() => void runSearch(search.page + 1, true)}>
            {DOC_LABELS.loadMore} ({items.length}/{search.total})
          </Button>
        </div>
      )}

      <input ref={uploadInputRef} type="file" hidden multiple
        accept={DOC_UPLOAD_ACCEPT} aria-label={DOC_LABELS.upload}
        onChange={(event) => {
          const files = event.target.files;
          event.target.value = '';
          if (files && files.length > 0) void upload(files);
        }} />
      <input ref={versionInputRef} type="file" hidden
        accept={DOC_UPLOAD_ACCEPT} aria-label={DOC_LABELS.newVersion}
        onChange={(event) => {
          const file = event.target.files?.[0];
          const target = versionTargetRef.current;
          event.target.value = '';
          if (file && target) {
            void run(
              () => documentsApi.newVersion(identity, target.id, file)
                .then(() => undefined),
              DOC_LABELS.newVersion);
          }
        }} />

      <Modal
        open={nameModal !== null}
        title={nameModal?.kind === 'rename'
          ? DOC_LABELS.rename : DOC_LABELS.newFolder}
        okText={nameModal?.kind === 'rename'
          ? DOC_LABELS.save : DOC_LABELS.create}
        cancelText={DOC_LABELS.cancel}
        okButtonProps={{ disabled: nameValue.trim() === '', loading: busy }}
        onOk={submitNameModal}
        onCancel={() => setNameModal(null)}
        destroyOnHidden
      >
        <Input autoFocus value={nameValue} aria-label={DOC_LABELS.name}
          placeholder={DOC_LABELS.name}
          onChange={(event) => setNameValue(event.target.value)}
          onPressEnter={submitNameModal} />
      </Modal>

      <Modal
        open={destModal !== null}
        title={destModal?.kind === 'copy' ? DOC_LABELS.copy : DOC_LABELS.move}
        okText={destModal?.kind === 'copy' ? DOC_LABELS.copy : DOC_LABELS.move}
        cancelText={DOC_LABELS.cancel}
        okButtonProps={{ disabled: !destId, loading: busy }}
        onOk={submitDestModal}
        onCancel={() => setDestModal(null)}
        destroyOnHidden
      >
        <Select
          value={destId}
          onChange={setDestId}
          style={{ width: '100%' }}
          placeholder={DOC_LABELS.destination}
          aria-label={DOC_LABELS.destination}
          options={destOptions.map((option) => ({
            value: option.id, label: option.label,
          }))}
        />
      </Modal>

      <DocumentDetailDrawer
        identity={identity}
        item={detail}
        onClose={() => setDetail(null)}
        onChanged={() => void refresh()}
      />
    </section>
  );
}
