import { t as tr } from '../i18n';
import {
  Suspense, lazy, useCallback, useEffect, useRef, useState,
} from 'react';
import {
  Alert, Button, Input, Modal, Progress, Select, Space, Spin, Tag,
  Typography,
} from 'antd';
import {
  DeleteOutlined, DownloadOutlined, FileImageOutlined, FileOutlined,
  FilePdfOutlined, PlusOutlined, UploadOutlined,
} from '@ant-design/icons';
import { Identity } from '../api/types';
import {
  describeError, documentsApi, downloadFile, uploadFormFile,
  workApi, type DocumentDefinition,
} from '../formspike/api';
import {
  acceptAttribute, attachmentConfig, attachmentRefs, attachmentValue,
  canDeleteAttachment, checkAttachmentCandidate, effectiveMinFiles,
  formatBytes, RuntimeScope, type AttachmentRef,
} from '../formspike/attachment';
import { fileDownloadUrl } from '../formspike/constants';
import { FormHandlers } from '../formspike/env';
import { normalizeFormDefinition } from '../formspike/normalize';
import { FormComponent, FormSchema, Locale, resolveLabel }
  from '../formspike/schema';
import { validateComponents } from '../formspike/validation';
import { cachedBlobUrl } from './documents/blob';
import {
  metadataFormKey, normalizeDefinitions, previewSource, rowsToProperties,
  thumbnailSource, valuesToProperties, type MetadataRow,
} from './documents/logic';
import { Btn } from '../ui';

// Same lazy PDF adapter as pdfViewer (pinned react-pdf/pdfjs); the
// browser's built-in PDF plugin is not relied on for previews.
const PdfViewerAdapter = lazy(() => import('./pdf/PdfViewerAdapter'));
// DOC-06 runtime attachment field: multi drag-drop/select/paste,
// per-file progress, preview by previewType, delete by allowDelete +
// submitted state, content type + metadata form at upload, and
// autoupload=false staging (uploaded by the form submit).

export type PendingUploader = () => Promise<Map<string, AttachmentRef>>;

interface StagedFile {
  file: File;
  definitionKey?: string;
  metadataProperties?: Record<string, string>;
}

/** Staged (autoupload=false) files survive field remounts (wizard/tab). */
const stagedFiles = new Map<string, StagedFile>();
/** Uploaded pending refs, so a submit retry does not re-upload. */
const uploadedPending = new Map<string, AttachmentRef>();

const definitionCache = new Map<string, Promise<DocumentDefinition[]>>();
function loadDefinitions(identity: Identity): Promise<DocumentDefinition[]> {
  const key = `${identity.tenant}:${identity.user}`;
  let promise = definitionCache.get(key);
  if (!promise) {
    promise = documentsApi.definitions(identity)
      .then(normalizeDefinitions)
      .catch(() => []);
    definitionCache.set(key, promise);
  }
  return promise;
}

function fileKindOf(ref: Pick<AttachmentRef, 'name' | 'contentType'>):
  'pdf' | 'image' | 'file' {
  const mime = (ref.contentType ?? '').toLowerCase();
  const name = (ref.name ?? '').toLowerCase();
  if (mime === 'application/pdf' || name.endsWith('.pdf')) return 'pdf';
  if (mime.startsWith('image/') || /\.(png|jpe?g|gif|webp)$/.test(name)) {
    return 'image';
  }
  return 'file';
}

function KindIcon({ ref: fileRef, size = 20 }: {
  ref: Pick<AttachmentRef, 'name' | 'contentType'>; size?: number;
}) {
  const kind = fileKindOf(fileRef);
  const style = { fontSize: size };
  if (kind === 'pdf') return <FilePdfOutlined style={style} aria-hidden />;
  if (kind === 'image') return <FileImageOutlined style={style} aria-hidden />;
  return <FileOutlined style={style} aria-hidden />;
}

/**
 * DOC-08 preview fetched with identity headers. Cards prefer the
 * thumbnail rendition, then the inline original, then the mime icon;
 * the large modal embeds previewUrl (docx/text -> PDF rendition).
 */
function BlobPreview({ identity, fileRef, height, large = false }: {
  identity: Identity; fileRef: AttachmentRef; height: number;
  large?: boolean;
}) {
  const kind = fileKindOf(fileRef);
  const rendition = {
    id: fileRef.fileId, name: fileRef.name,
    mimeType: fileRef.contentType,
    thumbnailUrl: fileRef.thumbnailUrl, previewUrl: fileRef.previewUrl,
  };
  const original = fileRef.fileId ? fileDownloadUrl(fileRef.fileId) : null;
  const candidates: { url: string; kind: 'image' | 'pdf' }[] = [];
  if (large) {
    const preview = previewSource(rendition);
    const url = preview?.url ?? original;
    if (preview && url) candidates.push({ url, kind: preview.kind });
  } else {
    const thumb = thumbnailSource(rendition);
    if (thumb) candidates.push({ url: thumb, kind: 'image' });
    if (kind !== 'file' && original) {
      candidates.push({ url: original, kind });
    }
  }
  const candidatesKey = candidates.map((entry) => entry.url).join('|');
  const [attempt, setAttempt] = useState(0);
  const [url, setUrl] = useState<string | null>(null);
  useEffect(() => { setAttempt(0); setUrl(null); }, [candidatesKey]);
  const candidate = candidates[attempt];
  useEffect(() => {
    if (!candidate) return undefined;
    let alive = true;
    setUrl(null);
    cachedBlobUrl(identity, candidate.url)
      .then((objectUrl) => { if (alive) setUrl(objectUrl); })
      .catch(() => { if (alive) setAttempt((current) => current + 1); });
    return () => { alive = false; };
    // candidatesKey captures the candidate list; attempt picks within it.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity, candidatesKey, attempt]);
  if (!candidate) {
    return <KindIcon ref={fileRef} size={Math.min(40, height / 2)} />;
  }
  if (!url) return <Spin size="small" />;
  return candidate.kind === 'image' ? (
    <img src={url} alt={fileRef.name ?? fileRef.fileId}
      onError={() => setAttempt((current) => current + 1)}
      style={{
        width: '100%', height, objectFit: 'cover', borderRadius: 6,
        display: 'block',
      }} />
  ) : (
    <Suspense fallback={<Spin size="small" />}>
      <PdfViewerAdapter src={url} height={height} toolbar={large}
        initialPage={1} label={fileRef.name ?? fileRef.fileId} />
    </Suspense>
  );
}

interface UploadingEntry {
  localId: string;
  name: string;
  size: number;
  progress: number;
}

interface QueuedFile {
  localId: string;
  file: File;
}

export interface AttachmentFieldProps {
  identity: Identity;
  component: FormComponent;
  formKey: string;
  locale: Locale;
  disabled?: boolean;
  value?: unknown;
  onChange?: (value: unknown) => void;
  runtimeScope: RuntimeScope;
  handlers?: FormHandlers;
  /** Render a metadata form schema (AntdFormView from the parent). */
  renderMetadataForm: (
    schema: FormSchema,
    initial: Record<string, unknown>,
    onChange: (values: Record<string, unknown>) => void,
  ) => React.ReactNode;
  registerPendingUploader: (
    componentId: string, uploader: PendingUploader | null,
  ) => void;
}

let localCounter = 0;
/** Stable empty initial data: a fresh {} would reset the metadata form. */
const EMPTY_METADATA: Record<string, unknown> = {};
const nextLocalId = () => `local-${Date.now()}-${localCounter += 1}`;

export function AttachmentField(props: AttachmentFieldProps) {
  const { identity, component: c, locale } = props;
  const config = attachmentConfig(c);
  const refs = attachmentRefs(props.value);
  const refsRef = useRef<AttachmentRef[]>(refs);
  refsRef.current = refs;
  const [uploading, setUploading] = useState<UploadingEntry[]>([]);
  const [queue, setQueue] = useState<QueuedFile[]>([]);
  const [localError, setLocalError] = useState('');
  const [definitions, setDefinitions] = useState<DocumentDefinition[]>([]);
  const [openRef, setOpenRef] = useState<AttachmentRef | null>(null);
  const [deletingId, setDeletingId] = useState('');
  const inputRef = useRef<HTMLInputElement>(null);
  const enrichedIds = useRef(new Set<string>());

  const updateRefs = useCallback((next: AttachmentRef[]) => {
    refsRef.current = next;
    props.onChange?.(attachmentValue(next, config.multiple));
    // config.multiple is stable per component definition.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [props.onChange, config.multiple]);

  // Content types for the picker / definition name tags.
  useEffect(() => {
    if (!config.hasContentModel) return;
    let alive = true;
    void loadDefinitions(identity).then((defs) => {
      if (alive) setDefinitions(defs);
    });
    return () => { alive = false; };
  }, [identity, config.hasContentModel]);

  // Enrich initial refs with submitted/definition state from the list
  // endpoint so newOnly delete visibility matches the server.
  useEffect(() => {
    const unknown = refs.filter((ref) => !ref.pending && ref.fileId
      && ref.submitted === undefined && !enrichedIds.current.has(ref.fileId));
    if (unknown.length === 0) return;
    unknown.forEach((ref) => enrichedIds.current.add(ref.fileId));
    let alive = true;
    workApi.listFiles(identity)
      .then((files) => {
        if (!alive) return;
        const byId = new Map(files.map((file) => [file.fileId, file]));
        let changed = false;
        const next = refsRef.current.map((ref) => {
          const found = byId.get(ref.fileId);
          if (!found || ref.submitted !== undefined) return ref;
          changed = true;
          return {
            ...ref,
            name: ref.name ?? found.name,
            size: ref.size ?? found.size,
            contentType: ref.contentType ?? found.contentType,
            definitionId: ref.definitionId ?? found.definitionId,
            definitionKey: ref.definitionKey ?? found.definitionKey,
            submitted: found.submitted ?? true,
          };
        });
        if (changed) updateRefs(next);
      })
      .catch(() => undefined);
    return () => { alive = false; };
    // refs identity changes every render; key on the id list instead.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity, refs.map((ref) => ref.fileId).join(','), updateRefs]);

  const definitionName = (key: string | undefined) => key
    ? definitions.find((def) => def.key === key)?.name ?? key : undefined;

  const uploadOne = useCallback(async (
    file: File, localId: string,
    definitionKey?: string,
    metadataProperties?: Record<string, string>,
  ): Promise<AttachmentRef> => {
    setUploading((current) => [...current,
      { localId, name: file.name, size: file.size, progress: 0 }]);
    try {
      const ref = await uploadFormFile(identity, file, {
        taskId: props.runtimeScope.taskId,
        caseInstanceId: props.runtimeScope.caseInstanceId,
        definitionKey,
        metadataProperties,
        formKey: props.formKey,
        componentId: c.id,
      }, (progress) => setUploading((current) => current.map((entry) =>
        entry.localId === localId ? { ...entry, progress } : entry)));
      props.handlers?.onUpload?.({
        fileId: ref.fileId, name: ref.name, size: ref.size,
        contentType: ref.contentType,
        definitionId: ref.definitionId, definitionKey: ref.definitionKey,
        submitted: false,
      });
      return ref;
    } finally {
      setUploading((current) =>
        current.filter((entry) => entry.localId !== localId));
    }
  }, [identity, props.runtimeScope, props.formKey, props.handlers, c.id]);

  const processFile = useCallback(async (
    file: File, localId: string,
    definitionKey?: string,
    metadataProperties?: Record<string, string>,
  ) => {
    if (!config.autoupload) {
      stagedFiles.set(localId, { file, definitionKey, metadataProperties });
      const pendingRef: AttachmentRef = {
        fileId: '', name: file.name, size: file.size,
        contentType: file.type || undefined,
        definitionKey, metadataProperties,
        pending: true, localId,
      };
      updateRefs(config.multiple
        ? [...refsRef.current, pendingRef] : [pendingRef]);
      return;
    }
    try {
      const ref = await uploadOne(
        file, localId, definitionKey, metadataProperties);
      updateRefs(config.multiple ? [...refsRef.current, ref] : [ref]);
    } catch (error) {
      const message = describeError(error);
      setLocalError(message);
      props.handlers?.onApiError?.(message);
    }
  }, [config.autoupload, config.multiple, updateRefs, uploadOne,
    props.handlers]);

  // autoupload=false: the form submit uploads staged files first.
  useEffect(() => {
    if (config.autoupload) return undefined;
    const uploader: PendingUploader = async () => {
      const uploaded = new Map<string, AttachmentRef>();
      for (const ref of refsRef.current) {
        if (!ref.pending || !ref.localId) continue;
        const cached = uploadedPending.get(ref.localId);
        if (cached) {
          uploaded.set(ref.localId, cached);
          continue;
        }
        const staged = stagedFiles.get(ref.localId);
        if (!staged) {
          throw new Error(tr('form.fileIsNoLongerStagedSelectIt', [ref.name ?? '']));
        }
        const uploadedRef = await uploadOne(
          staged.file, ref.localId,
          staged.definitionKey, staged.metadataProperties);
        uploaded.set(ref.localId, uploadedRef);
        uploadedPending.set(ref.localId, uploadedRef);
        stagedFiles.delete(ref.localId);
      }
      return uploaded;
    };
    props.registerPendingUploader(c.id, uploader);
    return () => props.registerPendingUploader(c.id, null);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [config.autoupload, c.id, uploadOne, locale]);

  const acceptFiles = useCallback((files: File[]) => {
    if (props.disabled || files.length === 0) return;
    setLocalError('');
    const errors: string[] = [];
    const accepted: File[] = [];
    const inFlight = uploading.length + queue.length;
    for (const file of files) {
      const candidateError = checkAttachmentCandidate(c, file, locale);
      if (candidateError) {
        errors.push(candidateError);
        continue;
      }
      const projected = (config.multiple ? refsRef.current.length : 0)
        + inFlight + accepted.length + 1;
      if (config.maxFiles !== null && projected > config.maxFiles) {
        errors.push(tr('form.atMostFileS', [config.maxFiles]));
        continue;
      }
      accepted.push(file);
    }
    if (errors.length > 0) {
      setLocalError([...new Set(errors)].join(' '));
      props.handlers?.onApiError?.(errors[0]);
    }
    if (accepted.length === 0) return;
    if (config.hasContentModel) {
      setQueue((current) => [...current,
        ...accepted.map((file) => ({ localId: nextLocalId(), file }))]);
    } else {
      for (const file of accepted) {
        void processFile(file, nextLocalId());
      }
    }
  }, [props.disabled, props.handlers, uploading.length, queue.length,
    c, locale, config.multiple, config.maxFiles, config.hasContentModel,
    processFile]);

  const deleteRef = async (ref: AttachmentRef) => {
    setLocalError('');
    if (ref.pending) {
      if (ref.localId) stagedFiles.delete(ref.localId);
      updateRefs(refsRef.current.filter((item) => item !== ref
        && item.localId !== ref.localId));
      return;
    }
    setDeletingId(ref.fileId);
    try {
      await workApi.deleteFile(identity, ref.fileId, props.formKey, c.id);
      updateRefs(refsRef.current.filter(
        (item) => item.fileId !== ref.fileId));
    } catch (error) {
      const message = describeError(error);
      setLocalError(message);
      props.handlers?.onApiError?.(message);
    } finally {
      setDeletingId('');
    }
  };

  const min = effectiveMinFiles(config, Boolean(c.required));
  const countLabel = `${refs.length}`
    + (config.maxFiles !== null ? `/${config.maxFiles}` : '')
    + (min > 0 ? ` · ≥${min}` : '');

  const refActions = (ref: AttachmentRef) => (
    <Space size={2}>
      {!ref.pending && ref.fileId ? (
        <Button size="small" type="text" aria-label={tr('common.download')}
          icon={<DownloadOutlined aria-hidden />}
          onClick={() => downloadFile(identity, {
            fileId: ref.fileId, name: ref.name,
          }).catch((error: unknown) => setLocalError(describeError(error)))} />
      ) : null}
      {canDeleteAttachment(config, ref) && !props.disabled ? (
        <Button size="small" type="text" danger
          aria-label={`${tr('common.deleteb1cb')} ${ref.name ?? ref.fileId}`}
          loading={deletingId === ref.fileId}
          icon={<DeleteOutlined aria-hidden />}
          onClick={() => void deleteRef(ref)} />
      ) : null}
    </Space>
  );

  const refMeta = (ref: AttachmentRef) => (
    <Space size={4} wrap>
      {ref.size !== undefined
        ? <Typography.Text type="secondary">{formatBytes(ref.size)}</Typography.Text>
        : null}
      {ref.definitionKey
        ? <Tag>{definitionName(ref.definitionKey)}</Tag> : null}
      {ref.pending
        ? <Tag color="gold">{tr('form.pending')}</Tag> : null}
    </Space>
  );

  const renderRefs = () => {
    if (refs.length === 0) return null;
    if (config.previewType === 'none') {
      return (
        <Space wrap size={[4, 4]} style={{ marginTop: 8 }}>
          {refs.map((ref) => (
            <Tag key={ref.localId ?? ref.fileId} style={{ margin: 0 }}>
              {ref.name ?? ref.fileId} {refActions(ref)}
            </Tag>
          ))}
        </Space>
      );
    }
    if (config.previewType === 'thumbnail'
      || config.previewType === 'gallery') {
      const gallery = config.previewType === 'gallery';
      return (
        <div style={{
          display: 'grid', gap: 8, marginTop: 8,
          gridTemplateColumns: gallery
            ? 'repeat(auto-fill,minmax(128px,1fr))'
            : 'repeat(auto-fill,minmax(96px,128px))',
        }}>
          {refs.map((ref) => (
            <div key={ref.localId ?? ref.fileId} className="flw-attach-card">
              <Btn variant="ghost" type="button" className="flw-attach-thumb"
                aria-label={ref.name ?? ref.fileId}
                disabled={ref.pending || !ref.fileId}
                onClick={() => setOpenRef(ref)}>
                {ref.pending || !ref.fileId
                  ? <KindIcon ref={ref} size={32} />
                  : <BlobPreview identity={identity} fileRef={ref}
                      height={gallery ? 96 : 72} />}
              </Btn>
              <Typography.Text ellipsis
                title={ref.name ?? ref.fileId}
                style={{ display: 'block', fontSize: 12 }}>
                {ref.name ?? ref.fileId}
              </Typography.Text>
              <div className="flw-attach-card-foot">
                {refMeta(ref)}{refActions(ref)}
              </div>
            </div>
          ))}
        </div>
      );
    }
    // icon | list rows
    return (
      <div style={{ marginTop: 8 }}>
        {refs.map((ref) => (
          <div key={ref.localId ?? ref.fileId} className="flw-attach-row">
            <KindIcon ref={ref} size={config.previewType === 'icon' ? 22 : 16} />
            <span style={{ flex: 1, minWidth: 0 }}>
              <Typography.Text ellipsis title={ref.name ?? ref.fileId}
                style={{ display: 'block' }}>
                {ref.name ?? ref.fileId}
              </Typography.Text>
              {config.previewType === 'list' ? refMeta(ref) : null}
            </span>
            {config.previewType === 'icon' ? refMeta(ref) : null}
            {refActions(ref)}
          </div>
        ))}
      </div>
    );
  };

  return (
    <div data-testid="attachment-field" data-component-id={c.id}>
      <div
        className="flw-attach-drop"
        role="button" tabIndex={props.disabled ? -1 : 0}
        aria-label={resolveLabel(c.label, locale)}
        onClick={() => { if (!props.disabled) inputRef.current?.click(); }}
        onKeyDown={(event) => {
          if ((event.key === 'Enter' || event.key === ' ')
            && !props.disabled) {
            event.preventDefault();
            inputRef.current?.click();
          }
        }}
        onDragOver={(event) => event.preventDefault()}
        onDrop={(event) => {
          event.preventDefault();
          acceptFiles([...event.dataTransfer.files]);
        }}
        onPaste={(event) => {
          const files = [...event.clipboardData.files];
          if (files.length > 0) {
            event.preventDefault();
            acceptFiles(files);
          }
        }}
      >
        <UploadOutlined aria-hidden />
        <span>{tr('form.upload')}</span>
        <Tag style={{ margin: 0 }}>{countLabel}</Tag>
        {config.validExtensions.length > 0 ? (
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            {config.validExtensions.map((ext) => `.${ext}`).join(' ')}
          </Typography.Text>
        ) : null}
      </div>
      <input ref={inputRef} type="file" hidden style={{ display: 'none' }}
        aria-label={`${tr('form.selectFile')} ${resolveLabel(c.label, locale)}`}
        multiple={config.multiple}
        accept={acceptAttribute(c)}
        disabled={props.disabled}
        onChange={(event) => {
          acceptFiles([...(event.target.files ?? [])]);
          event.target.value = '';
        }} />
      {localError ? (
        <Alert type="error" showIcon message={localError}
          style={{ marginTop: 8 }} closable
          onClose={() => setLocalError('')} />
      ) : null}
      {renderRefs()}
      {uploading.map((entry) => (
        <div key={entry.localId} className="flw-attach-row"
          data-testid="attachment-uploading">
          <KindIcon ref={{ name: entry.name }} size={16} />
          <span style={{ flex: 1, minWidth: 0 }}>
            <Typography.Text ellipsis style={{ display: 'block' }}>
              {entry.name}
            </Typography.Text>
            <Progress percent={entry.progress} size="small" />
          </span>
          <Typography.Text type="secondary">
            {formatBytes(entry.size)}
          </Typography.Text>
        </div>
      ))}
      {queue.length > 0 ? (
        <MetadataModal
          key={queue[0].localId}
          identity={identity}
          locale={locale}
          file={queue[0].file}
          definitions={definitions.filter((def) =>
            config.allowedContentModels.length === 0
            || config.allowedContentModels.includes(def.key))}
          required={config.requireContentModel}
          renderMetadataForm={props.renderMetadataForm}
          onCancel={() => setQueue((current) => current.slice(1))}
          onConfirm={(definitionKey, metadataProperties) => {
            const current = queue[0];
            setQueue((rest) => rest.slice(1));
            void processFile(current.file, current.localId,
              definitionKey, metadataProperties);
          }}
        />
      ) : null}
      <Modal open={openRef !== null} footer={null}
        title={openRef?.name ?? openRef?.fileId}
        onCancel={() => setOpenRef(null)} width={720}
        style={{ maxWidth: '100vw' }}>
        {openRef ? (
          <BlobPreview identity={identity} fileRef={openRef} height={480}
            large />
        ) : null}
      </Modal>
    </div>
  );
}

function MetadataModal(props: {
  identity: Identity;
  locale: Locale;
  file: File;
  definitions: DocumentDefinition[];
  required: boolean;
  renderMetadataForm: AttachmentFieldProps['renderMetadataForm'];
  onCancel: () => void;
  onConfirm: (
    definitionKey?: string,
    metadataProperties?: Record<string, string>,
  ) => void;
}) {
  const { locale } = props;
  const [definitionKey, setDefinitionKey] = useState<string | undefined>(
    props.definitions.length === 1 ? props.definitions[0].key : undefined);
  const [schema, setSchema] = useState<FormSchema | null>(null);
  const [formValues, setFormValues] = useState<Record<string, unknown>>({});
  const [rows, setRows] = useState<MetadataRow[]>([]);
  const [error, setError] = useState('');
  const definition = props.definitions.find(
    (def) => def.key === definitionKey);
  const formKey = metadataFormKey(definition, 'create');

  useEffect(() => {
    setFormValues({});
    setRows([]);
    setError('');
    if (!formKey) {
      setSchema(null);
      return undefined;
    }
    let alive = true;
    workApi.getFormDefinition(props.identity, formKey)
      .then((raw) => {
        if (!alive) return;
        const normalized = normalizeFormDefinition(raw, formKey);
        setSchema(normalized ? { ...normalized, outcomes: [] } : null);
      })
      .catch((loadError: unknown) => {
        if (!alive) return;
        setSchema(null);
        setError(describeError(loadError));
      });
    return () => { alive = false; };
  }, [props.identity, formKey]);

  const confirm = () => {
    if (props.required && !definitionKey) {
      setError(tr('form.selectADocumentType'));
      return;
    }
    if (schema) {
      const errors = validateComponents(schema.components, formValues, locale);
      if (errors.length > 0) {
        setError(errors.map((entry) => entry.message).join(' · '));
        return;
      }
    }
    const metadata = schema
      ? valuesToProperties(formValues) : rowsToProperties(rows);
    props.onConfirm(definitionKey,
      Object.keys(metadata).length > 0 ? metadata : undefined);
  };

  return (
    <Modal open title={props.file.name} onCancel={props.onCancel}
      onOk={confirm} okText={tr('common.upload')}
      cancelText={tr('form.skip')}
      style={{ maxWidth: '100vw' }}>
      <div data-testid="attachment-metadata">
        <Select
          allowClear={!props.required}
          placeholder={tr('form.selectADocumentType')}
          aria-label={tr('common.documentType')}
          style={{ width: '100%', marginBottom: 8 }}
          value={definitionKey}
          onChange={(value) => setDefinitionKey(value)}
          options={props.definitions.map((def) => ({
            value: def.key, label: def.name,
          }))}
        />
        {error ? (
          <Alert type="error" showIcon message={error}
            style={{ marginBottom: 8 }} />
        ) : null}
        {definitionKey && schema
          ? props.renderMetadataForm(schema, EMPTY_METADATA, setFormValues)
          : definitionKey ? (
            <div>
              {rows.map((row, index) => (
                <Space key={index} style={{ marginBottom: 6 }} wrap>
                  <Input placeholder={tr('form.vdMetadataKey')}
                    aria-label={tr('common.key')} value={row.key}
                    onChange={(event) => setRows((current) => current.map(
                      (entry, i) => i === index
                        ? { ...entry, key: event.target.value } : entry))} />
                  <Input placeholder={tr('form.vdMetadataValue')}
                    aria-label={tr('common.value')}
                    value={row.value}
                    onChange={(event) => setRows((current) => current.map(
                      (entry, i) => i === index
                        ? { ...entry, value: event.target.value } : entry))} />
                  <Button size="small" type="text" danger
                    aria-label={tr('form.removeRow98b8')}
                    icon={<DeleteOutlined aria-hidden />}
                    onClick={() => setRows((current) =>
                      current.filter((_, i) => i !== index))} />
                </Space>
              ))}
              <Button size="small" icon={<PlusOutlined aria-hidden />}
                onClick={() => setRows((current) =>
                  [...current, { key: '', value: '' }])}>
                {tr('form.metadata')}
              </Button>
            </div>
          ) : null}
      </div>
    </Modal>
  );
}
