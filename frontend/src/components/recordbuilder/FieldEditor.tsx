import { useLocale } from '../../i18n';
import {
  Btn, CheckboxField, IconBtn, SelectField, TextField,
} from '../../ui';
import { CanonicalIcon } from '../../icons';
import type {
  DictionarySummary, RecordFieldDef, RecordTypeDefinition,
} from '../../api/recordBuilder';
import {
  applyFieldChoice, computedExpression, fieldChoiceOf, slugifyCode,
  type FieldChoice,
} from './builderLogic';
import { builderLabel, localizedLabel } from './labels';

/**
 * Soạn một trường bằng form (hợp đồng §4.2): nhãn, kiểu chọn từ
 * danh mục, cờ bắt buộc/duy nhất/tìm kiếm/tổng hợp; sensitive là
 * mục riêng có cảnh báo và khoá theo quyền designer/admin.
 * Tính toán/rollup/biến động dựng bằng chọn nguồn + phép.
 */
export interface FieldEditorProps {
  field: RecordFieldDef;
  types: RecordTypeDefinition[];
  dictionaries: DictionarySummary[];
  dictionaryKey: string | null;
  canDesign: boolean;
  onChange: (field: RecordFieldDef) => void;
  onRemove: () => void;
  onMove: (direction: -1 | 1) => void;
}

const CHOICES: { value: FieldChoice; labelKey: Parameters<typeof builderLabel>[1] }[] = [
  { value: 'text', labelKey: 'typeText' },
  { value: 'decimal', labelKey: 'typeDecimal' },
  { value: 'integer', labelKey: 'typeInteger' },
  { value: 'date', labelKey: 'typeDate' },
  { value: 'boolean', labelKey: 'typeBoolean' },
  { value: 'enum', labelKey: 'typeEnum' },
  { value: 'reference', labelKey: 'typeReference' },
  { value: 'child', labelKey: 'typeChild' },
  { value: 'relation', labelKey: 'typeRelation' },
];

export function FieldEditor({
  field, types, dictionaries, dictionaryKey, canDesign,
  onChange, onRemove, onMove,
}: FieldEditorProps) {
  const locale = useLocale();
  const t = (key: Parameters<typeof builderLabel>[1]) =>
    builderLabel(locale, key);
  const choice = fieldChoiceOf(field);
  const dictionary = dictionaries.find((d) => d.key === dictionaryKey);
  const enumTypes = (dictionary?.types ?? [])
    .filter((type) => type.kind === 'enum');
  const set = (patch: Partial<RecordFieldDef>) =>
    onChange({ ...field, ...patch });
  const securityToggle = (
    label: string, checked: boolean,
    apply: (value: boolean) => void, hint?: string,
  ) => (
    <CheckboxField
      label={label}
      hint={canDesign ? hint : t('designerOnly')}
      checked={checked}
      disabled={!canDesign}
      onChange={(event) => apply(event.target.checked)}
    />
  );

  return (
    <div className="rb-card">
      <div className="rb-row">
        <div className="rb-grow">
          <TextField
            label={`${t('label')} (VI)`}
            value={field.labels.vi ?? ''}
            onChange={(event) => {
              const vi = event.target.value;
              const labels = { ...field.labels, vi };
              onChange({
                ...field, labels,
                name: field.name || slugifyCode(vi),
              });
            }}
          />
        </div>
        <div className="rb-grow">
          <TextField
            label={`${t('label')} (EN)`}
            value={field.labels.en ?? ''}
            onChange={(event) => set({
              labels: { ...field.labels, en: event.target.value },
            })}
          />
        </div>
        <IconBtn
          label={t('moveUp')} dataIcon="chevronUp"
          icon={<CanonicalIcon action="chevronUp" />}
          onClick={() => onMove(-1)}
        />
        <IconBtn
          label={t('moveDown')} dataIcon="chevronDown"
          icon={<CanonicalIcon action="chevronDown" />}
          onClick={() => onMove(1)}
        />
        <IconBtn
          label={t('remove')} dataIcon="trash" danger
          icon={<CanonicalIcon action="trash" />}
          onClick={onRemove}
        />
      </div>
      <div className="rb-grid">
        <TextField
          label={t('code')} value={field.name} hint={t('fieldNameHint')}
          onChange={(event) => set({ name: slugifyCode(event.target.value) })}
        />
        <SelectField
          label={t('kind')} value={choice}
          options={CHOICES.map((item) => ({
            value: item.value, label: t(item.labelKey),
          }))}
          onChange={(event) => onChange(applyFieldChoice(
            field, event.target.value as FieldChoice,
            enumTypes[0]?.name))}
        />
        {choice === 'enum' && (
          <SelectField
            label={t('typeEnum')} value={field.typeRef ?? ''}
            placeholder={t('typeEnum')}
            options={enumTypes.map((type) => ({
              value: type.name,
              label: localizedLabel(type.labels, locale, type.name),
            }))}
            onChange={(event) => set({ typeRef: event.target.value })}
          />
        )}
        {(choice === 'reference' || choice === 'relation') && (
          <>
            <SelectField
              label={t('targetType')}
              value={field.reference?.targetTypeKey ?? ''}
              placeholder={t('targetType')}
              options={types.map((type) => ({
                value: type.typeKey,
                label: localizedLabel(type.labels, locale, type.typeKey),
              }))}
              onChange={(event) => set({
                reference: {
                  targetTypeKey: event.target.value,
                  onDelete: field.reference?.onDelete ?? 'BLOCK',
                },
              })}
            />
            <SelectField
              label={t('onDelete')}
              value={field.reference?.onDelete ?? 'BLOCK'}
              options={[
                { value: 'BLOCK', label: t('block') },
                { value: 'DETACH', label: t('detach') },
                { value: 'CASCADE_SOFT', label: t('cascade') },
              ]}
              onChange={(event) => set({
                reference: {
                  targetTypeKey: field.reference?.targetTypeKey ?? '',
                  onDelete: event.target.value,
                },
              })}
            />
          </>
        )}
        {choice === 'child' && (
          <SelectField
            label={t('childType')}
            value={field.child?.childTypeKey ?? ''}
            placeholder={t('childType')}
            options={types.map((type) => ({
              value: type.typeKey,
              label: localizedLabel(type.labels, locale, type.typeKey),
            }))}
            onChange={(event) => set({
              child: {
                childTypeKey: event.target.value,
                orderBy: field.child?.orderBy ?? null,
              },
            })}
          />
        )}
      </div>
      <div className="rb-checks">
        <CheckboxField
          label={t('required')} checked={field.required}
          onChange={(event) => set({ required: event.target.checked })}
        />
        {securityToggle(t('unique'), field.unique,
          (value) => set({ unique: value }))}
        {securityToggle(t('searchable'), field.searchable,
          (value) => set({ searchable: value }))}
        {securityToggle(t('aggregatable'), field.aggregatable,
          (value) => set({ aggregatable: value }))}
        {securityToggle(t('sensitive'), field.sensitive,
          (value) => set({ sensitive: value }), t('sensitiveHint'))}
      </div>
      <ComputedRollupMovement
        field={field} types={types} onChange={onChange}
      />
    </div>
  );
}

function ComputedRollupMovement({
  field, types, onChange,
}: {
  field: RecordFieldDef;
  types: RecordTypeDefinition[];
  onChange: (field: RecordFieldDef) => void;
}) {
  const locale = useLocale();
  const t = (key: Parameters<typeof builderLabel>[1]) =>
    builderLabel(locale, key);
  const mode = field.movement ? 'movement'
    : field.rollup ? 'rollup'
      : field.computedExpression ? 'computed' : 'none';
  const childFields = types.flatMap((type) =>
    type.fields.filter((f) => f.kind === 'CHILD_COLLECTION')
      .map((f) => `${f.name}.amount`));
  return (
    <div className="rb-grid">
      <SelectField
        label={t('operation')}
        value={mode}
        options={[
          { value: 'none', label: t('none') },
          { value: 'computed', label: t('computed') },
          { value: 'rollup', label: t('rollup') },
          { value: 'movement', label: t('movement') },
        ]}
        onChange={(event) => {
          const next = event.target.value;
          onChange({
            ...field,
            computedExpression: next === 'computed'
              ? { source: computedExpression('sum', childFields[0] ?? 'lines.amount'), version: 2 }
              : null,
            rollup: next === 'rollup' ? {
              sourceKind: 'inverseReference', sourceTypeKey: '',
              referenceField: '', childField: null, relationKey: null,
              function: 'count', sourceField: null, filter: null, scale: null,
            } : null,
            movement: next === 'movement' ? {
              scale: 2, minBalance: null, maxBalance: null, guard: null,
              guardMessage: null, allowGuardOverride: null,
              reversalGuard: 'enforce',
            } : null,
          });
        }}
      />
      {mode === 'computed' && (
        <>
          <SelectField
            label={t('sourceField')}
            value={field.computedExpression?.source ?? ''}
            options={[
              ...childFields.map((source) => ({
                value: computedExpression('sum', source),
                label: `${t('computed')}: ${source}`,
              })),
              {
                value: field.computedExpression?.source ?? '',
                label: field.computedExpression?.source ?? '',
              },
            ]}
            onChange={(event) => onChange({
              ...field,
              computedExpression: { source: event.target.value, version: 2 },
            })}
          />
          <p className="rb-sentence">
            {localizedLabel(field.labels, locale, field.name)}
            {' = '}{field.computedExpression?.source}
          </p>
        </>
      )}
      {mode === 'rollup' && field.rollup && (
        <>
          <SelectField
            label={t('operation')} value={field.rollup.function}
            options={['count', 'sum', 'avg', 'min', 'max'].map((fn) => ({
              value: fn, label: fn,
            }))}
            onChange={(event) => onChange({
              ...field,
              rollup: { ...field.rollup!, function: event.target.value },
            })}
          />
          <SelectField
            label={t('targetType')} value={field.rollup.sourceTypeKey ?? ''}
            placeholder={t('targetType')}
            options={types.map((type) => ({
              value: type.typeKey,
              label: localizedLabel(type.labels, locale, type.typeKey),
            }))}
            onChange={(event) => onChange({
              ...field,
              rollup: { ...field.rollup!, sourceTypeKey: event.target.value },
            })}
          />
          <TextField
            label={t('sourceField')} value={field.rollup.sourceField ?? ''}
            onChange={(event) => onChange({
              ...field,
              rollup: {
                ...field.rollup!,
                sourceField: event.target.value || null,
              },
            })}
          />
        </>
      )}
      {mode === 'movement' && field.movement && (
        <TextField
          label="minBalance" value={field.movement.minBalance ?? ''}
          onChange={(event) => onChange({
            ...field,
            movement: {
              ...field.movement!,
              minBalance: event.target.value || null,
            },
          })}
        />
      )}
      {mode !== 'none' && (
        <Btn variant="ghost" onClick={() => onChange({
          ...field, computedExpression: null, rollup: null, movement: null,
        })}>
          {t('cancel')}
        </Btn>
      )}
    </div>
  );
}
