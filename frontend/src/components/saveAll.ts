// Registry save-all cho tab editor đang mở trong Design shell.
// Mỗi editor đăng ký hàm lưu + trạng thái dirty theo tab id; nút
// Save-all ở DesignShell gọi lưu mọi tab dirty đã đăng ký và báo
// kết quả từng tab. Editor chưa đăng ký (event/channel/service...)
// không được save-all — shell cảnh báo nếu tab dirty chưa có handler.

export interface SaveAllEntry {
  label: string;
  isDirty: () => boolean;
  save: () => Promise<void>;
}

const entries = new Map<string, SaveAllEntry>();
const listeners = new Set<() => void>();

function notify() {
  listeners.forEach((listener) => listener());
}

/** Đăng ký handler lưu cho một tab; trả hàm hủy đăng ký. */
export function registerSaveHandler(
  tabId: string, entry: SaveAllEntry,
): () => void {
  entries.set(tabId, entry);
  notify();
  return () => {
    if (entries.get(tabId) === entry) {
      entries.delete(tabId);
      notify();
    }
  };
}

export function subscribeSaveAll(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

export function saveAllDirtyIds(): string[] {
  return [...entries.entries()]
    .filter(([, entry]) => entry.isDirty())
    .map(([id]) => id);
}

export interface SaveAllResult {
  saved: string[];
  failed: { id: string; label: string; message: string }[];
}

/** Lưu tuần tự mọi tab dirty đã đăng ký; lỗi một tab không chặn tab khác. */
export async function saveAllDirty(): Promise<SaveAllResult> {
  const result: SaveAllResult = { saved: [], failed: [] };
  for (const [id, entry] of [...entries.entries()]) {
    if (!entry.isDirty()) continue;
    try {
      await entry.save();
      result.saved.push(id);
    } catch (e) {
      result.failed.push({
        id,
        label: entry.label,
        message: e instanceof Error ? e.message : String(e),
      });
    }
  }
  notify();
  return result;
}
