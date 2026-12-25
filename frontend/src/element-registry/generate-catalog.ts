// Sinh docs component/prop/type từ Element Registry (một nguồn).
// Chạy bằng script (esbuild bundle rồi node), không chạy runtime,
// không vào bundle production. Sửa tay file sinh = drift, test chặn.
import { ELEMENT_REGISTRY } from './index';
import { REGISTRY_MESSAGES } from './i18n';
import { REGISTRY_VERSION, type ElementMeta } from './types';

export interface CatalogEntry {
  type: string;
  version: string;
  kind: ElementMeta['kind'];
  category: ElementMeta['category'];
  label: { vi: string; en: string };
  description: { vi: string; en: string };
  valueType: ElementMeta['valueType'];
  binding: ElementMeta['binding'];
  scope: ElementMeta['scope'];
  paletteOrder: number | null;
  props: Array<{
    key: string;
    control: string;
    label: { vi: string; en: string };
    enumValues: readonly (string | number)[] | null;
    default: unknown;
    required: boolean;
    deprecated: ElementMeta['props'][number]['deprecated'] | null;
  }>;
  items: { itemKind: string; containerKey: string; props: string[] } | null;
  events: string[];
  states: readonly string[];
  a11y: { keyboard: boolean; notes: { vi: string; en: string } };
  deprecated: ElementMeta['deprecated'] | null;
}

function text(key: string): { vi: string; en: string } {
  const vi = REGISTRY_MESSAGES.vi as Readonly<Record<string, string>>;
  const en = REGISTRY_MESSAGES.en as Readonly<Record<string, string>>;
  return { vi: vi[key] ?? key, en: en[key] ?? key };
}

export function buildCatalog(
  registry: readonly ElementMeta[] = ELEMENT_REGISTRY,
): { registryVersion: string; count: number; elements: CatalogEntry[] } {
  return {
    registryVersion: REGISTRY_VERSION,
    count: registry.length,
    elements: registry.map((meta) => ({
      type: meta.type,
      version: meta.version,
      kind: meta.kind,
      category: meta.category,
      label: text(meta.labelKey),
      description: text(meta.descriptionKey),
      valueType: meta.valueType,
      binding: meta.binding,
      scope: meta.scope,
      paletteOrder: meta.paletteOrder ?? null,
      props: meta.props.map((p) => ({
        key: p.key,
        control: p.control,
        label: text(p.labelKey),
        enumValues: p.enumValues ?? null,
        default: p.default ?? null,
        required: p.required === true,
        deprecated: p.deprecated ?? null,
      })),
      items: meta.items
        ? {
            itemKind: meta.items.itemKind,
            containerKey: meta.items.containerKey,
            props: meta.items.props.map((p) => p.key),
          }
        : null,
      events: meta.events.map((e) => e.name),
      states: meta.states,
      a11y: { keyboard: meta.a11y.keyboard, notes: text(meta.a11y.notesKey) },
      deprecated: meta.deprecated ?? null,
    })),
  };
}

export function renderCatalogJson(): string {
  return `${JSON.stringify(buildCatalog(), null, 2)}\n`;
}

export function renderCatalogMarkdown(): string {
  const catalog = buildCatalog();
  const lines: string[] = [
    '# Element catalog (generated)',
    '',
    `Registry version: ${catalog.registryVersion} · Elements: ${catalog.count}`,
    '',
    'Generated from `frontend/src/element-registry` — do not edit by hand.',
    '',
  ];
  for (const el of catalog.elements) {
    lines.push(`## ${el.type} — ${el.label.en} / ${el.label.vi}`, '');
    lines.push(
      `- kind: ${el.kind} · category: ${el.category} · valueType: ${el.valueType}`
      + ` · binding: ${el.binding} · scope: ${el.scope} · version: ${el.version}`,
    );
    if (el.items) {
      lines.push(`- items: ${el.items.itemKind} in \`${el.items.containerKey}\``
        + ` (${el.items.props.join(', ')})`);
    }
    if (el.events.length) lines.push(`- events: ${el.events.join(', ')}`);
    lines.push(`- states: ${el.states.join(', ')}`);
    lines.push(`- a11y keyboard: ${el.a11y.keyboard ? 'yes' : 'no'} — ${el.a11y.notes.en}`);
    lines.push('', '| prop | control | enum | default | required | deprecated |',
      '|---|---|---|---|---|---|');
    for (const p of el.props) {
      lines.push(`| ${p.key} | ${p.control} | ${p.enumValues ? p.enumValues.join(' \\| ') : ''}`
        + ` | ${p.default === null ? '' : JSON.stringify(p.default)}`
        + ` | ${p.required ? 'yes' : ''}`
        + ` | ${p.deprecated ? `since ${p.deprecated.since}, use ${p.deprecated.replacedBy ?? ''}` : ''} |`);
    }
    lines.push('');
  }
  return `${lines.join('\n')}\n`;
}

// Entry point khi chạy bằng script: node <bundle> <outDir>
declare const process: { argv: string[] } | undefined;
if (typeof process !== 'undefined' && process.argv[2]) {
  const outDir = process.argv[2];
  void import('node:fs').then((fs) => {
    fs.mkdirSync(outDir, { recursive: true });
    fs.writeFileSync(`${outDir}/element-catalog.json`, renderCatalogJson());
    fs.writeFileSync(`${outDir}/element-catalog.md`, renderCatalogMarkdown());
  });
}
