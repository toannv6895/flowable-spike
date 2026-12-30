import type { ElementType } from "./reportTypes";

/**
 * Properties panel registry (UX28-03/14): one collapsible-section
 * model for every selection context. This module is the single
 * place that declares which sections exist, their Basic/Advanced
 * tier, whether they open by default, and the default-visible
 * control budget the panel must stay inside. The seeded tests in
 * propertiesRegistry.test.ts fail with the fix spelled out when a
 * new section/field breaks the budget, duplicates an owner, or
 * attaches the style/bookmark tail to an element it does not
 * belong to (UX28-04/06).
 */

export type PropContext =
  | "report" | "band" | "table" | "leaf" | "multi";

export type PropTier = "basic" | "advanced";

/** R6 Basic/Advanced toggle + I6 S10: in Basic mode an
 *  advanced section body is not shown, but its folded summary
 *  stays visible (disclosure + panel fill, summaries are not
 *  counted controls); clicking it switches to Advanced and
 *  opens that section. Search spans both modes. */
export type PropMode = "basic" | "advanced";

export function sectionVisibleInMode(
  tier: PropTier, mode: PropMode, searching: boolean,
): boolean {
  return searching || mode === "advanced" || tier === "basic";
}

/** Dependent property (Bold cha->con): a child row renders only
 *  while its parent switch/mode is on; turning the parent off
 *  hides (never deletes) the child value. */
export function dependentVisible(parentOn: boolean): boolean {
  return parentOn;
}

export type PropSectionDef = {
  id: string;
  tier: PropTier;
  /** Open without a click when the selection changes. */
  defaultOpen: boolean;
  contexts: PropContext[];
};

export const PROP_SECTIONS: PropSectionDef[] = [
  // Report (no selection): page first — paper/orientation/margins
  // are the frequent task (T5); grouping/permissions/bands fold.
  { id: "page", tier: "basic", defaultOpen: true, contexts: ["report"] },
  { id: "page-margins", tier: "advanced", defaultOpen: false, contexts: ["report"] },
  { id: "report-info", tier: "advanced", defaultOpen: false, contexts: ["report"] },
  { id: "group-sort", tier: "advanced", defaultOpen: false, contexts: ["report", "table"] },
  { id: "permissions", tier: "advanced", defaultOpen: false, contexts: ["report"] },
  { id: "report-advanced", tier: "advanced", defaultOpen: false, contexts: ["report"] },
  { id: "style-library", tier: "advanced", defaultOpen: false, contexts: ["report", "leaf"] },
  // Band: the internal good example, kept near one screen.
  { id: "band", tier: "basic", defaultOpen: true, contexts: ["band"] },
  { id: "band-print", tier: "advanced", defaultOpen: false, contexts: ["band"] },
  { id: "band-elements", tier: "advanced", defaultOpen: false, contexts: ["band"] },
  // Element (leaf + table share the same section model).
  { id: "content", tier: "basic", defaultOpen: true, contexts: ["leaf", "table"] },
  { id: "display", tier: "advanced", defaultOpen: false, contexts: ["leaf"] },
  { id: "frame", tier: "advanced", defaultOpen: false, contexts: ["leaf"] },
  { id: "chart-legend", tier: "advanced", defaultOpen: false, contexts: ["leaf"] },
  { id: "chart-axis", tier: "advanced", defaultOpen: false, contexts: ["leaf"] },
  { id: "chart-labels", tier: "advanced", defaultOpen: false, contexts: ["leaf"] },
  { id: "data", tier: "advanced", defaultOpen: false, contexts: ["table"] },
  { id: "layout", tier: "advanced", defaultOpen: false, contexts: ["leaf", "table"] },
  { id: "advanced", tier: "advanced", defaultOpen: false, contexts: ["leaf", "table"] },
  // Table sub-sections inside Content.
  { id: "table-style", tier: "advanced", defaultOpen: false, contexts: ["table"] },
  { id: "table-structure", tier: "basic", defaultOpen: false, contexts: ["table"] },
  { id: "table-rows", tier: "advanced", defaultOpen: false, contexts: ["table"] },
  // Table levels are sections in the same model (UX28-14):
  // Bảng/Cột/Đầu·chân accordion, one open at a time, instead of
  // the old segmented switch. Column picker and header rows sit
  // directly inside their level section (no second open fold).
  { id: "table-level-table", tier: "basic", defaultOpen: true, contexts: ["table"] },
  { id: "table-level-column", tier: "basic", defaultOpen: false, contexts: ["table"] },
  { id: "table-level-header-footer", tier: "basic", defaultOpen: false, contexts: ["table"] },
  { id: "table-column-advanced", tier: "basic", defaultOpen: false, contexts: ["table"] },
  { id: "table-footer", tier: "advanced", defaultOpen: false, contexts: ["table"] },
  { id: "table-groups", tier: "basic", defaultOpen: false, contexts: ["table"] },
  // Multi-select common actions.
  { id: "multi-actions", tier: "basic", defaultOpen: true, contexts: ["multi"] },
];

export function propSection(id: string): PropSectionDef {
  const found = PROP_SECTIONS.find((s) => s.id === id);
  if (!found) {
    throw new Error(
      `Unknown properties section "${id}". Fix: declare it in `
      + "PROP_SECTIONS (propertiesRegistry.ts) with tier, "
      + "defaultOpen and contexts before rendering it.");
  }
  return found;
}

/**
 * Default-visible control budget per context (goal contract:
 * reference median +20% — report 8.4, text 9.6; table/column use
 * the one-open-section budget ~10 from COMPARE). A section that
 * opens by default must keep the visible field count inside this;
 * move rare fields into an Advanced (folded) section instead of
 * raising the budget.
 */
export const PROP_CONTROL_BUDGET: Record<PropContext, number> = {
  report: 8,
  band: 8,
  table: 8,
  leaf: 8,
  multi: 8,
};

/**
 * Architect thước panelControls (chốt vòng 2, I6 mục 5):
 * đếm mọi control THẤY mặc định (rect-visible, opacity > 0)
 * trong panel Thuộc tính ở Basic, GỒM ô tìm kiếm + toggle
 * Cơ bản/Nâng cao (mỗi cái tính 1). LOẠI khỏi thước, ghi rõ:
 * (a) affordance ⋯ opacity-0 (chỉ hiện hover/focus/bound),
 * (b) nút khung của panel: Thao tác phần tử + Phím tắt,
 * (c) summary tiêu đề section (disclosure, không phải field).
 * Cổng = trung vị 4 mẫu +20% (I1/I3). Mọi báo cáo QA vòng sau
 * đo theo thước này; thước R4 cũ (cộng a+b) chỉ để đối chiếu.
 */
export const PANEL_CONTROL_GATE = {
  report: 8.4, text: 11.4, table: 7.8, chart: 7.8, image: 7.8,
} as const;
export const PANEL_CONTROL_MEASURE =
  "visible-default incl search+toggle; excl opacity-0 "
  + "affordance, frame buttons (element actions/shortcuts), "
  + "section summaries";

/** Toolbar visible-button budget per selection (UX28-02). */
export const TOOLBAR_BUTTON_BUDGET = 12;

/**
 * One owner per property (UX28-06). `owner` is the section id that
 * edits the property; a second editing surface for the same key
 * must be removed or made read-only with a shortcut, and this
 * table updated in the same change.
 */
export const PROPERTY_OWNERS: { key: string; owner: string }[] = [
  { key: "table.fontFamily", owner: "table-style" },
  { key: "table.cellPadding", owner: "table-style" },
  { key: "column.cellPaddingOverride", owner: "table-level-column" },
  { key: "column.verticalAlign", owner: "table-level-column" },
  { key: "column.wrapModeOverride", owner: "table-level-column" },
  { key: "report.groupSort", owner: "group-sort" },
  { key: "element.fontFamily", owner: "display" },
  { key: "element.underline", owner: "display" },
  { key: "element.strikethrough", owner: "display" },
  { key: "element.lineSpacing", owner: "display" },
  { key: "element.styleKey", owner: "style-library" },
  { key: "element.bookmark", owner: "style-library" },
  { key: "report.permissions", owner: "permissions" },
  { key: "table.columnsAndGroups", owner: "table-level-table" },
  { key: "table.addTotal", owner: "table-level-table" },
  { key: "element.printWhen", owner: "advanced" },
  { key: "image.sizing", owner: "content" },
  { key: "image.alignInFrame", owner: "frame" },
  { key: "image.altText", owner: "advanced" },
];

/** Elements whose printed output is text: font/align/underline
 *  properties are live for these (UX28-05 code oracle: chart title
 *  font is hard-coded in the compiler, image/barcode render as
 *  pictures — a font block there edits nothing that prints). */
export const TEXT_BEARING_TYPES: ElementType[] = [
  "TEXT", "RICH_TEXT", "FIELD", "SIGNATURE", "HYPERLINK",
  "DATE_TIME", "PAGE_NUMBER", "CHECKBOX", "GAUGE", "SPI", "TOC",
];

/** Style library + bookmark tail applies only to text-bearing
 *  elements (and hyperlink anchors); never to table/data/image/
 *  chart selections (UX28-04). */
export function styleBookmarkApplies(type: ElementType): boolean {
  return TEXT_BEARING_TYPES.includes(type);
}

export function displaySectionApplies(type: ElementType): boolean {
  // R6: chart/image have no live text block (UX28-05) — their
  // background/border live in the folded "Khung" (frame) section.
  // K-01/02/05 round10: container/shape/line own background +
  // border in Basic content, so Display would duplicate them.
  return type !== "TABLE" && type !== "PAGE_BREAK"
    && type !== "CHART" && type !== "IMAGE"
    && type !== "CONTAINER" && type !== "SHAPE"
    && type !== "LINE";
}

export function frameSectionApplies(type: ElementType): boolean {
  return type === "CHART" || type === "IMAGE";
}

/** System fields shipped with every record type: fold them under
 *  a "system fields" group and show a business label, never the
 *  raw key (UX28-07). Keys are the record-system field names. */
export const SYSTEM_FIELD_KEYS = new Set([
  "id", "businessKey", "rowVersion", "lineNo", "createdBy",
  "updatedBy", "createdAt", "updatedAt", "status", "externalId",
]);

export function isSystemField(key: string): boolean {
  return SYSTEM_FIELD_KEYS.has(key);
}

/** Diacritic-insensitive property search (UX28-08): one matcher
 *  for every element, so search behaviour cannot drift per panel. */
export function normalizePropSearch(text: string): string {
  return text.toLowerCase().normalize("NFD")
    .replace(/[\u0300-\u036f]/g, "").replace(/\u0111/g, "d").trim();
}

/** Search synonyms (minor vòng8): users type the everyday word
 *  ("Chú thích", "Nền", "background", "legend") while labels use
 *  the product term ("Chú giải", "Màu nền"). One map here so
 *  panel search and section matching cannot drift. */
const PROP_SEARCH_SYNONYMS: Record<string, string[]> = {
  "chu thich": ["chu giai"],
  "ghi chu": ["chu giai"],
  legend: ["chu giai", "legend"],
  nen: ["mau nen"],
  background: ["mau nen", "background"],
};

export function propSearchMatches(
  label: string, query: string,
): boolean {
  const q = normalizePropSearch(query);
  if (!q) return true;
  const hay = normalizePropSearch(label);
  if (hay.includes(q)) return true;
  return (PROP_SEARCH_SYNONYMS[q] ?? [])
    .some((synonym) => hay.includes(synonym));
}

/** F3-07 search highlight: split a label into hit/plain
 *  segments for the query, diacritic-insensitive (query "kho"
 *  highlights "Kho" with diacritics, "mau" highlights "Mau").
 *  Synonym-only matches return one plain segment: the row is
 *  shown by the synonym, there is no literal text to mark. */
export function propSearchHighlight(
  label: string, query: string,
): { text: string; hit: boolean }[] {
  const q = normalizePropSearch(query);
  if (!q) return [{ text: label, hit: false }];
  // Normalized label plus, per normalized char, the original
  // index it came from (NFD strips combining marks).
  let hay = "";
  const origin: number[] = [];
  [...label].forEach((ch, i) => {
    const norm = normalizePropSearch(ch);
    for (const c of norm) { hay += c; origin.push(i); }
  });
  const hits = new Set<number>();
  for (const token of q.split(/\s+/).filter(Boolean)) {
    let at = hay.indexOf(token);
    while (at >= 0) {
      for (let k = at; k < at + token.length; k++) {
        hits.add(origin[k]);
      }
      at = hay.indexOf(token, at + 1);
    }
  }
  if (!hits.size) return [{ text: label, hit: false }];
  const segments: { text: string; hit: boolean }[] = [];
  [...label].forEach((ch, i) => {
    const hit = hits.has(i);
    const last = segments[segments.length - 1];
    if (last && last.hit === hit) last.text += ch;
    else segments.push({ text: ch, hit });
  });
  return segments;
}
