import { useCallback, useEffect, useRef, useState } from 'react';
import { Button, Drawer, Input, Modal, Select } from 'antd';
import {
  DeleteOutlined, DownloadOutlined, FileImageOutlined, FileOutlined,
  FilePdfOutlined, PlusOutlined, RollbackOutlined, UploadOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import {
  describeError, documentsApi, workApi,
  type DocumentDefinition, type DocumentItem,
} from '../../formspike/api';
import { normalizeFormDefinition } from '../../formspike/normalize';
import type { FormSchema } from '../../formspike/schema';
import { validateComponents } from '../../formspike/validation';
import { AntdFormView } from '../AntdFormView';
import { DOC_LABELS, DOC_UPLOAD_ACCEPT } from '../../formspike/constants';
import { IconBtn, toastError, toastSuccess } from '../ui';
import { cachedBlobUrl, saveBlob } from './blob';
import {
  canDownload, canEdit, fileKind, formatDocDate, formatSize,
  metadataFormKey, normalizeDefinitions, normalizeMetadata, normalizeVersions,
  previewSource, propertiesToRows, rowsToProperties, valuesToProperties,
  versionLabel, type MetadataRow,
} from './logic';

// File detail: DOC-08 preview via previewUrl (docx/text embed their PDF
// rendition, PDF/image the original; icon + download when previewUrl
// is null or fails), content type + metadata rows, version history
// with download/revert. Labels stay short.

export function DocumentDetailDrawer({ identity, item, onClose, onChanged }: {
  identity: Identity;
  item: DocumentItem | null;
  onClose: () => void;
  onChanged: () => void;
}) {
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [previewFailed, setPreviewFailed] = useState(false);
  const [definitions, setDefinitions] = useState<DocumentDefinition[]>([]);
  const [definitionId, setDefinitionId] = useState<string | undefined>();
  const [attachedId, setAttachedId] = useState<string | undefined>();
  const [rows, setRows] = useState<MetadataRow[]>([]);
  const [versions, setVersions] = useState<DocumentItem[]>([]);
  const [schema, setSchema] = useState<FormSchema | null>(null);
  const [formValues, setFormValues] = useState<Record<string, unknown>>({});
  const [savedProperties, setSavedProperties] =
    useState<Record<string, string>>({});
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
    setPreviewFailed(false);
    setRows([]);
    setSchema(null);
    setFormValues({});
    setSavedProperties({});
    setVersions([]);
    setDefinitionId(item.definitionId);
    setAttachedId(item.definitionId);
    const preview = previewSource(item);
    void (async () => {
      const [defs, metadata, versionList, previewBlob] =
        await Promise.allSettled([
          documentsApi.definitions(identity),
          documentsApi.getMetadata(identity, item.id),
          documentsApi.versions(identity, item.id),
          // previewUrl (rendition/original) when sent; original bytes
          // for a legacy payload without rendition fields.
          preview === null ? Promise.resolve(null)
            : preview.url ? cachedBlobUrl(identity, preview.url)
              : documentsApi.downloadItem(identity, item.id)
                .then((blob) => URL.createObjectURL(blob)),
        ]);
      if (cancelled) return;
      const loadedDefs = defs.status === 'fulfilled'
        ? normalizeDefinitions(defs.value) : [];
      setDefinitions(loadedDefs);
      if (metadata.status === 'fulfilled') {
        const state = normalizeMetadata(metadata.value);
        setRows(propertiesToRows(state.properties));
        setSavedProperties(state.properties);
        setFormValues(state.properties);
        const byType = loadedDefs.find((def) => def.key === state.type)
          ?? loadedDefs.find((def) => def.id === state.type);
        if (byType) {
          setDefinitionId(byType.id);
          setAttachedId((current) => current ?? byType.id);
        }
      }
      if (versionList.status === 'fulfilled') {
        setVersions(normalizeVersions(versionList.value));
      }
      if (previewBlob.status === 'fulfilled' && previewBlob.value) {
        // Cached rendition URLs stay alive for the session; only the
        // legacy original-bytes URL is ours to revoke.
        objectUrl = preview?.url ? null : previewBlob.value;
        setPreviewUrl(previewBlob.value);
      } else if (previewBlob.status === 'rejected') {
        setPreviewFailed(true);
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

  const selectedDefinition = definitions.find((def) => def.id === definitionId);
  const formMode = definitionId && definitionId === attachedId ? 'edit' : 'create';
  const metadataForm = metadataFormKey(selectedDefinition, formMode);

  useEffect(() => {
    if (!metadataForm) {
      setSchema(null);
      return;
    }
    let cancelled = false;
    workApi.getFormDefinition(identity, metadataForm)
      .then((definition) => {
        if (cancelled) return;
        const normalized = normalizeFormDefinition(definition, metadataForm);
        // Metadata form is a plain form without outcomes/submit.
        setSchema(normalized ? { ...normalized, outcomes: [] } : null);
      })
      .catch((error: unknown) => {
        if (!cancelled) {
          setSchema(null);
          toastError(describeError(error));
        }
      });
    return () => { cancelled = true; };
  }, [identity, metadataForm, item?.id]);

  if (!item) return null;
  const kind = fileKind(item);
  const preview = previewSource(item);
  const editable = canEdit(item);

  const download = async (target: DocumentItem) => {
    try {
      saveBlob(await documentsApi.downloadItem(identity, target.id), item.name);
    } catch (error) {
      toastError(describeError(error));
    }
  };

  const changeDefinition = (value: string | undefined) => {
    // Removing the type warns first (observed UI behaviour); the server
    // keeps saved metadata, only the type link goes away.
    if (!value && attachedId) {
      Modal.confirm({
        title: DOC_LABELS.removeTypeTitle,
        content: DOC_LABELS.removeTypeBody,
        okText: DOC_LABELS.delete,
        cancelText: DOC_LABELS.cancel,
        onOk: () => {
          setDefinitionId(undefined);
          setFormValues(savedProperties);
        },
      });
      return;
    }
    setDefinitionId(value);
    setFormValues(savedProperties);
  };

  const saveMetadata = async () => {
    // Required/validation from the metadata form schema blocks save in
    // the UI; the server stays non-validating (observed contract).
    if (schema) {
      const errors = validateComponents(schema.components, formValues);
      if (errors.length > 0) {
        toastError(errors.map((entry) => entry.message).join(' · '));
        return;
      }
    }
    setSaving(true);
    try {
      const definition = definitions.find((def) => def.id === definitionId);
      if (definitionId !== (item.definitionId ?? '')) {
        await documentsApi.update(identity, item.id,
          { definitionId: definitionId || null });
      }
      await documentsApi.saveMetadata(identity, item.id, {
        ...(schema
          ? { ...savedProperties, ...valuesToProperties(formValues) }
          : rowsToProperties(rows)),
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

      {previewUrl && preview?.kind === 'image' && !previewFailed && (
        <img className="doc-preview" src={previewUrl} alt={item.name}
          onError={() => setPreviewFailed(true)} />
      )}
      {previewUrl && preview?.kind === 'pdf' && !previewFailed && (
        <iframe className="doc-preview doc-preview-pdf" src={previewUrl}
          title={item.name} />
      )}
      {!loading && (!preview || previewFailed) && (
        <div className="doc-preview-empty">
          {kind === 'pdf' ? <FilePdfOutlined aria-hidden />
            : kind === 'image' ? <FileImageOutlined aria-hidden />
            : <FileOutlined aria-hidden />}
          <span className="muted">{DOC_LABELS.noPreview}</span>
          {canDownload(item) && (
            <Button icon={<DownloadOutlined aria-hidden />}
              onClick={() => void download(item)}>
              {DOC_LABELS.download}
            </Button>
          )}
        </div>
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
        onChange={changeDefinition}
        options={definitions.map((def) => ({ value: def.id, label: def.name }))}
      />
      {schema && editable ? (
        <div className="doc-metadata-form">
          <AntdFormView
            key={`${metadataForm}/${formMode}/${item.id}`}
            identity={identity}
            schema={schema}
            locale="vi"
            initialData={savedProperties}
            onDataChange={setFormValues}
          />
        </div>
      ) : rows.map((row, index) => (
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
          {!schema && (
            <Button icon={<PlusOutlined aria-hidden />}
              onClick={() => setRows((current) => [...current, { key: '', value: '' }])}>
              {DOC_LABELS.addRow}
            </Button>
          )}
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
