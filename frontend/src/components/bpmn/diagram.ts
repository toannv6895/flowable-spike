// diagram-js canvas cho BPMN editor: renderer + rules + context pad tự vẽ
// (diagram-js MIT, không watermark; không dùng bpmn-js). Adapt từ spike
// canvas-spike/diagram-js/src/diagram.js, palette chuyển sang React để
// nhóm icon Events/Tasks/Gateways theo ui-ux-notes.
/* eslint-disable @typescript-eslint/no-explicit-any */
import { getLocale, t as tr } from '../../i18n';
import Diagram from 'diagram-js';
import ModelingModule from 'diagram-js/lib/features/modeling/index.js';
import MoveModule from 'diagram-js/lib/features/move/index.js';
import ConnectModule from 'diagram-js/lib/features/connect/index.js';
import ContextPadModule from 'diagram-js/lib/features/context-pad/index.js';
import AttachSupportModule from 'diagram-js/lib/features/attach-support/index.js';
import ResizeModule from 'diagram-js/lib/features/resize/index.js';
import LassoToolModule from 'diagram-js/lib/features/lasso-tool/index.js';
import BendpointsModule from 'diagram-js/lib/features/bendpoints/index.js';
import SnappingModule from 'diagram-js/lib/features/snapping/index.js';
import GridSnappingModule from 'diagram-js/lib/features/grid-snapping/index.js';
import OverlaysModule from 'diagram-js/lib/features/overlays/index.js';
import ZoomScrollModule from 'diagram-js/lib/navigation/zoomscroll/index.js';
import MoveCanvasModule from 'diagram-js/lib/navigation/movecanvas/index.js';
import BaseRenderer from 'diagram-js/lib/draw/BaseRenderer.js';
import RuleProvider from 'diagram-js/lib/features/rules/RuleProvider.js';
import {
  append as svgAppend, attr as svgAttr, create as svgCreate,
} from 'tiny-svg';
import {
  BPMN_CHOREOGRAPHY_TYPES, BPMN_CONVERSATION_TYPES, BPMN_DATA_TYPES,
  BPMN_END_TYPES, BPMN_NODE_TYPES, BPMN_START_TYPES, BpmnEdge, BpmnGraph,
  BpmnNode, BpmnNodeProps, BpmnNodeType, choreographyParticipants,
  isBoundary, isContainer, isFlowContainer, nextBpmnId, nodeSize,
} from './model';
import { layoutBpmnGraph } from './layout';
import {
  CanvasIconKind, SceneSnapshot, buildSceneSnapshot, contextPadIconSvg,
  drawCanvasIcon,
} from '../canvasIcons';

/** Activity gắn được boundary event. */
const BOUNDARY_HOST_TYPES: BpmnNodeType[] = [
  'userTask', 'serviceTask', 'scriptTask', 'dmnTask', 'callActivity',
  'sendTask', 'receiveTask', 'manualTask', 'task', 'businessRuleTask',
  'auditTask',
  'subProcess', 'adHocSubProcess',
];

const STROKE = '#333', FILL = '#fff';

function text(
  parent: SVGElement, value: string, x: number, y: number,
  size = 12, anchor = 'middle',
): SVGElement {
  const el = svgCreate('text');
  // tiny-svg treats text-anchor as a CSS property and drops it, so the
  // attribute must be set directly or every label anchors at its start
  // edge and overflows the node box to the right (score9 DC finding).
  el.setAttribute('text-anchor', anchor);
  svgAttr(el, {
    x, y, 'font-size': size,
    'font-family': 'sans-serif', fill: STROKE,
    // White halo: labels stay readable where a boundary icon or a
    // flow passes behind the text instead of being struck through.
    style: 'paint-order:stroke;stroke:#fff;stroke-width:3px;'
      + 'stroke-linejoin:round',
  });
  el.textContent = value || '';
  svgAppend(parent, el);
  return el;
}

/**
 * Wrap nhãn node theo bề rộng tối đa (ước lượng ký tự ~0.55×font):
 * nhãn dài xuống dòng trong node, quá maxLines thì ellipsis dòng
 * cuối — không tràn một dòng che gateway/canvas (runtime-1, sổ tay
 * §5.5). Nhãn đầy đủ nằm ở <title> (tooltip) của wrappedText.
 */
export function wrapLabelLines(
  value: string, maxWidth: number, size = 12, maxLines = 3,
): string[] {
  const maxChars = Math.max(4, Math.floor(maxWidth / (size * 0.62)));
  const words = String(value || '').trim().split(/\s+/).filter(Boolean);
  if (!words.length) return [];
  const lines: string[] = [];
  let line = '';
  for (const word of words) {
    const chunks = word.length > maxChars
      ? word.match(new RegExp(`.{1,${maxChars}}`, 'g')) ?? [word]
      : [word];
    for (const chunk of chunks) {
      if (!line) line = chunk;
      else if (line.length + 1 + chunk.length <= maxChars) {
        line += ` ${chunk}`;
      } else {
        lines.push(line);
        line = chunk;
      }
    }
  }
  if (line) lines.push(line);
  if (lines.length <= maxLines) return lines;
  const kept = lines.slice(0, maxLines);
  kept[maxLines - 1] = `${kept[maxLines - 1].slice(0, maxChars - 1)}…`;
  return kept;
}

function wrappedText(
  parent: SVGElement, value: string, cx: number, cy: number,
  maxWidth: number, size = 12, maxLines = 3, centerY = true,
): void {
  const lines = wrapLabelLines(value, maxWidth, size, maxLines);
  const lineHeight = size + 2;
  const startY = centerY
    ? cy - ((lines.length - 1) * lineHeight) / 2
    : cy;
  lines.forEach((line, i) => {
    const el = text(parent, line, cx, startY + i * lineHeight, size);
    if (lines.join(' ') !== String(value || '').trim()) {
      const title = svgCreate('title');
      title.textContent = value;
      svgAppend(el, title);
    }
  });
}

/** UI Gate mobile 2026-12-24: fit-to-view phải thấy trọn sơ đồ
 * (finding: node cuối ngoài khung ở 390px). Sàn tuyệt đối 0,2 chỉ
 * chặn graph cực rộng thu thành vệt; graph thường (bounds ~820px,
 * canvas 320px -> scale ~0,37) fit trọn, nhãn nhỏ là chế độ tổng
 * quan, phóng to để đọc. Ngưỡng nhãn đọc được giữ riêng cho class
 * scene-labels-small. */
export const BPMN_FIT_MIN_SCALE = 0.2;
/** Nhãn canvas 12px: dưới 0,75 nhãn <9px (tổng quan, chưa đọc). */
export const BPMN_LABEL_READABLE_SCALE = 0.75;
/** Sàn zoom nút +/- thấp hơn scale fit mobile để zoom-out không
 * nhảy ngược vào trong; vẫn chặn thu về nhãn 2-3px. */
export const BPMN_MIN_ZOOM = 0.2;
export const BPMN_LABEL_FONT = 12;

/**
 * Hộp nhãn task: chừa gutter trái 30px cho icon loại task (icon
 * 7..25px góc trên-trái) — nhãn căn giữa toàn node trước đây bị
 * icon đè dòng đầu (baseline round2). Marker đáy giữ hàng riêng:
 * nhãn dịch lên, tối đa 2 dòng.
 */
export function taskLabelBox(w: number, h: number, hasBottomMarker: boolean): {
  cx: number; cy: number; maxWidth: number; maxLines: number;
  iconRight: number; textLeft: number;
} {
  // UI9C: nhãn dùng gần trọn bề rộng node (pad 10px mỗi bên) thay
  // gutter icon 30px — icon loại task chỉ chiếm góc trên-trái
  // (y 7..25), khối nhãn căn giữa dọc nên dòng đầu của nhãn 4 dòng
  // nằm dưới icon khi node cao >= 84 (nodeSize giãn theo nhãn).
  // Node thấp giữ 3 dòng, marker đáy giữ 2 dòng + dịch lên.
  const maxWidth = Math.max(40, w - 24);
  const maxLines = hasBottomMarker ? 2 : (h >= 100 ? 5 : h >= 84 ? 4 : 3);
  return {
    cx: w / 2,
    cy: h / 2 + (hasBottomMarker ? -6 : 4),
    maxWidth,
    maxLines,
    iconRight: 25,
    textLeft: w / 2 - maxWidth / 2,
  };
}

/** Viewbox fit-to-view có sàn scale; thuần logic để test. */
export function computeFitView(input: {
  width: number; height: number;
  minX: number; minY: number; maxX: number; maxY: number;
  /** Sàn scale riêng (fit ban đầu desktop giữ nhãn đọc được). */
  minScale?: number;
}): {
  scale: number; clipped: boolean;
  x: number; y: number; width: number; height: number;
} {
  const pad = 24;
  const boundsW = Math.max(1, input.maxX - input.minX);
  const boundsH = Math.max(1, input.maxY - input.minY);
  const fitScale = Math.min(
    (input.width - pad * 2) / boundsW,
    (input.height - pad * 2) / boundsH,
    1.15,
  );
  const scale = Math.max(fitScale, input.minScale ?? BPMN_FIT_MIN_SCALE);
  const viewWidth = input.width / scale;
  const viewHeight = input.height / scale;
  const padCanvas = pad / scale;
  // Trục nào vừa thì căn giữa; trục bị cắt neo đầu graph (trái/trên)
  // để node đầu tiên luôn thấy, không căn giữa giấu cả hai đầu.
  const x = viewWidth >= boundsW + padCanvas * 2
    ? (input.minX + input.maxX) / 2 - viewWidth / 2
    : input.minX - padCanvas;
  const y = viewHeight >= boundsH + padCanvas * 2
    ? (input.minY + input.maxY) / 2 - viewHeight / 2
    : input.minY - padCanvas;
  return {
    scale, clipped: scale > fitScale + 1e-9,
    x, y, width: viewWidth, height: viewHeight,
  };
}

/**
 * Vị trí context pad: mặc định trên node (đáy pad cách đỉnh node
 * 8px, mép phải pad cách mép phải node 4px) — không đè node như
 * transform -36px cũ khi pad wrap 2 hàng. Thiếu chỗ phía trên thì
 * xuống dưới node (+ phần nhãn dưới node nếu có); kẹp trong canvas.
 * anchor = left/top diagram-js đặt (mép phải node +8, đỉnh node).
 */
export function contextPadPlacement(input: {
  anchorLeft: number; anchorTop: number;
  padWidth: number; padHeight: number;
  nodeHeightPx: number; labelBelowPx?: number;
  containerWidth: number; containerHeight: number;
}): { left: number; top: number; transform: string; below: boolean } {
  const margin = 4;
  let left = input.anchorLeft - input.padWidth - margin;
  left = Math.min(
    Math.max(left, margin),
    Math.max(margin, input.containerWidth - input.padWidth - margin),
  );
  const aboveTop = input.anchorTop - input.padHeight - 8;
  const belowTop = input.anchorTop + input.nodeHeightPx
    + (input.labelBelowPx ?? 0) + 8;
  const below = aboveTop < margin
    && belowTop + input.padHeight <= input.containerHeight - margin;
  let top = below ? belowTop : aboveTop;
  top = Math.min(
    Math.max(top, margin),
    Math.max(margin, input.containerHeight - input.padHeight - margin),
  );
  return {
    left, top, below,
    transform: `translate(${Math.round(left - input.anchorLeft)}px, `
      + `${Math.round(top - input.anchorTop)}px)`,
  };
}

/**
 * Nhãn context pad theo locale: VI dùng thuật ngữ đã chốt
 * (Việc / Cổng rẽ nhánh, như palette) thay vì Task/Gateway trong
 * key bpmn.contextTask/contextGateway; EN giữ nguyên. Title VI
 * ghép từ nhãn vì key addSequential* còn lẫn tiếng Anh.
 */
export function bpmnContextPadLabels(): {
  task: string; gateway: string; taskTitle: string; gatewayTitle: string;
} {
  if (getLocale() === 'vi') {
    return {
      task: tr('common.task'),
      gateway: tr('bpmn.paletteGateways'),
      taskTitle: `Thêm ${tr('common.task').toLowerCase()} nối tiếp`,
      gatewayTitle: `Thêm ${tr('bpmn.paletteGateways').toLowerCase()} nối tiếp`,
    };
  }
  return {
    task: tr('common.task'),
    gateway: tr('bpmn.contextGateway'),
    taskTitle: tr('bpmn.addSequentialUserTask'),
    gatewayTitle: tr('bpmn.addSequentialGateway'),
  };
}

function shapeEl(
  parent: SVGElement, tag: string, attrs: Record<string, string | number>,
): SVGElement {
  const el = svgCreate(tag);
  svgAttr(el, { fill: FILL, stroke: STROKE, 'stroke-width': 1.5, ...attrs });
  svgAppend(parent, el);
  return el;
}

/** Marker collection BPMN: ba vạch dọc ở đáy data element. */
function collectionMarker(g: SVGElement, w: number, h: number): void {
  for (const dx of [-7, 0, 7]) {
    shapeEl(g, 'path', {
      d: `M ${w / 2 + dx} ${h - 16} L ${w / 2 + dx} ${h - 4}`,
      fill: 'none', 'stroke-width': 2,
    });
  }
}

class Renderer extends BaseRenderer {
  constructor(eventBus: any) {
    super(eventBus, 1500);
  }

  canRender(el: any): boolean {
    return !!el.type;
  }

  drawShape(parent: SVGElement, el: any): SVGElement {
    const { width: w, height: h, name: label, props = {} } = el;
    const g = svgCreate('g');
    svgAppend(parent, g);
    switch (el.type as BpmnNodeType) {
      case 'startEvent':
      case 'messageStart':
      case 'timerStart':
      case 'intermediateMessage':
      case 'intermediateTimer':
      case 'endEvent':
      case 'errorEnd':
      case 'terminateEnd':
      case 'compensateEnd':
      case 'boundaryTimer':
      case 'boundaryError':
      case 'boundaryMessage':
      case 'boundaryCompensation':
      case 'signalStart':
      case 'signalCatch':
      case 'signalThrow':
      case 'boundarySignal':
      case 'escalationStart':
      case 'boundaryEscalation':
      case 'escalationThrow':
      case 'conditionalStart':
      case 'conditionalCatch':
      case 'boundaryConditional':
      case 'linkCatch':
      case 'linkThrow':
      case 'boundaryCancel':
      case 'cancelEnd':
      case 'multipleStart':
      case 'multipleCatch':
      case 'parallelMultipleCatch':
      case 'multipleBoundary': {
        const nonInterrupting = isBoundary(el.type)
          && (props.cancelActivity === false
            || el.type === 'boundaryCompensation');
        shapeEl(g, 'circle', {
          cx: w / 2, cy: h / 2, r: w / 2 - 1,
          'stroke-width': BPMN_END_TYPES.includes(el.type) ? 4 : 1.5,
          'stroke-dasharray': nonInterrupting ? '4 2' : 'none',
        });
        // Catch/boundary: vòng tròn đôi; throw/start: vòng đơn.
        if (isBoundary(el.type)
          || ['intermediateMessage', 'intermediateTimer', 'signalCatch',
            'conditionalCatch', 'linkCatch', 'multipleCatch',
            'parallelMultipleCatch'].includes(el.type)) {
          shapeEl(g, 'circle', {
            cx: w / 2, cy: h / 2, r: w / 2 - 5, fill: 'none',
            'stroke-dasharray': nonInterrupting ? '4 2' : 'none',
          });
        }
        if (['signalStart', 'signalCatch', 'signalThrow', 'boundarySignal']
          .includes(el.type)) {
          shapeEl(g, 'path', {
            d: `M ${w / 2} ${h / 2 - 9} L ${w / 2 + 9} ${h / 2 + 7}`
              + ` L ${w / 2 - 9} ${h / 2 + 7} Z`,
            fill: el.type === 'signalThrow' ? STROKE : 'none',
          });
        }
        if (['escalationStart', 'boundaryEscalation', 'escalationThrow']
          .includes(el.type)) {
          shapeEl(g, 'path', {
            d: `M ${w / 2} ${h / 2 - 10} L ${w / 2 + 7} ${h / 2 + 2}`
              + ` L ${w / 2 + 3} ${h / 2 + 2} L ${w / 2 + 3} ${h / 2 + 10}`
              + ` L ${w / 2 - 3} ${h / 2 + 10} L ${w / 2 - 3} ${h / 2 + 2}`
              + ` L ${w / 2 - 7} ${h / 2 + 2} Z`,
            fill: el.type === 'escalationThrow' ? STROKE : 'none',
          });
        }
        if (['conditionalStart', 'conditionalCatch', 'boundaryConditional']
          .includes(el.type)) {
          shapeEl(g, 'rect', {
            x: w / 2 - 7, y: h / 2 - 9, width: 14, height: 18, fill: 'none',
          });
          shapeEl(g, 'path', {
            d: `M ${w / 2 - 4} ${h / 2 - 4} L ${w / 2 + 4} ${h / 2 - 4}`
              + ` M ${w / 2 - 4} ${h / 2} L ${w / 2 + 4} ${h / 2}`
              + ` M ${w / 2 - 4} ${h / 2 + 4} L ${w / 2 + 4} ${h / 2 + 4}`,
            fill: 'none',
          });
        }
        if (el.type === 'linkCatch' || el.type === 'linkThrow') {
          shapeEl(g, 'path', {
            d: `M ${w / 2 - 10} ${h / 2 - 4} L ${w / 2 + 2} ${h / 2 - 4}`
              + ` L ${w / 2 + 2} ${h / 2 - 9} L ${w / 2 + 11} ${h / 2}`
              + ` L ${w / 2 + 2} ${h / 2 + 9} L ${w / 2 + 2} ${h / 2 + 4}`
              + ` L ${w / 2 - 10} ${h / 2 + 4} Z`,
            fill: el.type === 'linkThrow' ? STROKE : 'none',
          });
        }
        if (el.type === 'boundaryTimer' || el.type === 'timerStart' || el.type === 'intermediateTimer') {
          if (el.type === 'timerStart') {
            shapeEl(g, 'circle', { cx: w / 2, cy: h / 2, r: w / 2 - 7, fill: 'none' });
          }
          shapeEl(g, 'path', {
            d: `M ${w / 2} ${h / 2 - 8} L ${w / 2} ${h / 2} L ${w / 2 + 6} ${h / 2 + 3}`,
            fill: 'none',
          });
        }
        if (el.type === 'messageStart' || el.type === 'intermediateMessage'
          || el.type === 'boundaryMessage') {
          shapeEl(g, 'rect', {
            x: w / 2 - 9, y: h / 2 - 6, width: 18, height: 12, fill: 'none',
          });
          shapeEl(g, 'path', {
            d: `M ${w / 2 - 9} ${h / 2 - 6} L ${w / 2} ${h / 2 + 2} L ${w / 2 + 9} ${h / 2 - 6}`,
            fill: 'none',
          });
        }
        if (el.type === 'boundaryError' || el.type === 'errorEnd') {
          shapeEl(g, 'path', {
            d: `M ${w / 2 + 3} ${h / 2 - 9} L ${w / 2 - 5} ${h / 2 + 1}`
              + ` L ${w / 2 + 1} ${h / 2 + 1} L ${w / 2 - 3} ${h / 2 + 9}`
              + ` L ${w / 2 + 6} ${h / 2 - 2} L ${w / 2} ${h / 2 - 2} Z`,
            fill: STROKE,
          });
        }
        if (el.type === 'terminateEnd') {
          shapeEl(g, 'circle', { cx: w / 2, cy: h / 2, r: 8, fill: STROKE });
        }
        if (el.type === 'boundaryCancel' || el.type === 'cancelEnd') {
          shapeEl(g, 'path', {
            d: `M ${w / 2 - 7} ${h / 2 - 7} L ${w / 2 + 7} ${h / 2 + 7}`
              + ` M ${w / 2 + 7} ${h / 2 - 7} L ${w / 2 - 7} ${h / 2 + 7}`,
            fill: 'none', 'stroke-width': 2.5,
          });
        }
        if (['multipleStart', 'multipleCatch', 'parallelMultipleCatch',
          'multipleBoundary'].includes(el.type)) {
          // Ngũ giác multiple; parallel multiple thêm dấu + ở giữa.
          const points = Array.from({ length: 5 }, (_, i) => {
            const angle = -Math.PI / 2 + (i * 2 * Math.PI) / 5;
            return `${w / 2 + 9 * Math.cos(angle)},${h / 2 + 9 * Math.sin(angle)}`;
          }).join(' ');
          shapeEl(g, 'polygon', { points, fill: 'none' });
          if (el.type === 'parallelMultipleCatch') {
            shapeEl(g, 'path', {
              d: `M ${w / 2} ${h / 2 - 4} L ${w / 2} ${h / 2 + 4}`
                + ` M ${w / 2 - 4} ${h / 2} L ${w / 2 + 4} ${h / 2}`,
              fill: 'none', 'stroke-width': 2,
            });
          }
        }
        if (el.type === 'compensateEnd' || el.type === 'boundaryCompensation') {
          shapeEl(g, 'path', {
            d: `M ${w/2-2} ${h/2-8} L ${w/2-12} ${h/2} L ${w/2-2} ${h/2+8} Z M ${w/2+10} ${h/2-8} L ${w/2} ${h/2} L ${w/2+10} ${h/2+8} Z`,
            fill: STROKE,
          });
        }
        wrappedText(g, label, w / 2, h + 14, 168, BPMN_LABEL_FONT, 3, false);
        break;
      }
      case 'dataObject': {
        shapeEl(g, 'path', {
          d: `M 2 2 L ${w-14} 2 L ${w-2} 14 L ${w-2} ${h-2} L 2 ${h-2} Z`,
        });
        shapeEl(g, 'path', { d: `M ${w-14} 2 L ${w-14} 14 L ${w-2} 14`, fill: 'none' });
        wrappedText(g, label, w / 2, h + 14, 168, BPMN_LABEL_FONT, 3, false);
        if (props.dataState) text(g, `[${props.dataState}]`, w / 2, props.isCollection ? h - 26 : h - 20, 10);
        if (props.isCollection) collectionMarker(g, w, h);
        break;
      }
      case 'textAnnotation': {
        shapeEl(g, 'path', {
          d: `M 14 2 L 2 2 L 2 ${h-2} L 14 ${h-2}`, fill: 'none',
        });
        const lines = String(props.annotationText || label).split('\n').slice(0, 3);
        lines.forEach((line: string, i: number) => text(g, line, 20, 20 + i * 15, 11, 'start'));
        break;
      }
      case 'dataStore': {
        // Hình trụ kho dữ liệu.
        shapeEl(g, 'path', {
          d: `M 2 10 L 2 ${h - 10} A ${w / 2 - 2} 9 0 0 0 ${w - 2} ${h - 10}`
            + ` L ${w - 2} 10`,
          fill: FILL,
        });
        shapeEl(g, 'ellipse', { cx: w / 2, cy: 10, rx: w / 2 - 2, ry: 9 });
        shapeEl(g, 'path', {
          d: `M 2 22 A ${w / 2 - 2} 9 0 0 0 ${w - 2} 22`, fill: 'none',
        });
        wrappedText(g, label, w / 2, h + 14, 168, BPMN_LABEL_FONT, 3, false);
        if (props.dataState) text(g, `[${props.dataState}]`, w / 2, h - 24, 10);
        if (props.isCollection) collectionMarker(g, w, h);
        break;
      }
      case 'dataInput':
      case 'dataOutput': {
        shapeEl(g, 'path', {
          d: `M 2 2 L ${w - 14} 2 L ${w - 2} 14 L ${w - 2} ${h - 2} L 2 ${h - 2} Z`,
        });
        shapeEl(g, 'path', { d: `M ${w - 14} 2 L ${w - 14} 14 L ${w - 2} 14`, fill: 'none' });
        // Mũi tên rỗng: input hướng vào (phải), output hướng ra (trái)... 
        // theo BPMN: data input mũi tên trắng chỉ vào, output đen chỉ ra.
        const arrow = el.type === 'dataInput'
          ? `M 10 ${h / 2 - 7} L 24 ${h / 2 - 7} L 24 ${h / 2 - 13}`
            + ` L 38 ${h / 2} L 24 ${h / 2 + 13} L 24 ${h / 2 + 7}`
            + ` L 10 ${h / 2 + 7} Z`
          : `M ${w - 10} ${h / 2 - 7} L ${w - 24} ${h / 2 - 7}`
            + ` L ${w - 24} ${h / 2 - 13} L ${w - 38} ${h / 2}`
            + ` L ${w - 24} ${h / 2 + 13} L ${w - 24} ${h / 2 + 7}`
            + ` L ${w - 10} ${h / 2 + 7} Z`;
        shapeEl(g, 'path', {
          d: arrow, fill: el.type === 'dataOutput' ? STROKE : FILL,
        });
        wrappedText(g, label, w / 2, h + 14, 168, BPMN_LABEL_FONT, 3, false);
        if (props.dataState) text(g, `[${props.dataState}]`, w / 2, props.isCollection ? h - 26 : h - 20, 10);
        if (props.isCollection) collectionMarker(g, w, h);
        break;
      }
      case 'group': {
        shapeEl(g, 'rect', {
          x: 0, y: 0, width: w, height: h, rx: 14, fill: 'none',
          'stroke-dasharray': '8 5 2 5',
        });
        wrappedText(g, label, w / 2, h + 14, 168, BPMN_LABEL_FONT, 3, false);
        break;
      }
      case 'choreographyTask':
      case 'callChoreography':
      case 'subChoreography': {
        shapeEl(g, 'rect', {
          x: 0, y: 0, width: w, height: h, rx: 10,
          fill: el.type === 'subChoreography' ? '#fdf6ec' : FILL,
          'stroke-width': el.type === 'callChoreography' ? 3.5 : 1.5,
        });
        // Band 2 phía: trên = initiating (trắng), dưới =
        // non-initiating (xám); message name ở giữa dưới label.
        const bandH = 22;
        const { initiating, nonInitiating } = choreographyParticipants(props);
        shapeEl(g, 'rect', {
          x: 1, y: 1, width: w - 2, height: bandH - 1, fill: '#fff',
          stroke: 'none',
        });
        shapeEl(g, 'path', { d: `M 0 ${bandH} L ${w} ${bandH}`, fill: 'none' });
        text(g, initiating, w / 2, 16, 10);
        shapeEl(g, 'rect', {
          x: 1, y: h - bandH, width: w - 2, height: bandH - 1,
          fill: '#e8e8e8', stroke: 'none',
        });
        shapeEl(g, 'path', {
          d: `M 0 ${h - bandH} L ${w} ${h - bandH}`, fill: 'none',
        });
        text(g, nonInitiating || '—', w / 2, h - 7, 10);
        if (el.type === 'subChoreography') {
          text(g, label, w / 2, bandH + 16, 12);
        } else {
          text(g, label, w / 2, h / 2 + 2, 12);
          if (props.messageName) {
            const nameW = String(props.messageName).length * 6;
            drawCanvasIcon(g, 'envelope', w / 2 - nameW / 2 - 4,
              h / 2 + 14, 13);
            text(g, props.messageName, w / 2 + 8, h / 2 + 18, 10);
          }
        }
        if (el.type === 'subChoreography' && props.expanded === false) {
          shapeEl(g, 'rect', {
            x: w / 2 - 9, y: h - bandH - 24, width: 18, height: 18,
            fill: '#fff',
          });
          drawCanvasIcon(g, 'plus', w / 2, h - bandH - 15, 14);
        }
        break;
      }
      case 'conversation':
      case 'callConversation':
      case 'subConversation': {
        // Lục giác conversation; sub = lục giác lớn chứa node con.
        const inset = Math.min(24, w / 4);
        shapeEl(g, 'path', {
          d: `M ${inset} 1 L ${w - inset} 1 L ${w - 1} ${h / 2}`
            + ` L ${w - inset} ${h - 1} L ${inset} ${h - 1} L 1 ${h / 2} Z`,
          fill: el.type === 'subConversation' ? '#f3f8f3' : FILL,
          'stroke-width': el.type === 'callConversation' ? 3.5 : 1.5,
        });
        if (props.globalConversation) {
          // Global conversation: lục giác đôi.
          const inner = Math.min(30, w / 4);
          shapeEl(g, 'path', {
            d: `M ${inner} 6 L ${w - inner} 6 L ${w - 6} ${h / 2}`
              + ` L ${w - inner} ${h - 6} L ${inner} ${h - 6} L 6 ${h / 2} Z`,
            fill: 'none',
          });
        }
        if (el.type === 'subConversation') {
          text(g, label, w / 2, 18, 12);
        } else {
          text(g, label, w / 2, h / 2 + (props.participantName ? -2 : 4), 11);
          if (props.participantName) {
            text(g, props.participantName, w / 2, h / 2 + 14, 9);
          }
        }
        break;
      }
      case 'exclusiveGateway':
      case 'parallelGateway':
      case 'inclusiveGateway':
      case 'eventGateway':
      case 'complexGateway': {
        shapeEl(g, 'path', {
          d: `M ${w / 2} 1 L ${w - 1} ${h / 2} L ${w / 2} ${h - 1} L 1 ${h / 2} Z`,
        });
        const marker = el.type === 'exclusiveGateway'
          ? `M ${w / 2 - 8} ${h / 2 - 8} L ${w / 2 + 8} ${h / 2 + 8}`
            + ` M ${w / 2 + 8} ${h / 2 - 8} L ${w / 2 - 8} ${h / 2 + 8}`
          : el.type === 'inclusiveGateway'
            ? ''
            : el.type === 'eventGateway'
              ? ''
              : el.type === 'complexGateway'
                // Dấu hoa thị complex gateway.
                ? `M ${w / 2} ${h / 2 - 11} L ${w / 2} ${h / 2 + 11}`
                  + ` M ${w / 2 - 10} ${h / 2 - 6} L ${w / 2 + 10} ${h / 2 + 6}`
                  + ` M ${w / 2 + 10} ${h / 2 - 6} L ${w / 2 - 10} ${h / 2 + 6}`
                : `M ${w / 2} ${h / 2 - 10} L ${w / 2} ${h / 2 + 10}`
                  + ` M ${w / 2 - 10} ${h / 2} L ${w / 2 + 10} ${h / 2}`;
        if (el.type === 'inclusiveGateway') {
          shapeEl(g, 'circle', { cx: w/2, cy: h/2, r: 9, fill: 'none', 'stroke-width': 2.5 });
        }
        if (el.type === 'eventGateway') {
          shapeEl(g, 'circle', { cx: w/2, cy: h/2, r: 11, fill: 'none' });
          shapeEl(g, 'path', { d: `M ${w/2-6} ${h/2-6} L ${w/2+6} ${h/2+6} M ${w/2+6} ${h/2-6} L ${w/2-6} ${h/2+6}`, fill: 'none' });
        }
        shapeEl(g, 'path', { d: marker, fill: 'none', 'stroke-width': 2.5 });
        wrappedText(g, label, w / 2, h + 14, 168, BPMN_LABEL_FONT, 3, false);
        break;
      }
      case 'subProcess':
      case 'adHocSubProcess':
      case 'pool':
      case 'lane': {
        const isSub = el.type === 'subProcess' || el.type === 'adHocSubProcess';
        shapeEl(g, 'rect', {
          x: 0, y: 0, width: w, height: h, rx: isSub ? 12 : 2,
          fill: el.type === 'pool' ? '#f7f9fc' : el.type === 'lane' ? '#eef3fa' : '#fffdf5',
          'stroke-width': el.type === 'pool' ? 2 : 1.5,
        });
        if (el.type === 'pool') {
          shapeEl(g, 'rect', { x: 0, y: 0, width: 28, height: h, fill: '#dbe7f5' });
          const poolLabel = text(g, label, 14, h / 2, 12);
          svgAttr(poolLabel, {
            transform: `rotate(-90 14 ${h / 2})`,
          });
          if (props.participantMultiplicityMin
            || props.participantMultiplicityMax) {
            // Marker multiplicity ở đáy band participant.
            for (const dx of [8, 14, 20]) {
              shapeEl(g, 'path', {
                d: `M ${dx} ${h - 24} L ${dx} ${h - 8}`,
                fill: 'none', 'stroke-width': 2,
              });
            }
          }
          if (props.interfaceName) {
            drawCanvasIcon(g, 'service', 42, h - 12, 13);
            text(g, props.interfaceName, 52, h - 8, 10, 'start');
          }
        } else {
          text(g, label, 10, 18, 12, 'start');
        }
        // Marker đáy một hàng duy nhất: nút + (collapsed) xếp cùng
        // hàng ad-hoc/loop/multi-instance, không chồng tâm nhau.
        const markers: CanvasIconKind[] = [
          ...(el.type === 'adHocSubProcess' || props.adHoc
            ? ['adhoc' as const] : []),
          ...(props.loopType === 'standard' ? ['loop' as const] : []),
          ...(props.multiInstance && props.multiInstance !== 'none'
            ? [props.multiInstance === 'sequential'
              ? 'multiSequential' as const : 'multiParallel' as const]
            : []),
          ...(isSub && props.expanded === false
            ? ['plus' as const] : []),
        ];
        if (isSub) {
          markers.forEach((kind, i) => {
            const cx = w / 2 + (i - (markers.length - 1) / 2) * 20;
            if (kind === 'plus') {
              shapeEl(g, 'rect', {
                x: cx - 9, y: h - 22, width: 18, height: 18, fill: '#fff',
              });
            }
            drawCanvasIcon(g, kind, cx, h - 13, 14);
          });
        }
        break;
      }
      default: { // tasks
        shapeEl(g, 'rect', {
          x: 0, y: 0, width: w, height: h, rx: 10,
          'stroke-width': el.type === 'callActivity' ? 3.5 : 1.5,
        });
        if (el.type === 'userTask') {
          shapeEl(g, 'circle', { cx: 16, cy: 13, r: 5, fill: 'none' });
          shapeEl(g, 'path', { d: 'M 7 26 Q 16 18 25 26', fill: 'none' });
        } else {
          // Icon SVG một nghĩa (round4): send khác receive, script
          // khác multi-instance, dmn khác businessRule.
          const icon: CanvasIconKind = el.type === 'scriptTask' ? 'code'
            : el.type === 'auditTask' ? 'audit'
              : el.type === 'dmnTask' ? 'table'
                : el.type === 'businessRuleTask' ? 'businessRule'
                  : el.type === 'task' ? 'task'
                    : el.type === 'callActivity' ? 'callActivity'
                      : el.type === 'sendTask' ? 'send'
                        : el.type === 'receiveTask' ? 'receive'
                          : el.type === 'manualTask' ? 'manual'
                            : 'service';
          drawCanvasIcon(g, icon, 16, 16, 18);
        }
        // Nhãn trong hộp chừa gutter icon trái + hàng marker đáy
        // (taskLabelBox): icon/marker không đè chữ nhãn.
        const hasBottomMarker = props.loopType === 'standard'
          || (props.multiInstance && props.multiInstance !== 'none')
          || props.compensation;
        const labelBox = taskLabelBox(w, h, Boolean(hasBottomMarker));
        wrappedText(g, label, labelBox.cx, labelBox.cy,
          labelBox.maxWidth, BPMN_LABEL_FONT, labelBox.maxLines);
        // No reference key under the label: canvas stays minimal,
        // form/service/SLA detail lives in the properties panel.
        if (props.loopType === 'standard') {
          drawCanvasIcon(g, 'loop', w / 2, h - 13, 14);
        } else if (props.multiInstance && props.multiInstance !== 'none') {
          drawCanvasIcon(g, props.multiInstance === 'sequential'
            ? 'multiSequential' : 'multiParallel', w / 2, h - 13, 14);
        }
        if (props.compensation) {
          drawCanvasIcon(g, 'compensation', 16, h - 13, 14);
        }
      }
    }
    return g;
  }

  drawConnection(parent: SVGElement, el: any): SVGElement {
    const pts = el.waypoints || [];
    const g = svgCreate('g');
    svgAppend(parent, g);
    const line = svgCreate('polyline');
    svgAttr(line, {
      points: pts.map((p: any) => `${p.x},${p.y}`).join(' '),
      fill: 'none', stroke: STROKE, 'stroke-width': 1.5,
      // conversationLink: nét liền không đầu mũi tên (chuẩn BPMN).
      'stroke-dasharray': el.kind === 'message' ? '6 4' : el.kind === 'association' ? '2 4' : 'none',
    });
    svgAppend(g, line);
    if (pts.length >= 2) {
      const a = pts[pts.length - 2];
      const b = pts[pts.length - 1];
      const ang = Math.atan2(b.y - a.y, b.x - a.x);
      const point = (d: number, s: number) =>
        `${b.x - d * Math.cos(ang + s * 0.42)},${b.y - d * Math.sin(ang + s * 0.42)}`;
      if (el.kind !== 'conversationLink') {
        const head = svgCreate('polygon');
        svgAttr(head, {
          points: `${b.x},${b.y} ${point(10, 1)} ${point(10, -1)}`,
          fill: STROKE,
        });
        svgAppend(g, head);
      }
      const conditionText = el.condition
        ? String(el.condition).trim()
          .replace(/^\$\{([\s\S]*)\}$/, '$1').trim()
        : '';
      const label = el.name || '';
      if (label || conditionText) {
        // Midpoint of the whole polyline, not the last segment, so
        // the label does not sit on the target gateway/node.
        let total = 0;
        const lengths = pts.slice(1).map((point: any, i: number) => {
          const length = Math.hypot(point.x - pts[i].x, point.y - pts[i].y);
          total += length;
          return length;
        });
        let remaining = total / 2;
        let mid = pts[pts.length - 1];
        for (let i = 0; i < lengths.length; i += 1) {
          if (remaining <= lengths[i]) {
            const ratio = lengths[i] === 0 ? 0 : remaining / lengths[i];
            mid = {
              x: pts[i].x + (pts[i + 1].x - pts[i].x) * ratio,
              y: pts[i].y + (pts[i + 1].y - pts[i].y) * ratio,
            };
            break;
          }
          remaining -= lengths[i];
        }
        if (label) wrappedText(g, label, mid.x, mid.y - 6, 150, BPMN_LABEL_FONT, 2);
        if (conditionText) {
          const shown = conditionText.length > 34
            ? `${conditionText.slice(0, 33)}…` : conditionText;
          const w = shown.length * 6.8 + 12;
          const pill = shapeEl(g, 'rect', {
            x: mid.x - w / 2, y: mid.y + (label ? 2 : -27),
            width: w, height: 17, rx: 8,
          });
          svgAttr(pill, { fill: '#fff', stroke: '#9db4bf' });
          const title = svgCreate('title');
          title.textContent = el.condition;
          svgAppend(pill, title);
          const conditionLabel = text(
            g, shown, mid.x, mid.y + (label ? 15 : -15), BPMN_LABEL_FONT);
          conditionLabel.setAttribute('style',
            'fill:#24313a;font-size:12px;font-family:sans-serif;'
            + 'text-anchor:middle');
        }
      }
    }
    return g;
  }

  getShapePath(el: any): string {
    return `M ${el.x} ${el.y} h ${el.width} v ${el.height} h ${-el.width} Z`;
  }

  getConnectionPath(el: any): string {
    return `M ${(el.waypoints || []).map((p: any) => `${p.x} ${p.y}`).join(' L ')}`;
  }
}
(Renderer as any).$inject = ['eventBus'];

function poolOfElement(el: any): any {
  let current = el;
  const seen = new Set<any>();
  while (current && !seen.has(current)) {
    if (current.type === 'pool') return current;
    seen.add(current);
    current = current.parent;
  }
  return null;
}

type Pt = { x: number; y: number };
const center = (el: any): Pt => ({ x: el.x + el.width / 2, y: el.y + el.height / 2 });

/**
 * Routing trực giao mặc định (như Flowable): không đường chéo.
 * Boundary đi xuống từ đáy; cùng hàng đi thẳng; khác hàng gập khuỷu
 * ở giữa khoảng trống; flow ngược vòng xuống dưới. Bendpoint tay
 * (middle khác route tính sẵn) được giữ nguyên ở layoutConnection.
 */
export function orthogonalWaypoints(source: any, target: any): Pt[] {
  const sc = center(source);
  const tc = center(target);
  if (isBoundary(source.type)) {
    const start = { x: sc.x, y: source.y + source.height };
    if (Math.abs(tc.x - sc.x) <= 4 && tc.y > sc.y) {
      return [start, { x: tc.x, y: target.y }];
    }
    const midY = Math.round((start.y + target.y) / 2 / 10) * 10;
    return [start, { x: sc.x, y: midY }, { x: tc.x, y: midY },
      { x: tc.x, y: tc.y > sc.y ? target.y : target.y + target.height }];
  }
  if (Math.abs(tc.x - sc.x) <= 60 && tc.y > sc.y + 40) {
    // Target ngay dưới source (gateway -> end rejected): đáy -> đỉnh.
    const start = { x: sc.x, y: source.y + source.height };
    if (Math.abs(tc.x - sc.x) <= 4) return [start, { x: tc.x, y: target.y }];
    const midY = Math.round(((start.y + target.y) / 2) / 10) * 10;
    return [start, { x: sc.x, y: midY }, { x: tc.x, y: midY },
      { x: tc.x, y: target.y }];
  }
  if (Math.abs(sc.y - tc.y) <= 4 && tc.x > sc.x) {
    return [{ x: source.x + source.width, y: sc.y }, { x: target.x, y: tc.y }];
  }
  // Hàng rắn (snake): target cùng hàng phía trái — đi thẳng từ mép
  // trái source vào mép phải target, không vòng xuống đáy.
  if (Math.abs(sc.y - tc.y) <= 4 && tc.x < sc.x) {
    return [{ x: source.x, y: sc.y },
      { x: target.x + target.width, y: tc.y }];
  }
  if (tc.x > sc.x) {
    const start = { x: source.x + source.width, y: sc.y };
    const end = { x: target.x, y: tc.y };
    const midX = target.x > start.x
      ? Math.round(((start.x + end.x) / 2) / 10) * 10
      : start.x + 30;
    return [start, { x: midX, y: sc.y }, { x: midX, y: tc.y }, end];
  }
  // Flow ngược: vòng xuống dưới hai node rồi vào đáy target.
  const belowY = Math.max(source.y + source.height, target.y + target.height) + 40;
  const start = { x: sc.x, y: source.y + source.height };
  return [start, { x: sc.x, y: belowY }, { x: tc.x, y: belowY },
    { x: tc.x, y: target.y + target.height }];
}

/**
 * Layouter giữ điểm gãy giữa khi kéo node/reconnect; chỉ thay 2 đầu neo.
 * (BaseLayouter của diagram-js trả đúng 2 điểm, sẽ xóa bendpoint.)
 */
class BpmnLayouter {
  layoutConnection(connection: any, hints: any = {}): { x: number; y: number }[] {
    const source = hints.source || connection.source;
    const target = hints.target || connection.target;
    const existing = hints.waypoints || connection.waypoints || [];
    const middle = existing.length > 2 ? existing.slice(1, -1) : [];
    const auto = orthogonalWaypoints(source, target);
    // Bendpoint tay (khác route trực giao tính sẵn) giữ nguyên;
    // còn lại tính lại trực giao theo vị trí node hiện tại.
    if (connection.manualWaypoints && middle.length > 0) {
      return [auto[0], ...middle, auto[auto.length - 1]];
    }
    return auto;
  }
}

class Rules extends RuleProvider {
  init(): void {
    this.addRule('connection.create', ({ source, target }: any) => {
      if (!source || !target || source === target) return false;
      if ((source.outgoing || []).some((c: any) => c.target === target)) return false;
      // Link throw không có outgoing, link catch không có incoming
      // (ghép cặp qua linkName, không qua flow) — kể cả message flow.
      if (source.type === 'linkThrow' || target.type === 'linkCatch') return false;
      // Conversation nối participant (pool)/conversation khác =
      // conversationLink; nối loại khác = association.
      if (BPMN_CONVERSATION_TYPES.includes(source.type)
        || BPMN_CONVERSATION_TYPES.includes(target.type)) {
        const other = BPMN_CONVERSATION_TYPES.includes(source.type)
          ? target : source;
        if (other.type === 'pool'
          || BPMN_CONVERSATION_TYPES.includes(other.type)) {
          return { type: 'conversationLink', kind: 'conversationLink' };
        }
        return { type: 'association', kind: 'association' };
      }
      if (source.type === 'textAnnotation' || target.type === 'textAnnotation'
        || source.type === 'group' || target.type === 'group'
        || BPMN_DATA_TYPES.includes(source.type)
        || BPMN_DATA_TYPES.includes(target.type)) {
        return { type: 'association', kind: 'association' };
      }
      const sourcePool = poolOfElement(source);
      const targetPool = poolOfElement(target);
      const crossPool = source.type === 'pool' || target.type === 'pool'
        || (sourcePool && targetPool && sourcePool !== targetPool)
        || (!sourcePool && targetPool) || (sourcePool && !targetPool);
      if (crossPool) return { type: 'messageFlow', kind: 'message' };
      if (BPMN_END_TYPES.includes(source.type)
        || BPMN_START_TYPES.includes(target.type)) return false;
      if (isBoundary(target.type)) return false;
      if (source.type === 'lane' || target.type === 'lane') return false;
      return { type: 'sequenceFlow', kind: 'sequence' };
    });
    this.addRule('shape.attach', ({ shape, target }: any) => (
      isBoundary(shape.type) && BOUNDARY_HOST_TYPES.includes(target.type)
        ? 'attach' : false
    ));
    this.addRule('shape.create', ({ target }: any) => !!target);
    this.addRule('elements.create', () => true);
    this.addRule('elements.move', () => true);
    this.addRule('shape.resize', ({ shape }: any) => isContainer(shape.type)
      || shape.type === 'group' || shape.type === 'textAnnotation');
    this.addRule('connection.reconnect', () => true);
    this.addRule('connection.updateWaypoints', () => true);
  }
}
(Rules as any).$inject = ['eventBus'];

export interface BpmnSelection {
  kind: 'node' | 'edge';
  id: string;
}

export interface BpmnViewport {
  x: number; y: number; width: number; height: number; scale: number;
}

export interface BpmnDiffGhost {
  id: string; label: string; type: BpmnNodeType;
  x: number; y: number; w?: number; h?: number;
}

export interface BpmnCanvasEditor {
  addShape: (type: BpmnNodeType, center?: { x: number; y: number }) => void;
  updateNode: (id: string, label: string, props: BpmnNodeProps) => void;
  updateEdge: (id: string, label: string, condition: string) => void;
  setBoundaryHost: (id: string, hostId: string) => void;
  removeSelected: () => void;
  undo: () => void;
  redo: () => void;
  canUndo: () => boolean;
  canRedo: () => boolean;
  zoomFit: (opts?: { minScale?: number }) => void;
  zoomBy: (factor: number) => void;
  getGraph: () => BpmnGraph;
  setSimulationMarkers: (active: string[], visited: string[], edges: string[]) => void;
  /** Highlight element-search matches on the canvas. */
  setSearchMarkers: (ids: string[]) => void;
  setDiffMarkers: (add: string[], change: string[],
    ghosts?: BpmnDiffGhost[]) => void;
  focusDiffElement: (id: string) => void;
  refreshVisibility: () => void;
  /** Lọc diagram riêng: 'choreography' chỉ hiện choreography/conversation. */
  setDiagramFilter: (mode: 'all' | 'choreography') => void;
  selectElement: (id: string) => void;
  /** Bỏ chọn (đóng panel cấu hình mobile). */
  deselect: () => void;
  alignSelected: (mode: 'left' | 'center' | 'right' | 'top' | 'middle' | 'bottom') => void;
  distributeSelected: (axis: 'x' | 'y') => void;
  autoLayout: () => void;
  startLasso: () => void;
  getViewport: () => BpmnViewport;
  /** Snapshot scene chỉ-đọc cho linter (mục 5), không sửa graph. */
  getSceneSnapshot: () => SceneSnapshot;
  /** Pan canvas để điểm (x, y) (toạ độ canvas) nằm giữa viewport, giữ scale. */
  setViewportCenter: (x: number, y: number) => void;
  toCanvasPoint: (clientX: number, clientY: number) => { x: number; y: number };
  destroy: () => void;
}

export function createBpmnEditor(
  container: HTMLElement,
  graph: BpmnGraph,
  callbacks: {
    onSelect: (selection: BpmnSelection | null) => void;
    onChange: () => void;
    /** Bắn khi pan/zoom (canvas.viewbox.changed), cho minimap. */
    onViewport?: (viewport: BpmnViewport) => void;
  },
): BpmnCanvasEditor {
  function ContextPadProvider(this: any, contextPad: any, connect: any, modeling: any, elementFactory: any, selectionSvc: any) {
    contextPad.registerProvider(this);
    const append = (element: any, type: BpmnNodeType) => {
      const def = BPMN_NODE_TYPES[type];
      const shape = elementFactory.createShape({
        id: nextBpmnId(type), type, width: def.w, height: def.h,
        name: def.label, props: {},
      });
      modeling.createShape(shape, {
        x: element.x + element.width + 90 + def.w / 2,
        y: element.y + element.height / 2,
      }, element.parent || root);
      modeling.connect(element, shape);
      selectionSvc.select(shape);
    };
    this.getContextPadEntries = (element: any) => {
      if (!element.type || element.waypoints) return {};
      const padLabels = bpmnContextPadLabels();
      const entries: any = {
        connect: {
          group: 'connect', className: 'bpmn-pad bpmn-pad-connect',
          html: `<button type="button" class="entry bpmn-pad bpmn-pad-connect" draggable="true">${contextPadIconSvg('connect')}<span>${tr('bpmn.contextConnect')}</span></button>`,
          title: tr('bpmn.connectFlowDrag'),
          action: {
            dragstart: (event: Event) => connect.start(event, element),
            click: (event: Event) => connect.start(event, element, null, true),
          },
        },
        appendTask: {
          group: 'append', className: 'bpmn-pad bpmn-pad-append-task',
          html: `<button type="button" class="entry bpmn-pad bpmn-pad-append-task" draggable="true">${contextPadIconSvg('appendTask')}<span>${padLabels.task}</span></button>`,
          title: padLabels.taskTitle,
          action: { click: () => append(element, 'userTask') },
        },
        appendGateway: {
          group: 'append', className: 'bpmn-pad bpmn-pad-append-gateway',
          html: `<button type="button" class="entry bpmn-pad bpmn-pad-append-gateway" draggable="true">${contextPadIconSvg('appendGateway')}<span>${padLabels.gateway}</span></button>`,
          title: padLabels.gatewayTitle,
          action: { click: () => append(element, 'exclusiveGateway') },
        },
        appendEnd: {
          group: 'append', className: 'bpmn-pad bpmn-pad-append-end',
          html: `<button type="button" class="entry bpmn-pad bpmn-pad-append-end" draggable="true">${contextPadIconSvg('appendEnd')}<span>${tr('bpmn.contextEnd')}</span></button>`,
          title: tr('bpmn.addSequentialEnd'),
          action: { click: () => append(element, 'endEvent') },
        },
        duplicate: {
          group: 'edit', className: 'bpmn-pad bpmn-pad-duplicate',
          html: `<button type="button" class="entry bpmn-pad bpmn-pad-duplicate" draggable="true">${contextPadIconSvg('duplicate')}<span>${tr('common.duplicate')}</span></button>`, title: tr('common.duplicate'),
          action: {
            click: () => {
              const copy = elementFactory.createShape({
                id: nextBpmnId(element.type), type: element.type,
                width: element.width, height: element.height,
                name: element.name, props: { ...(element.props || {}), hostId: undefined },
              });
              modeling.createShape(copy, {
                x: element.x + element.width / 2 + 40,
                y: element.y + element.height / 2 + 40,
              }, element.parent || root);
              selectionSvc.select(copy);
            },
          },
        },
        delete: {
          group: 'edit', className: 'bpmn-pad bpmn-pad-delete',
          html: `<button type="button" class="entry bpmn-pad bpmn-pad-delete" draggable="true">${contextPadIconSvg('delete')}<span>${tr('common.deletec58b')}</span></button>`, title: tr('common.deletec58b'),
          action: { click: () => modeling.removeElements([element]) },
        },
      };
      if ([...BPMN_END_TYPES, 'linkThrow', 'textAnnotation', 'group',
        ...BPMN_DATA_TYPES, ...BPMN_CONVERSATION_TYPES].includes(element.type)) {
        delete entries.appendTask; delete entries.appendGateway; delete entries.appendEnd;
      }
      return entries;
    };
  }
  (ContextPadProvider as any).$inject = ['contextPad', 'connect', 'modeling', 'elementFactory', 'selection'];

  const diagram = new Diagram({
    canvas: { container },
    modules: [
      ModelingModule, MoveModule, ConnectModule, ContextPadModule,
      AttachSupportModule, ResizeModule, ZoomScrollModule, MoveCanvasModule, LassoToolModule,
      BendpointsModule, SnappingModule, GridSnappingModule, OverlaysModule,
      {
        layouter: ['type', BpmnLayouter],
        renderer: ['type', Renderer],
        rulesProvider: ['type', Rules],
        contextPadProvider: ['type', ContextPadProvider],
        __init__: ['renderer', 'rulesProvider', 'contextPadProvider'],
      },
    ],
  } as any);

  const canvas = diagram.get('canvas') as any;
  const elementFactory = diagram.get('elementFactory') as any;
  const elementRegistry = diagram.get('elementRegistry') as any;
  const modeling = diagram.get('modeling') as any;
  const commandStack = diagram.get('commandStack') as any;
  const selection = diagram.get('selection') as any;
  const eventBus = diagram.get('eventBus') as any;
  const overlays = diagram.get('overlays') as any;

  const root = elementFactory.createRoot({ id: '__root', type: undefined });
  canvas.setRootElement(root);

  const shapesById: Record<string, any> = {};
  const order = { pool: 0, lane: 1, subProcess: 2, adHocSubProcess: 2 } as Record<string, number>;
  const sorted = [...graph.nodes].sort(
    (a, b) => (order[a.type] ?? 3) - (order[b.type] ?? 3),
  );
  for (const node of sorted) {
    const size = nodeSize(node);
    const shape = elementFactory.createShape({
      id: node.id, type: node.type, x: node.x, y: node.y,
      width: size.w, height: size.h,
      name: node.label, props: { ...node.props },
    });
    shapesById[node.id] = shape;
    const parent = node.props.parentId && shapesById[node.props.parentId]
      && isContainer(shapesById[node.props.parentId].type)
      ? shapesById[node.props.parentId] : root;
    canvas.addShape(shape, parent);
  }
  for (const node of graph.nodes) {
    if (isBoundary(node.type) && node.props.hostId && shapesById[node.props.hostId]) {
      shapesById[node.id].host = shapesById[node.props.hostId];
    }
  }
  for (const edge of graph.edges) {
    const source = shapesById[edge.source];
    const target = shapesById[edge.target];
    if (!source || !target) continue;
    const connection = elementFactory.createConnection({
      id: edge.id, type: 'sequenceFlow', source, target,
      name: edge.label || '', condition: edge.condition || '',
      kind: edge.kind || 'sequence', messageName: edge.messageName || '',
      manualWaypoints: Boolean(edge.waypoints && edge.waypoints.length > 0),
      waypoints: edge.waypoints && edge.waypoints.length > 0
        ? [
          orthogonalWaypoints(source, target)[0],
          ...edge.waypoints.map((point) => ({ x: point.x, y: point.y })),
          orthogonalWaypoints(source, target).slice(-1)[0],
        ]
        : orthogonalWaypoints(source, target),
    });
    canvas.addConnection(connection, root);
  }

  eventBus.on('selection.changed', ({ newSelection }: any) => {
    const element = newSelection[0];
    callbacks.onSelect(element
      ? { kind: element.waypoints ? 'edge' : 'node', id: element.id }
      : null);
  });
  eventBus.on('commandStack.changed', () => callbacks.onChange());
  eventBus.on('commandStack.connection.updateWaypoints.executed', (event: any) => {
    if (event.context?.connection) event.context.connection.manualWaypoints = true;
  });
  if (callbacks.onViewport) {
    eventBus.on('canvas.viewbox.changed', () => {
      const viewbox = canvas.viewbox();
      callbacks.onViewport?.({
        x: viewbox.x, y: viewbox.y, width: viewbox.width,
        height: viewbox.height, scale: viewbox.scale,
      });
    });
  }
  // Context pad không đè node: diagram-js neo pad ở mép phải/đỉnh
  // node và đặt vị trí qua Scheduler (setTimeout); xếp setTimeout
  // sau nó để kẹp pad trên node (thiếu chỗ thì dưới node) trong
  // canvas. CSS mặc định cũng đặt trên node cho frame đầu.
  const labelBelowTypes = new Set<string>([
    ...BPMN_START_TYPES, ...BPMN_END_TYPES, ...BPMN_DATA_TYPES,
    'intermediateMessage', 'intermediateTimer', 'signalCatch',
    'signalThrow', 'escalationThrow', 'conditionalCatch', 'linkCatch',
    'linkThrow', 'multipleCatch', 'parallelMultipleCatch',
    'exclusiveGateway', 'parallelGateway', 'inclusiveGateway',
    'eventGateway', 'complexGateway', 'group',
  ]);
  const placeContextPad = () => {
    window.setTimeout(() => {
      const pad = container.querySelector<HTMLElement>(
        '.djs-context-pad.open');
      if (!pad) return;
      const anchorLeft = Number.parseFloat(pad.style.left);
      const anchorTop = Number.parseFloat(pad.style.top);
      if (!Number.isFinite(anchorLeft) || !Number.isFinite(anchorTop)) return;
      const selected = selection.get()[0];
      const scale = canvas.zoom();
      const placement = contextPadPlacement({
        anchorLeft, anchorTop,
        padWidth: pad.offsetWidth, padHeight: pad.offsetHeight,
        nodeHeightPx: (selected?.height ?? 0) * scale,
        labelBelowPx: selected && (labelBelowTypes.has(selected.type)
          || isBoundary(selected.type)) ? 46 * scale : 0,
        containerWidth: container.clientWidth,
        containerHeight: container.clientHeight,
      });
      pad.style.transform = placement.transform;
      pad.dataset.placement = placement.below ? 'below' : 'above';
    }, 0);
  };
  eventBus.on('contextPad.open', placeContextPad);
  eventBus.on('canvas.viewbox.changed', () => {
    container.classList.toggle(
      'scene-labels-small', canvas.zoom() < BPMN_LABEL_READABLE_SCALE);
    placeContextPad();
  });
  // Double-click gần một bendpoint giữa -> xóa điểm đó (qua commandStack).
  eventBus.on('element.dblclick', (event: any) => {
    const element = event.element;
    const original = event.originalEvent;
    if (!element?.waypoints || element.waypoints.length <= 2 || !original) return;
    const rect = container.getBoundingClientRect();
    const viewbox = canvas.viewbox();
    const point = {
      x: viewbox.x + (original.clientX - rect.left) / viewbox.scale,
      y: viewbox.y + (original.clientY - rect.top) / viewbox.scale,
    };
    const threshold = 12 / viewbox.scale;
    let nearest = -1;
    let nearestDistance = Infinity;
    element.waypoints.forEach((waypoint: any, index: number) => {
      if (index === 0 || index === element.waypoints.length - 1) return;
      const distance = Math.hypot(waypoint.x - point.x, waypoint.y - point.y);
      if (distance < nearestDistance) {
        nearestDistance = distance;
        nearest = index;
      }
    });
    if (nearest > 0 && nearestDistance <= threshold) {
      modeling.updateWaypoints(
        element,
        element.waypoints.filter((_: any, index: number) => index !== nearest),
      );
    }
  });

  const taskAt = (point: { x: number; y: number }) => {
    let found: any = null;
    elementRegistry.forEach((el: any) => {
      if (BOUNDARY_HOST_TYPES.includes(el.type)
        && point.x >= el.x && point.x <= el.x + el.width
        && point.y >= el.y && point.y <= el.y + el.height) {
        found = el;
      }
    });
    return found;
  };

  const containerAt = (point: { x: number; y: number }, excludeId?: string) => {
    let found: any = null;
    let smallest = Infinity;
    elementRegistry.forEach((el: any) => {
      if (!isContainer(el.type) || el.id === excludeId) return;
      if (point.x >= el.x && point.x <= el.x + el.width
        && point.y >= el.y && point.y <= el.y + el.height
        && el.width * el.height < smallest) {
        found = el;
        smallest = el.width * el.height;
      }
    });
    return found;
  };

  let diagramFilter: 'all' | 'choreography' = 'all';
  const refreshVisibility = () => {
    const hiddenIds = new Set<string>();
    elementRegistry.forEach((el: any) => {
      if (!el.type || el.waypoints) return;
      const parent = el.parent;
      const collapsed = parent && isFlowContainer(parent.type)
        && parent.props?.expanded === false;
      const filtered = diagramFilter === 'choreography'
        && !BPMN_CHOREOGRAPHY_TYPES.includes(el.type)
        && !BPMN_CONVERSATION_TYPES.includes(el.type);
      if (collapsed || filtered) hiddenIds.add(el.id);
      const gfx = canvas.getGraphics(el);
      if (gfx) gfx.style.display = collapsed || filtered ? 'none' : '';
    });
    elementRegistry.forEach((el: any) => {
      if (!el.waypoints) return;
      const gfx = canvas.getGraphics(el);
      if (gfx) {
        gfx.style.display = hiddenIds.has(el.source?.id)
          || hiddenIds.has(el.target?.id) ? 'none' : '';
      }
    });
  };
  refreshVisibility();

  return {
    addShape(type, center) {
      const def = BPMN_NODE_TYPES[type];
      const selected = selection.get()[0];
      const shape = elementFactory.createShape({
        id: nextBpmnId(type), type, width: def.w, height: def.h,
        name: def.label,
        props: type === 'boundaryTimer' ? { timerDuration: 'PT4H' }
          : type === 'adHocSubProcess'
            ? { expanded: true, adHoc: true, adHocOrdering: 'parallel' as const }
            : type === 'subProcess' || type === 'subConversation'
              ? { expanded: true }
            : type === 'scriptTask' ? { scriptFormat: 'groovy', script: '' }
              : ['multipleStart', 'multipleCatch', 'parallelMultipleCatch',
                'multipleBoundary'].includes(type)
                ? { eventDefinitions: 'message:message; timer:PT4H' }
                  : BPMN_CHOREOGRAPHY_TYPES.includes(type)
                    ? {
                      initiatingParticipantName: 'Participant A',
                      nonInitiatingParticipantName: 'Participant B',
                      ...(type === 'subChoreography'
                        ? { expanded: true } : {}),
                    }
                    : {},
      });
      const host = isBoundary(type)
        ? (center ? taskAt(center) : null)
          || (selected && BOUNDARY_HOST_TYPES.includes(selected.type)
            ? selected : null)
        : null;
      if (host && !center) {
        modeling.createShape(shape, {
          x: host.x + host.width / 2, y: host.y + host.height,
        }, host.parent || root);
        modeling.updateAttachment(shape, host);
      } else {
        // Click palette: đặt nối tiếp bên phải node ngoài cùng, thẳng hàng
        // tâm với node đó (snap lưới 10) thay vì xếp chéo chồng nhau.
        let rightmost: any = null;
        elementRegistry.forEach((el: any) => {
          if (!el.type || el.waypoints || isContainer(el.type) || isBoundary(el.type)) return;
          if (!rightmost || el.x + el.width > rightmost.x + rightmost.width) rightmost = el;
        });
        const point = center || (rightmost
          ? {
            x: Math.round((rightmost.x + rightmost.width + 90 + def.w / 2) / 10) * 10,
            y: Math.round((rightmost.y + rightmost.height / 2) / 10) * 10,
          }
          : { x: 200, y: 180 });
        const parent = containerAt(point, shape.id) || root;
        modeling.createShape(shape, point, parent);
        if (host) modeling.updateAttachment(shape, host);
      }
      selection.select(shape);
    },
    updateNode(id, label, props) {
      const element = elementRegistry.get(id);
      if (!element) return;
      modeling.updateProperties(element, { name: label, props: { ...props } });
      refreshVisibility();
    },
    updateEdge(id, label, condition) {
      const element = elementRegistry.get(id);
      if (!element) return;
      modeling.updateProperties(element, { name: label, condition });
    },
    setBoundaryHost(id, hostId) {
      const element = elementRegistry.get(id);
      const host = elementRegistry.get(hostId);
      if (!element || !host) return;
      modeling.updateAttachment(element, host);
      modeling.moveElements([element], {
        x: host.x + host.width / 2 - (element.x + element.width / 2),
        y: host.y + host.height - (element.y + element.height / 2),
      });
    },
    removeSelected() {
      const selected = selection.get();
      if (selected.length) modeling.removeElements(selected);
    },
    undo: () => commandStack.undo(),
    redo: () => commandStack.redo(),
    canUndo: () => commandStack.canUndo(),
    canRedo: () => commandStack.canRedo(),
    zoomFit: (opts) => {
      const width = container.clientWidth;
      const height = container.clientHeight;
      if (!width || !height) return;
      let minX = Infinity; let minY = Infinity;
      let maxX = -Infinity; let maxY = -Infinity;
      elementRegistry.forEach((el: any) => {
        if (!el.type || el.waypoints || el.diffGhost
          || typeof el.x !== 'number') return;
        // Nhãn dưới node (event/gateway) căn giữa, có thể rộng hơn
        // shape: tính cả nửa bề rộng nhãn đã wrap (tối đa 132) để
        // node cuối không bị mép canvas cắt nhãn (ui-5).
        const labelHalf = Math.min(66,
          String(el.name || '').length * 3.4);
        const cx = el.x + (el.width || 0) / 2;
        minX = Math.min(minX, el.x, cx - labelHalf);
        minY = Math.min(minY, el.y);
        maxX = Math.max(maxX, el.x + (el.width || 0), cx + labelHalf);
        maxY = Math.max(maxY, el.y + (el.height || 0) + 36);
      });
      if (!Number.isFinite(minX)) {
        container.dataset.fitClipped = 'false';
        canvas.zoom('fit-viewport');
        return;
      }
      // Fit trọn bounds (sàn tuyệt đối BPMN_FIT_MIN_SCALE);
      // graph cực rộng mới clipped + neo đầu graph.
      const view = computeFitView({
        width, height, minX, minY, maxX, maxY, minScale: opts?.minScale,
      });
      container.dataset.fitScale = view.scale.toFixed(3);
      container.dataset.fitClipped = String(view.clipped);
      container.classList.toggle(
        'scene-labels-small', view.scale < BPMN_LABEL_READABLE_SCALE);
      canvas.viewbox({
        x: view.x, y: view.y, width: view.width, height: view.height,
      });
    },
    zoomBy: (factor) => canvas.zoom(
      Math.min(3, Math.max(BPMN_MIN_ZOOM, canvas.zoom() * factor))),
    getGraph() {
      const nodes: BpmnNode[] = [];
      const edges: BpmnEdge[] = [];
      elementRegistry.forEach((el: any) => {
        if (!el.type || el.diffGhost) return;
        if (el.waypoints) {
          edges.push({
            id: el.id, source: el.source.id, target: el.target.id,
            label: el.name || undefined,
            condition: el.condition || undefined,
            kind: el.kind === 'message' || el.kind === 'association'
              || el.kind === 'conversationLink' ? el.kind : undefined,
            messageName: el.messageName || undefined,
            waypoints: el.waypoints.length > 2 && el.manualWaypoints
              ? el.waypoints.slice(1, -1).map((point: any) => ({
                x: Math.round(point.x), y: Math.round(point.y),
              }))
              : undefined,
          });
        } else {
          // Parent theo hình học: kéo node vào/ra container là đổi parent.
          const center = { x: el.x + el.width / 2, y: el.y + el.height / 2 };
          let parentId: string | undefined;
          if (el.type === 'lane') {
            parentId = containerAt(center, el.id)?.type === 'pool'
              ? containerAt(center, el.id).id : (el.props || {}).parentId;
          } else if (el.type !== 'pool') {
            const container = containerAt(center, el.id);
            parentId = container ? container.id : undefined;
            if (isBoundary(el.type) && el.host?.parent
              && isFlowContainer(el.host.parent.type)) {
              parentId = el.host.parent.id;
            }
          }
          nodes.push({
            id: el.id, type: el.type, label: el.name || '',
            x: Math.round(el.x), y: Math.round(el.y),
            w: isContainer(el.type) || el.type === 'group'
              || el.type === 'textAnnotation'
              ? Math.round(el.width) : undefined,
            h: isContainer(el.type) || el.type === 'group'
              || el.type === 'textAnnotation'
              ? Math.round(el.height) : undefined,
            props: {
              ...(el.props || {}),
              parentId,
              hostId: el.host ? el.host.id : (el.props || {}).hostId,
            },
          });
        }
      });
      return { nodes, edges };
    },
    toCanvasPoint(clientX, clientY) {
      const rect = container.getBoundingClientRect();
      const viewbox = canvas.viewbox();
      return {
        x: viewbox.x + (clientX - rect.left) / viewbox.scale,
        y: viewbox.y + (clientY - rect.top) / viewbox.scale,
      };
    },
    refreshVisibility,
    setDiagramFilter(mode) {
      diagramFilter = mode;
      refreshVisibility();
      if (mode === 'choreography') this.zoomFit();
    },
    setSimulationMarkers(active, visited, edgeIds) {
      elementRegistry.forEach((el: any) => {
        if (!el.type) return;
        canvas.removeMarker(el, 'sim-active');
        canvas.removeMarker(el, 'sim-visited');
        if (el.waypoints) {
          if (edgeIds.includes(el.id)) canvas.addMarker(el, 'sim-visited');
        } else if (active.includes(el.id)) {
          canvas.addMarker(el, 'sim-active');
        } else if (visited.includes(el.id)) {
          canvas.addMarker(el, 'sim-visited');
        }
      });
    },
    setSearchMarkers(ids) {
      const wanted = new Set(ids);
      elementRegistry.forEach((el: any) => {
        if (!el.type || el.waypoints) return;
        canvas.removeMarker(el, 'search-hit');
        if (wanted.has(el.id)) canvas.addMarker(el, 'search-hit');
      });
    },
    setDiffMarkers(add, change, ghosts = []) {
      // Dọn ghost + badge của lần diff trước.
      const stale: any[] = [];
      elementRegistry.forEach((el: any) => { if (el.diffGhost) stale.push(el); });
      stale.forEach((el) => canvas.removeShape(el));
      overlays.remove({ type: 'diff-badge' });
      const active = add.length + change.length + ghosts.length > 0;
      elementRegistry.forEach((el: any) => {
        if (!el.type || el.diffGhost) return;
        canvas.removeMarker(el, 'diff-add');
        canvas.removeMarker(el, 'diff-change');
        canvas.removeMarker(el, 'diff-dim');
        if (add.includes(el.id)) canvas.addMarker(el, 'diff-add');
        else if (change.includes(el.id)) canvas.addMarker(el, 'diff-change');
        // Quiet context: phần không đổi mờ nhẹ để thay đổi nổi lên.
        else if (active && !isContainer(el.type)) canvas.addMarker(el, 'diff-dim');
      });
      const badge = (el: any, kind: string, symbol: string) => {
        const node = document.createElement('div');
        node.className = `bpmn-diff-badge ${kind}`;
        node.textContent = symbol;
        node.setAttribute('aria-hidden', 'true');
        overlays.add(el, 'diff-badge', {
          position: { top: -10, right: -10 }, html: node,
        });
      };
      add.forEach((id) => {
        const el = elementRegistry.get(id);
        if (el && !el.waypoints) badge(el, 'add', '+');
      });
      change.forEach((id) => {
        const el = elementRegistry.get(id);
        if (el && !el.waypoints) badge(el, 'change', '~');
      });
      // Ghost: node đã xóa vẽ nét đứt mờ tại vị trí cũ, không vào graph.
      ghosts.forEach((ghost) => {
        if (elementRegistry.get(ghost.id)) return;
        const def = BPMN_NODE_TYPES[ghost.type];
        const shape = elementFactory.createShape({
          id: ghost.id, type: ghost.type, x: ghost.x, y: ghost.y,
          width: ghost.w ?? def?.w ?? 100, height: ghost.h ?? def?.h ?? 60,
          name: ghost.label, props: {}, diffGhost: true,
        });
        canvas.addShape(shape, root);
        canvas.addMarker(shape, 'diff-remove');
        badge(shape, 'remove', '-');
      });
    },
    focusDiffElement(id) {
      const element = elementRegistry.get(id);
      if (!element) return;
      selection.select(element);
      canvas.scrollToElement(element);
      canvas.removeMarker(element, 'diff-focus');
      // Reflow để animation pulse chạy lại mỗi lần click.
      void container.offsetWidth;
      canvas.addMarker(element, 'diff-focus');
      window.setTimeout(() => canvas.removeMarker(element, 'diff-focus'), 1400);
    },
    selectElement(id) {
      const element = elementRegistry.get(id);
      if (!element) return;
      selection.select(element);
      if (!element.waypoints) {
        canvas.scrollToElement(element);
      }
    },
    deselect() {
      selection.select([]);
    },
    alignSelected(mode) {
      const selected = selection.get().filter((el: any) => !el.waypoints && el.type);
      if (selected.length < 2) return;
      const minX = Math.min(...selected.map((el: any) => el.x));
      const maxX = Math.max(...selected.map((el: any) => el.x + el.width));
      const minY = Math.min(...selected.map((el: any) => el.y));
      const maxY = Math.max(...selected.map((el: any) => el.y + el.height));
      for (const el of selected) {
        let dx = 0; let dy = 0;
        if (mode === 'left') dx = minX - el.x;
        if (mode === 'right') dx = maxX - (el.x + el.width);
        if (mode === 'center') dx = (minX + maxX) / 2 - (el.x + el.width / 2);
        if (mode === 'top') dy = minY - el.y;
        if (mode === 'bottom') dy = maxY - (el.y + el.height);
        if (mode === 'middle') dy = (minY + maxY) / 2 - (el.y + el.height / 2);
        if (dx || dy) modeling.moveElements([el], { x: dx, y: dy });
      }
    },
    distributeSelected(axis) {
      const selected = selection.get().filter((el: any) => !el.waypoints && el.type)
        .sort((a: any, b: any) => axis === 'x' ? a.x - b.x : a.y - b.y);
      if (selected.length < 3) return;
      const first = selected[0];
      const last = selected[selected.length - 1];
      const start = axis === 'x' ? first.x + first.width / 2 : first.y + first.height / 2;
      const end = axis === 'x' ? last.x + last.width / 2 : last.y + last.height / 2;
      selected.forEach((el: any, index: number) => {
        const target = start + ((end - start) * index) / (selected.length - 1);
        const current = axis === 'x' ? el.x + el.width / 2 : el.y + el.height / 2;
        const delta = target - current;
        if (delta) modeling.moveElements([el], axis === 'x' ? { x: delta, y: 0 } : { x: 0, y: delta });
      });
    },
    autoLayout() {
      // Layout đệ quy pool/lane/subprocess/artifact (layout.ts thuần
      // logic); áp container ngoài trước (resize rồi move, con dời
      // theo), con sau chỉnh tuyệt đối về box đích, boundary cuối.
      const graphNow = this.getGraph();
      const boxes = layoutBpmnGraph(graphNow);
      const depthOf = (node: BpmnNode): number => {
        let level = 0;
        let cursor: BpmnNode | undefined = node;
        const seen = new Set<string>();
        while (cursor?.props.parentId && !seen.has(cursor.id)) {
          seen.add(cursor.id);
          level += 1;
          cursor = graphNow.nodes.find((n) => n.id === cursor?.props.parentId);
        }
        return level;
      };
      const ordered = [...graphNow.nodes].sort((a, b) =>
        Number(isBoundary(a.type)) - Number(isBoundary(b.type))
        || depthOf(a) - depthOf(b));
      for (const node of ordered) {
        const el = elementRegistry.get(node.id);
        const box = boxes[node.id];
        if (!el || !box) continue;
        if (isContainer(node.type)
          && (el.width !== box.w || el.height !== box.h)) {
          modeling.resizeShape(el, {
            x: el.x, y: el.y, width: box.w, height: box.h,
          });
        }
        const dx = box.x - el.x;
        const dy = box.y - el.y;
        if (dx || dy) modeling.moveElements([el], { x: dx, y: dy });
      }
      // Route lại trực giao, bỏ bendpoint cũ đã lệch vị trí.
      elementRegistry.forEach((el: any) => {
        if (!el.waypoints || el.diffGhost) return;
        el.manualWaypoints = false;
        modeling.updateWaypoints(el, orthogonalWaypoints(el.source, el.target));
      });
      this.zoomFit();
    },
    startLasso() {
      const lassoTool = diagram.get('lassoTool') as any;
      lassoTool.activateSelection();
    },
    getViewport() {
      const viewbox = canvas.viewbox();
      return {
        x: viewbox.x, y: viewbox.y, width: viewbox.width,
        height: viewbox.height, scale: viewbox.scale,
      };
    },
    setViewportCenter(x, y) {
      const viewbox = canvas.viewbox();
      canvas.viewbox({
        x: x - viewbox.width / 2,
        y: y - viewbox.height / 2,
        width: viewbox.width,
        height: viewbox.height,
      });
    },
    getSceneSnapshot() {
      const elements: any[] = [];
      elementRegistry.forEach((el: any) => elements.push(el));
      return buildSceneSnapshot(elements, canvas.viewbox(),
        { w: container.clientWidth, h: container.clientHeight },
        (el) => {
          try {
            const gfx = canvas.getGraphics(el);
            let max = 0;
            gfx?.querySelectorAll('text').forEach((t: SVGTextElement) => {
              max = Math.max(max, t.getComputedTextLength());
            });
            return max;
          } catch { return 0; }
        });
    },
    destroy: () => diagram.destroy(),
  };
}
