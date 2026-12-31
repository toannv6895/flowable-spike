// Page/Form P0 Wave C (lifecycle/JSON/dock): logic thuần cho trạng
// thái nháp, review-changes khi Xuất bản, confirm đích khi đổi key
// và lọc mã thô khỏi dock Vấn đề. Component chỉ render + gọi API;
// mọi quyết định đếm/chặn nằm ở đây để seeded test khoá cơ chế.
import type { FormComponent, FormSchema, Locale } from "../formspike/schema";
import type { FormProblem } from "../formspike/normalize";
import { ELEMENT_REGISTRY, validateDefinitionTree } from "../element-registry";
import { formatRegistryMessage } from "../element-registry/i18n";

// --- C1: nhãn trạng thái nháp đúng sự thật ---------------------------

export type DraftStatusKind =
  | "json-invalid" | "draft-saved" | "draft-pending"
  | "deployed" | "not-deployed";

export interface DraftStatus {
  kind: DraftStatusKind;
  savedAt: number | null;
}

/**
 * Nhãn không được hứa quá sự thật:
 * - JSON đang hỏng: nói rõ trước mọi trạng thái khác (bản hợp lệ gần
 *   nhất chưa phải bản người dùng đang nhìn).
 * - dirty + nháp đã lưu khớp đúng schema hiện tại: "Đã lưu nháp HH:mm".
 * - dirty nhưng sửa sau lần lưu nháp (hoặc chưa lưu được): pending.
 * - sạch: phân biệt đã xuất bản vX với chưa xuất bản lần nào; không
 *   dùng "Đã lưu" chung chung cho bản chưa hề lên server.
 */
export function draftStatus(input: {
  dirty: boolean;
  draftSavedAt: number | null;
  savedMatchesCurrent: boolean;
  deployedVersion: unknown;
  jsonInvalid: boolean;
}): DraftStatus {
  if (input.jsonInvalid) return { kind: "json-invalid", savedAt: null };
  if (input.dirty) {
    return input.draftSavedAt != null && input.savedMatchesCurrent
      ? { kind: "draft-saved", savedAt: input.draftSavedAt }
      : { kind: "draft-pending", savedAt: null };
  }
  return {
    kind: input.deployedVersion != null ? "deployed" : "not-deployed",
    savedAt: null,
  };
}

/** HH:mm giờ địa phương, luôn hai chữ số. */
export function formatDraftTime(timestamp: number): string {
  const date = new Date(timestamp);
  const pad = (value: number) => String(value).padStart(2, "0");
  return `${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

/** Rời trang phải cảnh báo cả khi schema sạch nhưng JSON đang hỏng
 *  (text hỏng chưa áp vào schema nên dirty=false mà vẫn mất việc). */
export function shouldWarnBeforeUnload(
  dirty: boolean, jsonInvalid: boolean,
): boolean {
  return dirty || jsonInvalid;
}

// --- C2/C5: review-changes + confirm đích ----------------------------

export interface DeployReview {
  key: string;
  baselineKey: string | null;
  keyChanged: boolean;
  /** Key đích đã có định nghĩa khác (không tính chính bản đang sửa). */
  targetExists: boolean;
  targetVersion: number | null;
  /** Phiên bản đang chạy ở đích; null = đích chưa có bản nào. */
  runningVersion: unknown;
  added: number;
  removed: number;
  changed: number;
  settingsChanged: number;
  outcomesChanged: number;
  totalChanges: number;
  needsDestinationConfirm: boolean;
}

function flattenComponents(
  components: FormComponent[],
  into = new Map<string, FormComponent>(),
): Map<string, FormComponent> {
  for (const component of components) {
    into.set(component.id, component);
    flattenComponents(component.components ?? [], into);
    flattenComponents(component.detailComponents ?? [], into);
    for (const section of [
      ...(component.tabs ?? []), ...(component.steps ?? []),
      ...(component.sections ?? []),
    ]) {
      flattenComponents(section.components ?? [], into);
    }
  }
  return into;
}

/** So sánh một component không tính con (con đếm riêng theo id, tránh
 *  sửa một lá bị đếm cả cha). Mục tab/bước giữ nhãn + danh sách id con
 *  để đổi nhãn mục vẫn tính là sửa. */
function componentSignature(component: FormComponent): string {
  const sections = (list: { components?: FormComponent[] }[] | undefined) =>
    list?.map((section) => ({ ...section, components: undefined }));
  return JSON.stringify({
    ...component,
    components: undefined,
    detailComponents: undefined,
    tabs: sections(component.tabs),
    steps: sections(component.steps),
    sections: sections(component.sections),
  });
}

/** Danh sách con theo đường dẫn cha, để đếm đổi thứ tự riêng:
 *  thêm/xoá con không tính cha là sửa, nhưng kéo đổi chỗ thì có. */
function childLists(
  components: FormComponent[], path: string,
  into = new Map<string, string[]>(),
): Map<string, string[]> {
  into.set(path, components.map((component) => component.id));
  for (const component of components) {
    childLists(component.components ?? [], `${component.id}:components`, into);
    childLists(component.detailComponents ?? [],
      `${component.id}:detailComponents`, into);
    const groups = [component.tabs, component.steps, component.sections];
    groups.forEach((group, groupIndex) => {
      (group ?? []).forEach((section, sectionIndex) => {
        childLists(section.components ?? [],
          `${component.id}:group${groupIndex}[${sectionIndex}]`, into);
      });
    });
  }
  return into;
}

function countReordered(
  baseline: FormSchema | null, next: FormSchema,
): number {
  if (!baseline) return 0;
  const before = childLists(baseline.components, "root");
  const after = childLists(next.components, "root");
  let count = 0;
  for (const [path, ids] of after) {
    const previous = before.get(path);
    if (!previous) continue;
    const commonAfter = ids.filter((id) => previous.includes(id));
    const commonBefore = previous.filter((id) => ids.includes(id));
    if (JSON.stringify(commonAfter) !== JSON.stringify(commonBefore)) {
      count += 1;
    }
  }
  return count;
}

function countOutcomesChanged(
  baseline: FormSchema | null, next: FormSchema,
): number {
  const before = new Map((baseline?.outcomes ?? [])
    .map((outcome) => [outcome.value, JSON.stringify(outcome)]));
  const after = new Map(next.outcomes
    .map((outcome) => [outcome.value, JSON.stringify(outcome)]));
  let count = 0;
  for (const [value, signature] of after) {
    if (before.get(value) !== signature) count += 1;
  }
  for (const value of before.keys()) {
    if (!after.has(value)) count += 1;
  }
  return count;
}

function countSettingsChanged(
  baseline: FormSchema, next: FormSchema,
): number {
  const skip = new Set(["components", "outcomes", "version"]);
  const keys = new Set([
    ...Object.keys(baseline), ...Object.keys(next),
  ].filter((key) => !skip.has(key)));
  let count = 0;
  for (const key of keys) {
    const before = (baseline as unknown as Record<string, unknown>)[key];
    const after = (next as unknown as Record<string, unknown>)[key];
    if (JSON.stringify(before) !== JSON.stringify(after)) count += 1;
  }
  return count;
}

/**
 * Tóm tắt trước khi Xuất bản: key đích, phiên bản đang chạy ở đích,
 * số thay đổi so với bản đã tải/xuất bản gần nhất (baseline). Baseline
 * null = tạo mới: mọi component là thêm mới, và trùng key đã có thì
 * bắt buộc confirm đích riêng (không ghi đè lặng lẽ).
 */
export function reviewDeployChanges(
  baseline: FormSchema | null,
  next: FormSchema,
  definitions: { key: string; version?: number }[],
  deployedVersion: unknown,
): DeployReview {
  const keyChanged = baseline != null && baseline.key !== next.key;
  const target = definitions.find((entry) => entry.key === next.key);
  const targetExists = Boolean(target)
    && (baseline == null || baseline.key !== next.key);
  const targetVersion = targetExists && typeof target?.version === "number"
    ? target.version : null;
  const runningVersion = targetExists
    ? targetVersion
    : baseline != null && baseline.key === next.key
      ? deployedVersion : null;

  const before = flattenComponents(baseline?.components ?? []);
  const after = flattenComponents(next.components);
  let added = 0;
  let changed = 0;
  for (const [id, component] of after) {
    const previous = before.get(id);
    if (!previous) added += 1;
    else if (componentSignature(previous)
      !== componentSignature(component)) changed += 1;
  }
  let removed = 0;
  for (const id of before.keys()) {
    if (!after.has(id)) removed += 1;
  }
  changed += countReordered(baseline, next);
  const settingsChanged = baseline
    ? countSettingsChanged(baseline, next) : 0;
  const outcomesChanged = countOutcomesChanged(baseline, next);
  return {
    key: next.key,
    baselineKey: baseline?.key ?? null,
    keyChanged,
    targetExists,
    targetVersion,
    runningVersion,
    added,
    removed,
    changed,
    settingsChanged,
    outcomesChanged,
    totalChanges: added + removed + changed
      + settingsChanged + outcomesChanged,
    needsDestinationConfirm: targetExists,
  };
}

// --- C8: dock Vấn đề không hiện mã thô --------------------------------

/**
 * Mô tả vấn đề cho người dùng: bỏ tiền tố mã ([code], CODE:) và mã
 * HTTP trong mô tả server; chỉ có mã/variable thô thì trả null để UI
 * hiện câu chung thay vì lộ mã kỹ thuật.
 */
export function sanitizeProblemText(
  problem: FormProblem,
): string | null {
  let text = (problem.message ?? problem.description ?? "").trim();
  if (!text) return null;
  if (problem.problemId && text === problem.problemId) return null;
  text = text.replace(/^\[[^\]]+\]\s*/, "");
  text = text.replace(/^[A-Z][A-Z0-9_]{2,}:\s*/, "");
  if (problem.problemId) {
    text = text.replace(new RegExp(`^${problem.problemId}:\\s*`), "");
  }
  text = text.replace(/\s*\(HTTP\s+\d+\)/gi, "")
    .replace(/\bHTTP\s+\d+\b/gi, "").trim();
  if (!text || (problem.problemId && text === problem.problemId)) {
    return null;
  }
  return text;
}

/**
 * Chữ hiện cho người dùng từ structured error: message + suggestion,
 * không bao giờ lộ code/path/problemId thô. Lỗi cũ chỉ có description
 * vẫn qua sanitizeProblemText như trước.
 */
export function problemDisplayText(problem: FormProblem): string | null {
  const message = sanitizeProblemText(problem);
  if (!message) return null;
  const suggestion = (problem.suggestion ?? "").trim();
  if (!suggestion || message.includes(suggestion)) return message;
  const clean = suggestion
    .replace(/^\[[^\]]+\]\s*/, "")
    .replace(/\bHTTP\s+\d+\b/gi, "").trim();
  if (!clean || clean === problem.code || clean === problem.path) {
    return message;
  }
  return `${message} ${clean}`;
}

// --- P2 V1/V2: validator cây local dùng chung Page/Form ----------------

/** Mã local (kebab) -> mã backend tương đương để dedupe cùng một lỗi. */
const LOCAL_TO_BACKEND_CODE: Readonly<Record<string, string>> = {
  "duplicate-id": "duplicateComponentId",
  "unknown-type": "invalidComponentType",
  "missing-id": "missingComponentId",
  "invalid-component": "invalidComponent",
};

/**
 * Gộp lỗi cây local (error severity; warning prop cũ không làm ngập
 * dock) với problem backend khi bấm Kiểm tra. Lỗi local trùng code+path
 * với backend bị bỏ để không hiện hai lần; lỗi chỉ local thấy (scope,
 * enum, style tùy ý) vẫn hiện với message+suggestion theo locale.
 */
export function mergeLocalTreeProblems(
  backendProblems: readonly FormProblem[],
  components: readonly unknown[],
  modelType: "form" | "page",
  locale: Locale,
): FormProblem[] {
  const backendKeys = new Set(backendProblems.map((problem) =>
    `${problem.code ?? problem.problemId ?? ""}|${problem.path ?? ""}`));
  const local: FormProblem[] = [];
  for (const issue of validateDefinitionTree(
    components, ELEMENT_REGISTRY, modelType)) {
    if (issue.severity !== "error") continue;
    const backendCode = LOCAL_TO_BACKEND_CODE[issue.code] ?? issue.code;
    if (backendKeys.has(`${backendCode}|${issue.path ?? ""}`)) continue;
    const message = formatRegistryMessage(locale, issue.messageKey,
      { ...issue.params });
    local.push({
      problemId: backendCode,
      code: backendCode,
      path: issue.path,
      message,
      description: message,
      suggestion: formatRegistryMessage(locale, issue.suggestionKey,
        { ...issue.params }),
    });
  }
  return [...backendProblems, ...local];
}
