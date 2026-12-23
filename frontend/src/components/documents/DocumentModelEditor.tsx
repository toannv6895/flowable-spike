import { t as tr } from '../../i18n';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Button, Input, Modal, Select, Spin } from 'antd';
import {
  DeleteOutlined, ReloadOutlined, SaveOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import {
  describeError, documentsApi, workApi, type DocumentModel,
} from '../../formspike/api';
import { DOC_LABELS } from '../../formspike/constants';
import { resolveLabel } from '../../formspike/schema';
import { IconBtn, InlineError, toastError, toastSuccess } from '../ui';
import { usePublishEditorVersion } from '../editorVersion';
import { useSaveAllRegistration } from '../saveAll';

// DOC-04 document model editor (Design). The Enterprise editor UI was
// not observed (document-repository 403 on the demo), so this surface is
// inferred/own-decision: name + create/edit metadata form pickers over
// the observed {name,key,forms:{create|edit:{key}}} model shape.

interface FormOption { value: string; label: string }

function normalizeModel(raw: unknown): DocumentModel | null {
  if (!raw || typeof raw !== 'object') return null;
  const entry = raw as Record<string, unknown>;
  if (typeof entry.key !== 'string') return null;
  return {
    id: typeof entry.id === 'string' ? entry.id : entry.key,
    key: entry.key,
    name: typeof entry.name === 'string' ? entry.name : entry.key,
    version: typeof entry.version === 'number' ? entry.version : 0,
    createFormKey: typeof entry.createFormKey === 'string'
      ? entry.createFormKey : null,
    editFormKey: typeof entry.editFormKey === 'string'
      ? entry.editFormKey : null,
    usageCount: typeof entry.usageCount === 'number' ? entry.usageCount : 0,
  };
}

export function DocumentModelEditor({ identity, modelKey, modelName,
  saveTabId, onDirtyChange }: {
  identity: Identity;
  modelKey: string;
  modelName: string;
  saveTabId?: string;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const [model, setModel] = useState<DocumentModel | null>(null);
  const [name, setName] = useState(modelName);
  const [createFormKey, setCreateFormKey] = useState<string | undefined>();
  const [editFormKey, setEditFormKey] = useState<string | undefined>();
  const [formOptions, setFormOptions] = useState<FormOption[]>([]);
  const [dirty, setDirty] = useState(false);
  const [saving, setSaving] = useState(false);
  const [loading, setLoading] = useState(true);
  usePublishEditorVersion(saveTabId, model?.version);
  const [error, setError] = useState<string | null>(null);

  // Ref so an inline onDirtyChange from the shell does not retrigger
  // load() and wipe the user's in-progress picks.
  const onDirtyRef = useRef(onDirtyChange);
  onDirtyRef.current = onDirtyChange;
  const markDirty = useCallback((value: boolean) => {
    setDirty(value);
    onDirtyRef.current?.(value);
  }, []);

  const load = useCallback(async () => {
    setError(null);
    setLoading(true);
    try {
      const [raw, forms] = await Promise.all([
        documentsApi.getModel(identity, modelKey).catch(() => null),
        workApi.listFormDefinitions(identity).catch(() => []),
      ]);
      const loaded = normalizeModel(raw);
      setModel(loaded);
      setName(loaded?.name ?? modelName);
      setCreateFormKey(loaded?.createFormKey ?? undefined);
      setEditFormKey(loaded?.editFormKey ?? undefined);
      setFormOptions(forms.map((form) => ({
        value: form.key,
        label: `${resolveLabel(form.name, 'vi')} · ${form.key}`,
      })));
      markDirty(false);
    } catch (e) {
      setError(describeError(e));
    } finally {
      setLoading(false);
    }
  }, [identity, modelKey, modelName, markDirty]);

  useEffect(() => { void load(); }, [load]);

  const save = useCallback(async () => {
    setSaving(true);
    setError(null);
    try {
      const saved = normalizeModel(await documentsApi.deployModel(
        identity, modelKey, {
          name: name.trim() || modelKey,
          createFormKey: createFormKey ?? null,
          editFormKey: editFormKey ?? null,
        }));
      setModel(saved);
      markDirty(false);
      toastSuccess(`${DOC_LABELS.save} v${saved?.version ?? ''}`);
    } catch (e) {
      setError(describeError(e));
      throw e;
    } finally {
      setSaving(false);
    }
  }, [identity, modelKey, name, createFormKey, editFormKey, markDirty]);

  useSaveAllRegistration(saveTabId, modelName, dirty, save);

  const remove = () => {
    Modal.confirm({
      title: `${DOC_LABELS.delete} ${name}?`,
      okText: DOC_LABELS.delete,
      cancelText: DOC_LABELS.cancel,
      okButtonProps: { danger: true },
      onOk: async () => {
        try {
          await documentsApi.deleteModel(identity, modelKey);
          setModel(null);
          markDirty(false);
          toastSuccess(DOC_LABELS.delete);
        } catch (e) {
          toastError(describeError(e));
        }
      },
    });
  };

  return (
    <section data-region="documents.model-editor" className="card" aria-label={DOC_LABELS.documentModel}>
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
            onChange={(event) => { setName(event.target.value); markDirty(true); }} />
        </label>
        <label>
          <span>{DOC_LABELS.createForm}</span>
          <Select allowClear showSearch aria-label={DOC_LABELS.createForm}
            placeholder={DOC_LABELS.createForm} value={createFormKey}
            options={formOptions} style={{ width: '100%' }}
            onChange={(value) => { setCreateFormKey(value); markDirty(true); }} />
        </label>
        <label>
          <span>{DOC_LABELS.editForm}</span>
          <Select allowClear showSearch aria-label={DOC_LABELS.editForm}
            placeholder={DOC_LABELS.editForm} value={editFormKey}
            options={formOptions} style={{ width: '100%' }}
            onChange={(value) => { setEditFormKey(value); markDirty(true); }} />
        </label>
      </div>
    </section>
  );
}
