import { t as tr } from '../i18n';
import { useEffect, useState } from 'react';
import type { Identity } from '../api/types';
import {
  recordBuilderApi, type RecordTypeDefinition,
} from '../api/recordBuilder';
import { recordReportsApi } from '../api/recordReports';
import {
  ExcelMode, FormComponent, Locale, RecordBinding, RecordBindingView,
  CUSTOM_VALUE_SOURCE_TYPES, RecordDetailMode, RefreshTrigger,
  SYSTEM_VALUE_SOURCES, VALUE_SOURCE_KINDS, ValueSource,
  ValueSourceKind,
} from '../formspike/schema';
import {
  RECORD_BINDING_ID_VIEWS, RECORD_BINDING_VIEWS, inferValueSource,
  recordTypeDesignHash, valueSourcePatch,
} from '../formspike/recordBinding';
import { Btn, CheckboxField, SelectField, TextField } from '../ui';
import { CanonicalIcon } from '../icons';

// Editor field-first cho element Biểu mẫu/Trang mẫu (lát A2):
// nguồn cập nhật giá trị + binding bản ghi là field thuộc tính của
// element hiện có. Danh sách chọn lấy từ API thật (định nghĩa loại
// bản ghi / hành động khả dụng / báo cáo / mẫu in), hiện nhãn theo
// locale; gõ tay key vẫn được khi API chưa có dữ liệu. Loại bản ghi
// là model Design: lối mở nhanh nhảy thẳng tới định nghĩa của nó.

type Patch = (patch: Partial<FormComponent>) => void;

function labelOf(
  labels: Record<string, string> | null | undefined,
  locale: Locale, fallback: string,
): string {
  return labels?.[locale] ?? labels?.vi ?? labels?.en ?? fallback;
}

function useRecordTypes(identity: Identity): RecordTypeDefinition[] {
  const [types, setTypes] = useState<RecordTypeDefinition[]>([]);
  useEffect(() => {
    let cancelled = false;
    recordBuilderApi.listTypes(identity)
      .then((list) => { if (!cancelled) setTypes(list); })
      .catch(() => { if (!cancelled) setTypes([]); });
    return () => { cancelled = true; };
  }, [identity]);
  return types;
}

/** Chọn loại bản ghi theo nhãn + lối mở nhanh tới model Design. */
function RecordTypeField({ identity, locale, value, listId, onChange }: {
  identity: Identity;
  locale: Locale;
  value: string;
  listId: string;
  onChange: (typeKey: string) => void;
}) {
  const types = useRecordTypes(identity);
  return (
    <div className="field">
      <label>{tr('design.recordTypes')}</label>
      <TextField aria-label={tr('design.recordTypes')} list={listId}
        value={value}
        onChange={(event) => onChange(event.target.value)} />
      <datalist id={listId}>
        {types.map((type) => (
          <option key={type.typeKey} value={type.typeKey}>
            {labelOf(type.labels, locale, type.typeKey)}
            {type.status !== 'PUBLISHED' ? ` (${type.status})` : ''}
          </option>
        ))}
      </datalist>
      {value.trim() && (
        <Btn variant="ghost" size="sm" className="builder-mini"
          onClick={() => {
            window.location.hash = recordTypeDesignHash(value.trim())
              .slice(1);
          }}>
          {tr('formBuilder.openRecordType')} <CanonicalIcon action="external" />
        </Btn>
      )}
    </div>
  );
}

function RecordIdFields({ locale, variables, recordIdVariable, recordId,
  onChange }: {
  locale: Locale;
  variables: string[];
  recordIdVariable?: string;
  recordId?: string;
  onChange: (patch: { recordIdVariable?: string; recordId?: string }) => void;
}) {
  void locale;
  return (
    <div className="grid-2">
      <div className="field">
        <label>{tr('formBuilder.recordIdVariable')}</label>
        <SelectField aria-label={tr('formBuilder.recordIdVariable')}
          value={recordIdVariable ?? ''}
          onChange={(event) => onChange({
            recordIdVariable: event.target.value || undefined,
          })}>
          <option value="">—</option>
          {variables.map((variable) => (
            <option key={variable} value={variable}>{variable}</option>
          ))}
        </SelectField>
      </div>
      <div className="field">
        <label>{tr('formBuilder.recordIdStatic')}</label>
        <TextField aria-label={tr('formBuilder.recordIdStatic')}
          placeholder="{{orderId}}" value={recordId ?? ''}
          onChange={(event) => onChange({
            recordId: event.target.value || undefined,
          })} />
      </div>
    </div>
  );
}

const VIEW_LABEL_KEYS: Record<
  RecordBindingView, Parameters<typeof tr>[0]> = {
  list: 'formBuilder.recordViewList',
  detail: 'formBuilder.recordViewDetail',
  action: 'formBuilder.recordViewAction',
  excelExport: 'formBuilder.recordViewExcelExport',
  excelImport: 'formBuilder.recordViewExcelImport',
  report: 'formBuilder.recordViewReport',
  print: 'formBuilder.recordViewPrint',
  balances: 'formBuilder.recordViewBalances',
  history: 'formBuilder.recordViewHistory',
  kanban: 'formBuilder.recordViewKanban',
  timeline: 'formBuilder.recordViewTimeline',
};

/** Field recordBinding trên element bảng/chi tiết/nút/link/record. */
export function RecordBindingEditor({ identity, locale, component,
  variables, onPatch }: {
  identity: Identity;
  locale: Locale;
  component: FormComponent;
  variables: string[];
  onPatch: Patch;
}) {
  const binding = component.recordBinding;
  const [actions, setActions] = useState<
    { actionKey: string; labels: Record<string, string> }[]>([]);
  const [reports, setReports] = useState<
    { reportKey: string; labels: Record<string, string> }[]>([]);
  const [templates, setTemplates] = useState<
    { templateKey: string; labels: Record<string, string> }[]>([]);
  const view = binding?.view;
  const typeKey = binding?.typeKey ?? '';
  useEffect(() => {
    let cancelled = false;
    if (view === 'action' && typeKey.trim()) {
      recordBuilderApi.availableActions(identity, typeKey.trim())
        .then((list) => { if (!cancelled) setActions(list); })
        .catch(() => { if (!cancelled) setActions([]); });
    }
    if (view === 'report') {
      recordReportsApi.reports(identity)
        .then((list) => {
          if (!cancelled) {
            setReports(list.filter((r) => r.status === 'PUBLISHED'));
          }
        })
        .catch(() => { if (!cancelled) setReports([]); });
    }
    if (view === 'print') {
      recordReportsApi.printTemplates(identity)
        .then((list) => {
          if (!cancelled) {
            setTemplates(list.filter((t) => t.status === 'PUBLISHED'
              && (!typeKey.trim() || t.typeKey === typeKey.trim())));
          }
        })
        .catch(() => { if (!cancelled) setTemplates([]); });
    }
    return () => { cancelled = true; };
  }, [identity, view, typeKey]);

  if (!binding) {
    return (
      <div className="field">
        <CheckboxField className="builder-check"
          label={tr('design.records')} checked={false}
          onChange={(event) => onPatch({
            recordBinding: event.target.checked
              ? { view: 'list', typeKey: '' } : undefined,
          })} />
      </div>
    );
  }
  const patchBinding = (patch: Partial<RecordBinding>) => onPatch({
    recordBinding: { ...binding, ...patch },
  });
  const suffix = component.id;
  return (
    <div>
      {component.type !== 'record' && (
        <div className="field">
          <CheckboxField className="builder-check"
            label={tr('design.records')} checked
            onChange={(event) => onPatch({
              recordBinding: event.target.checked ? binding : undefined,
            })} />
        </div>
      )}
      <div className="field">
        <label>{tr('formBuilder.recordView')}</label>
        <SelectField aria-label={tr('formBuilder.recordView')}
          value={binding.view}
          onChange={(event) => patchBinding({
            view: event.target.value as RecordBindingView,
          })}>
          {RECORD_BINDING_VIEWS.map((item) => (
            <option key={item} value={item}>
              {tr(VIEW_LABEL_KEYS[item])}
            </option>
          ))}
        </SelectField>
      </div>
      {binding.view !== 'report' && (
        <RecordTypeField identity={identity} locale={locale}
          value={typeKey} listId={`record-types-${suffix}`}
          onChange={(next) => patchBinding({ typeKey: next })} />
      )}
      {binding.view === 'action' && (
        <div className="field">
          <label>{tr('common.action')}</label>
          <TextField aria-label={tr('common.action')}
            list={`record-actions-${suffix}`}
            placeholder={tr('formBuilder.recordAllActions')}
            value={binding.actionKey ?? ''}
            onChange={(event) => patchBinding({
              actionKey: event.target.value || undefined,
            })} />
          <datalist id={`record-actions-${suffix}`}>
            {actions.map((action) => (
              <option key={action.actionKey} value={action.actionKey}>
                {labelOf(action.labels, locale, action.actionKey)}
              </option>
            ))}
          </datalist>
        </div>
      )}
      {binding.view === 'report' && (
        <div className="field">
          <label>{tr('formBuilder.recordViewReport')}</label>
          <TextField aria-label={tr('formBuilder.recordViewReport')}
            list={`record-reports-${suffix}`}
            value={binding.reportKey ?? ''}
            onChange={(event) => patchBinding({
              reportKey: event.target.value || undefined,
            })} />
          <datalist id={`record-reports-${suffix}`}>
            {reports.map((report) => (
              <option key={report.reportKey} value={report.reportKey}>
                {labelOf(report.labels, locale, report.reportKey)}
              </option>
            ))}
          </datalist>
        </div>
      )}
      {binding.view === 'print' && (
        <div className="field">
          <label>{tr('design.printTemplates')}</label>
          <TextField aria-label={tr('design.printTemplates')}
            list={`record-print-${suffix}`}
            value={binding.printTemplateKey ?? ''}
            onChange={(event) => patchBinding({
              printTemplateKey: event.target.value || undefined,
            })} />
          <datalist id={`record-print-${suffix}`}>
            {templates.map((template) => (
              <option key={template.templateKey}
                value={template.templateKey}>
                {labelOf(template.labels, locale, template.templateKey)}
              </option>
            ))}
          </datalist>
        </div>
      )}
      {RECORD_BINDING_ID_VIEWS.includes(binding.view) && (
        <RecordIdFields locale={locale} variables={variables}
          recordIdVariable={binding.recordIdVariable}
          recordId={binding.recordId}
          onChange={patchBinding} />
      )}
      {binding.view === 'list' && (
        <>
          <div className="field">
            <label>{tr('formBuilder.recordSearchFields')}</label>
            <TextField aria-label={tr('formBuilder.recordSearchFields')}
              placeholder="code, name"
              value={(binding.searchFields ?? []).join(', ')}
              onChange={(event) => patchBinding({
                searchFields: event.target.value.split(',')
                  .map((field) => field.trim()).filter(Boolean),
              })} />
          </div>
          <div className="field">
            <label>{tr('formBuilder.recordExcelMode')}</label>
            <SelectField aria-label={tr('formBuilder.recordExcelMode')}
              value={component.excelMode ?? ''}
              onChange={(event) => onPatch({
                excelMode: (event.target.value || undefined) as
                  ExcelMode | undefined,
              })}>
              <option value="">{tr('formBuilder.recordExcelNone')}</option>
              <option value="export">
                {tr('formBuilder.recordViewExcelExport')}</option>
              <option value="import">
                {tr('formBuilder.recordViewExcelImport')}</option>
              <option value="both">
                {tr('formBuilder.recordExcelBoth')}</option>
            </SelectField>
          </div>
        </>
      )}
      {binding.view === 'detail' && (
        <div className="field">
          <label>{tr('formBuilder.recordDetailMode')}</label>
          <SelectField aria-label={tr('formBuilder.recordDetailMode')}
            value={binding.mode ?? 'edit'}
            onChange={(event) => patchBinding({
              mode: event.target.value as RecordDetailMode,
            })}>
            <option value="view">{tr('formBuilder.recordModeView')}</option>
            <option value="edit">{tr('formBuilder.recordModeEdit')}</option>
            <option value="create">
              {tr('formBuilder.recordModeCreate')}</option>
          </SelectField>
        </div>
      )}
      {binding.view === 'history' && (
        <div className="field">
          <label>{tr('formBuilder.recordHistoryLimit')}</label>
          <TextField aria-label={tr('formBuilder.recordHistoryLimit')}
            type="number" min={1} max={500}
            value={binding.limit ?? ''}
            onChange={(event) => patchBinding({
              limit: event.target.value
                ? Number(event.target.value) : undefined,
            })} />
        </div>
      )}
      {binding.view === 'kanban' && (
        <>
          <div className="field">
            <label>{tr('formBuilder.recordKanbanTitleField')}</label>
            <TextField aria-label={tr('formBuilder.recordKanbanTitleField')}
              placeholder="name" value={binding.titleField ?? ''}
              onChange={(event) => patchBinding({
                titleField: event.target.value || undefined,
              })} />
          </div>
          <div className="field">
            <label>{tr('formBuilder.recordKanbanCardFields')}</label>
            <TextField aria-label={tr('formBuilder.recordKanbanCardFields')}
              placeholder="amount, owner, expectedClose"
              value={(binding.cardFields ?? []).join(', ')}
              onChange={(event) => patchBinding({
                cardFields: event.target.value.split(',')
                  .map((field) => field.trim()).filter(Boolean),
              })} />
          </div>
          <div className="field">
            <label>{tr('formBuilder.recordKanbanSumField')}</label>
            <TextField aria-label={tr('formBuilder.recordKanbanSumField')}
              placeholder="amount" value={binding.sumField ?? ''}
              onChange={(event) => patchBinding({
                sumField: event.target.value || undefined,
              })} />
          </div>
        </>
      )}
      {binding.view === 'timeline' && (
        <div className="field">
          <label>{tr('formBuilder.recordTimelineSources')}</label>
          <TextField aria-label={tr('formBuilder.recordTimelineSources')}
            placeholder="crm_activity:customer:subject:dueOn, crm_opportunity:customer:name"
            value={(binding.sources ?? []).map((source) =>
              [source.typeKey, source.referenceField,
                source.titleField ?? '', source.dateField ?? '']
                .join(':').replace(/:+$/, '')).join(', ')}
            onChange={(event) => patchBinding({
              sources: event.target.value.split(',')
                .map((part) => part.trim()).filter(Boolean)
                .map((part) => {
                  const [typeKey, referenceField, titleField, dateField] =
                    part.split(':').map((item) => item.trim());
                  return {
                    typeKey: typeKey ?? '',
                    referenceField: referenceField ?? '',
                    titleField: titleField || undefined,
                    dateField: dateField || undefined,
                  };
                })
                .filter((source) => source.typeKey
                  && source.referenceField),
            })} />
        </div>
      )}
      {binding.view === 'balances' && (
        <div className="field">
          <label>{tr('formBuilder.recordBalanceField')}</label>
          <TextField aria-label={tr('formBuilder.recordBalanceField')}
            value={binding.field ?? ''}
            onChange={(event) => patchBinding({
              field: event.target.value || undefined,
            })} />
        </div>
      )}
    </div>
  );
}

/** Giá trị tĩnh nhập text: số/true/false/null/JSON giữ kiểu. */
function parseStaticText(text: string): unknown {
  const trimmed = text.trim();
  if (trimmed === '') return undefined;
  if (/^-?\d+(?:\.\d+)?$/.test(trimmed)) return Number(trimmed);
  if (trimmed === 'true') return true;
  if (trimmed === 'false') return false;
  if (trimmed === 'null') return null;
  if (trimmed.startsWith('[') || trimmed.startsWith('{')) {
    try { return JSON.parse(trimmed) as unknown; } catch { return text; }
  }
  return text;
}

function staticText(value: unknown): string {
  if (value === undefined) return '';
  return typeof value === 'string' ? value : JSON.stringify(value);
}

const SOURCE_LABEL_KEYS: Record<
  ValueSourceKind, Parameters<typeof tr>[0]> = {
  static: 'formBuilder.valueSourceStatic',
  variable: 'formBuilder.valueSourceVariable',
  record: 'formBuilder.valueSourceRecord',
  recordField: 'formBuilder.valueSourceRecordField',
  expression: 'formBuilder.valueSourceExpression',
  system: 'formBuilder.valueSourceSystem',
  custom: 'formBuilder.valueSourceCustom',
};

const SYSTEM_SOURCE_LABEL_KEYS = {
  currentUser: 'formBuilder.systemCurrentUser',
  currentCase: 'formBuilder.systemCurrentCase',
  currentTask: 'formBuilder.systemCurrentTask',
  orgUnit: 'formBuilder.systemOrgUnit',
  process: 'formBuilder.systemProcess',
  document: 'formBuilder.systemDocument',
} as const;

const CUSTOM_SOURCE_LABEL_KEYS = {
  recordType: 'formBuilder.customRecordType',
  dataObject: 'formBuilder.customDataObject',
  dataDictionary: 'formBuilder.customDataDictionary',
  masterData: 'formBuilder.customMasterData',
  service: 'formBuilder.customService',
} as const;

/** Field nguồn cập nhật giá trị: tĩnh/biến/bản ghi/trường/biểu thức. */
export function ValueSourceEditor({ identity, locale, component,
  variables, onPatch }: {
  identity: Identity;
  locale: Locale;
  component: FormComponent;
  variables: string[];
  onPatch: Patch;
}) {
  const source = inferValueSource(component);
  const types = useRecordTypes(identity);
  const patchSource = (next: ValueSource | undefined) =>
    onPatch(valueSourcePatch(next));
  const changeKind = (kind: string) => {
    if (!kind) { patchSource(undefined); return; }
    const nextKind = kind as ValueSourceKind;
    patchSource({
      kind: nextKind,
      value: source?.value,
      variable: source?.variable,
      expression: source?.expression,
      typeKey: source?.typeKey,
      recordIdVariable: source?.recordIdVariable,
      recordId: source?.recordId,
      field: source?.field,
      source: source?.source,
      sourceType: source?.sourceType,
      sourceKey: source?.sourceKey,
      refreshOn: source?.refreshOn,
    });
  };
  const definition = types.find((type) => type.typeKey === source?.typeKey);
  const suffix = `${component.id}-vs`;
  return (
    <div>
      <div className="field">
        <label>{tr('formBuilder.valueSource')}</label>
        <SelectField aria-label={tr('formBuilder.valueSource')}
          value={source?.kind ?? ''}
          onChange={(event) => changeKind(event.target.value)}>
          <option value="">{tr('formBuilder.valueSourceNone')}</option>
          {VALUE_SOURCE_KINDS.map((kind) => (
            <option key={kind} value={kind}>
              {tr(SOURCE_LABEL_KEYS[kind])}
            </option>
          ))}
        </SelectField>
      </div>
      {source?.kind === 'static' && (
        <div className="field">
          <label>{tr('formBuilder.default')}</label>
          <TextField aria-label={tr('formBuilder.default')}
            value={staticText(source.value)}
            onChange={(event) => patchSource({
              ...source, value: parseStaticText(event.target.value),
            })} />
        </div>
      )}
      {source?.kind === 'variable' && (
        <div className="field">
          <label>{tr('formBuilder.sourceVariable')}</label>
          <SelectField aria-label={tr('formBuilder.sourceVariable')}
            value={source.variable ?? ''}
            onChange={(event) => patchSource({
              ...source, variable: event.target.value || undefined,
            })}>
            <option value="">—</option>
            {variables.filter((v) => v !== component.variable)
              .map((variable) => (
                <option key={variable} value={variable}>{variable}</option>
              ))}
          </SelectField>
        </div>
      )}
      {source?.kind === 'expression' && (
        <div className="field">
          <label>{tr('formBuilder.computed')}</label>
          <TextField aria-label={tr('formBuilder.computed')}
            placeholder={tr('formBuilder.amountQty')}
            value={source.expression ?? ''}
            onChange={(event) => patchSource({
              ...source, expression: event.target.value || undefined,
            })} />
        </div>
      )}
      {source?.kind === 'system' && (
        <>
          <div className="field">
            <label>{tr('formBuilder.systemSource')}</label>
            <SelectField aria-label={tr('formBuilder.systemSource')}
              value={source.source ?? ''}
              onChange={(event) => patchSource({
                ...source,
                source: (event.target.value || undefined) as
                  ValueSource['source'],
              })}>
              <option value="">—</option>
              {SYSTEM_VALUE_SOURCES.map((item) => (
                <option key={item} value={item}>
                  {tr(SYSTEM_SOURCE_LABEL_KEYS[item])}
                </option>
              ))}
            </SelectField>
          </div>
          <div className="field">
            <label>{tr('formBuilder.sourceField')}</label>
            <TextField aria-label={tr('formBuilder.sourceField')}
              value={source.field ?? ''}
              onChange={(event) => patchSource({
                ...source, field: event.target.value || undefined,
              })} />
          </div>
        </>
      )}
      {source?.kind === 'custom' && (
        <>
          <div className="field">
            <label>{tr('formBuilder.customSourceType')}</label>
            <SelectField
              aria-label={tr('formBuilder.customSourceType')}
              value={source.sourceType ?? ''}
              onChange={(event) => patchSource({
                ...source,
                sourceType: (event.target.value || undefined) as
                  ValueSource['sourceType'],
              })}>
              <option value="">—</option>
              {CUSTOM_VALUE_SOURCE_TYPES.map((item) => (
                <option key={item} value={item}>
                  {tr(CUSTOM_SOURCE_LABEL_KEYS[item])}
                </option>
              ))}
            </SelectField>
          </div>
          <div className="field">
            <label>{tr('formBuilder.customSourceKey')}</label>
            <TextField aria-label={tr('formBuilder.customSourceKey')}
              value={source.sourceKey ?? ''}
              onChange={(event) => patchSource({
                ...source,
                sourceKey: event.target.value || undefined,
              })} />
          </div>
          <div className="field">
            <label>{tr('formBuilder.sourceField')}</label>
            <TextField aria-label={tr('formBuilder.sourceField')}
              value={source.field ?? ''}
              onChange={(event) => patchSource({
                ...source, field: event.target.value || undefined,
              })} />
          </div>
        </>
      )}
      {(source?.kind === 'record' || source?.kind === 'recordField') && (
        <>
          <RecordTypeField identity={identity} locale={locale}
            value={source.typeKey ?? ''} listId={`record-types-${suffix}`}
            onChange={(next) => patchSource({ ...source, typeKey: next })} />
          <RecordIdFields locale={locale} variables={variables}
            recordIdVariable={source.recordIdVariable}
            recordId={source.recordId}
            onChange={(patch) => patchSource({ ...source, ...patch })} />
          {source.kind === 'recordField' && (
            <div className="field">
              <label>{tr('formBuilder.sourceField')}</label>
              <TextField aria-label={tr('formBuilder.sourceField')}
                list={`record-fields-${suffix}`}
                value={source.field ?? ''}
                onChange={(event) => patchSource({
                  ...source, field: event.target.value || undefined,
                })} />
              <datalist id={`record-fields-${suffix}`}>
                {(definition?.fields ?? []).map((field) => (
                  <option key={field.name} value={field.name}>
                    {labelOf(field.labels, locale, field.name)}
                  </option>
                ))}
              </datalist>
            </div>
          )}
          <div className="field">
            <label>{tr('formBuilder.recordRefreshOn')}</label>
            {([
              ['rowSelect', 'formBuilder.recordRefreshRowSelect'],
              ['actionDone', 'formBuilder.recordRefreshActionDone'],
              ['recordSaved', 'formBuilder.recordRefreshRecordSaved'],
            ] as [RefreshTrigger, Parameters<typeof tr>[0]][])
              .map(([trigger, labelKey]) => (
                <CheckboxField key={trigger} className="builder-check"
                  label={tr(labelKey)}
                  checked={(source.refreshOn ?? []).includes(trigger)}
                  onChange={(event) => {
                    const next = new Set(source.refreshOn ?? []);
                    if (event.target.checked) next.add(trigger);
                    else next.delete(trigger);
                    patchSource({
                      ...source,
                      refreshOn: next.size ? [...next] : undefined,
                    });
                  }} />
              ))}
          </div>
        </>
      )}
    </div>
  );
}
