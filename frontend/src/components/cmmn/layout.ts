// Auto-layout CMMN thuần logic: xếp theo rank entry-sentry trong từng
// container (stage/fragment lồng nhau đệ quy), container tự giãn ôm
// con, discretionary hàng riêng dưới, caseFileItem (artifact) shelf
// cuối tránh chồng plan item. Trả vị trí tuyệt đối + kích thước
// container; diagram.ts áp lên canvas qua modeling.
import {
  CmmnGraph, CmmnNode, isContainer, nodeSize,
} from './model';

export interface CmmnLayoutBox {
  x: number; y: number; w: number; h: number;
}

const PAD = 36;
const HEADER = 44;
const COL_GAP = 70;
const ROW_GAP = 44;

export function layoutCmmnGraph(
  graph: CmmnGraph,
): Record<string, CmmnLayoutBox> {
  const byId = new Map(graph.nodes.map((n) => [n.id, n]));
  const childrenOf = (parentId?: string) => graph.nodes.filter((n) => {
    const parent = n.props.parentId ? byId.get(n.props.parentId) : undefined;
    const effective = parent && isContainer(parent.type) ? parent.id : undefined;
    return effective === parentId;
  });

  // Rank toàn cục theo entry sentry (exit không xếp hạng): milestone
  // ngoài stage nhận rank sau task trong stage nên nằm sau stage.
  const globalRank = new Map(graph.nodes.map((n) => [n.id, 0]));
  for (let pass = 0; pass < graph.nodes.length; pass += 1) {
    let changed = false;
    for (const edge of graph.edges) {
      if (edge.kind !== 'entry' || !globalRank.has(edge.source)
        || !globalRank.has(edge.target)) continue;
      const next = (globalRank.get(edge.source) || 0) + 1;
      if (next > (globalRank.get(edge.target) || 0)
        && next <= graph.nodes.length) {
        globalRank.set(edge.target, next);
        changed = true;
      }
    }
    if (!changed) break;
  }
  const ranks = (siblings: CmmnNode[]): Map<string, number> => {
    const min = Math.min(...siblings.map((n) => globalRank.get(n.id) || 0));
    return new Map(siblings.map((n) => [
      n.id, (globalRank.get(n.id) || 0) - min,
    ]));
  };

  const boxes: Record<string, CmmnLayoutBox> = {};

  // Xếp một nhóm tại (originX, originY); trả kích thước chiếm chỗ.
  const layoutGroup = (
    siblings: CmmnNode[], originX: number, originY: number,
  ): { w: number; h: number } => {
    if (siblings.length === 0) return { w: 0, h: 0 };
    const rank = ranks(siblings);
    const artifacts = siblings.filter((n) => n.type === 'caseFileItem');
    const main = siblings.filter(
      (n) => !n.props.discretionary && n.type !== 'caseFileItem');
    const discretionary = siblings.filter(
      (n) => n.props.discretionary && n.type !== 'caseFileItem');
    const columns = new Map<number, CmmnNode[]>();
    for (const node of main) {
      // Node chưa nối (stage/manual/event độc lập) ở cột rank của nó,
      // xếp chồng dọc — không đẩy container ra cột cuối.
      const column = rank.get(node.id) || 0;
      columns.set(column, [...(columns.get(column) || []), node]);
    }
    let x = originX;
    let maxH = 0;
    for (const column of [...columns.keys()].sort((a, b) => a - b)) {
      const nodes = (columns.get(column) || [])
        .sort((a, b) => a.y - b.y || a.label.localeCompare(b.label));
      let y = originY;
      let colW = 0;
      for (const node of nodes) {
        const size = layoutNode(node, x, y);
        colW = Math.max(colW, size.w);
        y += size.h + ROW_GAP;
      }
      maxH = Math.max(maxH, y - ROW_GAP - originY);
      x += colW + COL_GAP;
    }
    let width = Math.max(0, x - COL_GAP - originX);
    let height = maxH;
    if (discretionary.length) {
      // Hàng discretionary dưới cùng, trái sang phải.
      let dx = originX;
      let rowH = 0;
      const dy = originY + (height ? height + ROW_GAP : 0);
      for (const node of discretionary.sort((a, b) => a.x - b.x)) {
        const size = layoutNode(node, dx, dy);
        dx += size.w + COL_GAP / 2;
        rowH = Math.max(rowH, size.h);
      }
      width = Math.max(width, dx - COL_GAP / 2 - originX);
      height = (dy - originY) + rowH;
    }
    if (artifacts.length) {
      // Shelf artifact dưới cùng, xuống hàng khi vượt bề rộng nhóm.
      const maxW = Math.max(width, 760);
      let ax = originX;
      let ay = originY + (height ? height + ROW_GAP : 0);
      let rowH = 0;
      for (const node of artifacts.sort((a, b) => a.x - b.x)) {
        const size = nodeSize(node);
        if (ax > originX && ax + size.w > originX + maxW) {
          ax = originX;
          ay += rowH + ROW_GAP;
          rowH = 0;
        }
        const placed = layoutNode(node, ax, ay);
        ax += placed.w + COL_GAP / 2;
        rowH = Math.max(rowH, placed.h);
      }
      width = Math.max(width, ax - COL_GAP / 2 - originX);
      height = (ay - originY) + rowH;
    }
    return { w: width, h: height };
  };

  const layoutNode = (
    node: CmmnNode, x: number, y: number,
  ): { w: number; h: number } => {
    if (!isContainer(node.type)) {
      const size = nodeSize(node);
      boxes[node.id] = { x, y, w: size.w, h: size.h };
      return size;
    }
    const children = childrenOf(node.id);
    const inner = layoutGroup(children, x + PAD, y + HEADER);
    const w = Math.max(nodeSize(node).w, inner.w + PAD * 2);
    const h = Math.max(nodeSize(node).h, inner.h + HEADER + PAD);
    boxes[node.id] = { x, y, w, h };
    return { w, h };
  };

  layoutGroup(childrenOf(undefined), 80, 80);
  // Node sót (parent vòng/lạ) xếp hàng dưới nội dung thật.
  const missing = graph.nodes.filter((n) => !boxes[n.id]);
  const maxBottom = Math.max(
    80, ...Object.values(boxes).map((b) => b.y + b.h));
  missing.forEach((node, index) => {
    const size = nodeSize(node);
    boxes[node.id] = {
      x: 80 + index * (size.w + COL_GAP),
      y: maxBottom + ROW_GAP, w: size.w, h: size.h,
    };
  });
  return boxes;
}

/**
 * Hộp container giãn (chỉ lớn thêm, không co) để ôm trọn con trực tiếp,
 * đệ quy container lồng nhau. Node thêm từ Lifecycle xếp dọc vượt chiều
 * cao stage cố định; Diagram dùng hộp này để node không nằm nửa ngoài
 * biên stage, kể cả model đã lưu với stage quá nhỏ.
 */
export function fitContainerBoxes(
  graph: CmmnGraph,
): Record<string, CmmnLayoutBox> {
  const byId = new Map(graph.nodes.map((n) => [n.id, n]));
  const boxes: Record<string, CmmnLayoutBox> = {};
  const boxOf = (node: CmmnNode, seen: Set<string>): CmmnLayoutBox => {
    if (boxes[node.id]) return boxes[node.id];
    const size = nodeSize(node);
    const box: CmmnLayoutBox = { x: node.x, y: node.y, w: size.w, h: size.h };
    boxes[node.id] = box;
    if (isContainer(node.type) && !seen.has(node.id)) {
      seen.add(node.id);
      for (const child of graph.nodes.filter(
        (n) => n.props.parentId === node.id)) {
        const childBox = boxOf(child, seen);
        box.x = Math.min(box.x, childBox.x - PAD);
        box.y = Math.min(box.y, childBox.y - HEADER);
        box.w = Math.max(box.w, childBox.x + childBox.w - box.x + PAD);
        box.h = Math.max(box.h, childBox.y + childBox.h - box.y + PAD);
      }
      seen.delete(node.id);
    }
    return box;
  };
  for (const node of graph.nodes) boxOf(node, new Set());
  void byId;
  return boxes;
}
