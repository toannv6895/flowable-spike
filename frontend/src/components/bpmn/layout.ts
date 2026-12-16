// Auto-layout BPMN thuần logic (test không cần canvas): đệ quy theo
// container — pool chứa lane xếp chồng dọc, lane xếp node theo rank
// sequence flow (rank toàn cục để node khác lane vẫn thẳng cột),
// subprocess lồng nhau tự giãn ôm con, artifact (data/annotation/
// group/conversation) xếp shelf riêng dưới flow tránh chồng, boundary
// bám đáy host. Trả box tuyệt đối; diagram.ts áp lên canvas.
import {
  BPMN_CONVERSATION_TYPES, BPMN_DATA_TYPES, BpmnGraph, BpmnNode,
  isBoundary, isContainer, isSubProcess, nodeSize,
} from './model';

export interface BpmnLayoutBox {
  x: number; y: number; w: number; h: number;
}

const PAD = 36;
const HEADER = 44;
const COL_GAP = 70;
const ROW_GAP = 44;
const LABEL_BAND = 30;
const SHELF_GAP = 36;

function isArtifact(node: BpmnNode): boolean {
  return BPMN_DATA_TYPES.includes(node.type)
    || BPMN_CONVERSATION_TYPES.includes(node.type)
    || node.type === 'textAnnotation' || node.type === 'group';
}

export function layoutBpmnGraph(
  graph: BpmnGraph,
): Record<string, BpmnLayoutBox> {
  const byId = new Map(graph.nodes.map((n) => [n.id, n]));
  const childrenOf = (parentId?: string) => graph.nodes.filter((n) => {
    if (isBoundary(n.type)) return false;
    const parent = n.props.parentId ? byId.get(n.props.parentId) : undefined;
    const effective = parent && isContainer(parent.type) && parent.id !== n.id
      ? parent.id : undefined;
    return effective === parentId;
  });

  // Rank toàn cục theo sequence flow; boundary mượn rank của host để
  // node sau boundary nằm cột sau host. Message/association không rank.
  const rank = new Map(graph.nodes.map((n) => [n.id, 0]));
  const rankEdges: [string, string][] = [];
  for (const edge of graph.edges) {
    if (edge.kind) continue;
    const source = byId.get(edge.source);
    if (!source || !byId.has(edge.target)) continue;
    if (isBoundary(source.type)) {
      if (source.props.hostId && byId.has(source.props.hostId)) {
        rankEdges.push([source.props.hostId, edge.target]);
      }
    } else if (!isBoundary(byId.get(edge.target)?.type ?? 'endEvent')) {
      rankEdges.push([edge.source, edge.target]);
    }
  }
  for (let pass = 0; pass < graph.nodes.length; pass += 1) {
    let changed = false;
    for (const [source, target] of rankEdges) {
      const next = (rank.get(source) || 0) + 1;
      if (next > (rank.get(target) || 0) && next <= graph.nodes.length) {
        rank.set(target, next);
        changed = true;
      }
    }
    if (!changed) break;
  }
  const connected = new Set<string>();
  for (const [source, target] of rankEdges) {
    connected.add(source);
    connected.add(target);
  }

  // Bề rộng cột theo rank toàn cục: lane khác nhau vẫn thẳng cột khi
  // align (pool/lane), subprocess/root normalize rank trong nhóm.
  const globalColW = new Map<number, number>();
  for (const node of graph.nodes) {
    if (isBoundary(node.type) || isArtifact(node)
      || node.type === 'pool' || node.type === 'lane') continue;
    const r = rank.get(node.id) || 0;
    globalColW.set(r, Math.max(globalColW.get(r) || 0, nodeSize(node).w));
  }
  const globalColX = (r: number): number => {
    let x = 0;
    for (const [other, w] of [...globalColW.entries()].sort((a, b) => a[0] - b[0])) {
      if (other >= r) break;
      x += w + COL_GAP;
    }
    return x;
  };

  const boxes: Record<string, BpmnLayoutBox> = {};

  /** Shelf trái->phải, xuống hàng khi vượt maxW; trả kích thước chiếm. */
  const layoutShelf = (
    nodes: BpmnNode[], originX: number, originY: number, maxW: number,
  ): { w: number; h: number } => {
    let x = originX;
    let y = originY;
    let rowH = 0;
    let width = 0;
    for (const node of [...nodes].sort((a, b) => a.x - b.x || a.y - b.y)) {
      const size = nodeSize(node);
      if (x > originX && x + size.w > originX + maxW) {
        width = Math.max(width, x - SHELF_GAP - originX);
        x = originX;
        y += rowH + ROW_GAP;
        rowH = 0;
      }
      const placed = layoutNode(node, x, y);
      x += placed.w + SHELF_GAP;
      rowH = Math.max(rowH, placed.h);
    }
    width = Math.max(width, x - SHELF_GAP - originX);
    return { w: Math.max(0, width), h: nodes.length ? y + rowH - originY : 0 };
  };

  /** Xếp flow node theo cột rank; node chưa nối + artifact shelf dưới. */
  const layoutFlow = (
    siblings: BpmnNode[], originX: number, originY: number,
    alignRanks = false,
  ): { w: number; h: number } => {
    const flow = siblings.filter((n) => !isArtifact(n));
    const artifacts = siblings.filter(isArtifact);
    const main = flow.filter((n) => connected.has(n.id) || flow.length === 1);
    const loose = flow.filter((n) => !main.includes(n));
    let width = 0;
    let height = 0;
    if (main.length) {
      const min = Math.min(...main.map((n) => rank.get(n.id) || 0));
      const columns = new Map<number, BpmnNode[]>();
      for (const node of main) {
        const column = alignRanks
          ? (rank.get(node.id) || 0)
          : (rank.get(node.id) || 0) - min;
        columns.set(column, [...(columns.get(column) || []), node]);
      }
      let x = originX;
      for (const column of [...columns.keys()].sort((a, b) => a - b)) {
        if (alignRanks) x = originX + globalColX(column);
        const nodes = (columns.get(column) || [])
          .sort((a, b) => a.y - b.y || a.label.localeCompare(b.label));
        // Bề rộng cột theo box thật sau layout (subprocess giãn ôm con
        // có thể rộng hơn size mặc định); node nhỏ căn giữa trục 130.
        let colW = 0;
        let y = originY;
        for (const node of nodes) {
          const offset = isContainer(node.type)
            ? 0 : Math.max(0, (130 - nodeSize(node).w) / 2);
          const size = layoutNode(node, x + offset, y);
          colW = Math.max(colW, offset + size.w);
          y += size.h + ROW_GAP;
        }
        height = Math.max(height, y - ROW_GAP - originY);
        width = Math.max(width, x + colW - originX);
        x += colW + COL_GAP;
      }
    }
    const shelfMaxW = Math.max(width, 760);
    if (loose.length) {
      const y = originY + (height ? height + ROW_GAP : 0);
      const shelf = layoutShelf(loose, originX, y, shelfMaxW);
      width = Math.max(width, shelf.w);
      height = y - originY + shelf.h;
    }
    if (artifacts.length) {
      const y = originY + (height ? height + ROW_GAP : 0);
      const shelf = layoutShelf(artifacts, originX, y, shelfMaxW);
      width = Math.max(width, shelf.w);
      height = y - originY + shelf.h;
    }
    return { w: width, h: height };
  };

  /**
   * Xếp một nhóm anh em: pool chồng dọc trên cùng, lane chồng dọc
   * (cùng bề rộng lane rộng nhất), còn lại flow theo rank.
   */
  const layoutGroup = (
    siblings: BpmnNode[], originX: number, originY: number,
    alignRanks = false,
  ): { w: number; h: number } => {
    if (siblings.length === 0) return { w: 0, h: 0 };
    const pools = siblings.filter((n) => n.type === 'pool');
    const lanes = siblings.filter((n) => n.type === 'lane');
    const rest = siblings.filter(
      (n) => n.type !== 'pool' && n.type !== 'lane');
    let y = originY;
    let width = 0;
    for (const pool of pools.sort((a, b) => a.y - b.y)) {
      const size = layoutNode(pool, originX, y);
      width = Math.max(width, size.w);
      y += size.h + ROW_GAP;
    }
    if (lanes.length) {
      // Đo trước bề rộng nội dung từng lane bằng layout tạm ở (0,0)
      // không khả thi (box tuyệt đối) nên layout thật rồi giãn lane
      // hẹp theo lane rộng nhất — node con giữ nguyên vị trí.
      const laneBoxes: BpmnLayoutBox[] = [];
      for (const lane of lanes.sort((a, b) => a.y - b.y)) {
        const size = layoutNode(lane, originX, y);
        laneBoxes.push(boxes[lane.id]);
        width = Math.max(width, size.w);
        y += size.h;
      }
      for (const box of laneBoxes) box.w = width;
    }
    if (rest.length) {
      const flowY = y + (pools.length || lanes.length ? ROW_GAP : 0);
      const flow = layoutFlow(rest, originX, flowY, alignRanks);
      width = Math.max(width, flow.w);
      y = flowY + flow.h;
    } else if (pools.length) {
      y -= ROW_GAP;
    }
    return { w: width, h: Math.max(0, y - originY) };
  };

  const layoutNode = (
    node: BpmnNode, x: number, y: number,
  ): { w: number; h: number } => {
    if (node.type === 'pool') {
      const children = childrenOf(node.id);
      const inner = layoutGroup(children, x + LABEL_BAND, y, true);
      const w = Math.max(320, LABEL_BAND + inner.w);
      const h = Math.max(140, inner.h);
      boxes[node.id] = { x, y, w, h };
      return { w, h };
    }
    if (node.type === 'lane') {
      const children = childrenOf(node.id);
      const hasSubLanes = children.some((n) => n.type === 'lane');
      const inner = hasSubLanes
        ? layoutGroup(children, x + LABEL_BAND, y, true)
        : layoutGroup(children, x + LABEL_BAND + PAD, y + PAD, true);
      const w = hasSubLanes
        ? Math.max(320, LABEL_BAND + inner.w)
        : Math.max(320, LABEL_BAND + PAD * 2 + inner.w);
      const h = hasSubLanes
        ? Math.max(120, inner.h)
        : Math.max(120, inner.h + PAD * 2);
      boxes[node.id] = { x, y, w, h };
      return { w, h };
    }
    if (isSubProcess(node.type) || node.type === 'subChoreography'
      || node.type === 'subConversation') {
      const children = childrenOf(node.id);
      const inner = layoutGroup(children, x + PAD, y + HEADER);
      if (node.props.expanded === false) {
        const w = node.w ?? 170;
        const h = node.h ?? 90;
        boxes[node.id] = { x, y, w, h };
        return { w, h };
      }
      const w = Math.max(240, inner.w + PAD * 2);
      const h = Math.max(160, inner.h + HEADER + PAD);
      boxes[node.id] = { x, y, w, h };
      return { w, h };
    }
    const size = nodeSize(node);
    boxes[node.id] = { x, y, w: size.w, h: size.h };
    return size;
  };

  layoutGroup(childrenOf(undefined), 80, 80);

  // Boundary bám đáy host, nhiều boundary rải đều theo bề ngang host.
  const boundaries = graph.nodes.filter((n) => isBoundary(n.type));
  const byHost = new Map<string, BpmnNode[]>();
  for (const node of boundaries) {
    const hostId = node.props.hostId && boxes[node.props.hostId]
      ? node.props.hostId : '';
    byHost.set(hostId, [...(byHost.get(hostId) || []), node]);
  }
  for (const [hostId, nodes] of byHost) {
    if (!hostId) continue;
    const host = boxes[hostId];
    nodes.sort((a, b) => a.x - b.x).forEach((node, index) => {
      const size = nodeSize(node);
      const centerX = host.x + (host.w * (index + 1)) / (nodes.length + 1);
      boxes[node.id] = {
        x: centerX - size.w / 2, y: host.y + host.h - size.h / 2,
        w: size.w, h: size.h,
      };
    });
  }

  // Node sót (parent vòng/lạ, boundary mất host) xếp hàng dưới cùng.
  const missing = graph.nodes.filter((n) => !boxes[n.id]);
  if (missing.length) {
    const maxBottom = Math.max(
      80, ...Object.values(boxes).map((b) => b.y + b.h));
    layoutShelf(missing, 80, maxBottom + ROW_GAP, 1200);
  }
  return boxes;
}
