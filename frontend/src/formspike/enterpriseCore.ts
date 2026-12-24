import type { FormComponent } from './schema';
import type { FieldValidationError } from './validation';

// Lớp cắt ngang doanh nghiệp (desktop): logic thuần, typed, không React/DOM.
// Integrator wiring (file này KHÔNG sửa schema/renderer):
// - Field permission: FormComponent hiện có permissionGroups/disabled và
//   visibleWhen/enabledWhen (Condition). Caller đánh giá Condition bằng
//   evaluateCondition (expression.ts) hoặc isVisible/isDisabled
//   (antdAdapter.ts) rồi truyền visibleWhenResult/enabledWhenResult.
//   readonlyGroups/maskGroups/maskUnlessGroups/editableGroups/maskKind
//   chưa có trong schema — integrator thêm vào FormComponent khi wiring.
//   Ngữ nghĩa permissionGroups khớp actions.hasButtonPermission và
//   tabs.tabPermitted: rỗng/vắng = mọi người, có khai = phải thuộc 1 nhóm.
// - Validation: ValidationIssue tương thích FieldValidationError
//   (validation.ts), chỉ thêm tabKey/severity.
// - Dirty theo tab: dựng variableTabMap từ tabs.tabFieldNames(tab.components)
//   + tabs.tabKey(tab, i) ở phía caller.
// - User state: truyền localStorage (đủ getItem/setItem/removeItem);
//   muốn lưu server thì cài AsyncUserStateStore, giữ nguyên key semantics.
// - CSV import: parseCsv -> mapImportRows(rows, mapping cột->trường,
//   validators, { rowLines, headers }); export: toCsv(..., { bom: true })
//   khi tải file cho Excel đọc đúng UTF-8 tiếng Việt.

// ---------------------------------------------------------------------------
// 1. Field permission + mask
// ---------------------------------------------------------------------------

export type FieldAccess = 'hidden' | 'masked' | 'readonly' | 'disabled' | 'editable';

export type MaskKind = 'salary' | 'cccd' | 'phone' | 'email' | 'generic';

export interface FieldAccessConfig
  extends Pick<FormComponent, 'permissionGroups' | 'disabled'> {
  /** Nhóm chỉ được xem, không sửa. */
  readonlyGroups?: string[];
  /** Nếu khai: chỉ các nhóm này được sửa, còn lại readonly. */
  editableGroups?: string[];
  /** Nhóm nhìn thấy giá trị đã che (vd sales xem lương đã che). */
  maskGroups?: string[];
  /** Nếu khai: mọi người bị che TRỪ các nhóm này (vd chỉ HR xem lương thật). */
  maskUnlessGroups?: string[];
  /** Kết quả đánh giá visibleWhen; false = ẩn. Vắng = hiện. */
  visibleWhenResult?: boolean;
  /** Kết quả đánh giá enabledWhen; false = disabled. Vắng = bật. */
  enabledWhenResult?: boolean;
  /** Chỉ đọc tĩnh (vd computed field). */
  readonly?: boolean;
}

function cleanGroups(groups: string[] | undefined): string[] {
  return (groups ?? []).filter((g) => typeof g === 'string' && g.trim() !== '');
}

function inAnyGroup(groups: string[] | undefined, userGroups: readonly string[]): boolean {
  const wanted = cleanGroups(groups);
  if (wanted.length === 0) return false;
  const mine = new Set(userGroups);
  return wanted.some((g) => mine.has(g));
}

/**
 * Thứ tự ưu tiên: hidden > masked > readonly > disabled > editable.
 * - hidden: visibleWhen sai, hoặc permissionGroups khai mà user ngoài nhóm.
 * - masked: thuộc maskGroups, hoặc maskUnlessGroups khai mà user ngoài nhóm
 *   (che thắng readonly: người bị che không được thấy giá trị thật kể cả
 *   khi field chỉ đọc).
 * - readonly: thuộc readonlyGroups, hoặc editableGroups khai mà user ngoài
 *   nhóm, hoặc readonly tĩnh. Readonly thắng disabled để user vẫn chọn/copy
 *   được giá trị và giá trị vẫn đi theo payload như field chỉ đọc thường.
 * - disabled: disabled tĩnh hoặc enabledWhen sai.
 */
export function resolveFieldAccess(
  config: FieldAccessConfig,
  userGroups: readonly string[] = [],
): FieldAccess {
  if (config.visibleWhenResult === false) return 'hidden';
  const permitted = cleanGroups(config.permissionGroups);
  if (permitted.length > 0 && !inAnyGroup(permitted, userGroups)) return 'hidden';

  if (inAnyGroup(config.maskGroups, userGroups)) return 'masked';
  const maskUnless = cleanGroups(config.maskUnlessGroups);
  if (maskUnless.length > 0 && !inAnyGroup(maskUnless, userGroups)) return 'masked';

  if (config.readonly) return 'readonly';
  if (inAnyGroup(config.readonlyGroups, userGroups)) return 'readonly';
  const editable = cleanGroups(config.editableGroups);
  if (editable.length > 0 && !inAnyGroup(editable, userGroups)) return 'readonly';

  if (config.disabled) return 'disabled';
  if (config.enabledWhenResult === false) return 'disabled';

  return 'editable';
}

const MASK_CHAR = '•';

function maskKeepLast(text: string, keep: number): string {
  if (text.length <= keep) return MASK_CHAR.repeat(Math.max(4, text.length));
  const bullets = Math.min(8, Math.max(4, text.length - keep));
  return MASK_CHAR.repeat(bullets) + text.slice(-keep);
}

/**
 * Che giá trị nhạy cảm, giữ 2-4 ký tự cuối để đối chiếu:
 * salary giữ 3 số cuối, cccd giữ 4, phone giữ 3, email giữ ký tự đầu +
 * domain, generic giữ 2. Giá trị ngắn hơn phần giữ thì che toàn bộ
 * (không để lộ nguyên giá trị). null/undefined/rỗng -> ''.
 */
export function maskValue(
  value: unknown,
  kind: MaskKind = 'generic',
): string {
  if (value === null || value === undefined) return '';
  const raw = String(value).trim();
  if (raw === '') return '';

  if (kind === 'email') {
    const at = raw.lastIndexOf('@');
    if (at > 0 && at < raw.length - 1) {
      const local = raw.slice(0, at);
      const domain = raw.slice(at + 1);
      return `${local.slice(0, 1)}${MASK_CHAR.repeat(3)}@${domain}`;
    }
    return maskKeepLast(raw, 2);
  }

  if (kind === 'salary' || kind === 'cccd' || kind === 'phone') {
    const digits = raw.replace(/\D/g, '');
    if (digits === '') return maskKeepLast(raw, 2);
    const keep = kind === 'cccd' ? 4 : 3;
    return maskKeepLast(digits, keep);
  }

  return maskKeepLast(raw, 2);
}

// ---------------------------------------------------------------------------
// 2. Validation hợp nhất
// ---------------------------------------------------------------------------

export type ValidationSeverity = 'error' | 'warning';

export interface ValidationIssue extends Omit<FieldValidationError, 'variable'> {
  variable?: string;
  tabKey?: string;
  /** Mặc định 'error' (lỗi cứng, chặn submit); 'warning' = cảnh báo mềm. */
  severity?: ValidationSeverity;
}

export interface ValidationTabGroup {
  /** null = lỗi không gắn tab. */
  tabKey: string | null;
  issues: ValidationIssue[];
  errorCount: number;
  warningCount: number;
}

export interface ValidationFieldGroup {
  variable: string;
  label: string;
  issues: ValidationIssue[];
  errorCount: number;
  warningCount: number;
}

export interface ValidationSummary {
  total: number;
  /** Lỗi cứng (severity error, mặc định). */
  errorCount: number;
  /** Cảnh báo mềm. */
  warningCount: number;
  hasErrors: boolean;
  /** true khi không còn lỗi cứng (cảnh báo mềm không chặn). */
  canSubmit: boolean;
  byTab: ValidationTabGroup[];
  byField: ValidationFieldGroup[];
  /** Thứ tự nhảy tới lỗi: lỗi cứng trước, theo tabOrder, rồi thứ tự gốc. */
  jumpOrder: ValidationIssue[];
  firstIssue: ValidationIssue | null;
}

export interface ValidationSummaryOptions {
  /** Thứ tự tab trên màn hình; tab không khai xếp sau, lỗi không tab cuối. */
  tabOrder?: readonly string[];
  /** Bỏ lỗi trùng hệt (variable+message+severity+tabKey). Mặc định true. */
  dedupe?: boolean;
}

export function collectValidationSummary(
  errors: readonly ValidationIssue[],
  options: ValidationSummaryOptions = {},
): ValidationSummary {
  const dedupe = options.dedupe ?? true;
  const seen = new Set<string>();
  const issues: { issue: ValidationIssue; index: number }[] = [];
  errors.forEach((issue, index) => {
    if (dedupe) {
      const key = [
        issue.variable ?? '', issue.tabKey ?? '',
        issue.severity ?? 'error', issue.message,
      ].join('\u0000');
      if (seen.has(key)) return;
      seen.add(key);
    }
    issues.push({ issue, index });
  });

  const tabRank = (tabKey: string | undefined): number => {
    if (!tabKey) return Number.MAX_SAFE_INTEGER;
    const at = options.tabOrder?.indexOf(tabKey) ?? -1;
    return at >= 0 ? at : (options.tabOrder?.length ?? 0);
  };
  const jumpOrder = [...issues]
    .sort((a, b) => {
      const sevA = a.issue.severity === 'warning' ? 1 : 0;
      const sevB = b.issue.severity === 'warning' ? 1 : 0;
      if (sevA !== sevB) return sevA - sevB;
      const rankA = tabRank(a.issue.tabKey);
      const rankB = tabRank(b.issue.tabKey);
      if (rankA !== rankB) return rankA - rankB;
      return a.index - b.index;
    })
    .map((entry) => entry.issue);

  const byTabMap = new Map<string | null, ValidationTabGroup>();
  const byFieldMap = new Map<string, ValidationFieldGroup>();
  let errorCount = 0;
  let warningCount = 0;
  // Nhóm theo thứ tự jumpOrder để panel lỗi và badge tab khớp thứ tự nhảy.
  for (const issue of jumpOrder) {
    const isWarning = issue.severity === 'warning';
    if (isWarning) warningCount += 1; else errorCount += 1;

    const tabKey = issue.tabKey?.trim() ? issue.tabKey : null;
    let tabGroup = byTabMap.get(tabKey);
    if (!tabGroup) {
      tabGroup = { tabKey, issues: [], errorCount: 0, warningCount: 0 };
      byTabMap.set(tabKey, tabGroup);
    }
    tabGroup.issues.push(issue);
    if (isWarning) tabGroup.warningCount += 1; else tabGroup.errorCount += 1;

    const variable = issue.variable ?? '';
    let fieldGroup = byFieldMap.get(variable);
    if (!fieldGroup) {
      fieldGroup = {
        variable, label: issue.label, issues: [], errorCount: 0, warningCount: 0,
      };
      byFieldMap.set(variable, fieldGroup);
    }
    fieldGroup.issues.push(issue);
    if (isWarning) fieldGroup.warningCount += 1; else fieldGroup.errorCount += 1;
  }

  return {
    total: jumpOrder.length,
    errorCount,
    warningCount,
    hasErrors: errorCount > 0,
    canSubmit: errorCount === 0,
    byTab: [...byTabMap.values()],
    byField: [...byFieldMap.values()],
    jumpOrder,
    firstIssue: jumpOrder[0] ?? null,
  };
}

// ---------------------------------------------------------------------------
// 3. Dirty-state + draft snapshot
// ---------------------------------------------------------------------------

function isEmptyValue(value: unknown): boolean {
  return value === undefined || value === null || value === ''
    || (Array.isArray(value) && value.length === 0);
}

/**
 * So sánh sâu cho giá trị form: object/mảng lồng nhau, Date theo thời gian,
 * NaN bằng NaN, khóa undefined coi như vắng. Ở cấp biến, các giá trị rỗng
 * undefined/null/''/[] coi như nhau (xóa trắng field chưa từng có giá trị
 * không tính dirty); lồng bên trong vẫn phân biệt '' với null.
 */
export function deepEqualValues(a: unknown, b: unknown): boolean {
  if (Object.is(a, b)) return true;
  if (a instanceof Date || b instanceof Date) {
    return a instanceof Date && b instanceof Date
      && Object.is(a.getTime(), b.getTime());
  }
  if (Array.isArray(a) || Array.isArray(b)) {
    if (!Array.isArray(a) || !Array.isArray(b)) return false;
    if (a.length !== b.length) return false;
    return a.every((item, i) => deepEqualValues(item, b[i]));
  }
  if (a !== null && b !== null && typeof a === 'object' && typeof b === 'object') {
    const aObj = a as Record<string, unknown>;
    const bObj = b as Record<string, unknown>;
    const keys = new Set([...Object.keys(aObj), ...Object.keys(bObj)]);
    for (const key of keys) {
      if (!deepEqualValues(aObj[key], bObj[key])) return false;
    }
    return true;
  }
  return false;
}

export interface DiffValuesOptions {
  /** Map variable -> tabKey (dựng từ tabs.tabFieldNames ở caller). */
  variableTabMap?: Readonly<Record<string, string>>;
  /** Biến bỏ qua khi tính dirty (vd biến active tab, biến tạm). */
  ignoreVariables?: readonly string[];
}

export interface DiffValuesResult {
  dirtyVariables: string[];
  isDirty: boolean;
  /** tabKey -> danh sách biến dirty trong tab đó. */
  dirtyByTab: Record<string, string[]>;
  /** Biến dirty không gắn tab nào. */
  dirtyWithoutTab: string[];
}

export function diffValues(
  initial: Readonly<Record<string, unknown>>,
  current: Readonly<Record<string, unknown>>,
  options: DiffValuesOptions = {},
): DiffValuesResult {
  const ignored = new Set(options.ignoreVariables ?? []);
  const keys: string[] = [];
  for (const key of [...Object.keys(initial), ...Object.keys(current)]) {
    if (!keys.includes(key)) keys.push(key);
  }

  const dirtyVariables: string[] = [];
  const dirtyByTab: Record<string, string[]> = {};
  const dirtyWithoutTab: string[] = [];
  for (const key of keys) {
    if (ignored.has(key)) continue;
    const before = initial[key];
    const after = current[key];
    const same = (isEmptyValue(before) && isEmptyValue(after))
      || deepEqualValues(before, after);
    if (same) continue;
    dirtyVariables.push(key);
    const tabKey = options.variableTabMap?.[key];
    if (tabKey) {
      (dirtyByTab[tabKey] ??= []).push(key);
    } else {
      dirtyWithoutTab.push(key);
    }
  }

  return {
    dirtyVariables,
    isDirty: dirtyVariables.length > 0,
    dirtyByTab,
    dirtyWithoutTab,
  };
}

export const DRAFT_VERSION = 1;

export interface DraftSnapshot {
  version: number;
  /** ISO timestamp lúc lưu. */
  savedAt: string;
  /** ISO timestamp hết hạn; vắng = không hết hạn. */
  expiresAt?: string;
  formKey?: string;
  userId?: string;
  values: Record<string, unknown>;
}

export interface CreateDraftOptions {
  /** Epoch ms; mặc định Date.now(). Truyền vào để test/khớp fake clock. */
  now?: number;
  ttlMs?: number;
  formKey?: string;
  userId?: string;
}

function cloneJson<T>(value: T): T {
  return value === undefined ? value : JSON.parse(JSON.stringify(value)) as T;
}

/** Snapshot draft: clone sâu qua JSON (giá trị form vốn JSON được). */
export function createDraftSnapshot(
  values: Readonly<Record<string, unknown>>,
  options: CreateDraftOptions = {},
): DraftSnapshot {
  const now = options.now ?? Date.now();
  const snapshot: DraftSnapshot = {
    version: DRAFT_VERSION,
    savedAt: new Date(now).toISOString(),
    values: cloneJson({ ...values }),
  };
  if (options.ttlMs !== undefined && options.ttlMs >= 0) {
    snapshot.expiresAt = new Date(now + options.ttlMs).toISOString();
  }
  if (options.formKey !== undefined) snapshot.formKey = options.formKey;
  if (options.userId !== undefined) snapshot.userId = options.userId;
  return snapshot;
}

export function serializeDraft(snapshot: DraftSnapshot): string {
  return JSON.stringify(snapshot);
}

export type DraftRestoreStatus =
  | 'ok' | 'expired' | 'invalid' | 'version-mismatch' | 'identity-mismatch';

export interface DraftRestoreResult {
  status: DraftRestoreStatus;
  snapshot: DraftSnapshot | null;
  /** Chỉ có khi status 'ok'; đã clone sâu, sửa không đụng snapshot gốc. */
  values: Record<string, unknown> | null;
}

export interface RestoreDraftOptions {
  now?: number;
  expectedFormKey?: string;
  expectedUserId?: string;
}

export function parseDraft(
  raw: string | unknown,
  options: RestoreDraftOptions = {},
): DraftRestoreResult {
  const fail = (status: DraftRestoreStatus): DraftRestoreResult => (
    { status, snapshot: null, values: null }
  );

  let parsed: unknown = raw;
  if (typeof raw === 'string') {
    if (raw.trim() === '') return fail('invalid');
    try {
      parsed = JSON.parse(raw);
    } catch {
      return fail('invalid');
    }
  }
  if (parsed === null || typeof parsed !== 'object' || Array.isArray(parsed)) {
    return fail('invalid');
  }
  const candidate = parsed as Partial<DraftSnapshot>;
  if (typeof candidate.version !== 'number') return fail('invalid');
  if (candidate.version !== DRAFT_VERSION) return fail('version-mismatch');
  if (typeof candidate.savedAt !== 'string'
    || Number.isNaN(Date.parse(candidate.savedAt))) return fail('invalid');
  if (candidate.values === null || typeof candidate.values !== 'object'
    || Array.isArray(candidate.values)) return fail('invalid');

  if (options.expectedFormKey !== undefined
    && candidate.formKey !== options.expectedFormKey) {
    return fail('identity-mismatch');
  }
  if (options.expectedUserId !== undefined
    && candidate.userId !== options.expectedUserId) {
    return fail('identity-mismatch');
  }

  const now = options.now ?? Date.now();
  if (candidate.expiresAt !== undefined) {
    const expiresAt = Date.parse(candidate.expiresAt);
    if (Number.isNaN(expiresAt)) return fail('invalid');
    if (expiresAt <= now) return fail('expired');
  }

  const snapshot = candidate as DraftSnapshot;
  return { status: 'ok', snapshot, values: cloneJson(snapshot.values) };
}

/** Tiện ích: values khi draft còn dùng được, ngược lại null. */
export function restoreDraft(
  raw: string | unknown,
  options: RestoreDraftOptions = {},
): Record<string, unknown> | null {
  return parseDraft(raw, options).values;
}

// ---------------------------------------------------------------------------
// 4. Lưu trạng thái user (cột hiển thị, bộ lọc, mật độ bảng...)
// ---------------------------------------------------------------------------

/** Tương thích localStorage/sessionStorage; test/SSR dùng createMemoryStorage. */
export interface KeyValueStorage {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
  removeItem(key: string): void;
}

export interface UserStateStore {
  keyFor(userId: string, screenKey: string): string;
  /** Lỗi parse/storage -> trả fallback (clone sâu), không ném lỗi. */
  get<T>(userId: string, screenKey: string, fallback: T): T;
  /** false khi storage lỗi (quota/private mode); không ném lỗi. */
  set<T>(userId: string, screenKey: string, value: T): boolean;
  /** Bỏ screenKey = xóa trạng thái của user trên mọi màn đã biết qua store
   *  này không khả thi với KeyValueStorage thuần, nên reset luôn cần
   *  screenKey; muốn xóa hết theo user thì dùng bản server bên dưới. */
  reset(userId: string, screenKey: string): void;
}

/**
 * Bản server của cùng contract: cài bằng API khi cần đồng bộ đa máy.
 * Semantics giữ nguyên: get lỗi/không có -> fallback, set trả thành công.
 */
export interface AsyncUserStateStore {
  get<T>(userId: string, screenKey: string, fallback: T): Promise<T>;
  set<T>(userId: string, screenKey: string, value: T): Promise<boolean>;
  reset(userId: string, screenKey?: string): Promise<void>;
}

const USER_STATE_VERSION = 1;

export function createUserStateStore(
  storage: KeyValueStorage,
  namespace = 'enterprise',
): UserStateStore {
  const ns = namespace.trim() || 'enterprise';
  const keyFor = (userId: string, screenKey: string): string => [
    ns, encodeURIComponent(userId), encodeURIComponent(screenKey),
  ].join(':');

  return {
    keyFor,
    get<T>(userId: string, screenKey: string, fallback: T): T {
      try {
        const raw = storage.getItem(keyFor(userId, screenKey));
        if (raw === null || raw === '') return cloneJson(fallback);
        const parsed: unknown = JSON.parse(raw);
        if (parsed !== null && typeof parsed === 'object' && !Array.isArray(parsed)
          && (parsed as { v?: unknown }).v === USER_STATE_VERSION
          && 'data' in (parsed as Record<string, unknown>)) {
          return (parsed as { data: T }).data;
        }
        // JSON trần từ bản cũ: dùng nguyên để không mất trạng thái đã lưu.
        return parsed as T;
      } catch {
        return cloneJson(fallback);
      }
    },
    set<T>(userId: string, screenKey: string, value: T): boolean {
      try {
        storage.setItem(keyFor(userId, screenKey), JSON.stringify({
          v: USER_STATE_VERSION,
          savedAt: new Date().toISOString(),
          data: value,
        }));
        return true;
      } catch {
        return false;
      }
    },
    reset(userId: string, screenKey: string): void {
      try {
        storage.removeItem(keyFor(userId, screenKey));
      } catch {
        // Storage lỗi khi xóa: bỏ qua, lần get sau vẫn có fallback an toàn.
      }
    },
  };
}

/** Storage trong bộ nhớ cho test/SSR; hành vi như localStorage. */
export function createMemoryStorage(
  initial: Record<string, string> = {},
): KeyValueStorage & { dump(): Record<string, string> } {
  const map = new Map(Object.entries(initial));
  return {
    getItem: (key) => map.get(key) ?? null,
    setItem: (key, value) => { map.set(key, String(value)); },
    removeItem: (key) => { map.delete(key); },
    dump: () => Object.fromEntries(map),
  };
}

// ---------------------------------------------------------------------------
// 5. Keyboard shortcut
// ---------------------------------------------------------------------------

export interface ShortcutEventLike {
  key: string;
  ctrlKey?: boolean;
  metaKey?: boolean;
  altKey?: boolean;
  shiftKey?: boolean;
}

export interface ParsedShortcut {
  /** Phím chính đã chuẩn hoá (thường, esc->escape, ' '->space...). */
  key: string;
  /** ctrl/mod trong binding: phím chính của hệ điều hành (Ctrl hoặc Cmd). */
  primary: boolean;
  /** 'control' trong binding: chỉ Ctrl thật, không nhận Cmd. */
  controlOnly: boolean;
  /** 'meta'/'cmd'/'command'/'win' trong binding: chỉ Meta/Cmd thật. */
  metaOnly: boolean;
  alt: boolean;
  shift: boolean;
}

const KEY_ALIASES: Record<string, string> = {
  esc: 'escape',
  return: 'enter',
  ' ': 'space',
  spacebar: 'space',
  del: 'delete',
  ins: 'insert',
  pgup: 'pageup',
  pgdn: 'pagedown',
  up: 'arrowup',
  down: 'arrowdown',
  left: 'arrowleft',
  right: 'arrowright',
};

export function normalizeShortcutKey(key: string): string {
  const lower = key.toLowerCase();
  return KEY_ALIASES[lower] ?? lower;
}

/** Binding dạng 'ctrl+s', 'ctrl+enter', 'esc', 'ctrl+shift+p', 'alt+arrowdown'. */
export function parseShortcut(binding: string): ParsedShortcut {
  const parts = binding.split('+').map((p) => p.trim().toLowerCase())
    .filter((p) => p !== '');
  // Phím '+' literal viết 'ctrl++': split cho phần rỗng ở cuối.
  if (binding.trim().endsWith('++')) parts.push('+');
  const parsed: ParsedShortcut = {
    key: '', primary: false, controlOnly: false, metaOnly: false,
    alt: false, shift: false,
  };
  for (const part of parts) {
    if (part === 'ctrl' || part === 'mod' || part === 'primary') {
      parsed.primary = true;
    } else if (part === 'control') {
      parsed.controlOnly = true;
    } else if (part === 'meta' || part === 'cmd' || part === 'command'
      || part === 'win' || part === 'super') {
      parsed.metaOnly = true;
    } else if (part === 'alt' || part === 'option') {
      parsed.alt = true;
    } else if (part === 'shift') {
      parsed.shift = true;
    } else {
      parsed.key = normalizeShortcutKey(part);
    }
  }
  return parsed;
}

/**
 * Khớp chính xác modifier: binding không khai shift/alt thì event có
 * shift/alt sẽ không khớp (ctrl+s không nuốt ctrl+shift+s).
 * 'ctrl'/'mod' nhận cả Ctrl (Windows/Linux) lẫn Cmd (macOS) để một
 * binding dùng chung hai hệ; cần phân biệt thật thì dùng 'control'/'meta'.
 */
export function matchShortcut(
  event: ShortcutEventLike,
  binding: string,
): boolean {
  const parsed = parseShortcut(binding);
  if (parsed.key === '') return false;
  if (normalizeShortcutKey(event.key) !== parsed.key) return false;

  const ctrl = event.ctrlKey === true;
  const meta = event.metaKey === true;
  if (parsed.controlOnly && !ctrl) return false;
  if (parsed.metaOnly && !meta) return false;
  if (parsed.primary && !ctrl && !meta) return false;
  if (!parsed.primary && !parsed.controlOnly && ctrl) return false;
  if (!parsed.primary && !parsed.metaOnly && meta) return false;
  if ((event.altKey === true) !== parsed.alt) return false;
  if ((event.shiftKey === true) !== parsed.shift) return false;
  return true;
}

/** Nhãn hiển thị: mac '⌘S'/'⌥⇧P', win 'Ctrl+S'/'Alt+Shift+P'. */
export function formatShortcut(
  binding: string,
  platform: 'mac' | 'win' = 'win',
): string {
  const parsed = parseShortcut(binding);
  const keyLabel = parsed.key.length === 1
    ? parsed.key.toUpperCase()
    : parsed.key.charAt(0).toUpperCase() + parsed.key.slice(1);
  if (platform === 'mac') {
    return [
      parsed.primary || parsed.metaOnly ? '⌘' : '',
      parsed.controlOnly ? '⌃' : '',
      parsed.alt ? '⌥' : '',
      parsed.shift ? '⇧' : '',
      keyLabel,
    ].join('');
  }
  return [
    parsed.primary || parsed.controlOnly ? 'Ctrl' : '',
    parsed.metaOnly ? 'Win' : '',
    parsed.alt ? 'Alt' : '',
    parsed.shift ? 'Shift' : '',
    keyLabel,
  ].filter(Boolean).join('+');
}

/**
 * Đang gõ trong input/textarea/select/contentEditable thì shortcut một phím
 * (esc vẫn cho qua ở caller nếu muốn) thường phải nhường cho việc nhập liệu.
 * Nhận target-like thuần để test không cần DOM.
 */
export function isTextInputTarget(
  target: { tagName?: string; isContentEditable?: boolean } | null | undefined,
): boolean {
  if (!target) return false;
  if (target.isContentEditable) return true;
  const tag = (target.tagName ?? '').toUpperCase();
  return tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT';
}

// ---------------------------------------------------------------------------
// 6. Import/export CSV
// ---------------------------------------------------------------------------

export interface CsvParseError {
  /** Dòng 1-based trong tệp (header là dòng 1 nếu không có dòng trống đầu). */
  line: number;
  message: string;
}

export interface CsvParseResult {
  headers: string[];
  rows: Record<string, string>[];
  /** Số dòng tệp của từng row, song song với rows (kể cả quote nhiều dòng). */
  rowLines: number[];
  errors: CsvParseError[];
  delimiter: string;
}

function sniffDelimiter(text: string): string {
  const firstLineEnd = text.search(/\r\n|\r|\n/);
  const firstLine = firstLineEnd >= 0 ? text.slice(0, firstLineEnd) : text;
  const candidates = [',', ';', '\t'];
  let best = ',';
  let bestCount = -1;
  let inQuotes = false;
  const counts = new Map<string, number>(candidates.map((c) => [c, 0]));
  for (let i = 0; i < firstLine.length; i += 1) {
    const ch = firstLine[i];
    if (ch === '"') {
      if (inQuotes && firstLine[i + 1] === '"') i += 1;
      else inQuotes = !inQuotes;
    } else if (!inQuotes && counts.has(ch)) {
      counts.set(ch, (counts.get(ch) ?? 0) + 1);
    }
  }
  for (const candidate of candidates) {
    const count = counts.get(candidate) ?? 0;
    if (count > bestCount) {
      bestCount = count;
      best = candidate;
    }
  }
  return best;
}

/**
 * Parse CSV: quote/escape ""/CRLF/LF/CR, quote chứa delimiter và xuống
 * dòng, BOM đầu tệp. Không khai delimiter thì tự nhận , ; hoặc tab theo
 * dòng đầu (Excel tiếng Việt hay xuất ;). Header trùng tên được đổi hậu tố
 * _2, _3 kèm error; dòng thiếu/thừa cột vẫn giữ (đệm rỗng/cắt thừa) kèm
 * error theo dòng để import báo cáo được thay vì mất dữ liệu im lặng.
 */
export function parseCsv(text: string, delimiter?: string): CsvParseResult {
  if (delimiter !== undefined && delimiter.length !== 1) {
    throw new TypeError('delimiter phải là một ký tự');
  }
  const source = text.startsWith('\uFEFF') ? text.slice(1) : text;
  const delim = delimiter ?? sniffDelimiter(source);
  const errors: CsvParseError[] = [];

  if (source.trim() === '') {
    return {
      headers: [], rows: [], rowLines: [], delimiter: delim,
      errors: [{ line: 1, message: 'Tệp trống' }],
    };
  }

  const records: { cells: string[]; line: number }[] = [];
  let cells: string[] = [];
  let cell = '';
  let inQuotes = false;
  let quotedCell = false;
  let line = 1;
  let recordLine = 1;
  let i = 0;

  const endCell = (): void => {
    cells.push(cell);
    cell = '';
    quotedCell = false;
  };
  const endRecord = (): void => {
    endCell();
    records.push({ cells, line: recordLine });
    cells = [];
  };

  while (i < source.length) {
    const ch = source[i];
    if (inQuotes) {
      if (ch === '"') {
        if (source[i + 1] === '"') {
          cell += '"';
          i += 2;
        } else {
          inQuotes = false;
          i += 1;
        }
      } else {
        if (ch === '\n') line += 1;
        cell += ch;
        i += 1;
      }
      continue;
    }
    if (ch === '"' && cell === '' && !quotedCell) {
      inQuotes = true;
      quotedCell = true;
      i += 1;
    } else if (ch === delim) {
      endCell();
      i += 1;
    } else if (ch === '\r' || ch === '\n') {
      if (ch === '\r' && source[i + 1] === '\n') i += 1;
      i += 1;
      line += 1;
      endRecord();
      recordLine = line;
    } else {
      cell += ch;
      i += 1;
    }
  }
  if (inQuotes) {
    errors.push({ line: recordLine, message: 'Thiếu dấu đóng quote' });
  }
  // Bản ghi cuối không có newline kết thúc; bỏ qua nếu tệp kết thúc bằng
  // newline (cells rỗng và cell rỗng).
  if (cell !== '' || cells.length > 0 || quotedCell) endRecord();

  const nonEmpty = records.filter(
    (record) => !(record.cells.length === 1 && record.cells[0].trim() === ''),
  );
  if (nonEmpty.length === 0) {
    return {
      headers: [], rows: [], rowLines: [], delimiter: delim,
      errors: [...errors, { line: 1, message: 'Tệp trống' }],
    };
  }

  const headerRecord = nonEmpty[0];
  const headers: string[] = [];
  const seenHeaders = new Map<string, number>();
  headerRecord.cells.forEach((rawHeader, index) => {
    let header = rawHeader.trim();
    if (header === '') {
      header = `column${index + 1}`;
      errors.push({
        line: headerRecord.line,
        message: `Tên cột ${index + 1} trống, tạm đặt ${header}`,
      });
    }
    const count = seenHeaders.get(header) ?? 0;
    seenHeaders.set(header, count + 1);
    if (count > 0) {
      const renamed = `${header}_${count + 1}`;
      errors.push({
        line: headerRecord.line,
        message: `Tên cột trùng "${header}", đổi thành "${renamed}"`,
      });
      header = renamed;
    }
    headers.push(header);
  });

  const rows: Record<string, string>[] = [];
  const rowLines: number[] = [];
  for (const record of nonEmpty.slice(1)) {
    if (record.cells.length !== headers.length) {
      errors.push({
        line: record.line,
        message: `Dòng có ${record.cells.length} cột, header có ${headers.length} cột`,
      });
    }
    const row: Record<string, string> = {};
    headers.forEach((header, index) => {
      row[header] = record.cells[index] ?? '';
    });
    rows.push(row);
    rowLines.push(record.line);
  }

  return { headers, rows, rowLines, errors, delimiter: delim };
}

/** Ô bắt đầu bằng ký tự công thức của bảng tính (chưa tính số âm/dương). */
export function isFormulaCell(value: string): boolean {
  const trimmed = value.replace(/^[\s\t\r]+/, '');
  if (trimmed === '') return false;
  if (!'=+-@'.includes(trimmed[0])) return false;
  // Số thuần túy (+5, -3.14, -1,5) không phải công thức.
  if (/^[+-]?\d+([.,]\d+)?$/.test(trimmed)) return false;
  return true;
}

export interface ToCsvOptions {
  delimiter?: string;
  /** Thêm BOM để Excel đọc đúng UTF-8. Mặc định false. */
  bom?: boolean;
  lineEnding?: '\r\n' | '\n';
}

function csvCellText(value: unknown): string {
  if (value === null || value === undefined) return '';
  if (value instanceof Date) return value.toISOString();
  if (typeof value === 'object') return JSON.stringify(value);
  return String(value);
}

function escapeCsvCell(text: string, delimiter: string): string {
  // Chống formula injection: ô chuỗi bắt đầu = + - @ được prefix ' để
  // Excel/Sheets hiển thị dạng text thay vì chạy công thức.
  const safe = isFormulaCell(text) ? `'${text}` : text;
  if (safe.includes('"') || safe.includes(delimiter)
    || safe.includes('\n') || safe.includes('\r')) {
    return `"${safe.replace(/"/g, '""')}"`;
  }
  return safe;
}

/**
 * Xuất CSV: escape quote/delimiter/xuống dòng, chống formula injection.
 * rows nhận Record theo header hoặc mảng ô theo thứ tự header.
 */
export function toCsv(
  headers: readonly string[],
  rows: readonly (Readonly<Record<string, unknown>> | readonly unknown[])[],
  options: ToCsvOptions = {},
): string {
  const delimiter = options.delimiter ?? ',';
  if (delimiter.length !== 1) {
    throw new TypeError('delimiter phải là một ký tự');
  }
  const lineEnding = options.lineEnding ?? '\r\n';
  const lines: string[] = [
    headers.map((h) => escapeCsvCell(h, delimiter)).join(delimiter),
  ];
  for (const row of rows) {
    const cells = Array.isArray(row)
      ? headers.map((_, index) => csvCellText(row[index]))
      : headers.map((header) => csvCellText(
        (row as Readonly<Record<string, unknown>>)[header],
      ));
    lines.push(cells.map((c) => escapeCsvCell(c, delimiter)).join(delimiter));
  }
  return `${options.bom ? '\uFEFF' : ''}${lines.join(lineEnding)}${lineEnding}`;
}

// --- Map import rows --------------------------------------------------------

/** Trả message = dòng không hợp lệ; null/undefined/true = hợp lệ. */
export type ImportFieldValidator = (
  value: string,
  values: Readonly<Record<string, string>>,
) => string | null | undefined | boolean;

export interface ImportRowReason {
  field?: string;
  column?: string;
  message: string;
}

export interface ImportValidRow {
  line: number;
  values: Record<string, string>;
}

export interface ImportInvalidRow {
  line: number;
  row: Record<string, string>;
  values: Record<string, string>;
  reasons: ImportRowReason[];
}

export interface MapImportRowsOptions {
  /** Số dòng tệp song song với rows (parseCsv.rowLines). */
  rowLines?: readonly number[];
  /** Header tệp để kiểm tra cột mapping có tồn tại không. */
  headers?: readonly string[];
  /** Dòng bắt đầu khi không có rowLines (header dòng 1 -> dữ liệu từ 2). */
  firstDataLine?: number;
}

/**
 * Map dòng CSV theo mapping cột -> trường, chạy validators theo trường.
 * Giá trị được trim. Cột mapping vắng trong headers (nếu khai) làm mọi
 * dòng không hợp lệ với lý do thiếu cột, thay vì import rỗng im lặng.
 */
export function mapImportRows(
  rows: readonly Readonly<Record<string, string>>[],
  mapping: Readonly<Record<string, string>>,
  validators: Readonly<Record<string, ImportFieldValidator
    | readonly ImportFieldValidator[]>> = {},
  options: MapImportRowsOptions = {},
): { valid: ImportValidRow[]; invalid: ImportInvalidRow[] } {
  const entries = Object.entries(mapping);
  const missingColumns = options.headers
    ? entries.map(([column]) => column)
      .filter((column) => !options.headers?.includes(column))
    : [];

  const valid: ImportValidRow[] = [];
  const invalid: ImportInvalidRow[] = [];
  rows.forEach((row, index) => {
    const line = options.rowLines?.[index]
      ?? (options.firstDataLine ?? 2) + index;
    const values: Record<string, string> = {};
    for (const [column, field] of entries) {
      values[field] = (row[column] ?? '').trim();
    }

    const reasons: ImportRowReason[] = missingColumns.map((column) => ({
      column,
      field: mapping[column],
      message: `Thiếu cột "${column}" trong tệp`,
    }));

    for (const [field, validatorOrList] of Object.entries(validators)) {
      const list = Array.isArray(validatorOrList)
        ? validatorOrList : [validatorOrList];
      const column = entries.find(([, f]) => f === field)?.[0];
      for (const validator of list) {
        const result = validator(values[field] ?? '', values);
        if (typeof result === 'string' && result !== '') {
          reasons.push({ field, column, message: result });
        } else if (result === false) {
          reasons.push({ field, column, message: `Giá trị không hợp lệ: ${field}` });
        }
      }
    }

    if (reasons.length > 0) {
      invalid.push({ line, row: { ...row }, values, reasons });
    } else {
      valid.push({ line, values });
    }
  });

  return { valid, invalid };
}

/** Validator dựng sẵn cho import; nhãn truyền vào để message rõ trường. */
export const importValidators = {
  required: (label: string): ImportFieldValidator => (value) => (
    value.trim() === '' ? `${label} là bắt buộc` : null
  ),
  email: (label: string): ImportFieldValidator => (value) => (
    value.trim() === '' || /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value.trim())
      ? null : `${label} không đúng định dạng email`
  ),
  number: (label: string): ImportFieldValidator => (value) => {
    const text = value.trim().replace(/\./g, '').replace(',', '.');
    return value.trim() === '' || /^-?\d+(\.\d+)?$/.test(text)
      ? null : `${label} phải là số`;
  },
  integer: (label: string): ImportFieldValidator => (value) => (
    value.trim() === '' || /^-?\d+$/.test(value.trim())
      ? null : `${label} phải là số nguyên`
  ),
  phoneVN: (label: string): ImportFieldValidator => (value) => {
    const digits = value.replace(/[\s.()-]/g, '');
    return value.trim() === '' || /^(\+84|0)\d{9}$/.test(digits)
      ? null : `${label} không đúng số điện thoại Việt Nam`;
  },
  dateISO: (label: string): ImportFieldValidator => (value) => {
    const text = value.trim();
    if (text === '') return null;
    if (!/^\d{4}-\d{2}-\d{2}$/.test(text)) {
      return `${label} phải theo định dạng YYYY-MM-DD`;
    }
    const parsed = new Date(`${text}T00:00:00Z`);
    return Number.isNaN(parsed.getTime())
      || parsed.toISOString().slice(0, 10) !== text
      ? `${label} không phải ngày hợp lệ` : null;
  },
} as const;
