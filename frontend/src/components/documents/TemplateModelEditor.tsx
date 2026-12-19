import { t as tr } from '../../i18n';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Button, Input, Modal, Segmented, Spin } from 'antd';
import {
  DeleteOutlined, PlusOutlined, ReloadOutlined, SaveOutlined,
  UploadOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import {
  defaultTemplateModelInput, describeError, templatesApi,
  type TemplateModel, type TemplateType,
} from '../../formspike/api';
import { DOC_LABELS, TEMPLATE_UPLOAD_ACCEPT } from '../../formspike/constants';
import { IconBtn, InlineError, toastError, toastSuccess } from '../ui';
import { usePublishEditorVersion } from '../editorVersion';
import { useSaveAllRegistration } from '../saveAll';

// DOC-09 template model editor (Design): name + templateType + variations
// (file theo country/language; trống cả hai = variation mặc định).

interface VariationDraft {
  draftId: number;
  fileName: string;
  country: string;
  language: string;
  templateFileResourceId?: string;
  contentBase64?: string;
}

let draftSeq = 0;
function draft(partial: Partial<VariationDraft> = {}): VariationDraft {
  draftSeq += 1;
  return {
    draftId: draftSeq, fileName: '', country: '', language: '', ...partial,
  };
}

function normalizeModel(raw: unknown): TemplateModel | null {
  if (!raw || typeof raw !== 'object') return null;
  const entry = raw as Record<string, unknown>;
  if (typeof entry.key !== 'string') return null;
  const variations = Array.isArray(entry.variations)
    ? entry.variations.flatMap((item) => {
      if (!item || typeof item !== 'object') return [];
      const v = item as Record<string, unknown>;
      return [{
        templateFileResourceId: typeof v.templateFileResourceId === 'string'
          ? v.templateFileResourceId : undefined,
        templateResourceType: typeof v.templateResourceType === 'string'
          ? v.templateResourceType : undefined,
        fileName: typeof v.fileName === 'string' ? v.fileName : '',
        country: typeof v.country === 'string' ? v.country : null,
        language: typeof v.language === 'string' ? v.language : null,
      }];
    })
    : [];
  return {
    id: typeof entry.id === 'string' ? entry.id : entry.key,
    key: entry.key,
    name: typeof entry.name === 'string' ? entry.name : entry.key,
    version: typeof entry.version === 'number' ? entry.version : 0,
    templateType: entry.templateType === 'document' ? 'document' : 'text',
    variationContentType: entry.variationContentType === 'word'
      ? 'word' : 'text',
    variations,
    usageCount: typeof entry.usageCount === 'number' ? entry.usageCount : 0,
    updatedAt: typeof entry.updatedAt === 'string' ? entry.updatedAt : undefined,
  };
}

async function fileToBase64(file: File): Promise<string> {
  const bytes = new Uint8Array(await file.arrayBuffer());
  let binary = '';
  const chunk = 0x8000;
  for (let i = 0; i < bytes.length; i += chunk) {
    binary += String.fromCharCode(...bytes.subarray(i, i + chunk));
  }
  return btoa(binary);
}

export function TemplateModelEditor({ identity, modelKey, modelName,
  saveTabId, onDirtyChange }: {
  identity: Identity;
  modelKey: string;
  modelName: string;
  saveTabId?: string;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const [model, setModel] = useState<TemplateModel | null>(null);
  const [name, setName] = useState(modelName);
  const [templateType, setTemplateType] = useState<TemplateType>('text');
  const [variations, setVariations] = useState<VariationDraft[]>([]);
  const [dirty, setDirty] = useState(false);
  const [saving, setSaving] = useState(false);
  const [loading, setLoading] = useState(true);
  usePublishEditorVersion(saveTabId, model?.version);
  const [error, setError] = useState<string | null>(null);

  const onDirtyRef = useRef(onDirtyChange);
  onDirtyRef.current = onDirtyChange;
  const markDirty = useCallback((value: boolean) => {
    setDirty(value);
    onDirtyRef.current?.(value);
  }, []);

  const applyModel = useCallback((loaded: TemplateModel | null) => {
    setModel(loaded);
    setName(loaded?.name ?? modelName);
    setTemplateType(loaded?.templateType ?? 'text');
    if (loaded && loaded.variations.length > 0) {
      setVariations(loaded.variations.map((v) => draft({
        fileName: v.fileName,
        country: v.country ?? '',
        language: v.language ?? '',
        templateFileResourceId: v.templateFileResourceId,
      })));
    } else {
      // Chưa deploy (hoặc chưa có variation): seed variation text mặc định.
      const seed = defaultTemplateModelInput(modelKey, modelName)
        .variations[0];
      setVariations([draft({
        fileName: seed.fileName, contentBase64: seed.contentBase64,
      })]);
    }
    markDirty(false);
  }, [modelKey, modelName, markDirty]);

  const load = useCallback(async () => {
    setError(null);
    setLoading(true);
    try {
      const raw = await templatesApi.get(identity, modelKey)
        .catch(() => null);
      applyModel(normalizeModel(raw));
    } catch (e) {
      setError(describeError(e));
    } finally {
      setLoading(false);
    }
  }, [identity, modelKey, applyModel]);

  useEffect(() => { void load(); }, [load]);

  const patchVariation = (draftId: number, patch: Partial<VariationDraft>) => {
    setVariations((rows) => rows.map((row) => (row.draftId === draftId
      ? { ...row, ...patch } : row)));
    markDirty(true);
  };

  const uploadVariation = async (draftId: number, file: File) => {
    try {
      const contentBase64 = await fileToBase64(file);
      patchVariation(draftId, {
        fileName: file.name, contentBase64,
        templateFileResourceId: undefined,
      });
      if (/\.docx$/i.test(file.name)) setTemplateType('document');
      else if (/\.txt$/i.test(file.name)) setTemplateType('text');
    } catch (e) {
      toastError(describeError(e));
    }
  };

  const save = useCallback(async () => {
    const rows = variations.filter((row) => row.fileName.trim());
    if (rows.length === 0
      || rows.some((row) => !row.contentBase64
        && !row.templateFileResourceId)) {
      setError(`${DOC_LABELS.variations}: ${DOC_LABELS.file}`);
      throw new Error(`${DOC_LABELS.variations}: ${DOC_LABELS.file}`);
    }
    setSaving(true);
    setError(null);
    try {
      const raw = await templatesApi.deploy(identity, modelKey, {
        name: name.trim() || modelKey,
        templateType,
        variations: rows.map((row) => ({
          country: row.country.trim() || null,
          language: row.language.trim() || null,
          fileName: row.fileName.trim(),
          ...(row.contentBase64
            ? { contentBase64: row.contentBase64 }
            : { templateFileResourceId: row.templateFileResourceId }),
        })),
      });
      const saved = normalizeModel(raw)
        ?? normalizeModel(await templatesApi.get(identity, modelKey)
          .catch(() => null));
      applyModel(saved);
      toastSuccess(`${DOC_LABELS.save} v${saved?.version ?? ''}`);
    } catch (e) {
      setError(describeError(e));
      throw e;
    } finally {
      setSaving(false);
    }
  }, [identity, modelKey, name, templateType, variations, applyModel]);

  useSaveAllRegistration(saveTabId, modelName, dirty, save);

  const remove = () => {
    Modal.confirm({
      title: `${DOC_LABELS.delete} ${name}?`,
      okText: DOC_LABELS.delete,
      cancelText: DOC_LABELS.cancel,
      okButtonProps: { danger: true },
      onOk: async () => {
        try {
          await templatesApi.delete(identity, modelKey);
          applyModel(null);
          toastSuccess(DOC_LABELS.delete);
        } catch (e) {
          // 409 khi template đang được tham chiếu: hiện nguyên message.
          toastError(describeError(e));
        }
      },
    });
  };

  return (
    <section className="card" aria-label={DOC_LABELS.templateModel}>
      {/* Tên/key/version ở shell header; ở đây chỉ usage + action. */}
      <div className="editor-action-row">
        <span className="editor-action-meta">
          {loading && <Spin size="small" aria-label={tr('common.loading')} />}
          {model && (model.usageCount ?? 0) > 0 && (
            <span className="badge">{DOC_LABELS.inUse} {model.usageCount}</span>
          )}
        </span>
        <span className="row" style={{ gap: 2, flexWrap: 'nowrap' }}>
          <IconBtn label={DOC_LABELS.refresh} onClick={() => void load()}>
            <ReloadOutlined />
          </IconBtn>
          {model && (
            <IconBtn label={DOC_LABELS.delete} danger onClick={remove}>
              <DeleteOutlined />
            </IconBtn>
          )}
          <Button type="primary" icon={<SaveOutlined aria-hidden />}
            loading={saving} onClick={() => void save().catch(() => undefined)}>
            {DOC_LABELS.save}
          </Button>
        </span>
      </div>
      {error && (
        <InlineError error={error} onRetry={() => void load()}
          onDismiss={() => setError(null)} />
      )}
      <div className="doc-model-fields">
        <label>
          <span>{DOC_LABELS.name}</span>
          <Input aria-label={DOC_LABELS.name} value={name}
            onChange={(event) => {
              setName(event.target.value); markDirty(true);
            }} />
        </label>
        <label>
          <span>{DOC_LABELS.templateType}</span>
          <Segmented aria-label={DOC_LABELS.templateType} value={templateType}
            options={[
              { value: 'document', label: DOC_LABELS.documentType },
              { value: 'text', label: DOC_LABELS.textType },
            ]}
            onChange={(value) => {
              setTemplateType(value as TemplateType); markDirty(true);
            }} />
        </label>
      </div>
      <div className="row" style={{
        justifyContent: 'space-between', marginTop: 16,
      }}>
        <strong>{DOC_LABELS.variations}</strong>
        <IconBtn label={DOC_LABELS.addVariation}
          onClick={() => {
            setVariations((rows) => [...rows, draft()]);
            markDirty(true);
          }}>
          <PlusOutlined />
        </IconBtn>
      </div>
      {variations.map((row) => (
        <div className="template-variation" key={row.draftId}>
          <label>
            <span>{DOC_LABELS.file}</span>
            <span className="row" style={{ gap: 4, flexWrap: 'nowrap' }}>
              <Input aria-label={DOC_LABELS.file} value={row.fileName}
                placeholder={templateType === 'document'
                  ? `${modelKey}.docx` : `${modelKey}.txt`}
                onChange={(event) => patchVariation(row.draftId, {
                  fileName: event.target.value,
                })} />
              <label className="icon-btn" title={DOC_LABELS.uploadFile}
                aria-label={DOC_LABELS.uploadFile}>
                <UploadOutlined aria-hidden />
                <input type="file" accept={TEMPLATE_UPLOAD_ACCEPT} hidden
                  aria-label={DOC_LABELS.uploadFile}
                  onChange={(event) => {
                    const file = event.target.files?.[0];
                    event.target.value = '';
                    if (file) void uploadVariation(row.draftId, file);
                  }} />
              </label>
            </span>
          </label>
          <label>
            <span>{DOC_LABELS.country}</span>
            <Input aria-label={DOC_LABELS.country} value={row.country}
              placeholder="VN" maxLength={8}
              onChange={(event) => patchVariation(row.draftId, {
                country: event.target.value,
              })} />
          </label>
          <label>
            <span>{DOC_LABELS.language}</span>
            <Input aria-label={DOC_LABELS.language} value={row.language}
              placeholder="vi" maxLength={8}
              onChange={(event) => patchVariation(row.draftId, {
                language: event.target.value,
              })} />
          </label>
          <span className="row" style={{ gap: 4, alignSelf: 'end' }}>
            {!row.country.trim() && !row.language.trim() && (
              <span className="badge">{DOC_LABELS.defaultVariation}</span>
            )}
            <IconBtn label={DOC_LABELS.delete} danger
              disabled={variations.length <= 1}
              onClick={() => {
                setVariations((rows) => rows.filter(
                  (item) => item.draftId !== row.draftId));
                markDirty(true);
              }}>
              <DeleteOutlined />
            </IconBtn>
          </span>
        </div>
      ))}
    </section>
  );
}
