import {
  ReactNode, useCallback, useEffect, useRef, useState,
} from 'react';
import { Button, Modal } from 'antd';
import {
  DeleteOutlined, ReloadOutlined, SaveOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { IconBtn, toastError, toastSuccess } from '../ui';
import { useSaveAllRegistration } from '../saveAll';
import { modelTypesApi } from './api';
import { ModelType1, ModelView, defaultContent } from './logic';

// Khung editor dùng chung 4 type, theo pattern DocumentModelEditor:
// load content verbatim (404 -> seed mặc định), save-all registration,
// xoá có confirm + hiện lỗi backend (409 đang được tham chiếu).

export interface EditorState<T> {
  view: ModelView<T> | null;
  content: T;
  dirty: boolean;
  saving: boolean;
  error: string | null;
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
  const [view, setView] = useState<ModelView<T> | null>(null);
  const [content, setContentState] = useState<T>(
    () => defaultContent(type, modelKey, modelName) as unknown as T);
  const [dirty, setDirty] = useState(false);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const dirtyRef = useRef(onDirtyChange);
  dirtyRef.current = onDirtyChange;
  const markDirty = useCallback((value: boolean) => {
    setDirty(value);
    dirtyRef.current?.(value);
  }, []);

  const reload = useCallback(async () => {
    setError(null);
    try {
      const loaded = await modelTypesApi.get<T>(identity, type, modelKey);
      setView(loaded);
      setContentState({ ...loaded.content, key: modelKey });
      markDirty(false);
    } catch {
      // Chưa có definition gốc: seed mặc định, lưu sẽ tạo version 1.
      setView(null);
      setContentState(defaultContent(type, modelKey, modelName) as unknown as T);
      markDirty(false);
    }
  }, [identity, type, modelKey, modelName, markDirty]);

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
        { ...content, key: modelKey, name: content.name.trim() || modelKey });
      setView(saved);
      setContentState({ ...saved.content, key: modelKey });
      markDirty(false);
      toastSuccess(`Lưu v${saved.version}`);
    } catch (e) {
      setError(describeError(e));
      throw e;
    } finally {
      setSaving(false);
    }
  }, [identity, type, modelKey, content, markDirty]);

  useSaveAllRegistration(saveTabId, modelName, dirty, save);

  const remove = useCallback(() => {
    Modal.confirm({
      title: `Xoá ${content.name}?`,
      okText: 'Xoá', cancelText: 'Huỷ',
      okButtonProps: { danger: true },
      onOk: async () => {
        try {
          await modelTypesApi.remove(identity, type, modelKey);
          setView(null);
          markDirty(false);
          toastSuccess('Đã xoá');
        } catch (e) {
          // 409 DESIGN_MODEL_IN_USE hiện nguyên văn cho người dùng.
          toastError(describeError(e));
          setError(describeError(e));
        }
      },
    });
  }, [identity, type, modelKey, content.name, markDirty]);

  return {
    view, content, dirty, saving, error, patch, setContent,
    save, reload, remove,
  };
}

export function EditorShell<T extends { key: string; name: string }>({
  icon, modelKey, state, children, extra,
}: {
  icon: ReactNode; modelKey: string; state: EditorState<T>;
  children: ReactNode; extra?: ReactNode;
}) {
  return (
    <section className="card" aria-label={state.content.name}>
      <div className="row" style={{ justifyContent: 'space-between' }}>
        <span className="row" style={{ gap: 8, minWidth: 0 }}>
          {icon}
          <strong>{state.content.name}</strong>
          <span className="muted">{modelKey}</span>
          {state.view && <span className="badge">v{state.view.version}</span>}
          {state.view && (state.view.usageCount ?? 0) > 0 && (
            <span className="badge">Đang dùng {state.view.usageCount}</span>
          )}
          {state.dirty && <span className="status-dot dirty" aria-label="Chưa lưu" />}
        </span>
        <span className="row" style={{ gap: 2, flexWrap: 'nowrap' }}>
          {extra}
          <IconBtn label="Tải lại" onClick={() => void state.reload()}>
            <ReloadOutlined />
          </IconBtn>
          {state.view && (
            <IconBtn label="Xoá" danger onClick={state.remove}>
              <DeleteOutlined />
            </IconBtn>
          )}
          <Button type="primary" icon={<SaveOutlined aria-hidden />}
            loading={state.saving}
            onClick={() => void state.save().catch(() => undefined)}>
            Lưu
          </Button>
        </span>
      </div>
      {state.error && (
        <div className="alert error" style={{ marginTop: 8 }}>{state.error}</div>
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
