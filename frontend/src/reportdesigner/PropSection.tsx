import {
  useEffect, useRef, useState, type ReactNode,
} from "react";

/** I4-05 disclosure ceiling: opening one advanced section
 *  closes every other advanced section (accordion), so the
 *  panel cannot phình to 14-17 controls by stacking folds.
 *  Basic/content and controlled table levels are exempt. */
export const PROP_SECTION_OPEN_EVENT = "rd-prop-section-open";
/** I6 S10: clicking a folded advanced summary in Basic asks
 *  the panel to switch to Advanced; the section opens itself. */
export const PROP_ADVANCED_REQUEST_EVENT =
  "rd-prop-advanced-request";
import { propSearchMatches, propSection, sectionVisibleInMode,
  type PropMode }
  from "./propertiesRegistry";

/**
 * One collapsible properties section (UX28-03/14). Tier and
 * default-open come from propertiesRegistry — never hard-code a
 * new always-open section in the panel; declare it there so the
 * control budget gate sees it.
 *
 * Search (UX28-08): propRow already drops non-matching rows, but
 * custom rows (segmented, margin grid, galleries, binding card)
 * do not go through propRow and used to leak through a nonsense
 * query on 5/6 selections. While searching, each section scans
 * its direct children once per render: a child whose text does
 * not match is hidden, a section with no matching child (and no
 * visible nested section) hides itself, and clearing the query
 * restores everything. A section-title match shows the whole
 * section. Nested sections decide for themselves; child effects
 * run before the parent scan in the same commit.
 */
export function PropSection({
  id, title, searching, query = "", sub, children, extra,
  open: controlledOpen, onOpenChange, mode = "advanced",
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
   *  mode unless searching (search spans both modes). */
  mode?: PropMode;
}) {
  const def = propSection(id);
  const [open, setOpen] = useState(def.defaultOpen);
  const shown = searching ? true : controlledOpen ?? open;
  const foldedBasic = !sectionVisibleInMode(
    def.tier, mode, !!searching);
  const ref = useRef<HTMLDetailsElement>(null);

  useEffect(() => {
    if (def.tier !== "advanced"
        || controlledOpen !== undefined) return;
    const onOtherOpen = (e: Event) => {
      if ((e as CustomEvent<string>).detail !== id) {
        setOpen(false);
      }
    };
    window.addEventListener(PROP_SECTION_OPEN_EVENT, onOtherOpen);
    return () => window.removeEventListener(
      PROP_SECTION_OPEN_EVENT, onOtherOpen);
  }, [def.tier, controlledOpen, id]);

  useEffect(() => {
    const root = ref.current;
    if (!root) return;
    const body = root.querySelector(
      ":scope > .rd-prop-fold-body") as HTMLElement | null;
    if (!body) return;
    if (!searching || !query.trim()) {
      root.hidden = false;
      root.classList.remove("rd-search-title-match");
      body.querySelectorAll(":scope > .rd-search-hidden")
        .forEach((el) => el.classList.remove("rd-search-hidden"));
      return;
    }
    const titleText = root.querySelector(
      ":scope > summary .rd-prop-summary-title")
      ?.textContent ?? "";
    const titleMatches = propSearchMatches(titleText, query);
    root.classList.toggle("rd-search-title-match", titleMatches);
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

  return (
    <details
      ref={ref}
      className={`rd-prop-section rd-prop-fold${sub ? " rd-prop-sub" : ""}${foldedBasic ? " rd-prop-folded-basic" : ""}`}
      data-ui-gate-prop-section={id}
      data-prop-tier={def.tier}
      open={foldedBasic ? false : shown}
      onToggle={(e) => {
        if (searching || foldedBasic) return;
        if (controlledOpen !== undefined) {
          // Programmatic close (accordion level switch) also
          // fires toggle; only a user toggle disagrees with
          // the controlled prop. Without this guard the
          // closing level overwrites the newly opened one
          // (COT click -> tableLevel none, I8 round2).
          if (e.currentTarget.open !== controlledOpen) {
            onOpenChange?.(e.currentTarget.open);
          }
        } else {
          setOpen(e.currentTarget.open);
          if (e.currentTarget.open
              && def.tier === "advanced") {
            window.dispatchEvent(new CustomEvent(
              PROP_SECTION_OPEN_EVENT, { detail: id }));
          }
        }
      }}>
      <summary
        className="rd-group-title rd-prop-summary"
        data-ui-gate-prop-section-heading=""
        onClick={(e) => {
          if (!foldedBasic) return;
          e.preventDefault();
          setOpen(true);
          window.dispatchEvent(new CustomEvent(
            PROP_SECTION_OPEN_EVENT, { detail: id }));
          window.dispatchEvent(new CustomEvent(
            PROP_ADVANCED_REQUEST_EVENT, { detail: id }));
        }}>
        <span className="rd-prop-summary-title">{title}</span>
        {extra}
      </summary>
      <div className="rd-prop-fold-body">
        {foldedBasic ? null : children}
      </div>
    </details>
  );
}
