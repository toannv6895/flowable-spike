import { DeleteOutlined, PlusOutlined } from '@ant-design/icons';
import { t as tr } from '../../i18n';
import { Btn, CheckboxField, SelectField, TextField } from '../../ui';
import {
  FormComponent, Locale, QueryField, QueryFieldType,
} from '../../formspike/schema';
import {
  RICH_TEXT_TOOLS, resolveQueryConfig, resolveRichTextConfig,
  resolveWizardConfig,
} from '../../formspike/p0eElements';
import { localizedValue, withLocalizedValue } from '../../formspike/builder';

// Panel thuộc tính builder cho richText/queryBuilder/wizard: chỉ sửa
// schema canonical, không lộ cấu hình nội bộ của thư viện adapter.

type Patch = (patch: Partial<FormComponent>) => void;

const TOOL_LABEL_KEYS = {
  bold: 'element.richBold', italic: 'element.richItalic',
  underline: 'element.richUnderline', strike: 'element.richStrike',
  heading2: 'element.richHeading2', heading3: 'element.richHeading3',
  bulletList: 'element.richBulletList', orderedList: 'element.richOrderedList',
  blockquote: 'element.richBlockquote', codeBlock: 'element.richCodeBlock',
  link: 'element.richLink', undo: 'element.richUndo', redo: 'element.richRedo',
} as const;

export function RichTextPropertyEditor({ component, onPatch }: {
  component: FormComponent; onPatch: Patch;
}) {
  const cfg = component.richText ?? {};
  const resolved = resolveRichTextConfig(component);
  const set = (patch: Partial<NonNullable<FormComponent['richText']>>) =>
    onPatch({ richText: { ...cfg, ...patch } });
  return (
    <div className="field">
      <label>{tr('element.toolbar')}</label>
      <div className="p0e-prop-checks">
        {RICH_TEXT_TOOLS.map((tool) => (
          <CheckboxField key={tool} className="builder-check"
            label={tr(TOOL_LABEL_KEYS[tool])}
            checked={resolved.toolbar.includes(tool)}
            onChange={(event) => {
              const next = event.target.checked
                ? RICH_TEXT_TOOLS.filter(
                    (t) => t === tool || resolved.toolbar.includes(t))
                : resolved.toolbar.filter((t) => t !== tool);
              set({ toolbar: next.length ? [...next] : undefined });
            }} />
        ))}
      </div>
      <div className="grid-2">
        <div className="field">
          <label htmlFor="prop-rich-max">{tr('element.maxLength')}</label>
          <TextField id="prop-rich-max" type="number" min={1}
            value={cfg.maxLength ?? ''}
            onChange={(event) => set({
              maxLength: event.target.value
                ? Number(event.target.value) : undefined,
            })} />
        </div>
        <div className="field">
          <label htmlFor="prop-rich-height">{tr('element.minHeight')}</label>
          <TextField id="prop-rich-height" type="number" min={64} max={480}
            value={cfg.minHeight ?? 120}
            onChange={(event) => set({
              minHeight: event.target.value
                ? Number(event.target.value) : undefined,
            })} />
        </div>
      </div>
      <CheckboxField className="builder-check" label={tr('element.sensitive')}
        checked={Boolean(cfg.sensitive)}
        onChange={(event) => set({
          sensitive: event.target.checked || undefined,
        })} />
    </div>
  );
}

export function QueryBuilderPropertyEditor({ component, onPatch }: {
  component: FormComponent; onPatch: Patch;
}) {
  const cfg = component.queryBuilder ?? { fields: [] };
  const resolved = resolveQueryConfig(component);
  const set = (patch: Partial<NonNullable<FormComponent['queryBuilder']>>) =>
    onPatch({ queryBuilder: { ...cfg, ...patch } });
  const setField = (index: number, patch: Partial<QueryField>) =>
    set({
      fields: resolved.fields.map((f, i) =>
        i === index ? { ...f, ...patch } : f),
    });
  return (
    <div className="field">
      <label>{tr('element.fieldName')} / {tr('element.fieldLabel')}</label>
      {resolved.fields.map((field, index) => (
        <div key={index} className="builder-option">
          <TextField aria-label={tr('element.fieldName')} value={field.name}
            onChange={(event) => setField(index,
              { name: event.target.value })} />
          <TextField aria-label={tr('element.fieldLabel')}
            value={localizedValue(field.label, 'vi')}
            onChange={(event) => setField(index, {
              label: withLocalizedValue(field.label, 'vi',
                event.target.value),
            })} />
          <SelectField aria-label={tr('element.fieldType')} value={field.type}
            onChange={(event) => setField(index, {
              type: event.target.value as QueryFieldType,
              operators: undefined,
              options: event.target.value === 'select'
                ? field.options ?? [
                    { label: { vi: 'Mở', en: 'Open' }, value: 'open' },
                    { label: { vi: 'Đóng', en: 'Closed' }, value: 'closed' },
                  ]
                : undefined,
            })}>
            <option value="text">text</option>
            <option value="number">number</option>
            <option value="date">date</option>
            <option value="boolean">boolean</option>
            <option value="select">select</option>
          </SelectField>
          <Btn variant="ghost" size="sm"
            aria-label={tr('element.queryRemoveRule')}
            onClick={() => set({
              fields: resolved.fields.filter((_, i) => i !== index),
            })}>
            <DeleteOutlined />
          </Btn>
        </div>
      ))}
      <Btn variant="secondary" size="sm" onClick={() => set({
        fields: [...resolved.fields, {
          name: `field${resolved.fields.length + 1}`,
          label: { vi: 'Trường mới', en: 'New field' }, type: 'text',
        }],
      })}>
        <PlusOutlined /> {tr('element.addField')}
      </Btn>
      <div className="grid-2">
        <div className="field">
          <label htmlFor="prop-query-depth">{tr('element.maxDepth')}</label>
          <TextField id="prop-query-depth" type="number" min={1} max={5}
            value={cfg.maxDepth ?? 3}
            onChange={(event) => set({
              maxDepth: event.target.value
                ? Number(event.target.value) : undefined,
            })} />
        </div>
        <div className="field">
          <label htmlFor="prop-query-rules">{tr('element.maxRules')}</label>
          <TextField id="prop-query-rules" type="number" min={1} max={100}
            value={cfg.maxRules ?? 50}
            onChange={(event) => set({
              maxRules: event.target.value
                ? Number(event.target.value) : undefined,
            })} />
        </div>
      </div>
      <CheckboxField className="builder-check" label={tr('element.allowGroups')}
        checked={resolved.allowGroups}
        onChange={(event) => set({ allowGroups: event.target.checked })} />
      <CheckboxField className="builder-check" label={tr('element.sensitive')}
        checked={Boolean(cfg.sensitive)}
        onChange={(event) => set({
          sensitive: event.target.checked || undefined,
        })} />
    </div>
  );
}

export function WizardPropertyEditor({ component, locale, onPatch }: {
  component: FormComponent; locale: Locale; onPatch: Patch;
}) {
  const cfg = component.wizard ?? {};
  const resolved = resolveWizardConfig(component);
  const set = (patch: Partial<NonNullable<FormComponent['wizard']>>) =>
    onPatch({ wizard: { ...cfg, ...patch } });
  void locale;
  return (
    <div className="field">
      <div className="field">
        <label htmlFor="prop-wizard-orientation">
          {tr('element.orientation')}
        </label>
        <SelectField id="prop-wizard-orientation"
          value={resolved.orientation}
          onChange={(event) => set({
            orientation: event.target.value as 'horizontal' | 'vertical',
          })}>
          <option value="horizontal">{tr('element.horizontal')}</option>
          <option value="vertical">{tr('element.vertical')}</option>
        </SelectField>
      </div>
      <CheckboxField className="builder-check" label={tr('element.allowJump')}
        checked={resolved.allowJump}
        onChange={(event) => set({ allowJump: event.target.checked })} />
      <CheckboxField className="builder-check" label={tr('element.showProgress')}
        checked={resolved.showProgress}
        onChange={(event) => set({ showProgress: event.target.checked })} />
      <CheckboxField className="builder-check"
        label={tr('element.validateOnNext')}
        checked={resolved.validateOnNext}
        onChange={(event) => set({
          validateOnNext: event.target.checked,
        })} />
      <div className="grid-2">
        <div className="field">
          <label htmlFor="prop-wizard-next">{tr('element.nextLabel')}</label>
          <TextField id="prop-wizard-next"
            value={localizedValue(cfg.nextLabel, 'vi')}
            onChange={(event) => set({
              nextLabel: event.target.value
                ? withLocalizedValue(cfg.nextLabel, 'vi', event.target.value)
                : undefined,
            })} />
        </div>
        <div className="field">
          <label htmlFor="prop-wizard-back">{tr('element.backLabel')}</label>
          <TextField id="prop-wizard-back"
            value={localizedValue(cfg.backLabel, 'vi')}
            onChange={(event) => set({
              backLabel: event.target.value
                ? withLocalizedValue(cfg.backLabel, 'vi', event.target.value)
                : undefined,
            })} />
        </div>
      </div>
    </div>
  );
}
