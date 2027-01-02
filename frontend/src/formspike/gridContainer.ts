import type { CSSProperties } from 'react';
import type { GridContainerConfig } from './schema';

// R123 container GridControl kiểu DockPanel UWP/MAUI: designer chọn
// dock fill/top/bottom/left/right hoặc chiều cao cố định / % của
// form-page. Pure helper để runtime Form (SubformGridEditor) và
// Page (GridControl) dùng chung một semantics, test được không DOM.
export function clampGridPercent(value: number | undefined, fallback: number): number {
  if (!Number.isFinite(value)) return fallback;
  return Math.min(100, Math.max(5, Math.round(value as number)));
}

export function gridContainerStyle(
  config: GridContainerConfig | undefined,
): CSSProperties {
  const dock = config?.dock ?? 'none';
  const heightMode = config?.heightMode
    ?? (dock === 'fill' || dock === 'left' || dock === 'right'
      ? 'percent' : 'auto');
  const heightPercent = clampGridPercent(config?.heightPercent, 100);
  const widthPercent = clampGridPercent(config?.widthPercent, 50);
  const style: CSSProperties = {
    display: 'flex', flexDirection: 'column', minWidth: 0, minHeight: 0,
    boxSizing: 'border-box',
  };
  if (heightMode === 'fixed' && config?.heightPx) {
    style.height = Math.max(120, Math.round(config.heightPx));
  } else if (heightMode === 'percent') {
    // % chiều cao form/page (viewport của trang/preview): cha
    // tab/drawer thường height auto nên % thuần sẽ co về min-height.
    style.height = `${heightPercent}dvh`;
  }
  if (config?.minHeightPx) style.minHeight = Math.max(0, config.minHeightPx);
  if (config?.maxHeightPx) style.maxHeight = Math.max(120, config.maxHeightPx);
  if (dock === 'fill') {
    style.flex = '1 1 auto';
    style.width = '100%';
    if (heightMode === 'auto') style.height = '100%';
  } else if (dock === 'top') {
    style.width = '100%';
    style.marginBottom = 'auto';
  } else if (dock === 'bottom') {
    style.width = '100%';
    style.marginTop = 'auto';
  } else if (dock === 'left') {
    style.width = config?.widthPx
      ? Math.max(160, Math.round(config.widthPx)) : `${widthPercent}%`;
    style.alignSelf = 'stretch';
    style.marginRight = 'auto';
  } else if (dock === 'right') {
    style.width = config?.widthPx
      ? Math.max(160, Math.round(config.widthPx)) : `${widthPercent}%`;
    style.alignSelf = 'stretch';
    style.marginLeft = 'auto';
  }
  return style;
}

/** Vùng cuộn bên trong container: chiếm phần còn lại khi container
 *  có chiều cao xác định, ngược lại giữ trần mặc định cũ. */
export function gridScrollStyle(
  config: GridContainerConfig | undefined,
): CSSProperties {
  const constrained = Boolean(config?.dock && config.dock !== 'none')
    || config?.heightMode === 'fixed' || config?.heightMode === 'percent';
  return constrained
    ? { overflow: 'auto', flex: '1 1 auto', minHeight: 0, scrollbarGutter: 'stable' }
    : { overflow: 'auto', maxHeight: 'min(560px, 72vh)', scrollbarGutter: 'stable' };
}
