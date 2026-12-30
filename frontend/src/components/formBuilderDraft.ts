// Nháp cục bộ Page/Form builder (finding Robert 30/12/2026): trước đây
// deploy là persistence duy nhất, reload mất component chưa deploy.
// Mirror mẫu Report designer: localStorage theo tenant+user+model+key,
// kèm baseVersion để không hồi sinh nháp trên bản deploy mới hơn.
import type { FormSchema } from "../formspike/schema";

export interface BuilderDraft {
  schema: FormSchema;
  baseVersion: unknown;
  savedAt: number;
  /** Nháp từng bị deploy 409: khôi phục cả khi base cũ hơn bản đã tải. */
  conflict?: boolean;
}

export function builderDraftKey(
  tenant: string, user: string, modelType: "form" | "page", key: string,
): string {
  return `builder-draft:${tenant}:${user}:${modelType}:${key}`;
}

export function serializeBuilderDraft(
  schema: FormSchema, baseVersion: unknown, savedAt: number,
  conflict = false,
): string {
  return JSON.stringify({ schema, baseVersion, savedAt, conflict });
}

export function parseBuilderDraft(raw: string | null): BuilderDraft | null {
  if (!raw) return null;
  try {
    const parsed = JSON.parse(raw) as Partial<BuilderDraft>;
    const schema = parsed.schema as FormSchema | undefined;
    if (!schema || typeof schema.key !== "string" || !schema.key
      || !Array.isArray(schema.components)) {
      return null;
    }
    return {
      schema,
      baseVersion: parsed.baseVersion ?? null,
      savedAt: typeof parsed.savedAt === "number" ? parsed.savedAt : 0,
      conflict: parsed.conflict === true,
    };
  } catch {
    return null;
  }
}

export type DraftDecision = "restore" | "restore-conflict" | "discard-stale" | "discard-same" | "none";

/**
 * Quyết định khôi phục khi builder vừa tải definition sạch (chưa sửa):
 * - nháp trùng hệt bản đã tải: bỏ (không còn gì để khôi phục).
 * - nháp dựa trên version cũ hơn version đang tải: bỏ + báo người dùng
 *   (không im lặng như Report F2), tránh ghi đè bản mới hơn.
 * - còn lại (cùng base, hoặc chưa deploy bao giờ): khôi phục, giữ dirty.
 */
export function decideBuilderDraft(
  draft: BuilderDraft | null,
  loadedSchema: FormSchema,
  loadedVersion: unknown,
): DraftDecision {
  if (!draft || draft.schema.key !== loadedSchema.key) return "none";
  if (JSON.stringify(draft.schema) === JSON.stringify(loadedSchema)) {
    return "discard-same";
  }
  const base = draft.baseVersion;
  if (typeof base === "number" && typeof loadedVersion === "number"
    && base < loadedVersion) {
    // Nháp đã từng deploy bị 409: người dùng đã được báo xung đột, khôi
    // phục để họ rà soát và deploy lại có chủ đích trên version mới,
    // thay vì bỏ việc lặng lẽ lúc reload.
    return draft.conflict ? "restore-conflict" : "discard-stale";
  }
  return "restore";
}

export function readBuilderDraft(storageKey: string): BuilderDraft | null {
  try {
    return parseBuilderDraft(window.localStorage.getItem(storageKey));
  } catch {
    return null;
  }
}

/** Trả false khi storage đầy/bị chặn để UI không hứa an toàn giả. */
export function writeBuilderDraft(
  storageKey: string, schema: FormSchema, baseVersion: unknown,
  conflict = false,
): boolean {
  try {
    window.localStorage.setItem(
      storageKey,
      serializeBuilderDraft(schema, baseVersion, Date.now(), conflict));
    return true;
  } catch {
    return false;
  }
}

export function clearBuilderDraft(storageKey: string): void {
  try {
    window.localStorage.removeItem(storageKey);
  } catch {
    // Storage bị chặn: không còn gì để dọn.
  }
}
