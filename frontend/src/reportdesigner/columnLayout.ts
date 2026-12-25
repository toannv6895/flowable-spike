import type {
  ColumnGroup, DatasetField, OverflowPolicy, ReportElement, TableColumn,
} from "./reportTypes";

/**
 * Pure column-layout solver, mirror of the server
 * ReportColumnLayout/ReportTableLayout. Canvas, pageless view and
 * local validation all read this one result; the server re-solves
 * with a 1pt quantum at compile time, so printed geometry can differ
 * by at most the rounding residue dumped into the last flex column.
 * Overflow inside the declared policy is an error, never a silent cut.
 */

export type ColumnLeaf = {
  key: string;
  column: TableColumn;
  xMm: number;
  widthMm: number;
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
const CHAR_MM = 1.9;

export function headerLines(label: string, widthMm: number): number {
  const plain = (label ?? "").normalize("NFD").replace(/\p{M}+/gu, "");
  if (!plain.trim()) return 1;
  const textMm = [...plain].length * CHAR_MM;
  return Math.max(1, Math.ceil(textMm / Math.max(1, widthMm - 2) - EPS));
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
      out.push({
        ...column, dynamic: undefined, footerExpression: undefined,
        groupFooterExpression: undefined, key: field.key,
        label: field.label, format: dynamicFormat(column.format, field),
        expression: { kind: "FIELD", ref: field.key },
      });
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
  min: number;
  base: number;
};

export function solveTableLayout(
  element: ReportElement, fields: DatasetField[],
  landscapeUsableMm: number, usableOverrideMm = 0,
): ColumnLayout {
  const table = element.table;
  const policy: OverflowPolicy = table?.overflowPolicy ?? "DESIGN_ERROR";
  const usable0 = usableOverrideMm > 0
    ? usableOverrideMm : element.width.value;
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
    return { ok: false, leaves: [], spans: [], pages: [], totalMm: 0,
      usableMm: usable0, leftoverMm: 0, landscapeSuggested: false,
      diagnostics };
  }
  const specs: Spec[] = visible.map((column) => {
    let preferred = column.preferredWidth?.value ?? column.width.value;
    const min = column.minWidth?.value ?? Math.min(preferred, 5);
    if (min > preferred + EPS) {
      diagnostics.push({ code: "MIN_GT_PREFERRED", error: true,
        message: "Chiều rộng tối thiểu lớn hơn chiều rộng ưu tiên" });
      preferred = min;
    }
    return { column, min: column.fixed ? preferred : min, base: preferred };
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
    specs.forEach((s, i) => {
      if (!shrinkable(i) || capacity <= EPS) return;
      const cut = deficit * Math.max(0, width[i] - s.min) / capacity;
      width[i] = Math.max(s.min, Math.floor((width[i] - cut) * 100) / 100);
    });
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
      if (landscapeUsableMm >= minTotal - EPS
          && landscapeUsableMm > usable) {
        usable = landscapeUsableMm;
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
    const flex = specs.map((_, i) => i)
      .filter((i) => !specs[i].column.fixed
        && (specs[i].column.flexWeight ?? 0) > 0);
    const weightTotal = flex.reduce(
      (total, i) => total + (specs[i].column.flexWeight ?? 0), 0);
    if (flex.length > 0 && weightTotal > EPS) {
      const surplus = usable - sum(width);
      flex.forEach((i, f) => {
        if (f === flex.length - 1) {
          width[i] = usable - (sum(width) - width[i]);
        } else {
          const share = surplus * (specs[i].column.flexWeight ?? 0)
            / weightTotal;
          width[i] += Math.floor(share * 100) / 100;
        }
      });
    }
  }

  const leaves: ColumnLeaf[] = [];
  let x = 0;
  let currentPage = 0;
  specs.forEach((s, i) => {
    if (pageOf[i] !== currentPage) {
      currentPage = pageOf[i];
      x = 0;
    }
    const lines = headerLines(s.column.label, width[i]);
    leaves.push({
      key: s.column.key, column: s.column, xMm: x, widthMm: width[i],
      headerLines: s.column.allowWrap === false ? 1 : lines,
      headerWrap: s.column.allowWrap !== false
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

  const totalMm = policy === "SPLIT_HORIZONTAL"
    ? Math.max(0, ...pages.map((page) => page.reduce(
        (total, key) => total + (byKey.get(key)?.widthMm ?? 0), 0)))
    : sum(width);
  return {
    ok, leaves, spans, pages, totalMm, usableMm: usable,
    leftoverMm: Math.max(0, usable - totalMm), landscapeSuggested,
    diagnostics,
  };
}
