// Xuất token một chiều DS_TOKENS -> W3C DTCG JSON (Sailwind
// learnings, lát dtcg 2026-12-25). DS_TOKENS trong designSystem.ts
// vẫn là nguồn duy nhất; file tokens.dtcg.json cạnh file này là bản
// xuất (projection) cho plugin/tool ngoài, KHÔNG phải nguồn thứ hai
// và không được sửa tay — test sinh-lại-diff-rỗng chặn drift.
//
// Adopt-vs-build: adopt format DTCG ($type/$value, alias {path},
// color/dimension theo bản ổn định 2025.10). Chưa adopt Style
// Dictionary (Apache-2.0, dev-only) vì hiện chỉ xuất một chiều một
// nền tảng web; chỉ adopt khi cần transform đa nền tảng thật
// (iOS/Android/CSS nhiều theme). Exporter/validator thuần dưới đây
// không thêm dependency runtime, không đổi giá trị token nào
// (computed diff = 0), không nạp token từ ngoài vào runtime.
import { DS_TOKENS } from '../designSystem';

export type DtcgType =
  | 'color' | 'dimension' | 'fontFamily' | 'fontWeight' | 'duration'
  | 'cubicBezier' | 'number' | 'strokeStyle' | 'border' | 'transition'
  | 'shadow' | 'gradient' | 'typography';

export interface DtcgColorValue {
  colorSpace: 'srgb';
  components: [number, number, number];
  alpha?: number;
  hex?: string;
}

export interface DtcgDimensionValue {
  value: number;
  unit: 'px' | 'rem';
}

export type DtcgValue =
  | string | number | DtcgColorValue | DtcgDimensionValue
  | Record<string, unknown> | unknown[];

export interface DtcgNode {
  $type?: DtcgType;
  $value?: DtcgValue;
  $description?: string;
  [key: string]: unknown;
}

export type DtcgDocument = Record<string, DtcgNode>;

export interface DtcgIssue {
  path: string;
  code: string;
  message: string;
}

export interface ContrastPair {
  foreground: string;
  background: string;
  min: number;
}

/**
 * Bảng mapping semantic role -> token thật, MỘT nguồn duy nhất:
 * exporter sinh nhóm `semantic` từ bảng này, docs/test đối chiếu
 * cùng bảng. Role khớp enum Tone của registry (standard/accent/
 * positive/negative/warning/secondary); plugin chỉ nhận role,
 * không hardcode màu. Mọi đích đều là token đang render thật.
 */
export const SEMANTIC_TOKEN_ROLES = {
  standard: 'color.text',
  accent: 'color.primary',
  positive: 'color.success',
  negative: 'color.danger',
  warning: 'color.warning',
  secondary: 'color.textMuted',
  background: 'color.bg',
  surface: 'color.surface',
  surfaceSubtle: 'color.surface2',
  onAccent: 'color.surface',
  border: 'color.borderSubtle',
  frame: 'color.frame',
} as const;

export type SemanticTokenRole = keyof typeof SEMANTIC_TOKEN_ROLES;

/** Cặp chữ/nền phải đạt AA (chữ thường 4.5:1) trên token thật. */
export const DTCG_CONTRAST_PAIRS: ContrastPair[] = [
  { foreground: 'semantic.standard', background: 'semantic.surface', min: 4.5 },
  { foreground: 'semantic.standard', background: 'semantic.background', min: 4.5 },
  { foreground: 'semantic.secondary', background: 'semantic.surface', min: 4.5 },
  { foreground: 'semantic.accent', background: 'semantic.surface', min: 4.5 },
  { foreground: 'semantic.onAccent', background: 'semantic.accent', min: 4.5 },
  { foreground: 'semantic.positive', background: 'color.successBg', min: 4.5 },
  { foreground: 'semantic.negative', background: 'color.dangerBg', min: 4.5 },
  { foreground: 'semantic.warning', background: 'color.warningBg', min: 4.5 },
];

const KNOWN_TYPES = new Set<string>([
  'color', 'dimension', 'fontFamily', 'fontWeight', 'duration',
  'cubicBezier', 'number', 'strokeStyle', 'border', 'transition',
  'shadow', 'gradient', 'typography',
]);

const ALIAS_RE = /^\{([^{}]+)\}$/;

function round4(n: number): number {
  return Math.round(n * 10000) / 10000;
}

/** '#0e7490' | 'rgba(82,97,108,.55)' -> color object DTCG 2025.10. */
export function dtcgColor(css: string): DtcgColorValue {
  const hex = /^#([0-9a-f]{6})$/i.exec(css.trim());
  if (hex) {
    const [r, g, b] = [0, 2, 4].map(
      (i) => parseInt(hex[1].slice(i, i + 2), 16) / 255);
    return {
      colorSpace: 'srgb',
      components: [round4(r), round4(g), round4(b)],
      hex: css.trim().toLowerCase(),
    };
  }
  const rgba = /^rgba?\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*(?:,\s*([\d.]+)\s*)?\)$/
    .exec(css.trim());
  if (rgba) {
    const value: DtcgColorValue = {
      colorSpace: 'srgb',
      components: [
        round4(Number(rgba[1]) / 255),
        round4(Number(rgba[2]) / 255),
        round4(Number(rgba[3]) / 255),
      ],
    };
    if (rgba[4] !== undefined) value.alpha = Number(rgba[4]);
    return value;
  }
  throw new Error(`Không xuất được màu token: ${css}`);
}

function colorGroup(
  entries: Record<string, string>, description: string,
): DtcgNode {
  const group: DtcgNode = { $type: 'color', $description: description };
  for (const [name, css] of Object.entries(entries)) {
    group[name] = { $value: dtcgColor(css) } satisfies DtcgNode;
  }
  return group;
}

function dimensionGroup(
  entries: Record<string, number>, description: string,
): DtcgNode {
  const group: DtcgNode = { $type: 'dimension', $description: description };
  for (const [name, px] of Object.entries(entries)) {
    group[name] = {
      $value: { value: px, unit: 'px' } satisfies DtcgDimensionValue,
    } satisfies DtcgNode;
  }
  return group;
}

/**
 * Sinh tài liệu DTCG từ DS_TOKENS. Thuần + tất định (thứ tự khóa
 * theo DS_TOKENS) để sinh lại luôn ra cùng một byte stream.
 */
export function exportDtcgTokens(
  tokens: typeof DS_TOKENS = DS_TOKENS,
): DtcgDocument {
  const chart: Record<string, string> = {};
  tokens.chart.forEach((css, i) => { chart[String(i + 1)] = css; });
  const semantic: DtcgNode = {
    $type: 'color',
    $description: 'Semantic role trỏ về token thật đang render; '
      + 'sinh từ SEMANTIC_TOKEN_ROLES, không sửa tay.',
  };
  for (const [role, target] of Object.entries(SEMANTIC_TOKEN_ROLES)) {
    semantic[role] = { $value: `{${target}}` } satisfies DtcgNode;
  }
  return {
    color: colorGroup(
      { ...tokens.color },
      'Palette màu đang render, xuất từ DS_TOKENS.color.'),
    chart: colorGroup(chart, 'Palette biểu đồ 8 màu (DS_TOKENS.chart).'),
    radius: dimensionGroup(
      { ...tokens.radius }, 'Bo góc (DS_TOKENS.radius).'),
    control: dimensionGroup(
      { ...tokens.control }, 'Chiều cao control (DS_TOKENS.control).'),
    font: dimensionGroup(
      { ...tokens.font }, 'Cỡ chữ (DS_TOKENS.font).'),
    space: dimensionGroup(
      Object.fromEntries(
        Object.entries(tokens.space).map(([k, v]) => [k, v])),
      'Thang khoảng cách (DS_TOKENS.space).'),
    focus: dimensionGroup(
      { ...tokens.focus }, 'Focus ring (DS_TOKENS.focus).'),
    target: dimensionGroup(
      { ...tokens.target }, 'Sàn vùng chạm (DS_TOKENS.target).'),
    layout: dimensionGroup(
      { ...tokens.layout }, 'Bề rộng panel builder (DS_TOKENS.layout).'),
    semantic,
  };
}

/** Byte stream chuẩn của tokens.dtcg.json (diff rỗng khi sinh lại). */
export function serializeDtcg(doc: DtcgDocument): string {
  return `${JSON.stringify(doc, null, 2)}\n`;
}

interface FlatToken {
  path: string;
  type?: string;
  value: DtcgValue;
}

function isRecord(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v);
}

function flatten(
  doc: unknown, issues: DtcgIssue[],
): Map<string, FlatToken> {
  const tokens = new Map<string, FlatToken>();
  const walk = (node: unknown, path: string, inherited?: string) => {
    if (!isRecord(node)) {
      issues.push({
        path, code: 'not-object',
        message: 'Nhóm/token phải là object JSON.',
      });
      return;
    }
    const type = typeof node.$type === 'string' ? node.$type : inherited;
    if (node.$type !== undefined && !KNOWN_TYPES.has(String(node.$type))) {
      issues.push({
        path, code: 'unknown-type',
        message: `$type không thuộc DTCG: ${String(node.$type)}`,
      });
    }
    const children = Object.keys(node).filter((k) => !k.startsWith('$'));
    for (const name of children) {
      if (name.includes('.') || name.includes('{') || name.includes('}')) {
        issues.push({
          path: path ? `${path}.${name}` : name, code: 'bad-name',
          message: 'Tên token/nhóm không được chứa . { } (cú pháp alias).',
        });
      }
    }
    if ('$value' in node) {
      if (children.length > 0) {
        issues.push({
          path, code: 'token-with-children',
          message: 'Token (có $value) không được chứa token/nhóm con.',
        });
      }
      if (!type) {
        issues.push({
          path, code: 'missing-type',
          message: 'Token thiếu $type và không kế thừa từ nhóm cha.',
        });
      }
      tokens.set(path, {
        path, type, value: node.$value as DtcgValue,
      });
      return;
    }
    for (const name of children) {
      walk(node[name], path ? `${path}.${name}` : name, type);
    }
  };
  walk(doc, '');
  return tokens;
}

function aliasTarget(value: DtcgValue): string | null {
  if (typeof value !== 'string') return null;
  const m = ALIAS_RE.exec(value);
  return m ? m[1] : null;
}

/** Giải alias tới giá trị cuối; ném lỗi khi đích thiếu/vòng lặp. */
export function resolveDtcgValue(
  doc: DtcgDocument, path: string,
): DtcgValue {
  const tokens = flatten(doc, []);
  const seen = new Set<string>();
  let current = path;
  for (;;) {
    if (seen.has(current)) {
      throw new Error(`Alias vòng lặp tại ${current}`);
    }
    seen.add(current);
    const token = tokens.get(current);
    if (!token) throw new Error(`Không có token ${current}`);
    const target = aliasTarget(token.value);
    if (!target) return token.value;
    current = target;
  }
}

type Rgba = [number, number, number, number];

/** Màu DTCG (object 2025.10, hex hoặc rgba chuỗi) -> [r,g,b,a] 0..1. */
export function dtcgColorRgba(value: DtcgValue): Rgba | null {
  if (typeof value === 'string') {
    try {
      return dtcgColorRgba(dtcgColor(value));
    } catch {
      return null;
    }
  }
  if (isRecord(value) && value.colorSpace === 'srgb'
    && Array.isArray(value.components) && value.components.length === 3
    && value.components.every(
      (c) => typeof c === 'number' && c >= 0 && c <= 1)) {
    const alpha = typeof value.alpha === 'number' ? value.alpha : 1;
    if (alpha < 0 || alpha > 1) return null;
    const [r, g, b] = value.components as number[];
    return [r, g, b, alpha];
  }
  return null;
}

function luminance([r, g, b]: Rgba): number {
  const lin = (c: number) => (c <= 0.03928 ? c / 12.92
    : ((c + 0.055) / 1.055) ** 2.4);
  return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
}

function compositeOver(fg: Rgba, bg: Rgba): Rgba {
  const a = fg[3];
  return [
    fg[0] * a + bg[0] * (1 - a),
    fg[1] * a + bg[1] * (1 - a),
    fg[2] * a + bg[2] * (1 - a),
    1,
  ];
}

/** Tỉ lệ tương phản WCAG giữa hai màu DTCG; null nếu không phải màu. */
export function dtcgContrastRatio(
  foreground: DtcgValue, background: DtcgValue,
): number | null {
  const fg = dtcgColorRgba(foreground);
  const bgRaw = dtcgColorRgba(background);
  if (!fg || !bgRaw) return null;
  const bg = compositeOver(bgRaw, [1, 1, 1, 1]);
  const fgFlat = compositeOver(fg, bg);
  const [a, b] = [luminance(fgFlat), luminance(bg)];
  return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
}

function checkValueShape(token: FlatToken, issues: DtcgIssue[]): void {
  const { path, type, value } = token;
  const bad = (message: string) => issues.push({
    path, code: 'bad-value', message,
  });
  switch (type) {
    case 'color':
      if (!dtcgColorRgba(value)) {
        bad('Màu phải là {colorSpace:"srgb",components:[r,g,b]} '
          + 'hoặc chuỗi hex/rgba.');
      }
      break;
    case 'dimension':
      if (!(isRecord(value) && typeof value.value === 'number'
        && (value.unit === 'px' || value.unit === 'rem'))) {
        bad('Dimension phải là {value:number, unit:"px"|"rem"}.');
      }
      break;
    case 'number':
    case 'fontWeight':
      if (typeof value !== 'number') bad(`${type} phải là số.`);
      break;
    case 'fontFamily':
      if (!(typeof value === 'string'
        || (Array.isArray(value)
          && value.every((v) => typeof v === 'string')))) {
        bad('fontFamily phải là chuỗi hoặc mảng chuỗi.');
      }
      break;
    case 'duration':
      if (!(isRecord(value) && typeof value.value === 'number'
        && (value.unit === 'ms' || value.unit === 's'))) {
        bad('Duration phải là {value:number, unit:"ms"|"s"}.');
      }
      break;
    case 'cubicBezier':
      if (!(Array.isArray(value) && value.length === 4
        && value.every((v) => typeof v === 'number'))) {
        bad('cubicBezier phải là mảng 4 số.');
      }
      break;
    default:
      break;
  }
}

/**
 * Validate tài liệu DTCG: cấu trúc/$type kế thừa, hình dạng giá trị
 * theo type, alias tồn tại + đúng type + không vòng lặp, và contrast
 * của các cặp chữ/nền được khai. Fail-closed: mọi vấn đề đều thành
 * issue, không im lặng bỏ qua. Dùng cho bản xuất hiện tại và cho
 * cổng import sau này (import runtime ngoài phạm vi đợt này).
 */
export function validateDtcg(
  doc: unknown, contrastPairs: ContrastPair[] = [],
): DtcgIssue[] {
  const issues: DtcgIssue[] = [];
  const tokens = flatten(doc, issues);
  for (const token of tokens.values()) {
    const target = aliasTarget(token.value);
    if (target) {
      const dest = tokens.get(target);
      if (!dest) {
        issues.push({
          path: token.path, code: 'dangling-alias',
          message: `Alias trỏ token không tồn tại: {${target}}`,
        });
      } else if (token.type && dest.type && token.type !== dest.type) {
        issues.push({
          path: token.path, code: 'alias-type-mismatch',
          message: `Alias ${token.type} trỏ token ${dest.type}: {${target}}`,
        });
      }
      // Vòng lặp: đi theo chuỗi alias, gặp lại chính mình là lỗi.
      const seen = new Set<string>([token.path]);
      let current = target;
      while (tokens.has(current)) {
        if (seen.has(current)) {
          issues.push({
            path: token.path, code: 'alias-cycle',
            message: `Alias vòng lặp qua ${current}.`,
          });
          break;
        }
        seen.add(current);
        const next = aliasTarget(tokens.get(current)!.value);
        if (!next) break;
        current = next;
      }
    } else {
      checkValueShape(token, issues);
    }
  }
  for (const pair of contrastPairs) {
    const fg = tokens.get(pair.foreground);
    const bg = tokens.get(pair.background);
    if (!fg || !bg) {
      issues.push({
        path: pair.foreground, code: 'contrast-missing-token',
        message: `Cặp contrast thiếu token: ${pair.foreground} / `
          + `${pair.background}`,
      });
      continue;
    }
    try {
      const ratio = dtcgContrastRatio(
        resolveDtcgValue(doc as DtcgDocument, pair.foreground),
        resolveDtcgValue(doc as DtcgDocument, pair.background));
      if (ratio === null || ratio < pair.min) {
        issues.push({
          path: pair.foreground, code: 'contrast',
          message: `${pair.foreground} trên ${pair.background} đạt `
            + `${ratio === null ? '?' : ratio.toFixed(2)}:1, `
            + `cần >= ${pair.min}:1.`,
        });
      }
    } catch (e) {
      issues.push({
        path: pair.foreground, code: 'contrast-unresolvable',
        message: e instanceof Error ? e.message : String(e),
      });
    }
  }
  return issues;
}
