import { useEffect, useState } from 'react';

// Nguồn sự thật duy nhất cho version hiện trên shell header editor:
// version của definition gốc (nơi deploy thật), do chính editor con
// báo lên theo tab id. Registry model.version ở DesignShell lệch với
// definition version (vd Template v2/v1) nên không hiện song song nữa;
// header chỉ hiện badge khi editor đã báo version definition.

const versions = new Map<string, number>();
const listeners = new Set<() => void>();

function notify() {
  listeners.forEach((listener) => listener());
}

/** Editor báo version definition hiện tại; null = chưa có definition. */
export function publishEditorVersion(
  tabId: string, version: number | null | undefined,
): void {
  const next = typeof version === 'number' && Number.isFinite(version)
    ? version : null;
  const current = versions.get(tabId) ?? null;
  if (current === next) return;
  if (next == null) versions.delete(tabId);
  else versions.set(tabId, next);
  notify();
}

export function editorVersion(tabId: string): number | null {
  return versions.get(tabId) ?? null;
}

export function subscribeEditorVersion(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

/** Shell header đọc version definition của một tab, tự cập nhật khi
 *  editor load/save/deploy xong. */
export function useEditorVersion(tabId: string): number | null {
  const [version, setVersion] = useState<number | null>(
    () => editorVersion(tabId));
  useEffect(() => {
    setVersion(editorVersion(tabId));
    return subscribeEditorVersion(
      () => setVersion(editorVersion(tabId)));
  }, [tabId]);
  return version;
}

/** Editor con gắn version state của mình lên header; unmount thì gỡ
 *  để tab mở lại không hiện version cũ của phiên trước. */
export function usePublishEditorVersion(
  tabId: string | undefined, version: number | null | undefined,
): void {
  useEffect(() => {
    if (tabId) publishEditorVersion(tabId, version);
  }, [tabId, version]);
  useEffect(() => () => {
    if (tabId) publishEditorVersion(tabId, null);
  }, [tabId]);
}
