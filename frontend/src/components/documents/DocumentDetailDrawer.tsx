import { useCallback, useEffect, useRef, useState } from 'react';
import { Button, Drawer, Input, Modal, Select } from 'antd';
import {
  DeleteOutlined, DownloadOutlined, FileImageOutlined, FileOutlined,
  FilePdfOutlined, PlusOutlined, RollbackOutlined, UploadOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import {
  describeError, documentsApi,
  type DocumentDefinition, type DocumentItem,
} from '../../formspike/api';
import { DOC_LABELS, DOC_UPLOAD_ACCEPT } from '../../formspike/constants';
import { IconBtn, toastError, toastSuccess } from '../ui';
import { saveBlob } from './blob';
import {
  canDownload, canEdit, fileKind, formatDocDate, formatSize,
  normalizeDefinitions, normalizeMetadata, normalizeVersions,
  propertiesToRows, rowsToProperties, versionLabel, type MetadataRow,
} from './logic';

// File detail: inline preview (image/PDF blob), content type + metadata
// rows, version history with download/revert. Labels stay short.

export function DocumentDetailDrawer({ identity, item, onClose, onChanged }: {
  identity: Identity;
  item: DocumentItem | null;
  onClose: () => void;
  onChanged: () => void;
}) {
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [definitions, setDefinitions] = useState<DocumentDefinition[]>([]);
  const [definitionId, setDefinitionId] = useState<string | undefined>();
  const [rows, setRows] = useState<MetadataRow[]>([]);
  const [versions, setVersions] = useState<DocumentItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [saving, setSaving] = useState(false);
  const versionInputRef = useRef<HTMLInputElement>(null);

  const loadVersions = useCallback(async (itemId: string) => {
    setVersions(normalizeVersions(await documentsApi.versions(identity, itemId)));
  }, [identity]);

  useEffect(() => {
    if (!item) return;
    let cancelled = false;
    let objectUrl: string | null = null;
    setLoading(true);
    setPreviewUrl(null);
    setRows([]);
    setVersions([]);
    setDefinitionId(item.definitionId);
    const kind = fileKind(item);
    void (async () => {
      const [defs, metadata, versionList, preview] = await Promise.allSettled([
        documentsApi.definitions(identity),
        documentsApi.getMetadata(identity, item.id),
        documentsApi.versions(identity, item.id),
        kind === 'pdf' || kind === 'image'
          ? documentsApi.downloadItem(identity, item.id)
          : Promise.resolve(null),
      ]);
      if (cancelled) return;
      const loadedDefs = defs.status === 'fulfilled'
        ? normalizeDefinitions(defs.value) : [];
      setDefinitions(loadedDefs);
      if (metadata.status === 'fulfilled') {
        const state = normalizeMetadata(metadata.value);
        setRows(propertiesToRows(state.properties));
        const byType = loadedDefs.find((def) => def.key === state.type);
        if (byType) setDefinitionId(byType.id);
      }
      if (versionList.status === 'fulfilled') {
        setVersions(normalizeVersions(versionList.value));
      }
      if (preview.status === 'fulfilled' && preview.value) {
        objectUrl = URL.createObjectURL(preview.value);
        setPreviewUrl(objectUrl);
      }
      const failed = [defs, metadata, versionList]
        .find((result) => result.status === 'rejected');
      if (failed && failed.status === 'rejected') {
        toastError(describeError(failed.reason));
      }
      setLoading(false);
    })();
    return () => {
      cancelled = true;
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [identity, item]);

  if (!item) return null;
  const kind = fileKind(item);
  const editable = canEdit(item);

  const download = async (target: DocumentItem) => {
    try {
      saveBlob(await documentsApi.downloadItem(identity, target.id), item.name);
    } catch (error) {
      toastError(describeError(error));
    }
  };

  const saveMetadata = async () => {
    setSaving(true);
    try {
      const definition = definitions.find((def) => def.id === definitionId);
      if (definitionId !== (item.definitionId ?? '')) {
        await documentsApi.update(identity, item.id,
          { definitionId: definitionId || null });
      }
      await documentsApi.saveMetadata(identity, item.id, {
        ...rowsToProperties(rows),
        ...(definition ? { type: definition.id } : {}),
      });
      toastSuccess(DOC_LABELS.save);
      onChanged();
    } catch (error) {
      toastError(describeError(error));
    } finally {
      setSaving(false);
    }
  };

  const revert = (version: DocumentItem) => {
    Modal.confirm({
      title: `${DOC_LABELS.revert} ${versionLabel(version) ?? ''}?`,
      okText: DOC_LABELS.revert,
      cancelText: DOC_LABELS.cancel,
      onOk: async () => {
        try {
          await documentsApi.revert(identity, item.id, version.id);
          toastSuccess(DOC_LABELS.revert);
          await loadVersions(item.id);
          onChanged();
        } catch (error) {
          toastError(describeError(error));
        }
      },
    });
  };

  const uploadNewVersion = async (file: File) => {
    try {
      await documentsApi.newVersion(identity, item.id, file);
      toastSuccess(DOC_LABELS.newVersion);
      await loadVersions(item.id);
      onChanged();
    } catch (error) {
      toastError(describeError(error));
    }
  };

  return (
    <Drawer
      open
      onClose={onClose}
      width={560}
      style={{ maxWidth: '100vw' }}
      title={(
        <span className="doc-detail-title">
          {kind === 'pdf' ? <FilePdfOutlined aria-hidden />
            : kind === 'image' ? <FileImageOutlined aria-hidden />
            : <FileOutlined aria-hidden />}
          <span>{item.name}</span>
          {versionLabel(item) && <span className="badge">{versionLabel(item)}</span>}
        </span>
      )}
      extra={(
        <span className="row" style={{ gap: 2, flexWrap: 'nowrap' }}>
          {editable && (
            <IconBtn label={DOC_LABELS.newVersion}
              onClick={() => versionInputRef.current?.click()}>
              <UploadOutlined />
            </IconBtn>
          )}
          {canDownload(item) && (
            <IconBtn label={DOC_LABELS.download} onClick={() => void download(item)}>
              <DownloadOutlined />
            </IconBtn>
          )}
        </span>
      )}
    >
      <input ref={versionInputRef} type="file" hidden accept={DOC_UPLOAD_ACCEPT}
        aria-label={DOC_LABELS.newVersion}
        onChange={(event) => {
          const file = event.target.files?.[0];
          event.target.value = '';
          if (file) void uploadNewVersion(file);
        }} />
      <div className="doc-detail-meta">
        <span>{formatSize(item.size)}</span>
        {item.createdBy && <span>{item.createdBy}</span>}
        <span>{formatDocDate(item.lastModified)}</span>
        {item.definitionName && <span>{item.definitionName}</span>}
      </div>

      {previewUrl && kind === 'image' && (
        <img className="doc-preview" src={previewUrl} alt={item.name} />
      )}
      {previewUrl && kind === 'pdf' && (
        <iframe className="doc-preview doc-preview-pdf" src={previewUrl}
          title={item.name} />
      )}
      {loading && <p className="muted">{DOC_LABELS.loading}</p>}

      <h3 className="doc-section-title">{DOC_LABELS.metadata}</h3>
      <Select
        allowClear
        disabled={!editable}
        placeholder={DOC_LABELS.contentType}
        aria-label={DOC_LABELS.contentType}
        style={{ width: '100%', marginBottom: 8 }}
        value={definitionId}
        onChange={(value) => setDefinitionId(value)}
        options={definitions.map((def) => ({ value: def.id, label: def.name }))}
      />
      {rows.map((row, index) => (
        <div key={index} className="doc-meta-row">
          <Input placeholder={DOC_LABELS.key} aria-label={DOC_LABELS.key}
            disabled={!editable} value={row.key}
            onChange={(event) => setRows((current) => current.map(
              (entry, i) => i === index ? { ...entry, key: event.target.value } : entry))} />
          <Input placeholder={DOC_LABELS.value} aria-label={DOC_LABELS.value}
            disabled={!editable} value={row.value}
            onChange={(event) => setRows((current) => current.map(
              (entry, i) => i === index ? { ...entry, value: event.target.value } : entry))} />
          {editable && (
            <IconBtn label={DOC_LABELS.removeRow}
              onClick={() => setRows((current) =>
                current.filter((_, i) => i !== index))}>
              <DeleteOutlined />
            </IconBtn>
          )}
        </div>
      ))}
      {editable && (
        <div className="row" style={{ marginTop: 8 }}>
          <Button icon={<PlusOutlined aria-hidden />}
            onClick={() => setRows((current) => [...current, { key: '', value: '' }])}>
            {DOC_LABELS.addRow}
          </Button>
          <Button type="primary" loading={saving}
            onClick={() => void saveMetadata()}>
            {DOC_LABELS.save}
          </Button>
        </div>
      )}

      <h3 className="doc-section-title">{DOC_LABELS.versions}</h3>
      {versions.length === 0 && !loading && (
        <p className="muted">{DOC_LABELS.empty}</p>
      )}
      {versions.map((version, index) => (
        <div key={version.id} className="doc-version-row">
          {versionLabel(version) && (
            <span className="badge">{versionLabel(version)}</span>
          )}
          <span className="doc-version-meta">
            {formatDocDate(version.lastModified)}
            {version.createdBy ? ` · ${version.createdBy}` : ''}
            {version.size !== undefined ? ` · ${formatSize(version.size)}` : ''}
          </span>
          <span className="row" style={{ gap: 2, flexWrap: 'nowrap' }}>
            <IconBtn label={DOC_LABELS.download}
              onClick={() => void download(version)}>
              <DownloadOutlined />
            </IconBtn>
            {editable && index > 0 && (
              <IconBtn label={DOC_LABELS.revert} onClick={() => revert(version)}>
                <RollbackOutlined />
              </IconBtn>
            )}
          </span>
        </div>
      ))}
    </Drawer>
  );
}
