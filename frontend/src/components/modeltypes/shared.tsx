import { t as tr } from '../../i18n';
import {
  ReactNode, useCallback, useEffect, useRef, useState,
} from 'react';
import { Button, Modal, Spin } from 'antd';
import {
  DeleteOutlined, ReloadOutlined, SaveOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { IconBtn, InlineError, toastSuccess } from '../ui';
import { usePublishEditorVersion } from '../editorVersion';
import { useSaveAllRegistration } from '../saveAll';
import { modelTypesApi } from './api';
import {
  ModelType1, ModelView, VariableExtractorContent, defaultContent,
  normalizeVariableExtractorContent,
} from './logic';

// Khung editor dùng chung 4 type, theo pattern DocumentModelEditor:
// load content verbatim (404 -> seed mặc định), save-all registration,
// xoá có confirm + hiện lỗi backend (409 đang được tham chiếu).

export interface EditorState<T> {
  view: ModelView<T> | null;
  content: T;
  dirty: boolean;
  saving: boolean;
  loading: boolean;
  error: string | null;
  clearError: () => void;
  patch: (patch: Partial<T>) => void;
  setContent: (next: T) => void;
  save: () => Promise<void>;
  reload: () => Promise<void>;
  remove: () => void;
}

export function useModelEditor<T extends { key: string; name: string }>(
  identity: Identity, type: ModelType1, modelKey: string,
  modelName: string, saveTabId?: string,
  onDirtyChange?: (dirty: boolean) => void,
): EditorState<T> {
  // QA D7: variable-extractor content chuẩn hoá cả hai shape
  // variableProperties + bỏ transformExpression khi tắt
  // transform, ngay ở load/save để content gửi đi luôn sạch.
  const normalize = useCallback((content: T): T => (
    type === 'variableExtractor'
      ? normalizeVariableExtractorContent(
        content as unknown as VariableExtractorContent,
      ) as unknown as T
      : content), [type]);
  const [view, setView] = useState<ModelView<T> | null>(null);
  const [content, setContentState] = useState<T>(
    () => defaultContent(type, modelKey, modelName) as unknown as T);
  const [dirty, setDirty] = useState(false);
  const [saving, setSaving] = useState(false);
  const [loading, setLoading] = useState(true);
  usePublishEditorVersion(saveTabId, view?.version);
  const [error, setError] = useState<string | null>(null);
  const dirtyRef = useRef(onDirtyChange);
  dirtyRef.current = onDirtyChange;
  const markDirty = useCallback((value: boolean) => {
    setDirty(value);
    dirtyRef.current?.(value);
  }, []);

  const reload = useCallback(async () => {
    setError(null);
    setLoading(true);
    try {
      const loaded = await modelTypesApi.get<T>(identity, type, modelKey);
      setView(loaded);
      setContentState(normalize(
        { ...loaded.content, key: modelKey }));
      markDirty(false);
    } catch {
      // Chưa có definition gốc: seed mặc định, lưu sẽ tạo version 1.
      setView(null);
      setContentState(defaultContent(type, modelKey, modelName) as unknown as T);
      markDirty(false);
    } finally {
      setLoading(false);
    }
  }, [identity, type, modelKey, modelName, markDirty, normalize]);

  useEffect(() => { void reload(); }, [reload]);

  const setContent = useCallback((next: T) => {
    setContentState(next);
    markDirty(true);
  }, [markDirty]);
  const patch = useCallback((partial: Partial<T>) => {
    setContentState((prev) => ({ ...prev, ...partial }));
    markDirty(true);
  }, [markDirty]);

  const save = useCallback(async () => {
    setSaving(true);
    setError(null);
    try {
      const saved = await modelTypesApi.deploy<T>(
        identity, type, modelKey,
        {
          ...normalize(content), key: modelKey,
          name: content.name.trim() || modelKey,
          // Decision service PUT is version-checked server-side.
          ...(type === 'decisionService'
            ? { expectedVersion: view?.version ?? 0 } : {}),
        } as T);
      setView(saved);
      setContentState(normalize(
        { ...saved.content, key: modelKey }));
      markDirty(false);
      toastSuccess(tr('modelTypes.saveV', [saved.version]));
    } catch (e) {
      setError(describeError(e));
      throw e;
    } finally {
      setSaving(false);
    }
  }, [identity, type, modelKey, content, markDirty, view, normalize]);

  useSaveAllRegistration(saveTabId, modelName, dirty, save);

  const remove = useCallback(() => {
    Modal.confirm({
      title: tr('modelTypes.delete555e', [content.name]),
      okText: tr('form.clear'), cancelText: tr('common.cancela4b6'),
      okButtonProps: { danger: true },
      onOk: async () => {
        try {
          await modelTypesApi.remove(identity, type, modelKey);
          setView(null);
          markDirty(false);
          toastSuccess(tr('common.deleted'));
        } catch (e) {
          // 409 đang được tham chiếu: InlineError trong panel (message
          // thân thiện, chi tiết gập), không toast trùng.
          setError(describeError(e));
        }
      },
    });
  }, [identity, type, modelKey, content.name, markDirty]);

  return {
    view, content, dirty, saving, loading, error,
    clearError: () => setError(null),
    patch, setContent, save, reload, remove,
  };
}

export function EditorShell<T extends { key: string; name: string }>({
  state, children, extra,
}: {
  /** Giữ prop cho 4 editor hiện có; icon/tên/key/version đã ở shell header. */
  icon?: ReactNode; modelKey?: string; state: EditorState<T>;
  children: ReactNode; extra?: ReactNode;
}) {
  return (
    <section data-region="modeltype.editor" className="card" aria-label={state.content.name}>
      <div className="editor-action-row">
        <span className="editor-action-meta">
          {state.loading && <Spin size="small" aria-label={tr('common.loading')} />}
          {state.view && (state.view.usageCount ?? 0) > 0 && (
            <span className="badge">{tr('modelTypes.inUse')} {state.view.usageCount}</span>
          )}
          {state.dirty && (
            <span className="status-dot dirty" role="img"
              aria-label={tr('modelTypes.unsaved')} title={tr('modelTypes.unsaved')} />
          )}
        </span>
        <span className="row" style={{ gap: 2, flexWrap: 'nowrap' }}>
          {extra}
          <IconBtn label={tr('common.refresh')} onClick={() => void state.reload()}>
            <ReloadOutlined />
          </IconBtn>
          {state.view && (
            <IconBtn label={tr('form.clear')} danger onClick={state.remove}>
              <DeleteOutlined />
            </IconBtn>
          )}
          <Button type="primary" icon={<SaveOutlined aria-hidden />}
            loading={state.saving}
            onClick={() => void state.save().catch(() => undefined)}>
            {tr('common.save')}
          </Button>
        </span>
      </div>
      {state.error && (
        <InlineError error={state.error}
          onRetry={() => void state.reload()}
          onDismiss={state.clearError} />
      )}
      {children}
    </section>
  );
}

export function Field({ label, children }: {
  label: string; children: ReactNode;
}) {
  return (
    <label>
      <span>{label}</span>
      {children}
    </label>
  );
}
