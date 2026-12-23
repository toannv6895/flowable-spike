import { t as tr } from '../../i18n';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Button, Input, Modal, Segmented, Select, Spin, Tabs } from 'antd';
import {
  ArrowDownOutlined, ArrowUpOutlined, DeleteOutlined, EyeOutlined,
  PlusOutlined, ReloadOutlined, SaveOutlined, UploadOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import {
  defaultTemplateModelInput, describeError, templatesApi,
  type TemplateBlock, type TemplateInspectResult,
  type TemplateModel, type TemplateType,
} from '../../formspike/api';
import { DOC_LABELS, TEMPLATE_UPLOAD_ACCEPT } from '../../formspike/constants';
import { IconBtn, InlineError, toastError, toastSuccess } from '../ui';
import { usePublishEditorVersion } from '../editorVersion';
import { useSaveAllRegistration } from '../saveAll';
import { Btn, IconBtn as DsIconBtn } from '../../ui';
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

  // --- Blocks / variables / issues / preview [bundle docxEditor] ---
  const [blocks, setBlocks] = useState<TemplateBlock[]>([]);
  const [inspectResult, setInspectResult] =
    useState<TemplateInspectResult | null>(null);
  const [mock, setMock] = useState<Record<string, string>>({});
  const [inspecting, setInspecting] = useState(false);
  const [focusedBlock, setFocusedBlock] = useState(0);
  const [blockVariationId, setBlockVariationId] = useState<number | null>(
    null);
  const blockVariation = variations.find(
    (row) => row.draftId === blockVariationId) ?? variations[0];

  const inspect = useCallback(async (
    row: VariationDraft | undefined,
    mockValues: Record<string, string>,
  ) => {
    if (!row) return;
    setInspecting(true);
    try {
      const result = await templatesApi.inspect(identity, modelKey, {
        templateType,
        fileName: row.fileName,
        ...(row.contentBase64
          ? { contentBase64: row.contentBase64 }
          : { templateFileResourceId: row.templateFileResourceId }),
        mockVariables: mockValues,
      });
      setInspectResult(result);
      setBlocks(result.blocks);
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setInspecting(false);
    }
  }, [identity, modelKey, templateType]);

  const applyBlocks = async () => {
    if (!blockVariation) return;
    try {
      const built = await templatesApi.build(identity, modelKey, {
        templateType, fileName: blockVariation.fileName, blocks,
      });
      patchVariation(blockVariation.draftId, {
        fileName: built.fileName,
        contentBase64: built.contentBase64,
        templateFileResourceId: undefined,
      });
      toastSuccess(tr('editorDepth.applyBlocks'));
      await inspect({
        ...blockVariation, fileName: built.fileName,
        contentBase64: built.contentBase64,
        templateFileResourceId: undefined,
      }, mock);
    } catch (e) {
      toastError(describeError(e));
    }
  };

  const patchBlock = (index: number, patch: Partial<TemplateBlock>) => {
    setBlocks((rows) => rows.map((row, i) =>
      (i === index ? { ...row, ...patch } : row)));
  };
  const moveBlock = (index: number, delta: number) => {
    setBlocks((rows) => {
      const next = [...rows];
      const target = index + delta;
      if (target < 0 || target >= next.length) return rows;
      [next[index], next[target]] = [next[target], next[index]];
      return next;
    });
  };
  const insertVariable = (name: string) => {
    const index = Math.min(focusedBlock, Math.max(0, blocks.length - 1));
    if (!blocks[index] || blocks[index].type === 'table') return;
    patchBlock(index, {
      text: `${blocks[index].text}\${${name}}`,
    });
  };
  const pdfUrl = useMemo(() => {
    if (!inspectResult?.previewPdfBase64) return null;
    const binary = atob(inspectResult.previewPdfBase64);
    const bytes = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i++) {
      bytes[i] = binary.charCodeAt(i);
    }
    return URL.createObjectURL(
      new Blob([bytes], { type: 'application/pdf' }));
  }, [inspectResult?.previewPdfBase64]);
  useEffect(() => () => {
    if (pdfUrl) URL.revokeObjectURL(pdfUrl);
  }, [pdfUrl]);

  const blocksTab = (
    <div>
      <div className="row" style={{ gap: 8 }}>
        <Select aria-label={tr('editorDepth.variation')}
          value={blockVariation?.draftId}
          options={variations.map((row) => ({
            value: row.draftId,
            label: row.fileName || tr('editorDepth.variation'),
          }))}
          style={{ minWidth: 200 }}
          onChange={(draftId) => {
            setBlockVariationId(draftId);
            void inspect(variations.find(
              (row) => row.draftId === draftId), mock);
          }} />
        <Button icon={<ReloadOutlined aria-hidden />} loading={inspecting}
          onClick={() => void inspect(blockVariation, mock)}>
          {tr('editorDepth.loadBlocks')}
        </Button>
        <IconBtn label={tr('editorDepth.addBlock')}
          onClick={() => setBlocks((rows) => [...rows,
            { type: 'paragraph', text: '' }])}>
          <PlusOutlined />
        </IconBtn>
        <Button type="primary" disabled={blocks.length === 0}
          onClick={() => void applyBlocks()}>
          {tr('editorDepth.applyBlocks')}
        </Button>
      </div>
      <div className="template-blocks-layout">
        <div className="template-blocks">
          {blocks.map((block, index) => (
            <div className="row template-block-row" key={index}>
              <Select aria-label={`${tr('editorDepth.blockType')} ${index + 1}`}
                value={block.type} style={{ width: 120 }}
                options={(['paragraph', 'heading1', 'heading2',
                  'bullet', 'table'] as const).map((value) => ({
                    value, label: tr(`editorDepth.${value}` as never),
                  }))}
                onChange={(type) => patchBlock(index, {
                  type,
                  rows: type === 'table'
                    ? block.rows ?? [['', '']] : block.rows,
                })} />
              {block.type === 'table' ? (
                <span className="template-table-cells">
                  {(block.rows ?? []).map((row, r) => (
                    <span className="row" key={r} style={{ gap: 4 }}>
                      {row.map((cell, c) => (
                        <Input key={c}
                          aria-label={`${tr('editorDepth.table')} ${r + 1}-${c + 1}`}
                          value={cell}
                          onChange={(e) => {
                            const rows = (block.rows ?? []).map(
                              (cells) => [...cells]);
                            rows[r][c] = e.target.value;
                            patchBlock(index, { rows });
                          }} />
                      ))}
                    </span>
                  ))}
                </span>
              ) : (
                <Input.TextArea
                  aria-label={`${tr('editorDepth.blocks')} ${index + 1}`}
                  value={block.text} autoSize={{ minRows: 1, maxRows: 4 }}
                  onFocus={() => setFocusedBlock(index)}
                  onChange={(e) => patchBlock(index,
                    { text: e.target.value })} />
              )}
              <span className="row" style={{ gap: 2, flexWrap: 'nowrap' }}>
                <IconBtn label={tr('editorDepth.moveUp')}
                  onClick={() => moveBlock(index, -1)}>
                  <ArrowUpOutlined />
                </IconBtn>
                <IconBtn label={tr('editorDepth.moveDown')}
                  onClick={() => moveBlock(index, 1)}>
                  <ArrowDownOutlined />
                </IconBtn>
                <IconBtn label={DOC_LABELS.delete} danger
                  onClick={() => setBlocks((rows) =>
                    rows.filter((_, i) => i !== index))}>
                  <DeleteOutlined />
                </IconBtn>
              </span>
            </div>
          ))}
        </div>
        <aside className="template-variables"
          aria-label={tr('editorDepth.variables')}>
          <strong>{tr('editorDepth.variables')}</strong>
          {(inspectResult?.variables ?? []).map((variable) => (
            <div key={variable.name} className="template-variable-row">
              <Btn variant="primary" type="button"
                aria-label={`${tr('editorDepth.insertVariable')} ${variable.name}`}
                onClick={() => insertVariable(variable.name)}>
                {'${'}{variable.name}{'}'}
              </Btn>
              <Input
                aria-label={`${tr('editorDepth.mockValue')} ${variable.name}`}
                placeholder={tr('editorDepth.mockValue')}
                value={mock[variable.name] ?? ''}
                onChange={(e) => setMock((prev) => ({
                  ...prev, [variable.name]: e.target.value,
                }))} />
            </div>
          ))}
          <Button icon={<EyeOutlined aria-hidden />} loading={inspecting}
            onClick={() => void inspect(blockVariation, mock)}>
            {tr('editorDepth.preview')}
          </Button>
          <strong>{tr('editorDepth.issues')}</strong>
          {(inspectResult?.issues ?? []).length === 0 && (
            <span className="badge">{tr('editorDepth.noIssues')}</span>
          )}
          {(inspectResult?.issues ?? []).map((issue, index) => (
            <div key={index}
              className={`template-issue ${issue.severity}`}>
              <span className="badge">{issue.severity}</span>
              <span>{issue.message}</span>
            </div>
          ))}
        </aside>
      </div>
    </div>
  );

  const previewTab = (
    <div>
      <div className="row" style={{ gap: 8 }}>
        <Button icon={<EyeOutlined aria-hidden />} loading={inspecting}
          onClick={() => void inspect(blockVariation, mock)}>
          {tr('editorDepth.preview')}
        </Button>
        {pdfUrl && (
          <a className="btn" href={pdfUrl}
            download={`${modelKey}-preview.pdf`}>
            {tr('editorDepth.previewPdf')}
          </a>
        )}
      </div>
      <pre className="template-preview-text"
        aria-label={tr('editorDepth.preview')}>
        {inspectResult?.previewText ?? ''}
      </pre>
      {pdfUrl && (
        <iframe title={tr('editorDepth.previewPdf')} src={pdfUrl}
          className="template-preview-pdf" />
      )}
    </div>
  );


  return (
    <section data-region="documents.template-editor" className="card" aria-label={DOC_LABELS.templateModel}>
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
      <Tabs items={[
        {
          key: 'variations', label: tr('editorDepth.variationsTab'),
          children: (<>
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
              <DsIconBtn label={DOC_LABELS.uploadFile} dataIcon="upload"
                icon={<UploadOutlined aria-hidden />}
                onClick={(event) => {
                  const input = event.currentTarget.nextElementSibling;
                  if (input instanceof HTMLInputElement) input.click();
                }} />
              <input type="file" accept={TEMPLATE_UPLOAD_ACCEPT} hidden
                aria-label={DOC_LABELS.uploadFile}
                onChange={(event) => {
                  const file = event.target.files?.[0];
                  event.target.value = '';
                  if (file) void uploadVariation(row.draftId, file);
                }} />
            </span>
          </label>
          <label>
            <span>{DOC_LABELS.country}</span>
            <Select aria-label={DOC_LABELS.country} allowClear showSearch
              mode="tags" maxCount={1}
              value={row.country ? [row.country] : []}
              placeholder="VN" style={{ width: '100%' }}
              options={['VN', 'US', 'GB', 'JP', 'SG', 'AU']
                .map((value) => ({ value, label: value }))}
              onChange={(values) => patchVariation(row.draftId, {
                country: values[values.length - 1] ?? '',
              })} />
          </label>
          <label>
            <span>{DOC_LABELS.language}</span>
            <Select aria-label={DOC_LABELS.language} allowClear showSearch
              mode="tags" maxCount={1}
              value={row.language ? [row.language] : []}
              placeholder="vi" style={{ width: '100%' }}
              options={['vi', 'en', 'fr', 'ja', 'de']
                .map((value) => ({ value, label: value }))}
              onChange={(values) => patchVariation(row.draftId, {
                language: values[values.length - 1] ?? '',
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
          </>),
        },
        {
          key: 'blocks', label: tr('editorDepth.blocks'),
          children: blocksTab,
        },
        {
          key: 'preview', label: tr('editorDepth.preview'),
          children: previewTab,
        },
      ]} />
    </section>
  );
}
