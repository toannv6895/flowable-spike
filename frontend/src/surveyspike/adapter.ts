// Adapter schema riêng -> SurveyJS schema (spike thay amis renderer).
// Schema riêng vẫn là nguồn sự thật; file này là toàn bộ lớp dịch.
import {
  Condition, ConditionNode, FormComponent, FormSchema, Locale,
  layoutOffset, layoutSpan, resolveLabel,
} from '../formspike/schema';

export interface Choice { value: string; text: string }
/** Choices đã resolve sẵn (masterData/identity/SR) theo variable. */
export type ResolvedChoices = Record<string, Choice[]>;

const OPS: Record<string, string> = { eq: '=', ne: '<>', gt: '>', gte: '>=', lt: '<', lte: '<=' };

function literal(v: string | number | boolean): string {
  return typeof v === 'string' ? `'${v.replace(/'/g, "\\'")}'` : String(v);
}

export function conditionToSurvey(condition?: Condition): string | undefined {
  if (!condition) return undefined;
  if (typeof condition === 'string') {
    // Chuỗi trần/flw.* không dịch được sang DSL SurveyJS: ghi nhận giới hạn.
    throw new Error(`SurveyJS adapter: raw condition not supported: ${condition}`);
  }
  return node(condition);
}

function node(n: ConditionNode): string {
  switch (n.op) {
    case 'and': case 'or':
      return n.conditions.length
        ? `(${n.conditions.map(node).join(n.op === 'and' ? ' and ' : ' or ')})`
        : n.op === 'and' ? 'true' : 'false';
    case 'not': return `!(${node(n.condition)})`;
    case 'empty': return `{${n.variable}} empty`;
    case 'notEmpty': return `{${n.variable}} notempty`;
    case 'in': return `{${n.variable}} anyof [${n.values.map(literal).join(', ')}]`;
    default: return `{${n.variable}} ${OPS[n.op]} ${literal(n.value)}`;
  }
}

type El = Record<string, unknown>;

function base(c: FormComponent, locale: Locale): El {
  const el: El = {
    name: c.variable ?? c.id,
    title: resolveLabel(c.label, locale),
  };
  if (c.required) el.isRequired = true;
  const visibleIf = conditionToSurvey(c.visibleWhen);
  if (visibleIf) el.visibleIf = visibleIf;
  const requiredIf = conditionToSurvey(c.requiredWhen);
  if (requiredIf) el.requiredIf = requiredIf;
  const enableIf = conditionToSurvey(c.enabledWhen);
  if (enableIf) el.enableIf = enableIf;
  if (c.disabled) el.readOnly = true;
  if (c.placeholder) el.placeholder = resolveLabel(c.placeholder, locale);
  if (c.description) el.description = resolveLabel(c.description, locale);
  return el;
}

function choices(c: FormComponent, locale: Locale, resolved: ResolvedChoices): Choice[] {
  if (c.variable && resolved[c.variable]) return resolved[c.variable];
  const ds = c.datasource as { type?: string; kind?: string; options?: { label: never; value: string }[] } | undefined;
  if (ds && (ds.type === 'static' || ds.kind === 'static') && ds.options) {
    return ds.options.map((o) => ({ value: o.value, text: resolveLabel(o.label, locale) }));
  }
  return [];
}

export function componentToSurvey(
  c: FormComponent, locale: Locale, resolved: ResolvedChoices,
): El | null {
  const el = base(c, locale);
  switch (c.type) {
    case 'text': return { ...el, type: 'text' };
    case 'password': return { ...el, type: 'text', inputType: 'password' };
    case 'number': return { ...el, type: 'text', inputType: 'number' };
    case 'date': return { ...el, type: 'text', inputType: 'date' };
    case 'textarea': case 'richText': return { ...el, type: 'comment' };
    case 'hidden': return { ...el, type: 'text', visible: false };
    case 'select': case 'userPicker': case 'groupOfPeople':
      return { ...el, type: 'dropdown', choices: choices(c, locale, resolved) };
    case 'multiSelect':
      return { ...el, type: 'tagbox', choices: choices(c, locale, resolved) };
    case 'radio': return { ...el, type: 'radiogroup', choices: choices(c, locale, resolved) };
    case 'checkboxGroup':
      return { ...el, type: 'checkbox', choices: choices(c, locale, resolved) };
    case 'checkbox': return { ...el, type: 'boolean', renderAs: 'checkbox' };
    case 'switch': return { ...el, type: 'boolean', renderAs: 'switch' };
    case 'slider':
      return { ...el, type: 'rating', rateType: 'slider', rateMin: c.min ?? 0, rateMax: c.max ?? 100, rateStep: c.step ?? 1 };
    case 'file':
      return { ...el, type: 'file', storeDataAsText: false, allowMultiple: false, waitForUpload: true,
        maxSize: c.maxSize, acceptedTypes: c.accept };
    case 'signature': return { ...el, type: 'signaturepad' };
    case 'heading': return { type: 'html', name: c.id, html: `<h3>${resolveLabel(c.label, locale)}</h3>` };
    case 'label': case 'textDisplay':
      return { type: 'html', name: c.id, html: `<p>${resolveLabel(c.text ?? c.label, locale)}</p>` };
    case 'divider': return { type: 'html', name: c.id, html: '<hr/>' };
    case 'alert':
      return { type: 'html', name: c.id, html: `<div role="alert">${resolveLabel(c.text ?? c.label, locale)}</div>` };
    case 'image':
      return { type: 'image', name: c.id, imageLink: c.src, imageFit: 'contain' };
    case 'subform': {
      const template = (c.components ?? [])
        .map((child) => componentToSurvey(child, locale, resolved)).filter(Boolean);
      return c.repeat
        ? { ...el, type: 'paneldynamic', templateElements: template,
            panelAddText: locale === 'vi' ? 'Thêm dòng' : 'Add row' }
        : { ...el, type: 'panel', elements: template };
    }
    case 'panel': case 'modal': case 'accordion': case 'masterDetail':
      return { ...el, type: 'panel',
        elements: (c.components ?? c.sections?.flatMap((s) => s.components) ?? [])
          .map((child) => componentToSurvey(child, locale, resolved)).filter(Boolean) };
    case 'tabs':
      return { ...el, type: 'panel', elements: (c.tabs ?? []).flatMap((t) =>
        t.components.map((child) => componentToSurvey(child, locale, resolved)).filter(Boolean)) };
    default:
      // badge/progress/chart/actionButton/validationPanel/list/queryTable/
      // documentGallery/pdfViewer/iframe/textList/blankSpace: chưa map.
      return null;
  }
}

/** Đóng hàng theo span/offset: width % + startWithNewLine; offset -> spacer html. */
export function layoutElements(
  components: FormComponent[], locale: Locale, resolved: ResolvedChoices,
): El[] {
  const out: El[] = [];
  let rowUsed = 0;
  for (const c of components) {
    const el = componentToSurvey(c, locale, resolved);
    if (!el) continue;
    const span = layoutSpan(c);
    const offset = layoutOffset(c);
    if (rowUsed + offset + span > 12) rowUsed = 0;
    if (offset > 0) {
      out.push({ type: 'html', name: `${c.id}-offset`, html: '<span></span>',
        width: `${(offset / 12) * 100}%`, startWithNewLine: rowUsed === 0 });
      rowUsed += offset;
    }
    el.width = `${(span / 12) * 100}%`;
    el.startWithNewLine = rowUsed === 0;
    rowUsed = rowUsed + span >= 12 ? 0 : rowUsed + span;
    out.push(el);
  }
  return out;
}

export function formToSurvey(
  schema: FormSchema, locale: Locale, resolved: ResolvedChoices = {},
): Record<string, unknown> {
  const wizard = schema.components.find((c) => c.type === 'wizard');
  const pages = wizard?.steps?.length
    ? wizard.steps.map((step, i) => ({
        name: `step${i + 1}`, title: resolveLabel(step.label, locale),
        elements: layoutElements(step.components, locale, resolved),
      }))
    : [{ name: 'page1', elements: layoutElements(schema.components, locale, resolved) }];
  return {
    title: resolveLabel(schema.name, locale),
    locale: locale === 'vi' ? 'vi' : 'en',
    showQuestionNumbers: 'off',
    checkErrorsMode: 'onNextPage',
    showCompletePage: false,
    pages,
  };
}
