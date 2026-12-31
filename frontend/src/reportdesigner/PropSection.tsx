import {
  createContext, isValidElement, useContext, useEffect, useRef,
  useState, type ReactNode,
} from "react";
import {
  AlignLeftOutlined, AppstoreOutlined, BarChartOutlined,
  BarsOutlined, BgColorsOutlined, BorderBottomOutlined,
  BorderHorizontalOutlined, BorderOuterOutlined, BorderOutlined,
  ColumnWidthOutlined, ControlOutlined, DatabaseOutlined,
  ExpandOutlined, FileTextOutlined, FontSizeOutlined,
  FormatPainterOutlined, GroupOutlined, InteractionOutlined,
  LayoutOutlined, LockOutlined, PartitionOutlined,
  PrinterOutlined, SelectOutlined, SlidersOutlined,
  SortAscendingOutlined, TableOutlined, TagsOutlined,
  UnorderedListOutlined,
} from "@ant-design/icons";
import {
  propRowMatchesSearch, propRowVisibleInMode, propSearchMatches,
  propSection, sectionVisibleInMode, type PropMode,
  type PropSectionIcon, type PropTier,
} from "./propertiesRegistry";

/** Meaning icon per section group (see PropSectionIcon). The
 *  glyph names the group (lock = permissions, printer = print,
 *  axis chart = axis) so a folded panel scans without reading
 *  every title; it carries no action of its own. */
const SECTION_ICON: Record<PropSectionIcon,
  typeof LayoutOutlined> = {
  layout: LayoutOutlined,
  margins: BorderOuterOutlined,
  report: FileTextOutlined,
  "group-sort": SortAscendingOutlined,
  permissions: LockOutlined,
  advanced: SlidersOutlined,
  style: FormatPainterOutlined,
  band: BarsOutlined,
  print: PrinterOutlined,
  elements: AppstoreOutlined,
  content: AlignLeftOutlined,
  display: FontSizeOutlined,
  frame: BorderOutlined,
  legend: TagsOutlined,
  axis: BarChartOutlined,
  labels: BgColorsOutlined,
  data: DatabaseOutlined,
  "position-size": ExpandOutlined,
  structure: PartitionOutlined,
  rows: UnorderedListOutlined,
  interactive: InteractionOutlined,
  table: TableOutlined,
  column: ColumnWidthOutlined,
  "header-footer": BorderHorizontalOutlined,
  "column-detail": ControlOutlined,
  footer: BorderBottomOutlined,
  "column-groups": GroupOutlined,
  multi: SelectOutlined,
};

/**
 * One collapsible properties section (UX28-03/14). Tier and
 * default-open come from propertiesRegistry — never hard-code a
 * new always-open section in the panel; declare it there so the
 * control budget gate sees it.
 *
 * Search (UX28-08 + S1): rows render through PropRowGate, which
 * reads this section context (title accumulated over ancestor
 * sections, tier, mode, query) at render time. That ordering
 * matters: propRow() is invoked while the parent builds the
 * children JSX, before PropSection itself renders, so a row
 * cannot know its section title unless the decision is deferred
 * to a component inside the section. A section-title match
 * ("Quyền", "phan quyen") therefore lists the whole group, a
 * label/searchText match lists just that row, and custom rows
 * (segmented, margin grid, galleries, binding card) are still
 * scanned in the DOM effect below: a child whose text does not
 * match is hidden, a section with no matching child (and no
 * visible nested section) hides itself, and clearing the query
 * restores everything. Nested sections decide for themselves;
 * child effects run before the parent scan in the same commit.
 *
 * Basic = core + changed (S6): in Basic mode an advanced
 * section surfaces only when it holds a row whose value differs
 * from default (surfaceChanged), forced open, and only those
 * changed rows render (plus the section note, which carries
 * semantics such as the permissions warning). Unchanged
 * advanced rows and custom chrome stay hidden until Advanced.
 */
export type PropSectionContextValue = {
  /** Own title plus every ancestor section title, space-joined. */
  titleText: string;
  tier: PropTier;
  mode: PropMode;
  searching: boolean;
  query: string;
};

export const PropSectionContext =
  createContext<PropSectionContextValue | null>(null);

/** Deferred row decision (S1/S6): propRow/switchRow wrap their
 *  row in this gate; the section context decides search and
 *  Basic visibility when the row actually renders inside its
 *  section. Rows outside any section fall back to the
 *  searching/query props captured at the call site. */
export function PropRowGate({
  label, searchText, surfaceChanged = false, searching, query,
  children,
}: {
  label: string;
  searchText?: string;
  /** Value differs from default/inherited, so the row must
   *  surface in Basic even inside an advanced section. Distinct
   *  from the changed marker: seeded defaults (blank-table
   *  flexWeight=1, shrinkPriority=2, cell font = table font)
   *  carry a marker today but must not surface (S2 owns the
   *  marker/seed fix). */
  surfaceChanged?: boolean;
  searching?: boolean;
  query?: string;
  children: ReactNode;
}) {
  const ctx = useContext(PropSectionContext);
  const isSearching = ctx?.searching ?? !!searching;
  const effectiveQuery = ctx?.query ?? query ?? "";
  if (isSearching && !propRowMatchesSearch(
    label, searchText, ctx?.titleText, effectiveQuery)) {
    return null;
  }
  if (!propRowVisibleInMode(
    ctx?.tier, ctx?.mode ?? "advanced", isSearching,
    surfaceChanged)) {
    return null;
  }
  return <>{children}</>;
}

/** Does this children tree hold a row that must surface in
 *  Basic? Scans element props only (PropRowGate surfaceChanged,
 *  custom rows stamped data-ui-gate-prop-changed); conditional
 *  branches already evaluated to false/null by the parent, so a
 *  hidden-by-condition row cannot surface its section. */
function hasSurfaceChanged(node: ReactNode): boolean {
  if (Array.isArray(node)) return node.some(hasSurfaceChanged);
  if (!isValidElement(node)) return false;
  const props = node.props as Record<string, unknown>;
  if (props.surfaceChanged === true) return true;
  if (props["data-ui-gate-prop-changed"] !== undefined) return true;
  return hasSurfaceChanged(props.children as ReactNode);
}

export function PropSection({
  id, title, searching, query = "", sub, children, extra,
  open: controlledOpen, onOpenChange, mode = "advanced",
  searchText,
}: {
  id: string;
  title: ReactNode;
  searching?: boolean;
  query?: string;
  /** Nested table sub-section: smaller heading. */
  sub?: boolean;
  children: ReactNode;
  /** Right-aligned summary extra (e.g. section reset). */
  extra?: ReactNode;
  /** Accordion levels (table Bảng/Cột/Đầu·chân) are controlled. */
  open?: boolean;
  onOpenChange?: (open: boolean) => void;
  /** R6 Basic/Advanced toggle: advanced sections hide in Basic
   *  mode unless searching (search spans both modes) or holding
   *  a changed row (S6 surfaces it, changed rows only). */
  mode?: PropMode;
  /** Extra search names for the whole group (S1), on top of the
   *  visible title text. */
  searchText?: string;
}) {
  const def = propSection(id);
  const parentCtx = useContext(PropSectionContext);
  const [open, setOpen] = useState(def.defaultOpen);
  // Only Basic + advanced tier needs the changed scan; every
  // other combination is visible regardless of row values.
  const needsChangedScan = !searching && mode === "basic"
    && def.tier === "advanced";
  const hasChanged = needsChangedScan
    && hasSurfaceChanged(children);
  const basicChangedSurface = needsChangedScan && hasChanged;
  const shown = searching || basicChangedSurface
    ? true : controlledOpen ?? open;
  const modeHidden = !sectionVisibleInMode(
    def.tier, mode, !!searching, hasChanged);
  const ref = useRef<HTMLDetailsElement>(null);
  const titleText = [
    parentCtx?.titleText,
    typeof title === "string" ? title : "",
    searchText ?? "",
  ].filter(Boolean).join(" ");

  useEffect(() => {
    const root = ref.current;
    if (!root) return;
    const body = root.querySelector(
      ":scope > .rd-prop-fold-body") as HTMLElement | null;
    if (!body) return;
    if (!searching || !query.trim()) {
      root.hidden = false;
      body.querySelectorAll(":scope > .rd-search-hidden")
        .forEach((el) => el.classList.remove("rd-search-hidden"));
      // S6: a surfaced advanced section in Basic shows only its
      // changed rows (+ nested sections, which decide for
      // themselves, + the semantic note). Custom chrome that
      // does not go through PropRowGate is hidden here.
      for (const child of Array.from(body.children) as HTMLElement[]) {
        const keep = !basicChangedSurface
          || child.classList.contains("rd-prop-section")
          || child.classList.contains("rd-prop-note")
          || child.hasAttribute("data-ui-gate-prop-changed")
          || child.hasAttribute("data-ui-gate-prop-surface")
          || !!child.querySelector(
            "[data-ui-gate-prop-changed],"
            + "[data-ui-gate-prop-surface]");
        child.classList.toggle("rd-basic-hidden", !keep);
      }
      return;
    }
    body.querySelectorAll(":scope > .rd-basic-hidden")
      .forEach((el) => el.classList.remove("rd-basic-hidden"));
    const titleMatches = propSearchMatches(titleText, query);
    let any = false;
    for (const child of Array.from(body.children) as HTMLElement[]) {
      if (child.classList.contains("rd-prop-section")) {
        if (!child.hidden) any = true;
        continue;
      }
      const match = titleMatches
        || propSearchMatches(child.textContent ?? "", query);
      child.classList.toggle("rd-search-hidden", !match);
      if (match) any = true;
    }
    root.hidden = !any;
  });

  if (modeHidden) return null;
  return (
    <details
      ref={ref}
      className={`rd-prop-section rd-prop-fold${sub ? " rd-prop-sub" : ""}`}
      data-ui-gate-prop-section={id}
      data-prop-tier={def.tier}
      data-ui-gate-prop-section-changed={
        basicChangedSurface ? "" : undefined}
      open={shown}
      onToggle={(e) => {
        if (searching || basicChangedSurface) return;
        if (controlledOpen !== undefined) {
          onOpenChange?.(e.currentTarget.open);
        } else {
          setOpen(e.currentTarget.open);
        }
      }}>
      <summary
        className="rd-group-title rd-prop-summary"
        data-ui-gate-prop-section-heading="">
        <span className="rd-prop-summary-icon" aria-hidden
          data-section-icon={def.icon}>
          {(() => { const Icon = SECTION_ICON[def.icon];
            return <Icon />; })()}
        </span>
        <span className="rd-prop-summary-title">{title}</span>
        {extra}
      </summary>
      <div className="rd-prop-fold-body">
        <PropSectionContext.Provider value={{
          titleText, tier: def.tier, mode,
          searching: !!searching, query,
        }}>
          {children}
        </PropSectionContext.Provider>
      </div>
    </details>
  );
}
