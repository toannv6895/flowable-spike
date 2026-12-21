// Breadcrumb segments: only labelled levels are shown (style guide
// §5.3 — a single-item trail is redundant, empty segments never render).
export interface BreadcrumbSegment {
  key: string;
  label: string;
}

export function breadcrumbSegments(
  segments: BreadcrumbSegment[],
): BreadcrumbSegment[] {
  return segments
    .map((segment) => ({ ...segment, label: segment.label.trim() }))
    .filter((segment) => segment.label.length > 0);
}

/** Trail is worth showing only from two labelled levels up. */
export function showBreadcrumb(segments: BreadcrumbSegment[]): boolean {
  return breadcrumbSegments(segments).length >= 2;
}
