export interface ListOverlapItem {
  selector: string;
  top: number;
  bottom: number;
  visible: boolean;
  /** Nội dung thật cao hơn hộp hàng (bị ép/co) khi > clientHeight. */
  scrollHeight?: number;
  clientHeight?: number;
}

export interface ListOverlapFinding {
  rule: 'list-item-overlap' | 'list-item-content-overflow';
  selector: string;
  measured: string;
  expected: string;
}

/**
 * UI Gate deterministic rule: các hàng trong list cột không được
 * chồng chéo nhau và không bị flex ép thấp hơn nội dung (chữ tràn
 * sang hàng kế). Pure geometry để seeded chạy trong vitest.
 */
export function evaluateListOverlap(
  items: ListOverlapItem[],
  tolerancePx = 1,
): ListOverlapFinding[] {
  const findings: ListOverlapFinding[] = [];
  const usable = items
    .filter((i) => i.visible && i.bottom > i.top)
    .sort((a, b) => a.top - b.top);
  for (let idx = 1; idx < usable.length; idx += 1) {
    const prev = usable[idx - 1];
    const cur = usable[idx];
    const overlap = prev.bottom - cur.top;
    if (overlap > tolerancePx) {
      findings.push({
        rule: 'list-item-overlap',
        selector: cur.selector,
        measured: `hàng trước bottom=${Math.round(prev.bottom)} hàng này top=${Math.round(cur.top)} chồng ${Math.round(overlap)}px`,
        expected: `hàng list không chồng nhau quá ${tolerancePx}px`,
      });
    }
  }
  for (const item of usable) {
    if (item.scrollHeight != null && item.clientHeight != null
      && item.scrollHeight - item.clientHeight > tolerancePx) {
      findings.push({
        rule: 'list-item-content-overflow',
        selector: item.selector,
        measured: `scrollHeight=${Math.round(item.scrollHeight)} clientHeight=${Math.round(item.clientHeight)} tràn ${Math.round(item.scrollHeight - item.clientHeight)}px`,
        expected: 'chiều cao hàng chứa trọn nội dung, không bị flex ép co',
      });
    }
  }
  return findings;
}

export const LIST_OVERLAP_SELECTORS = [
  '.inspect-list',
  '.hub-list',
  '.audit-list',
  '.reports-items',
  '.sla-instance-list',
  '.db-instance-list',
] as const;
