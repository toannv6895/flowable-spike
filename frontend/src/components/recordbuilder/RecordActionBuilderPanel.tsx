import { useCallback, useEffect, useState } from 'react';
import { useLocale } from '../../i18n';
import {
  Btn, CheckboxField, IconBtn, SelectField, TextField,
} from '../../ui';
import { CanonicalIcon } from '../../icons';
import {
  recordBuilderApi,
  type ActionRunResult,
  type ActionStep,
  type ActionValidation,
  type RecordActionDraft,
  type RecordTypeDefinition,
} from '../../api/recordBuilder';
import type { Identity } from '../../api/types';
import {
  actionScope, conditionToExpression, designerAccess, slugifyCode,
  type Condition,
} from './builderLogic';
import { builderLabel, localizedLabel } from './labels';
import { FieldOperatorValuePicker } from './shared/FieldOperatorValuePicker';
import { GroupMultiPicker } from './shared/SubjectPicker';
import './recordbuilder.css';

/**
 * Soạn hành động (§4.4): đích + đầu vào + dãy bước chọn từ danh
 * mục GĐ2, gán trường bằng chọn nguồn, when/assert bằng picker,
 * bảng phạm vi dữ liệu tự suy phải xác nhận trước publish,
 * dry-run hiện tập ghi dự báo, không ghi thật.
 */
export interface RecordActionBuilderPanelProps {
  identity: Identity;
  actionKey?: string;
  onPublished?: (action: RecordActionDraft) => void;
}

const STEP_KINDS = [
  'assert', 'create', 'update', 'delete', 'transition',
  'appendMovement', 'reverseMovementsOf', 'forEach',
] as const;

function emptyStep(kind: string, index: number): ActionStep {
  const stepId = `step_${index + 1}`;
  switch (kind) {
    case 'assert':
      return { kind, stepId, when: null, expression: '', errorCode: null, message: '' };
    case 'create':
      return { kind, stepId, when: null, typeKey: '', parentId: null,
        parentStepId: null, businessKey: null, externalId: null, fieldValues: {} };
    case 'update':
      return { kind, stepId, when: null, typeKey: null, targetId: null, fieldValues: {} };
    case 'delete':
      return { kind, stepId, when: null, typeKey: null, targetId: null };
    case 'transition':
      return { kind, stepId, when: null, typeKey: null, targetId: null, transitionName: '' };
    case 'appendMovement':
      return { kind, stepId, when: null, targetKind: 'self', typeKey: null,
        targetId: null, referenceField: null, businessKey: null,
        onMissing: null, createFields: {}, deltas: {}, reason: null,
        guardOverride: false };
    case 'reverseMovementsOf':
      return { kind, stepId, when: null, allowEmpty: false, reason: null,
        guardOverride: false };
    case 'forEach':
      return { kind, stepId, when: null,
        source: { kind: 'inputArray', inputName: '' },
        inner: { kind: 'update', stepId, when: null, typeKey: '',
          targetId: null, fieldValues: {} } };
    default:
      return { kind, stepId, when: null };
  }
}

export function RecordActionBuilderPanel({
  identity, actionKey, onPublished,
}: RecordActionBuilderPanelProps) {
  const locale = useLocale();
  const t = (key: Parameters<typeof builderLabel>[1]) =>
    builderLabel(locale, key);
  const [actions, setActions] = useState<RecordActionDraft[]>([]);
  const [types, setTypes] = useState<RecordTypeDefinition[]>([]);
  const [action, setAction] = useState<RecordActionDraft | null>(null);
  const [validation, setValidation] = useState<ActionValidation | null>(null);
  const [scopeConfirmed, setScopeConfirmed] = useState(false);
  const [dryResult, setDryResult] = useState<ActionRunResult | null>(null);
  const [targetId, setTargetId] = useState('');
  const [inputValues, setInputValues] = useState<Record<string, string>>({});
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const { isAdmin } = designerAccess(identity.groups);

  const load = useCallback(async () => {
    try {
      const [list, typeList] = await Promise.all([
        recordBuilderApi.listActions(identity),
        recordBuilderApi.listTypes(identity),
      ]);
      setActions(list);
      setTypes(typeList);
      if (actionKey) {
        setAction(await recordBuilderApi.getAction(identity, actionKey));
      }
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }, [identity, actionKey]);

  useEffect(() => { void load(); }, [load]);

  const edit = (next: RecordActionDraft) => {
    setAction(next);
    setValidation(null);
    setScopeConfirmed(false);
    setDryResult(null);
  };

  const save = async (): Promise<RecordActionDraft | null> => {
    if (!action) return null;
    try {
      const saved = actions.some((a) => a.actionKey === action.actionKey)
        ? await recordBuilderApi.saveActionDraft(identity, action)
        : await recordBuilderApi.createActionDraft(identity, action);
      setAction(saved);
      setNotice(t('saved'));
      return saved;
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
      return null;
    }
  };

  const targetDefinition = types.find(
    (type) => type.typeKey === action?.targetTypeKey);

  return (
    <section className="rb-panel" aria-label={t('actions')}>
      <div className="rb-row">
        <div className="rb-grow">
          <SelectField
            label={t('selectAction')} value={action?.actionKey ?? ''}
            placeholder={t('selectAction')}
            options={actions.map((item) => ({
              value: item.actionKey,
              label: localizedLabel(item.labels, locale, item.actionKey),
            }))}
            onChange={(event) => {
              recordBuilderApi.getAction(identity, event.target.value)
                .then(setAction)
                .catch((e) => setError(
                  e instanceof Error ? e.message : String(e)));
            }}
          />
        </div>
        {isAdmin && (
          <Btn
            variant="primary" dataIcon="plus"
            icon={<CanonicalIcon action="plus" context="primary" />}
            onClick={() => edit({
              actionKey: '', version: 0, status: 'DRAFT',
              labels: {}, callerGroups: [], targetTypeKey: null,
              inputs: [], steps: [], contentHash: null,
              sod: { notCreator: false, notLastModifier: false },
            })}
          >
            {t('newAction')}
          </Btn>
        )}
      </div>
      {!isAdmin && <p className="rb-muted">{t('adminOnlyAction')}</p>}
      {notice && <p className="rb-ok">{notice}</p>}
      {error && <p className="rb-error" role="alert">{error}</p>}
      {!action && <p className="rb-muted">{t('empty')}</p>}
      {action && (
        <>
          <div className="rb-grid">
            <TextField
              label={t('nameVi')} value={action.labels.vi ?? ''}
              onChange={(event) => edit({
                ...action,
                labels: { ...action.labels, vi: event.target.value },
                actionKey: action.actionKey || slugifyCode(event.target.value),
              })}
            />
            <TextField
              label={t('nameEn')} value={action.labels.en ?? ''}
              onChange={(event) => edit({
                ...action,
                labels: { ...action.labels, en: event.target.value },
              })}
            />
            <TextField
              label={t('code')} value={action.actionKey}
              onChange={(event) => edit({
                ...action, actionKey: slugifyCode(event.target.value),
              })}
            />
            <SelectField
              label={t('targetType')} value={action.targetTypeKey ?? ''}
              options={[
                { value: '', label: t('none') },
                ...types.map((type) => ({
                  value: type.typeKey,
                  label: localizedLabel(type.labels, locale, type.typeKey),
                })),
              ]}
              onChange={(event) => edit({
                ...action, targetTypeKey: event.target.value || null,
              })}
            />
          </div>
          <GroupMultiPicker
            identity={identity} label={t('callerGroups')}
            value={action.callerGroups}
            onChange={(groups) => edit({ ...action, callerGroups: groups })}
          />
          <div className="rb-checks">
            <CheckboxField
              label={t('sodNotCreator')}
              checked={action.sod?.notCreator ?? false}
              onChange={(event) => edit({
                ...action,
                sod: {
                  notCreator: event.target.checked,
                  notLastModifier: action.sod?.notLastModifier ?? false,
                },
              })}
            />
            <CheckboxField
              label={t('sodNotLastModifier')}
              checked={action.sod?.notLastModifier ?? false}
              onChange={(event) => edit({
                ...action,
                sod: {
                  notCreator: action.sod?.notCreator ?? false,
                  notLastModifier: event.target.checked,
                },
              })}
            />
          </div>

          <h4>{t('inputs')}</h4>
          {action.inputs.map((input, index) => (
            <div key={index} className="rb-row">
              <div className="rb-grow">
                <TextField
                  label={t('code')} value={input.name}
                  onChange={(event) => edit({
                    ...action,
                    inputs: action.inputs.map((item, i) => i === index
                      ? { ...item, name: slugifyCode(event.target.value) }
                      : item),
                  })}
                />
              </div>
              <CheckboxField
                label={t('required')} checked={input.required}
                onChange={(event) => edit({
                  ...action,
                  inputs: action.inputs.map((item, i) => i === index
                    ? { ...item, required: event.target.checked } : item),
                })}
              />
              <IconBtn
                label={t('remove')} dataIcon="trash" danger
                icon={<CanonicalIcon action="trash" />}
                onClick={() => edit({
                  ...action,
                  inputs: action.inputs.filter((_, i) => i !== index),
                })}
              />
            </div>
          ))}
          <div>
            <Btn variant="secondary" onClick={() => edit({
              ...action,
              inputs: [...action.inputs, { name: '', required: false }],
            })}>
              {t('addInput')}
            </Btn>
          </div>

          <h4>{t('steps')}</h4>
          {action.steps.map((step, index) => (
            <StepEditor
              key={`${step.stepId}-${index}`}
              identity={identity}
              step={step}
              action={action}
              types={types}
              targetDefinition={targetDefinition}
              onChange={(next) => edit({
                ...action,
                steps: action.steps.map((item, i) =>
                  i === index ? next : item),
              })}
              onRemove={() => edit({
                ...action,
                steps: action.steps.filter((_, i) => i !== index),
              })}
            />
          ))}
          <div className="rb-row">
            <SelectField
              label={t('stepKind')} value=""
              placeholder={t('addStep')}
              options={STEP_KINDS.map((kind) => ({
                value: kind,
                label: t(kind === 'assert' ? 'assertStep'
                  : kind === 'create' ? 'createStep'
                    : kind === 'update' ? 'updateStep'
                      : kind === 'delete' ? 'deleteStep'
                        : kind === 'transition' ? 'transitionStep'
                          : kind === 'appendMovement' ? 'movementStep'
                            : kind === 'reverseMovementsOf' ? 'reverseStep'
                              : 'forEachStep'),
              }))}
              onChange={(event) => {
                if (!event.target.value) return;
                edit({
                  ...action,
                  steps: [...action.steps,
                    emptyStep(event.target.value, action.steps.length)],
                });
              }}
            />
          </div>

          <div className="rb-card" aria-label={t('scopeSummary')}>
            <h4>{t('scopeSummary')}</h4>
            <div className="rb-table-wrap">
              <table className="rb-table">
                <tbody>
                  {actionScope(action).map((row, index) => (
                    <tr key={index}>
                      <td>{row.typeKey}</td>
                      <td>{row.operation}</td>
                      <td>{row.fields.join(', ')}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <CheckboxField
              label={t('confirmScope')} checked={scopeConfirmed}
              onChange={(event) => setScopeConfirmed(event.target.checked)}
            />
          </div>

          {validation && (
            <div className="rb-card">
              {validation.publishable
                ? <p className="rb-ok">{t('noIssues')}</p>
                : validation.issues.map((issue) => (
                  <p key={issue} className="rb-error">{issue}</p>
                ))}
            </div>
          )}

          <div className="rb-row">
            <Btn variant="secondary" disabled={!isAdmin}
              onClick={() => void save()}>
              {t('saveDraft')}
            </Btn>
            <Btn
              variant="secondary" disabled={!isAdmin}
              onClick={async () => {
                const saved = await save();
                if (!saved) return;
                try {
                  setValidation(await recordBuilderApi.validateAction(
                    identity, saved.actionKey));
                } catch (e) {
                  setError(e instanceof Error ? e.message : String(e));
                }
              }}
            >
              {t('validate')}
            </Btn>
            <Btn
              variant="primary" dataIcon="check"
              icon={<CanonicalIcon action="check" context="primary" />}
              disabled={!isAdmin || !scopeConfirmed}
              onClick={async () => {
                const saved = await save();
                if (!saved) return;
                try {
                  const published = await recordBuilderApi.publishAction(
                    identity, saved.actionKey);
                  setAction(published);
                  setNotice(t('published'));
                  onPublished?.(published);
                  await load();
                } catch (e) {
                  setError(e instanceof Error ? e.message : String(e));
                }
              }}
            >
              {t('publish')}
            </Btn>
            {action.status === 'PUBLISHED' && (
              <Btn
                variant="ghost" disabled={!isAdmin}
                onClick={async () => {
                  try {
                    await recordBuilderApi.retireAction(
                      identity, action.actionKey);
                    await load();
                  } catch (e) {
                    setError(e instanceof Error ? e.message : String(e));
                  }
                }}
              >
                {t('retire')}
              </Btn>
            )}
          </div>

          <div className="rb-card">
            <h4>{t('dryRun')}</h4>
            <p className="rb-muted">{t('noWrite')}</p>
            <div className="rb-grid">
              <TextField
                label={t('targetRecord')} value={targetId}
                onChange={(event) => setTargetId(event.target.value)}
              />
              {action.inputs.map((input) => (
                <TextField
                  key={input.name} label={input.name}
                  value={inputValues[input.name] ?? ''}
                  onChange={(event) => setInputValues({
                    ...inputValues, [input.name]: event.target.value,
                  })}
                />
              ))}
            </div>
            <div>
              <Btn
                variant="secondary"
                onClick={async () => {
                  const saved = await save();
                  if (!saved) return;
                  try {
                    setDryResult(await recordBuilderApi.dryRunAction(
                      identity, saved.actionKey, {
                        targetId: targetId || undefined,
                        input: inputValues,
                      }));
                  } catch (e) {
                    setError(e instanceof Error ? e.message : String(e));
                  }
                }}
              >
                {t('dryRun')}
              </Btn>
            </div>
            {dryResult && (
              <div aria-label={t('runResult')}>
                <p>{t('runResult')}: {dryResult.status}</p>
                {dryResult.trace.map((entry) => (
                  <p key={entry.stepId} className="rb-muted">
                    {entry.stepId} · {entry.kind} · {entry.outcome}
                  </p>
                ))}
                {dryResult.transitions.map((entry, index) => (
                  <p key={index}>
                    {entry.typeKey}: {entry.fromStatus ?? ''} → {entry.toStatus ?? ''}
                  </p>
                ))}
                <p className="rb-muted">
                  +{dryResult.created.length} ~{dryResult.updated.length}
                  {' '}-{dryResult.deleted.length}
                </p>
              </div>
            )}
          </div>
        </>
      )}
    </section>
  );
}

function StepEditor({
  step, action, types, targetDefinition, onChange, onRemove,
}: {
  identity: Identity;
  step: ActionStep;
  action: RecordActionDraft;
  types: RecordTypeDefinition[];
  targetDefinition?: RecordTypeDefinition;
  onChange: (step: ActionStep) => void;
  onRemove: () => void;
}) {
  const locale = useLocale();
  const t = (key: Parameters<typeof builderLabel>[1]) =>
    builderLabel(locale, key);
  const [condition, setCondition] = useState<Condition>({
    field: '', operator: 'eq', valueSource: 'constant', value: '',
  });
  const fields = targetDefinition?.fields ?? [];
  const fieldValues = (step.fieldValues ?? step.deltas ?? {}) as
    Record<string, { kind: string; inputName?: string; value?: unknown; stepId?: string }>;
  const assignable = targetDefinition?.fields.filter(
    (field) => field.kind === 'SCALAR' || field.kind === 'REFERENCE') ?? [];

  return (
    <div className="rb-card">
      <div className="rb-row">
        <strong className="rb-grow">{step.stepId} · {step.kind}</strong>
        <IconBtn
          label={t('remove')} dataIcon="trash" danger
          icon={<CanonicalIcon action="trash" />}
          onClick={onRemove}
        />
      </div>
      {(step.kind === 'create' || step.kind === 'update'
        || step.kind === 'delete' || step.kind === 'transition') && (
        <SelectField
          label={t('targetType')} value={String(step.typeKey ?? '')}
          placeholder={t('targetType')}
          options={types.map((type) => ({
            value: type.typeKey,
            label: localizedLabel(type.labels, locale, type.typeKey),
          }))}
          onChange={(event) => onChange({
            ...step, typeKey: event.target.value || null,
          })}
        />
      )}
      {step.kind === 'transition' && (
        <SelectField
          label={t('transitionName')}
          value={String(step.transitionName ?? '')}
          placeholder={t('transitionName')}
          options={(targetDefinition?.transitions ?? []).map((item) => ({
            value: item.name,
            label: localizedLabel(item.labels, locale, item.name),
          }))}
          onChange={(event) => onChange({
            ...step, transitionName: event.target.value,
          })}
        />
      )}
      {step.kind === 'assert' && (
        <>
          <FieldOperatorValuePicker
            fields={fields} value={condition} allowSubjectAttr
            onChange={(next) => {
              setCondition(next);
              onChange({
                ...step,
                expression: conditionToExpression(next, fields) ?? '',
              });
            }}
          />
          <TextField
            label={t('message')} value={String(step.message ?? '')}
            onChange={(event) => onChange({
              ...step, message: event.target.value,
            })}
          />
        </>
      )}
      {(step.kind === 'create' || step.kind === 'update'
        || step.kind === 'appendMovement') && assignable.map((field) => {
        const current = fieldValues[field.name];
        const source = current?.kind ?? '';
        return (
          <div key={field.name} className="rb-grid">
            <SelectField
              label={`${t('assignField')}: ${localizedLabel(field.labels, locale, field.name)}`}
              value={source}
              options={[
                { value: '', label: t('none') },
                { value: 'input', label: t('fromInput') },
                { value: 'literal', label: t('fromConstant') },
                { value: 'step', label: t('fromStep') },
              ]}
              onChange={(event) => {
                const next = { ...fieldValues };
                if (!event.target.value) delete next[field.name];
                else if (event.target.value === 'input') {
                  next[field.name] = {
                    kind: 'input', inputName: action.inputs[0]?.name ?? '',
                  };
                } else if (event.target.value === 'step') {
                  next[field.name] = { kind: 'step', stepId: '' };
                } else {
                  next[field.name] = { kind: 'literal', value: '' };
                }
                onChange(step.kind === 'appendMovement'
                  ? { ...step, deltas: next }
                  : { ...step, fieldValues: next });
              }}
            />
            {source === 'input' && (
              <SelectField
                label={t('inputs')} value={current?.inputName ?? ''}
                options={action.inputs.map((input) => ({
                  value: input.name, label: input.name,
                }))}
                onChange={(event) => {
                  const next = {
                    ...fieldValues,
                    [field.name]: { kind: 'input', inputName: event.target.value },
                  };
                  onChange(step.kind === 'appendMovement'
                    ? { ...step, deltas: next }
                    : { ...step, fieldValues: next });
                }}
              />
            )}
            {source === 'literal' && (
              <TextField
                label={t('value')} value={String(current?.value ?? '')}
                onChange={(event) => {
                  const next = {
                    ...fieldValues,
                    [field.name]: { kind: 'literal', value: event.target.value },
                  };
                  onChange(step.kind === 'appendMovement'
                    ? { ...step, deltas: next }
                    : { ...step, fieldValues: next });
                }}
              />
            )}
            {source === 'step' && (
              <SelectField
                label={t('fromStep')} value={current?.stepId ?? ''}
                options={action.steps
                  .filter((item) => item.kind === 'create')
                  .map((item) => ({ value: item.stepId, label: item.stepId }))}
                onChange={(event) => {
                  const next = {
                    ...fieldValues,
                    [field.name]: { kind: 'step', stepId: event.target.value },
                  };
                  onChange({ ...step, fieldValues: next });
                }}
              />
            )}
          </div>
        );
      })}
      {step.kind === 'forEach' && (
        <SelectField
          label={t('inputs')}
          value={String(
            (step.source as { inputName?: string } | undefined)?.inputName ?? '')}
          placeholder={t('inputs')}
          options={action.inputs.map((input) => ({
            value: input.name, label: input.name,
          }))}
          onChange={(event) => onChange({
            ...step,
            source: { kind: 'inputArray', inputName: event.target.value },
          })}
        />
      )}
      <p className="rb-muted">{t('when')}</p>
      <FieldOperatorValuePicker
        fields={fields} value={condition} allowSubjectAttr
        onChange={(next) => {
          setCondition(next);
          onChange({
            ...step, when: conditionToExpression(next, fields),
          });
        }}
      />
    </div>
  );
}
