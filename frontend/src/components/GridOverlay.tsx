/** Lưới nét đứt 12 cột phủ canvas editor để canh column/row.
 *  pointer-events: none toàn bộ nên không cản click/kéo-thả;
 *  highlight = dải cột đích khi kéo/resize (start 0-based, span số cột). */
export interface GridHighlight {
  start: number;
  span: number;
  label?: string;
}

export function GridOverlay({ highlight, labels = true }: {
  highlight?: GridHighlight | null;
  labels?: boolean;
}) {
  return (
    <div className="builder-grid-overlay" aria-hidden>
      {Array.from({ length: 12 }, (_, column) => (
        <div key={column}
          className={'builder-grid-column'
            + (highlight && column >= highlight.start
              && column < highlight.start + highlight.span
              ? ' highlighted' : '')}>
          {labels && <span className="builder-grid-label">{column + 1}</span>}
        </div>
      ))}
      {highlight?.label && (
        <span className="builder-grid-highlight-label"
          style={{
            left: `${(highlight.start / 12) * 100}%`,
            width: `${(highlight.span / 12) * 100}%`,
          }}>
          {highlight.label}
        </span>
      )}
    </div>
  );
}
