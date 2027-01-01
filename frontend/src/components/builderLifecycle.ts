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
    .replace(/\bHTTP\s+\d+\b/gi, "")
    .replace(/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/gi, "")
    .replace(/\s{2,}/g, " ").trim();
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

// --- Gate B: element chưa cấu hình hiện rõ, draft lưu được ----------

/** Nhãn đọc được của component cho thông báo nghiệp vụ. */
function componentDisplayName(
  raw: Record<string, unknown>, locale: Locale,
): string {
  const label = raw.label;
  if (typeof label === "string" && label.trim()) return label.trim();
  if (label && typeof label === "object") {
    const localized = (label as Record<string, unknown>)[locale]
      ?? (label as Record<string, unknown>).vi
      ?? (label as Record<string, unknown>).en;
    if (typeof localized === "string" && localized.trim()) {
      return localized.trim();
    }
  }
  return typeof raw.type === "string" ? raw.type : "element";
}

const blank = (v: unknown): boolean =>
  v === undefined || v === null
  || (typeof v === "string" && v.trim() === "");
const rec = (v: unknown): Record<string, unknown> | null =>
  v && typeof v === "object" && !Array.isArray(v)
    ? v as Record<string, unknown> : null;

/**
 * Field bắt buộc còn thiếu theo type — gương publish gate phía server
 * (invalidIframe/invalidLink/invalidQuery/invalidDatasource/
 * invalidAction/invalidExpression): palette chèn element chưa cấu
 * hình thì draft vẫn lưu được, nhưng dock phải chỉ đúng element/field
 * còn thiếu và publish bị chặn tới khi cấu hình đủ.
 */
function missingConfigFields(
  raw: Record<string, unknown>,
): string[] {
  const type = typeof raw.type === "string" ? raw.type : "";
  const fields: string[] = [];
  const datasource = rec(raw.datasource);
  if (datasource?.type === "serviceRegistry"
    && (blank(datasource.serviceKey) || blank(datasource.operationKey))) {
    fields.push("datasource");
  }
  if (datasource?.type === "dataObject" && blank(datasource.definitionKey)) {
    fields.push("datasource");
  }
  const query = rec(raw.query);
  if (query && blank(query.definitionKey)) fields.push("query");
  if ((type === "iframe" || type === "pdfViewer" || type === "image"
    || type === "mediaViewer")
    && (blank(raw.src)
      // Ảnh placeholder của palette chưa phải cấu hình thật (gate B).
      || (type === "image" && typeof raw.src === "string"
        && raw.src.startsWith("data:image/svg+xml")))) {
    fields.push("src");
  }
  if (type === "link" && blank(raw.href)) fields.push("href");
  if ((type === "createInstanceButton" || type === "dataObjectTable")
    && blank(raw.definitionKey) && !fields.includes("query")) {
    fields.push("definitionKey");
  }
  if (type === "userEventListenerButton"
    && blank(raw.planItemDefinitionId)) {
    fields.push("planItemDefinitionId");
  }
  if (type === "work-action" && blank(raw.actionKey)) {
    fields.push("actionKey");
  }
  if (type === "record" && blank(rec(raw.recordBinding)?.typeKey)) {
    fields.push("recordBinding");
  }
  if (type === "kanban" && blank(rec(raw.kanban)?.typeKey)) {
    fields.push("kanban");
  }
  if (type === "calendar" && blank(rec(raw.calendar)?.typeKey)) {
    fields.push("calendar");
  }
  if (type === "expressionButton" && blank(raw.expression)) {
    fields.push("expression");
  }
  if ((type === "select" || type === "radio" || type === "checkboxGroup"
    || type === "multiSelect")
    && (!Array.isArray(raw.options) || raw.options.length === 0)
    && !datasource) {
    fields.push("options");
  }
  return fields;
}

/** Paired vi/en copy for unconfigured problems (dictionary
 *  entry kept with the logic that emits it). */
const UNCONFIGURED_MESSAGE = {
  vi: "chưa cấu hình đủ để xuất bản.",
  en: "is not fully configured for publishing.",
};
const UNCONFIGURED_SUGGESTION = {
  vi: "Chọn thành phần này và bổ sung cấu hình còn thiếu, hoặc xoá nó trước khi xuất bản. Bản nháp vẫn lưu được.",
  en: "Select this component and complete the missing configuration, or remove it before publishing. The draft can still be saved.",
};

/** Mọi element chưa cấu hình trong cây, kèm path/elementId/field. */
export function unconfiguredProblems(
  components: readonly unknown[], locale: Locale,
): FormProblem[] {
  const problems: FormProblem[] = [];
  const walk = (list: readonly unknown[], prefix: string): void => {
    list.forEach((item, index) => {
      const raw = rec(item);
      if (!raw) return;
      const path = `${prefix}[${index}]`;
      const name = componentDisplayName(raw, locale);
      for (const field of missingConfigFields(raw)) {
        const message = locale === "vi"
          ? `${name} ` + UNCONFIGURED_MESSAGE.vi
          : `${name} ` + UNCONFIGURED_MESSAGE.en;
        problems.push({
          problemId: "unconfigured", code: "unconfigured", path,
          elementId: typeof raw.id === "string" ? raw.id : undefined,
          field, message, description: message,
          suggestion: UNCONFIGURED_SUGGESTION[locale],
        });
      }
      if (Array.isArray(raw.components)) {
        walk(raw.components, `${path}.components`);
      }
      if (Array.isArray(raw.detailComponents)) {
        walk(raw.detailComponents, `${path}.detailComponents`);
      }
      for (const key of ["tabs", "steps", "sections"] as const) {
        const groups = raw[key];
        if (!Array.isArray(groups)) continue;
        groups.forEach((group, groupIndex) => {
          const children = rec(group)?.components;
          if (Array.isArray(children)) {
            walk(children, `${path}.${key}[${groupIndex}].components`);
          }
        });
      }
    });
  };
  walk(components, "components");
  return problems;
}

/**
 * Dock live gate B: lỗi cây local + chưa cấu hình hiện ngay khi chèn/
 * sửa (không chờ bấm Kiểm tra), gộp với problem server khi publish bị
 * chặn; trùng path+field (hoặc code+path) chỉ hiện một lần, bản
 * server thắng vì là phán quyết publish thật.
 */
export function liveDefinitionProblems(
  serverProblems: readonly FormProblem[],
  components: readonly unknown[],
  modelType: "form" | "page",
  locale: Locale,
): FormProblem[] {
  const seen = new Set<string>();
  const keyOf = (p: FormProblem): string =>
    `${p.path ?? ""}|${p.field ?? p.code ?? p.problemId ?? ""}`;
  const merged: FormProblem[] = [];
  for (const problem of serverProblems) {
    seen.add(keyOf(problem));
    merged.push(problem);
  }
  const local = [
    ...unconfiguredProblems(components, locale),
    ...mergeLocalTreeProblems([], components, modelType, locale),
  ];
  for (const problem of local) {
    if (seen.has(keyOf(problem))) continue;
    // Server đã báo cùng path (field khác tên) thì không nhân đôi.
    if (problem.path && serverProblems.some(
      (p) => p.path === problem.path)) continue;
    seen.add(keyOf(problem));
    merged.push(problem);
  }
  return merged;
}

/** Path dạng components[0].tabs[1].components[2] -> id element đích. */
export function resolveProblemElementId(
  problem: FormProblem, components: readonly unknown[],
): string | null {
  if (problem.elementId) return problem.elementId;
  if (!problem.path) return null;
  const tokens = problem.path.match(/[a-zA-Z]+|\d+/g) ?? [];
  let current: unknown = components;
  let node: Record<string, unknown> | null = null;
  for (const token of tokens) {
    if (/^\d+$/.test(token)) {
      if (!Array.isArray(current)) return null;
      current = current[Number(token)];
      node = rec(current);
    } else {
      node = rec(current);
      if (!node) return null;
      // Token cuối là field (components[2].src): element là node này.
      if (!["components", "detailComponents", "tabs", "steps",
        "sections"].includes(token)) break;
      current = node[token];
    }
  }
  const id = rec(current)?.id ?? node?.id;
  return typeof id === "string" && id ? id : null;
}
