// Undo/redo thuần cho Page/Form builder (Wave A P0 A4/A5,
// 31/12/2026): tách khỏi FormBuilder để test cơ chế không cần DOM.
// - record: gõ liên tục <700ms gộp một bước, cap 50, sửa mới xoá redo.
// - clear: create-new/open/deploy xoá cả hai stack (A4: undo sau
//   create-new không hồi sinh schema cũ).
// - jsonEditorText: nguồn text JSON duy nhất; undo/redo ở JSON mode
//   refresh editorText từ schema đích (A5: phím gõ kế tiếp không
//   ghi đè bản sau undo bằng text cũ).
export interface BuilderHistory<T> {
  undo: T[];
  redo: T[];
  lastPush: number;
}

export const HISTORY_COALESCE_MS = 700;
export const HISTORY_LIMIT = 50;

export function createBuilderHistory<T>(): BuilderHistory<T> {
  return { undo: [], redo: [], lastPush: 0 };
}

export function clearBuilderHistory<T>(): BuilderHistory<T> {
  return createBuilderHistory<T>();
}

export function recordBuilderHistory<T>(
  history: BuilderHistory<T>, current: T, now: number,
): BuilderHistory<T> {
  if (now - history.lastPush < HISTORY_COALESCE_MS) {
    return { ...history, lastPush: now };
  }
  return {
    undo: [...history.undo.slice(-(HISTORY_LIMIT - 1)), current],
    redo: [],
    lastPush: now,
  };
}

export function undoBuilderHistory<T>(
  history: BuilderHistory<T>, current: T,
): { history: BuilderHistory<T>; value: T | undefined } {
  const value = history.undo[history.undo.length - 1];
  if (value === undefined) return { history, value: undefined };
  return {
    history: {
      undo: history.undo.slice(0, -1),
      redo: [...history.redo, current],
      lastPush: 0,
    },
    value,
  };
}

export function redoBuilderHistory<T>(
  history: BuilderHistory<T>, current: T,
): { history: BuilderHistory<T>; value: T | undefined } {
  const value = history.redo[history.redo.length - 1];
  if (value === undefined) return { history, value: undefined };
  return {
    history: {
      undo: [...history.undo, current],
      redo: history.redo.slice(0, -1),
      lastPush: 0,
    },
    value,
  };
}

export function jsonEditorText(value: unknown): string {
  return JSON.stringify(value, null, 2);
}
