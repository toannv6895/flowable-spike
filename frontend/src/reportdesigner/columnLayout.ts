import type {
  ColumnGroup, DatasetField, OverflowPolicy, ReportElement, TableColumn,
  TableWrapMode,
} from "./reportTypes";

/**
 * Pure column-layout solver, mirror of the server
 * ReportColumnLayout/ReportTableLayout. Canvas, pageless view and
 * local validation all read this one result; the server re-solves
 * with a 1pt quantum at compile time, so printed geometry can differ
 * by at most the rounding residue dumped into the last flex column.
 * Overflow inside the declared policy is an error, never a silent cut.
 */

export type ColumnAlign = "LEFT" | "CENTER" | "RIGHT" | "JUSTIFY";

export type ColumnLeaf = {
  key: string;
  column: TableColumn;
  xMm: number;
  widthMm: number;
  minMm: number;
  align: ColumnAlign;
  /** Header alignment is its own contract (default CENTER, mirror
   *  of the compiler); it does not inherit the column align. */
  headerAlign: ColumnAlign;
  verticalAlign: "TOP" | "MIDDLE" | "BOTTOM";
  wrapMode: TableWrapMode;
  numeric: boolean;
  /** Body cells may wrap (text); numeric/date cells never split. */
  wrap: boolean;
  headerWrap: boolean;
  headerLines: number;
  page: number;
};

export type ColumnSpan = {
  key: string;
  label: string;
  depth: number;
  xMm: number;
  widthMm: number;
  page: number;
};

export type ColumnDiagnostic = {
  code: string;
  error: boolean;
  message: string;
};

export type ColumnLayout = {
  ok: boolean;
  leaves: ColumnLeaf[];
  spans: ColumnSpan[];
  pages: string[][];
  /** Row-number (STT) column reserved inside the usable width, so
   *  header/body/footer/group share one x/width source. */
  rowNumberMm: number;
  totalMm: number;
  usableMm: number;
  leftoverMm: number;
  landscapeSuggested: boolean;
  diagnostics: ColumnDiagnostic[];
};

const NUMBER_FORMATS = new Set(["#,##0", "#,##0.##", "#,##0.00", "0.00%"]);
const DATE_FORMATS = new Set(["dd/MM/yyyy", "dd/MM/yyyy HH:mm",
  "dd/MM/yyyy HH:mm:ss", "yyyy-MM-dd", "HH:mm"]);

/** Mirror of server dynamicFormat: per-field format wins, template
 *  format only within its type family, else a type default. */
export function dynamicFormat(
  templateFormat: string | undefined, field: DatasetField,
): string | undefined {
  if (field.format) return field.format;
  const numeric = field.type === "NUMBER" || field.type === "MONEY";
  const dated = field.type === "DATE" || field.type === "DATETIME";
  if (templateFormat
    && ((numeric && NUMBER_FORMATS.has(templateFormat))
      || (dated && DATE_FORMATS.has(templateFormat)))) {
    return templateFormat;
  }
  if (field.type === "MONEY") return "#,##0";
  if (field.type === "DATE") return "dd/MM/yyyy";
  if (field.type === "DATETIME") return "dd/MM/yyyy HH:mm";
  return undefined;
}

const EPS = 1e-9;
/** Bold 10pt average glyph advance; mirror of server CHAR_MM. The
 *  old 1.9mm estimate under-counted wrapped headers ("Số lượng" at
 *  18mm is two lines, not one). */
const CHAR_MM = 2.05;
const SPACE_MM = 1.4;
const DIGIT_MM = 1.9;
/** Default total horizontal cell padding, mm (4pt + 4pt). */
export const DEFAULT_CELL_PADDING_MM = 8 * 25.4 / 72;

const plainText = (text: string) =>
  (text ?? "").normalize("NFD").replace(/\p{M}+/gu, "");

/** Word-boundary header wrap estimate, mirror of the server. */
export function headerLines(label: string, widthMm: number,
  cellPaddingMm = DEFAULT_CELL_PADDING_MM): number {
  if (!(label ?? "").trim()) return 1;
  const available = Math.max(1, widthMm - cellPaddingMm);
  let lines = 0;
  for (const paragraph of label.split("\n")) {
    const plain = plainText(paragraph).trim();
    if (!plain) { lines += 1; continue; }
    let paragraphLines = 1;
    let lineMm = 0;
    for (const word of plain.split(/\s+/)) {
      const wordMm = [...word].length * CHAR_MM;
      if (wordMm > available + EPS) {
        if (lineMm > 0) { paragraphLines += 1; lineMm = 0; }
        const wordLines = Math.ceil(wordMm / available - EPS);
        paragraphLines += wordLines - 1;
        lineMm = wordMm - (wordLines - 1) * available;
        continue;
      }
      const needed = lineMm === 0 ? wordMm
        : lineMm + SPACE_MM + wordMm;
      if (needed > available + EPS) {
        paragraphLines += 1;
        lineMm = wordMm;
      } else {
        lineMm = needed;
      }
    }
    lines += paragraphLines;
  }
  return Math.max(1, lines);
}

/** Content-derived minimum width, mirror of server contentMinMm:
 *  header longest word / representative formatted value, capped at
 *  the preferred width so authored narrow columns keep their width
 *  but cannot be shrunk further toward 5mm. */
export function contentMinMm(label: string, preferredMm: number,
  format?: string, cellPaddingMm = DEFAULT_CELL_PADDING_MM): number {
  const longestWord = Math.max(0, ...plainText(label ?? "")
    .split(/\s+/).map((word) => [...word].length));
  let needed = longestWord * CHAR_MM + cellPaddingMm;
  const glyphs = format === "#,##0" || format === "#,##0.00" ? 9
    : format === "#,##0.##" ? 8
    : format === "0.00%" ? 7
    : format === "dd/MM/yyyy" || format === "yyyy-MM-dd" ? 10
    : format === "dd/MM/yyyy HH:mm" ? 16
    : format === "dd/MM/yyyy HH:mm:ss" ? 19
    : format === "HH:mm" ? 5 : 0;
  if (glyphs > 0) {
    needed = Math.max(needed, glyphs * DIGIT_MM + cellPaddingMm);
  }
  const floor = Math.max(5, needed);
  return preferredMm > 0 ? Math.min(preferredMm, floor) : floor;
}

export function wrapModeOf(column: TableColumn): TableWrapMode {
  return column.wrapMode
    ?? (column.allowWrap === false ? "CLIP" : "WRAP");
}

const CELL_PAD_MM = 4;

export function isNumericField(field?: DatasetField): boolean {
  return field?.type === "NUMBER" || field?.type === "MONEY";
}

/** Authored align wins; otherwise derive from the field type so
 *  quantity/price/amount columns are right-aligned everywhere
 *  (canvas, Pageless, footer) without per-surface defaults. */
export function effectiveAlign(
  column: TableColumn, field?: DatasetField,
): ColumnAlign {
  if (column.align) return column.align;
  const format = column.format ?? field?.format;
  if (isNumericField(field)
      || (format && (format.includes("#") || format.includes("%")))) {
    return "RIGHT";
  }
  if (field?.type === "BOOLEAN" || field?.type === "DATE"
      || field?.type === "DATETIME"
      || (format && (format.includes("yyyy")
        || format.includes("HH:mm")))) return "CENTER";
  return "LEFT";
}

const TYPE_MIN_MM: Record<string, number> = {
  STRING: 14, NUMBER: 15, MONEY: 23, BOOLEAN: 13,
  DATE: 23, DATETIME: 33, IMAGE_REF: 16,
};

/** Advisory type floor for resize/dynamic hints only. The solver
 *  itself never raises an authored width (that would diverge from
 *  the printed geometry); its floor is contentMinMm above, capped
 *  at the preferred width, exactly like the server. */
export function columnContentMinMm(
  column: TableColumn, field?: DatasetField,
): number {
  const words = (column.label ?? "").split(/\s+/).filter(Boolean);
  const longest = words.reduce(
    (max, word) => Math.max(max, [...word].length), 0);
  let floor = Math.max(longest * 1.85 + CELL_PAD_MM,
    field ? (TYPE_MIN_MM[field.type] ?? 12) : 8);
  const format = column.format ?? field?.format ?? "";
  if (format.includes(".00")) floor = Math.max(floor, 26);
  if (format.includes("₫")) floor = Math.max(floor, 26);
  if (format.includes("%")) floor = Math.max(floor, 16);
  return Math.min(40, Math.round(floor * 10) / 10);
}

/** Format one cell value with the column format (the same presets
 *  the properties panel offers). Unknown patterns fall back to a
 *  plain vi-VN rendering; dates accept ISO strings. */
export function formatCellValue(
  format: string | undefined, field: DatasetField | undefined,
  value: unknown,
): string {
  if (value == null || value === "") return "—";
  const pattern = format ?? field?.format;
  if (field?.type === "BOOLEAN") {
    return value === true || value === "true" ? "Có" : "Không";
  }
  if (field?.type === "DATE" || field?.type === "DATETIME"
      || (pattern && DATE_FORMATS.has(pattern))) {
    const m = /^(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{2}):(\d{2}))?/
      .exec(String(value));
    if (!m) return String(value);
    const date = `${m[3]}/${m[2]}/${m[1]}`;
    if (pattern === "yyyy-MM-dd") return `${m[1]}-${m[2]}-${m[3]}`;
    if (pattern === "HH:mm") return `${m[4] ?? "00"}:${m[5] ?? "00"}`;
    const withTime = pattern?.includes("HH:mm")
      || (!pattern && field?.type === "DATETIME");
    return withTime ? `${date} ${m[4] ?? "00"}:${m[5] ?? "00"}` : date;
  }
  const n = Number(value);
  if (Number.isFinite(n)
      && (isNumericField(field) || (pattern && NUMBER_FORMATS.has(pattern))
        || pattern?.includes("#") || pattern?.includes("%"))) {
    if (pattern?.includes("%")) {
      const digits = pattern.includes(".0") ? 1 : 0;
      return `${new Intl.NumberFormat("vi-VN", {
        minimumFractionDigits: digits, maximumFractionDigits: digits,
      }).format(n * 100)}%`;
    }
    const digits = pattern?.includes(".00") ? 2
      : pattern?.includes(".##") ? 2 : 0;
    const text = new Intl.NumberFormat("vi-VN", {
      minimumFractionDigits: pattern?.includes(".00") ? 2 : 0,
      maximumFractionDigits: digits,
    }).format(n);
    return pattern?.includes("₫") ? `${text} ₫` : text;
  }
  return String(value);
}

/** Expand the dynamic template; sensitive/explicit fields excluded
 *  with a count-only diagnostic (no key/label leak). */
export function expandColumns(
  columns: TableColumn[], fields: DatasetField[],
): { columns: TableColumn[]; diagnostics: ColumnDiagnostic[] } {
  const explicit = new Set<string>();
  const collectRefs = (expr: TableColumn["expression"]): void => {
    if (expr.kind === "FIELD" && expr.ref && expr.ref !== "*") {
      explicit.add(expr.ref);
    }
    for (const arg of expr.args ?? []) collectRefs(arg);
  };
  for (const c of columns) {
    if (!c.dynamic) collectRefs(c.expression);
  }
  const out: TableColumn[] = [];
  const diagnostics: ColumnDiagnostic[] = [];
  for (const column of columns) {
    if (!column.dynamic) {
      out.push(column);
      continue;
    }
    let excluded = 0;
    for (const field of fields) {
      if (field.sensitive || explicit.has(field.key)) {
        excluded++;
        continue;
      }
      const expanded: TableColumn = {
        ...column, dynamic: undefined, footerExpression: undefined,
        groupFooterExpression: undefined, key: field.key,
        label: field.label, format: dynamicFormat(column.format, field),
        expression: { kind: "FIELD", ref: field.key },
      };
      // The template's align describes the template, not every
      // expanded field: derive align from the type and let text
      // columns absorb surplus. Width is NOT raised to a type
      // floor: the server keeps the template preferred width and
      // only floors the shrink minimum at contentMinMm (capped at
      // preferred), so canvas/Pageless/PDF solve identically.
      expanded.align = effectiveAlign(
        { ...expanded, align: undefined }, field);
      if (!expanded.minWidth) {
        const preferred = expanded.preferredWidth?.value
          ?? expanded.width.value;
        expanded.minWidth = { value: contentMinMm(
          expanded.label, preferred, expanded.format), unit: "mm" };
      }
      if (expanded.flexWeight === undefined
          && field.type === "STRING") {
        expanded.flexWeight = 1;
      }
      out.push(expanded);
    }
    if (excluded > 0) {
      diagnostics.push({ code: "DYNAMIC_EXCLUDED", error: false,
        message: `${excluded} trường không đưa vào cột động `
          + "(đã khai riêng hoặc thuộc diện che)" });
    }
  }
  return { columns: out, diagnostics };
}

type Spec = {
  column: TableColumn;
  field?: DatasetField;
  min: number;
  base: number;
};

export function solveTableLayout(
  element: ReportElement, fields: DatasetField[],
  landscapeUsableMm: number, usableOverrideMm = 0,
): ColumnLayout {
  const table = element.table;
  const rowNumberMm = table?.rowNumber?.enabled
    ? (table.rowNumber.widthMm ?? 12) : 0;
  // STT lives inside the authored width; leaves solve in what is
  // left. Legacy definitions without an overflow policy keep the
  // old silent rescale as an explicit shrink (server mirror).
  const policy: OverflowPolicy = table?.overflowPolicy
    ?? (rowNumberMm > 0 ? "SHRINK_PROPORTIONAL" : "DESIGN_ERROR");
  const cellPaddingMm = 2
    * Math.max(0, Math.min(12, table?.style?.cellPaddingPt ?? 4))
    * 25.4 / 72;
  const usable0 = Math.max(0, (usableOverrideMm > 0
    ? usableOverrideMm : element.width.value) - rowNumberMm);
  const expanded = expandColumns(table?.columns ?? [], fields);
  const diagnostics: ColumnDiagnostic[] = [...expanded.diagnostics];
  const visible = expanded.columns.filter((c) => c.visible !== false);
  const hidden = expanded.columns.length - visible.length;
  if (hidden > 0) {
    diagnostics.push({ code: "HIDDEN_COLUMNS", error: false,
      message: `${hidden} cột đang ẩn, không chiếm chiều rộng` });
  }
  if (visible.length === 0 || !(usable0 > 0)) {
    diagnostics.push({ code: "NO_VISIBLE_COLUMNS", error: true,
      message: "Bảng không còn cột nào hiển thị" });
    return { ok: false, leaves: [], spans: [], pages: [],
      rowNumberMm, totalMm: 0,
      usableMm: usable0, leftoverMm: 0, landscapeSuggested: false,
      diagnostics };
  }
  const fieldOf = (column: TableColumn) => fields.find(
    (f) => f.key === (column.expression.ref ?? column.key));
  const specs: Spec[] = visible.map((column) => {
    const field = fieldOf(column);
    let preferred = column.preferredWidth?.value ?? column.width.value;
    // One solver contract with the server: base is the authored
    // preferred width (capped by maxWidth); the floor is the
    // explicit minWidth or contentMinMm capped at preferred. An
    // authored narrow column keeps its width and its header wraps
    // inside a taller band instead of the solver silently widening
    // it on screen but not in print.
    let min = column.minWidth?.value
      ?? contentMinMm(column.label, preferred, column.format,
          cellPaddingMm);
    if (min > preferred + EPS) {
      diagnostics.push({ code: "MIN_GT_PREFERRED", error: false,
        message: "Chiều rộng tối thiểu lớn hơn chiều rộng ưu tiên; "
          + "lấy tối thiểu làm chuẩn" });
      preferred = min;
    }
    const max = column.maxWidth?.value ?? 0;
    if (max > 0) {
      if (min > max + EPS) {
        diagnostics.push({ code: "MIN_GT_MAX", error: true,
          message: "Chiều rộng tối thiểu lớn hơn chiều rộng "
            + "tối đa của cột" });
        min = max;
      }
      if (preferred > max + EPS) preferred = max;
    }
    return { column, field, min: column.fixed ? preferred : min,
      base: preferred };
  });
  const width = specs.map((s) => s.base);
  const sum = (values: number[]) => values.reduce((a, b) => a + b, 0);
  const shrinkable = (i: number) =>
    !specs[i].column.fixed && specs[i].column.allowShrink !== false;
  const shrink = (usable: number): boolean => {
    const deficit = sum(width) - usable;
    let capacity = 0;
    specs.forEach((s, i) => {
      if (shrinkable(i)) capacity += Math.max(0, width[i] - s.min);
    });
    if (capacity < deficit - EPS) return false;
    const preferred = [...width];
    specs.forEach((s, i) => {
      if (!shrinkable(i) || capacity <= EPS) return;
      const cut = deficit * Math.max(0, width[i] - s.min) / capacity;
      width[i] = Math.max(s.min, Math.floor((width[i] - cut) * 100) / 100);
    });
    // Hand the quantum-flooring residue back (widest room first,
    // never above preferred) so the table fills its width exactly.
    let residue = usable - sum(width);
    while (residue > EPS) {
      let best = -1;
      let bestRoom = EPS;
      specs.forEach((_spec, i) => {
        const room = preferred[i] - width[i];
        if (shrinkable(i) && room > bestRoom) {
          best = i;
          bestRoom = room;
        }
      });
      if (best < 0) break;
      const add = Math.min(bestRoom, residue);
      width[best] += add;
      residue -= add;
    }
    return sum(width) <= usable + 0.01;
  };

  let usable = usable0;
  let landscapeSuggested = false;
  const pageOf = specs.map(() => 0);
  let ok = !diagnostics.some((d) => d.error);
  if (sum(width) > usable + EPS) {
    if (policy === "DESIGN_ERROR") {
      diagnostics.push({ code: "OVERFLOW", error: true,
        message: "Tổng cột vượt chiều rộng dùng được; sửa thiết kế "
          + "hoặc chọn cách xử lý tràn" });
      ok = false;
    } else if (policy === "SHRINK_PROPORTIONAL"
        || policy === "HEADER_WRAP") {
      if (!shrink(usable)) {
        diagnostics.push({ code: "OVERFLOW_MIN", error: true,
          message: "Thu hẹp tới chiều rộng tối thiểu vẫn vượt trang; "
            + "không cắt cột" });
        ok = false;
      }
    } else if (policy === "LANDSCAPE") {
      const minTotal = sum(specs.map((s) => s.min));
      const landscapeUsable = Math.max(0,
        landscapeUsableMm - rowNumberMm);
      if (landscapeUsable >= minTotal - EPS
          && landscapeUsable > usable) {
        usable = landscapeUsable;
        landscapeSuggested = true;
        if (sum(width) > usable + EPS && !shrink(usable)) {
          ok = false;
        }
      } else {
        diagnostics.push({ code: "OVERFLOW_LANDSCAPE", error: true,
          message: "Xoay ngang trang vẫn không đủ chỗ cho các cột" });
        ok = false;
      }
    } else if (policy === "SPLIT_HORIZONTAL") {
      let page = 0;
      let used = 0;
      specs.forEach((s, i) => {
        if (width[i] > usable + EPS) {
          if (shrinkable(i) && s.min <= usable + EPS) {
            width[i] = usable;
          } else {
            diagnostics.push({ code: "OVERFLOW_COLUMN", error: true,
              message: "Một cột rộng hơn trang và không thu hẹp được; "
                + "không cắt cột" });
            ok = false;
          }
        }
        if (used > 0 && used + width[i] > usable + EPS) {
          page++;
          used = 0;
        }
        pageOf[i] = page;
        used += width[i];
      });
    }
  }
  if (ok && policy !== "SPLIT_HORIZONTAL" && sum(width) < usable - EPS) {
    // Flex surplus respects maxWidth ceilings; capped surplus is
    // redistributed to uncapped flex columns, the rest is leftover.
    for (let round = 0; round <= specs.length; round++) {
      if (usable - sum(width) <= EPS) break;
      const flex = specs.map((_, i) => i)
        .filter((i) => !specs[i].column.fixed
          && (specs[i].column.flexWeight ?? 0) > 0
          && ((specs[i].column.maxWidth?.value ?? 0) <= 0
            || width[i] < (specs[i].column.maxWidth?.value ?? 0) - EPS));
      const weightTotal = flex.reduce(
        (total, i) => total + (specs[i].column.flexWeight ?? 0), 0);
      if (flex.length === 0 || weightTotal <= EPS) break;
      const surplus = usable - sum(width);
      let cappedAny = false;
      flex.forEach((i, f) => {
        const max = specs[i].column.maxWidth?.value ?? 0;
        const room = max > 0 ? Math.max(0, max - width[i]) : Infinity;
        const share = surplus * (specs[i].column.flexWeight ?? 0)
          / weightTotal;
        let add: number;
        if (f === flex.length - 1) {
          add = Math.min(room, usable - sum(width));
          if (room < usable - sum(width) - EPS) cappedAny = true;
        } else {
          add = Math.min(room, Math.floor(share * 100) / 100);
          if (room < share - EPS) cappedAny = true;
        }
        width[i] += Math.max(0, add);
      });
      if (!cappedAny) break;
    }
  }

  const leaves: ColumnLeaf[] = [];
  let x = rowNumberMm;
  let currentPage = 0;
  specs.forEach((s, i) => {
    if (pageOf[i] !== currentPage) {
      currentPage = pageOf[i];
      x = rowNumberMm;
    }
    const lines = headerLines(s.column.label, width[i], cellPaddingMm);
    const numeric = isNumericField(s.field);
    const wrapMode = wrapModeOf(s.column);
    leaves.push({
      key: s.column.key, column: s.column, xMm: x, widthMm: width[i],
      minMm: s.min, align: effectiveAlign(s.column, s.field),
      headerAlign: s.column.headerAlign ?? "CENTER",
      verticalAlign: s.column.verticalAlign ?? "MIDDLE",
      wrapMode, numeric,
      wrap: wrapMode === "WRAP" && !numeric
        && s.field?.type !== "DATE" && s.field?.type !== "DATETIME",
      headerLines: wrapMode === "WRAP" ? lines : 1,
      headerWrap: wrapMode === "WRAP"
        && (lines > 1 || (width[i] < s.base - EPS
          && policy === "HEADER_WRAP")),
      page: pageOf[i],
    });
    x += width[i];
  });
  const pages: string[][] = [];
  for (const leaf of leaves) {
    while (pages.length <= leaf.page) pages.push([]);
    pages[leaf.page].push(leaf.key);
  }
  const spans: ColumnSpan[] = [];
  const byKey = new Map(leaves.map((leaf) => [leaf.key, leaf]));
  const order = new Map(leaves.map((leaf, i) => [leaf.key, i]));
  const collect = (group: ColumnGroup, into: string[]): void => {
    for (const child of group.children) {
      if (typeof child === "string") {
        if (byKey.has(child)) {
          into.push(child);
        } else {
          // Hidden/unknown/dynamic-template leaf: design error,
          // never a silently dropped group header (server mirror).
          diagnostics.push({ code: "GROUP_LEAF", error: true,
            message: "Nhóm cột chứa cột không hiển thị, cột mẫu "
              + "động hoặc cột không tồn tại" });
          ok = false;
        }
      } else {
        collect(child, into);
      }
    }
  };
  const walk = (group: ColumnGroup, depth: number): void => {
    if (depth >= 3) {
      diagnostics.push({ code: "GROUP_DEPTH", error: true,
        message: "Nhóm cột lồng quá 3 cấp" });
      ok = false;
      return;
    }
    const keys: string[] = [];
    collect(group, keys);
    keys.sort((a, b) => (order.get(a) ?? 0) - (order.get(b) ?? 0));
    for (let i = 1; i < keys.length; i++) {
      if ((order.get(keys[i]) ?? 0) !== (order.get(keys[i - 1]) ?? 0) + 1) {
        diagnostics.push({ code: "GROUP_NOT_CONTIGUOUS", error: true,
          message: "Cột trong một nhóm phải nằm kề nhau" });
        ok = false;
        break;
      }
    }
    for (const child of group.children) {
      if (typeof child !== "string") walk(child, depth + 1);
    }
    if (keys.length > 0) {
      let page = -1;
      let startX = 0;
      let spanWidth = 0;
      for (const key of keys) {
        const leaf = byKey.get(key)!;
        if (leaf.page !== page) {
          if (page >= 0) {
            spans.push({ key: group.key, label: group.label, depth,
              xMm: startX, widthMm: spanWidth, page });
          }
          page = leaf.page;
          startX = leaf.xMm;
          spanWidth = 0;
        }
        spanWidth += leaf.widthMm;
      }
      spans.push({ key: group.key, label: group.label, depth,
        xMm: startX, widthMm: spanWidth, page });
    }
  };
  for (const group of table?.columnGroups ?? []) walk(group, 0);

  const totalMm = rowNumberMm + (policy === "SPLIT_HORIZONTAL"
    ? Math.max(0, ...pages.map((page) => page.reduce(
        (total, key) => total + (byKey.get(key)?.widthMm ?? 0), 0)))
    : sum(width));
  return {
    ok, leaves, spans, pages, rowNumberMm, totalMm,
    usableMm: usable + rowNumberMm,
    leftoverMm: Math.max(0, usable - sum(width)), landscapeSuggested,
    diagnostics,
  };
}

/** Percentage geometry shared by canvas and Pageless: denominator
 *  is the solved row (STT + every leaf), so header, body, footer
 *  and group spans land on identical x/width in both surfaces. */
export function layoutPercents(layout: ColumnLayout): {
  rowNumberPct: number;
  leafPct: Map<string, number>;
  spanPct: (span: ColumnSpan) => { leftPct: number; widthPct: number };
} {
  const denominator = layout.rowNumberMm
    + layout.leaves.reduce((sum, leaf) => sum + leaf.widthMm, 0) || 1;
  const pct = (mmValue: number) => (mmValue / denominator) * 100;
  return {
    rowNumberPct: pct(layout.rowNumberMm),
    leafPct: new Map(layout.leaves.map(
      (leaf) => [leaf.key, pct(leaf.widthMm)])),
    spanPct: (span) => ({
      leftPct: pct(span.xMm), widthPct: pct(span.widthMm),
    }),
  };
}

/** Resize one authored column (properties stepper): width and
 *  preferredWidth move together (editing only `width` was a no-op
 *  when preferredWidth was set), clamped to the column minimum and
 *  to what the other columns' minimums leave; overflow is absorbed
 *  by the widest flexible neighbour instead of pushing the table
 *  past its usable width. */
export function setColumnWidth(
  columns: TableColumn[], index: number, widthMm: number,
  usableMm: number, fields: DatasetField[] = [],
): TableColumn[] {
  const target = columns[index];
  if (!target || target.fixed) return columns;
  void fields;
  const minOf = (c: TableColumn) => c.visible === false ? 0
    : c.minWidth?.value
      ?? contentMinMm(c.label,
        c.preferredWidth?.value ?? c.width.value, c.format);
  const othersMin = columns.reduce(
    (sum, c, i) => i === index ? sum : sum + minOf(c), 0);
  const clamped = Math.round(Math.min(
    Math.max(widthMm, minOf(target), 5),
    Math.max(minOf(target), usableMm - othersMin)) * 10) / 10;
  const next = columns.map((c, i) => i === index ? {
    ...c,
    width: { value: clamped, unit: "mm" as const },
    preferredWidth: { value: clamped, unit: "mm" as const },
  } : c);
  const total = next.reduce((sum, c) => c.visible === false
    ? sum : sum + (c.preferredWidth?.value ?? c.width.value), 0);
  let excess = total - usableMm;
  if (excess > EPS) {
    const compensators = next
      .map((c, i) => ({ c, i }))
      .filter(({ c, i }) => i !== index && !c.fixed
        && c.visible !== false && c.allowShrink !== false)
      .sort((a, b) => ((b.c.flexWeight ?? 0) - (a.c.flexWeight ?? 0))
        || ((b.c.preferredWidth?.value ?? b.c.width.value)
          - (a.c.preferredWidth?.value ?? a.c.width.value)));
    for (const { c, i } of compensators) {
      if (excess <= EPS) break;
      const current = c.preferredWidth?.value ?? c.width.value;
      const cut = Math.min(excess, Math.max(0, current - minOf(c)));
      if (cut <= EPS) continue;
      const reduced = Math.round((current - cut) * 10) / 10;
      next[i] = { ...c,
        width: { value: reduced, unit: "mm" },
        preferredWidth: { value: reduced, unit: "mm" } };
      excess -= cut;
    }
  }
  return next;
}
