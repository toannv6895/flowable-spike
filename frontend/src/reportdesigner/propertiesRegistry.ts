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

/** R6 properties model (Bold Basic + Active toggle): Basic mode
 *  shows only basic-tier sections, Advanced shows every section
 *  in the same stable order; search spans both modes. */
export type PropMode = "basic" | "advanced";

export function sectionVisibleInMode(
  tier: PropTier, mode: PropMode, searching: boolean,
  hasChanged = false,
): boolean {
  // S6: an advanced section holding a changed row surfaces in
  // Basic too (only its changed rows render there — see
  // propRowVisibleInMode), so a non-default value is never
  // invisible just because the panel is in Basic mode.
  return searching || mode === "advanced" || tier === "basic"
    || hasChanged;
}

/** S6 row rule inside a section: Basic shows basic-tier (core)
 *  rows plus changed rows from advanced sections; Advanced and
 *  search show every row the search matcher accepts. Rows
 *  outside any section (tier undefined) are core. */
export function propRowVisibleInMode(
  tier: PropTier | undefined, mode: PropMode,
  searching: boolean, changed: boolean,
): boolean {
  return searching || mode === "advanced" || tier !== "advanced"
    || changed;
}

/** Dependent property (Bold cha->con): a child row renders only
 *  while its parent switch/mode is on; turning the parent off
 *  hides (never deletes) the child value. */
export function dependentVisible(parentOn: boolean): boolean {
  return parentOn;
}

/** Section-header icon (chrome P2, icon constitution): one
 *  meaning icon per section group so the folded panel scans by
 *  shape as well as text. Never per-row, never decorative: the
 *  same meaning reuses the same icon (both "advanced" sections,
 *  both "style" sections) and every other section is distinct.
 *  PropSection renders it 14px, aria-hidden, before the title;
 *  the chevron stays right and the title stays the accessible
 *  name, so search title-match (S1) is untouched. */
export type PropSectionIcon =
  | "layout" | "margins" | "report" | "group-sort" | "permissions"
  | "advanced" | "style" | "band" | "print" | "elements"
  | "content" | "display" | "frame" | "legend" | "axis" | "labels"
  | "data" | "position-size" | "structure" | "rows" | "interactive"
  | "table" | "column" | "header-footer" | "column-detail"
  | "footer" | "column-groups" | "multi";

export type PropSectionDef = {
  id: string;
  icon: PropSectionIcon;
  tier: PropTier;
  /** Open without a click when the selection changes. */
  defaultOpen: boolean;
  contexts: PropContext[];
};

export const PROP_SECTIONS: PropSectionDef[] = [
  // Report (no selection): page first — paper/orientation/margins
  // are the frequent task (T5); grouping/permissions/bands fold.
  { id: "page", icon: "layout", tier: "basic", defaultOpen: true, contexts: ["report"] },
  { id: "page-margins", icon: "margins", tier: "basic", defaultOpen: true, contexts: ["report"] },
  { id: "report-info", icon: "report", tier: "advanced", defaultOpen: false, contexts: ["report"] },
  { id: "group-sort", icon: "group-sort", tier: "advanced", defaultOpen: false, contexts: ["report", "table"] },
  { id: "permissions", icon: "permissions", tier: "advanced", defaultOpen: false, contexts: ["report"] },
  { id: "report-advanced", icon: "advanced", tier: "advanced", defaultOpen: false, contexts: ["report"] },
  { id: "style-library", icon: "style", tier: "advanced", defaultOpen: false, contexts: ["report", "leaf"] },
  // Band: the internal good example, kept near one screen.
  { id: "band", icon: "band", tier: "basic", defaultOpen: true, contexts: ["band"] },
  { id: "band-print", icon: "print", tier: "advanced", defaultOpen: false, contexts: ["band"] },
  { id: "band-elements", icon: "elements", tier: "advanced", defaultOpen: false, contexts: ["band"] },
  // Element (leaf + table share the same section model).
  { id: "content", icon: "content", tier: "basic", defaultOpen: true, contexts: ["leaf", "table"] },
  { id: "display", icon: "display", tier: "advanced", defaultOpen: false, contexts: ["leaf"] },
  { id: "frame", icon: "frame", tier: "advanced", defaultOpen: false, contexts: ["leaf"] },
  { id: "chart-legend", icon: "legend", tier: "advanced", defaultOpen: false, contexts: ["leaf"] },
  { id: "chart-axis", icon: "axis", tier: "advanced", defaultOpen: false, contexts: ["leaf"] },
  { id: "chart-labels", icon: "labels", tier: "advanced", defaultOpen: false, contexts: ["leaf"] },
  { id: "data", icon: "data", tier: "advanced", defaultOpen: false, contexts: ["table"] },
  { id: "layout", icon: "position-size", tier: "advanced", defaultOpen: false, contexts: ["leaf", "table"] },
  { id: "advanced", icon: "advanced", tier: "advanced", defaultOpen: false, contexts: ["leaf", "table"] },
  // Table sub-sections inside Content.
  { id: "table-style", icon: "style", tier: "advanced", defaultOpen: false, contexts: ["table"] },
  { id: "table-structure", icon: "structure", tier: "basic", defaultOpen: false, contexts: ["table"] },
  { id: "table-rows", icon: "rows", tier: "advanced", defaultOpen: false, contexts: ["table"] },
  { id: "table-interactive", icon: "interactive", tier: "advanced", defaultOpen: false, contexts: ["table"] },
  // Table levels are sections in the same model (UX28-14):
  // Bảng/Cột/Đầu·chân accordion, one open at a time, instead of
  // the old segmented switch. Column picker and header rows sit
  // directly inside their level section (no second open fold).
  { id: "table-level-table", icon: "table", tier: "basic", defaultOpen: true, contexts: ["table"] },
  { id: "table-level-column", icon: "column", tier: "basic", defaultOpen: false, contexts: ["table"] },
  { id: "table-level-header-footer", icon: "header-footer", tier: "basic", defaultOpen: false, contexts: ["table"] },
  { id: "table-column-advanced", icon: "column-detail", tier: "advanced", defaultOpen: false, contexts: ["table"] },
  { id: "table-footer", icon: "footer", tier: "advanced", defaultOpen: false, contexts: ["table"] },
  { id: "table-groups", icon: "column-groups", tier: "advanced", defaultOpen: false, contexts: ["table"] },
  // Multi-select common actions.
  { id: "multi-actions", icon: "multi", tier: "basic", defaultOpen: true, contexts: ["multi"] },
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
  { key: "table.interactive", owner: "table-interactive" },
  { key: "element.printWhen", owner: "advanced" },
  { key: "image.sizing", owner: "content" },
  { key: "image.keepRatio", owner: "content" },
  { key: "image.alignInFrame", owner: "content" },
  { key: "image.altText", owner: "content" },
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

/** A25: bookmark switch only where the validator accepts one
 *  (six text types); TOC/PAGE_NUMBER/CHECKBOX/GAUGE/SPI keep the
 *  style picker but must not author a bookmark. Source of truth:
 *  reportLimits.BOOKMARK_TYPES. */
export { bookmarkApplies } from "./reportLimits";

export function displaySectionApplies(type: ElementType): boolean {
  // R6: chart/image have no live text block (UX28-05) — their
  // background/border live in the folded "Khung" (frame) section.
  return type !== "TABLE" && type !== "PAGE_BREAK"
    && type !== "CHART" && type !== "IMAGE";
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

export function propSearchMatches(
  label: string, query: string,
): boolean {
  const q = normalizePropSearch(query);
  if (!q) return true;
  // Khớp đầu từ từng token: "lề" (le) không còn khớp mọi nhãn
  // chứa "le" giữa từ; "kho giay" vẫn khớp "Khổ giấy".
  const words = normalizePropSearch(label).split(/[^a-z0-9]+/)
    .filter(Boolean);
  return q.split(/\s+/).every((token) =>
    words.some((word) => word.startsWith(token)));
}

/** S1: a row matches search by its own label, by any merged
 *  sub-property name (searchText, panel3 composite rows), or by
 *  the title of the section (or ancestor section) holding it —
 *  searching the group name ("Quyền" / "phan quyen") must list
 *  the group's rows even when no row label contains the word.
 *  One matcher for every row kind so behaviour cannot drift. */
export function propRowMatchesSearch(
  label: string, searchText: string | undefined,
  sectionTitle: string | undefined, query: string,
): boolean {
  return propSearchMatches(label, query)
    || (!!searchText && propSearchMatches(searchText, query))
    || (!!sectionTitle
      && propSearchMatches(sectionTitle, query));
}
