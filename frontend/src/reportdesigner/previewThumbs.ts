/** S11 preview thumbnail virtualization (QA1 P0-4): a
 *  367-page report rendered 367 pdf canvases. Only a window
 *  around the scroll position / current page mounts; spacer
 *  heights keep the scrollbar truthful. */

export const THUMB_HEIGHT = 156;
export const THUMB_OVERSCAN = 6;

export type ThumbWindow = {
  start: number; // 1-based first rendered page
  end: number; // 1-based last rendered page, inclusive
  topSpacer: number;
  bottomSpacer: number;
};

export function thumbWindow(
  numPages: number, page: number,
  scrollTop: number, viewportHeight: number,
): ThumbWindow {
  if (numPages <= 0) {
    return { start: 1, end: 0, topSpacer: 0, bottomSpacer: 0 };
  }
  const visible = Math.max(1,
    Math.ceil(Math.max(viewportHeight, THUMB_HEIGHT)
      / THUMB_HEIGHT));
  const size = Math.min(numPages, visible + THUMB_OVERSCAN * 2);
  const byScroll = Math.floor(Math.max(0, scrollTop)
    / THUMB_HEIGHT) + 1 - THUMB_OVERSCAN;
  // The current page is always mounted (active thumb), even
  // after a search jump far from the scroll position.
  let start = Math.min(byScroll, page - THUMB_OVERSCAN);
  start = Math.max(1, Math.min(start, numPages - size + 1));
  if (page < start || page > start + size - 1) {
    start = Math.max(1,
      Math.min(page - THUMB_OVERSCAN, numPages - size + 1));
  }
  const end = start + size - 1;
  return {
    start, end,
    topSpacer: (start - 1) * THUMB_HEIGHT,
    bottomSpacer: (numPages - end) * THUMB_HEIGHT,
  };
}
