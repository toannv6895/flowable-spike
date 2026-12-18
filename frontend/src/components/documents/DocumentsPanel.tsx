import { useCallback, useEffect, useRef, useState } from 'react';
import { Dropdown, Input, Modal, Segmented, Select } from 'antd';
import {
  CopyOutlined, DeleteOutlined, DownloadOutlined, EditOutlined,
  EyeOutlined, FileImageOutlined, FileOutlined, FilePdfOutlined,
  FolderAddOutlined, FolderOutlined, MoreOutlined, ReloadOutlined,
  SortAscendingOutlined, SortDescendingOutlined, SwapOutlined,
  UploadOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import {
  describeError, documentsApi,
  type DocumentFolder, type DocumentItem,
} from '../../formspike/api';
import {
  DOC_LABELS, DOC_UPLOAD_ACCEPT,
  type DocSortField, type DocSortOrder,
} from '../../formspike/constants';
import { IconBtn, toastError, toastSuccess } from '../ui';
import { saveBlob } from './blob';
import { DocumentDetailDrawer } from './DocumentDetailDrawer';
import {
  buildBreadcrumb, canCreateIn, canDelete, canDownload, canEdit,
  canMoveCopy, canNewVersion, destinationOptions, fileKind, formatDocDate,
  formatSize, isFolder, normalizeFolder, sortItems, versionLabel,
  type DestinationOption,
} from './logic';

// Work Documents: breadcrumb folder browser over the content API.
// Icon toolbar, short labels, permission-gated actions.

type NameModal = { kind: 'createFolder' } | { kind: 'rename'; item: DocumentItem };
type DestModal = { kind: 'move' | 'copy'; item: DocumentItem };

function ItemIcon({ item }: { item: DocumentItem }) {
  const kind = fileKind(item);
  if (kind === 'folder') return <FolderOutlined aria-hidden />;
  if (kind === 'pdf') return <FilePdfOutlined aria-hidden />;
  if (kind === 'image') return <FileImageOutlined aria-hidden />;
  return <FileOutlined aria-hidden />;
}

export function DocumentsPanel({ identity, refreshNonce = 0 }: {
  identity: Identity;
  refreshNonce?: number;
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
  const uploadInputRef = useRef<HTMLInputElement>(null);
  const versionInputRef = useRef<HTMLInputElement>(null);
  const versionTargetRef = useRef<DocumentItem | null>(null);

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
  useEffect(() => { setCurrentId('top'); setDetail(null); }, [identity]);

  const items = sortItems(
    (folder?.content ?? []).filter((item) => showFolders || !isFolder(item)),
    sort, order);
  const breadcrumb = buildBreadcrumb(folder);
  const canCreate = canCreateIn(folder);

  const run = async (action: () => Promise<void>, success?: string) => {
    setBusy(true);
    try {
      await action();
      if (success) toastSuccess(success);
      await load();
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
    ...(canNewVersion(item) ? [{
      key: 'newVersion', icon: <UploadOutlined aria-hidden />,
      label: DOC_LABELS.newVersion,
    }] : []),
    ...(canEdit(item) ? [{
      key: 'rename', icon: <EditOutlined aria-hidden />,
      label: DOC_LABELS.rename,
    }] : []),
    ...(canMoveCopy(item) ? [
      { key: 'move', icon: <SwapOutlined aria-hidden />, label: DOC_LABELS.move },
      { key: 'copy', icon: <CopyOutlined aria-hidden />, label: DOC_LABELS.copy },
    ] : []),
    ...(canDelete(item) ? [{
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
    <section className="card doc-panel" style={{ marginBottom: 16 }}>
      <div className="doc-toolbar">
        <nav className="doc-breadcrumb" aria-label={DOC_LABELS.title}>
          {breadcrumb.map((entry, index) => (
            <span key={entry.id} className="doc-crumb-wrap">
              {index > 0 && <span className="doc-crumb-sep" aria-hidden>/</span>}
              <button type="button" className="doc-crumb"
                disabled={index === breadcrumb.length - 1}
                onClick={() => setCurrentId(entry.id)}>
                {entry.name}
              </button>
            </span>
          ))}
        </nav>
        <span className="row doc-toolbar-actions">
          <IconBtn label={DOC_LABELS.upload} disabled={!canCreate || busy}
            onClick={() => uploadInputRef.current?.click()}>
            <UploadOutlined />
          </IconBtn>
          <IconBtn label={DOC_LABELS.newFolder} disabled={!canCreate || busy}
            onClick={() => { setNameValue(''); setNameModal({ kind: 'createFolder' }); }}>
            <FolderAddOutlined />
          </IconBtn>
          <IconBtn label={DOC_LABELS.downloadAll}
            disabled={!folder || folder.id === 'top' || items.length === 0 || busy}
            onClick={() => { if (folder) void download(folder); }}>
            <DownloadOutlined />
          </IconBtn>
          <IconBtn label={DOC_LABELS.refresh} disabled={loading}
            onClick={() => void load()}>
            <ReloadOutlined spin={loading} />
          </IconBtn>
        </span>
      </div>

      <div className="doc-controls">
        <Segmented
          value={showFolders ? 'folders' : 'flat'}
          onChange={(value) => setShowFolders(value === 'folders')}
          options={[
            { value: 'folders', label: DOC_LABELS.folders },
            { value: 'flat', label: DOC_LABELS.flat },
          ]}
        />
        <span className="row" style={{ gap: 4, flexWrap: 'nowrap' }}>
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

      <div className="doc-row doc-head" aria-hidden>
        <span>{DOC_LABELS.name}</span>
        <span className="doc-col-meta">{DOC_LABELS.size}</span>
        <span className="doc-col-meta">{DOC_LABELS.createdBy}</span>
        <span className="doc-col-meta">{DOC_LABELS.modified}</span>
        <span />
      </div>
      {items.map((item) => (
        <div key={item.id} className="doc-row" role="button" tabIndex={0}
          onClick={() => isFolder(item) ? setCurrentId(item.id) : setDetail(item)}
          onKeyDown={(event) => {
            if (event.key === 'Enter') {
              if (isFolder(item)) setCurrentId(item.id);
              else setDetail(item);
            }
          }}>
          <span className="doc-name">
            <ItemIcon item={item} />
            <span className="doc-name-text">{item.name}</span>
            {!isFolder(item) && versionLabel(item) && (
              <span className="badge">{versionLabel(item)}</span>
            )}
          </span>
          <span className="doc-col-meta muted">
            {isFolder(item) ? '—' : formatSize(item.size)}
          </span>
          <span className="doc-col-meta muted doc-ellipsis">
            {item.createdBy ?? '—'}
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
              <button type="button" className="icon-btn"
                aria-label={`${DOC_LABELS.actions} ${item.name}`}
                title={DOC_LABELS.actions}>
                <MoreOutlined aria-hidden />
              </button>
            </Dropdown>
          </span>
        </div>
      ))}
      {items.length === 0 && (
        <p className="muted doc-empty">
          {loading ? DOC_LABELS.loading : DOC_LABELS.empty}
        </p>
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
        onChanged={() => void load()}
      />
    </section>
  );
}
