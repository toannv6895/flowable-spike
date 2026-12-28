import { useState, type ReactNode } from "react";
import { propSection } from "./propertiesRegistry";

/**
 * One collapsible properties section (UX28-03/14). Tier and
 * default-open come from propertiesRegistry — never hard-code a
 * new always-open section in the panel; declare it there so the
 * control budget gate sees it. While searching, sections force
 * open so a matching field is never hidden inside a fold
 * (UX28-08). Native details/summary keeps keyboard + screen
 * reader behaviour without extra state plumbing.
 */
export function PropSection({
  id, title, searching, sub, children, extra,
}: {
  id: string;
  title: ReactNode;
  searching?: boolean;
  /** Nested table sub-section: smaller heading. */
  sub?: boolean;
  children: ReactNode;
  /** Right-aligned summary extra (e.g. section reset). */
  extra?: ReactNode;
}) {
  const def = propSection(id);
  const [open, setOpen] = useState(def.defaultOpen);
  const shown = searching ? true : open;
  return (
    <details
      className={`rd-prop-section rd-prop-fold${sub ? " rd-prop-sub" : ""}`}
      data-ui-gate-prop-section={id}
      data-prop-tier={def.tier}
      open={shown}
      onToggle={(e) => {
        if (!searching) setOpen(e.currentTarget.open);
      }}>
      <summary
        className="rd-group-title rd-prop-summary"
        data-ui-gate-prop-section-heading="">
        <span className="rd-prop-summary-title">{title}</span>
        {extra}
      </summary>
      <div className="rd-prop-fold-body">{children}</div>
    </details>
  );
}
