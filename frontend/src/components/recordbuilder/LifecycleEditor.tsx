import { useState } from 'react';
import { useLocale } from '../../i18n';
import { Btn, CheckboxField, IconBtn, TextField } from '../../ui';
import { CanonicalIcon } from '../../icons';
import type {
  RecordTypeDefinition, StateTransitionDef,
} from '../../api/recordBuilder';
import type { Identity } from '../../api/types';
import {
  conditionToExpression, emptyTransition, lifecycleStatuses,
  slugifyCode, type Condition,
} from './builderLogic';
import { builderLabel, localizedLabel } from './labels';
import { FieldOperatorValuePicker } from './shared/FieldOperatorValuePicker';
import { GroupMultiPicker } from './shared/SubjectPicker';

/**
 * Vòng đời (§4.3): trạng thái là thẻ, chuyển đổi chọn từ–đến +
 * nhãn nút + nhóm được gọi từ danh bạ + guard dựng bằng picker.
 * Trạng thái cuối (đích, không cạnh ra) là trạng thái khoá theo
 * ADR-0003 — hiện giải thích, không công tắc giả.
 */
export interface LifecycleEditorProps {
  identity: Identity;
  definition: RecordTypeDefinition;
  onChange: (definition: RecordTypeDefinition) => void;
}

export function LifecycleEditor({
  identity, definition, onChange,
}: LifecycleEditorProps) {
  const locale = useLocale();
  const t = (key: Parameters<typeof builderLabel>[1]) =>
    builderLabel(locale, key);
  const statuses = lifecycleStatuses(definition);
  const transitions = definition.transitions ?? [];
  const setTransitions = (next: StateTransitionDef[]) =>
    onChange({ ...definition, transitions: next });

  return (
    <section className="rb-panel" aria-label={t('lifecycle')}>
      <h3>{t('lifecycle')}</h3>
      <div className="rb-grid">
        <TextField
          label={t('initialStatus')}
          value={definition.initialStatus ?? ''}
          onChange={(event) => onChange({
            ...definition,
            initialStatus: slugifyCode(event.target.value) || null,
          })}
        />
        <TextField
          label={t('lockedStatuses')}
          value={(definition.lockedStatuses ?? []).join(' ,')}
          onChange={(event) => onChange({
            ...definition,
            lockedStatuses: event.target.value.split(' ,')
              .map((s) => slugifyCode(s)).filter(Boolean),
          })}
        />
      </div>
      <div className="rb-status-cards">
        {statuses.map((item, index) => (
          <span key={item.status} className="rb-row">
            {index > 0 && <CanonicalIcon action="arrowRight" />}
            <span className="rb-status-card">
              <strong>{item.status}</strong>
              {item.locked && <span className="rb-muted">{t('lockedStatus')}</span>}
            </span>
          </span>
        ))}
      </div>
      {transitions.map((transition, index) => (
        <TransitionRow
          key={index}
          identity={identity}
          definition={definition}
          transition={transition}
          onChange={(next) => setTransitions(
            transitions.map((item, i) => (i === index ? next : item)))}
          onRemove={() => setTransitions(
            transitions.filter((_, i) => i !== index))}
        />
      ))}
      <div>
        <Btn
          variant="secondary"
          onClick={() => setTransitions([...transitions, emptyTransition()])}
        >
          {t('addTransition')}
        </Btn>
      </div>
    </section>
  );
}

function TransitionRow({
  identity, definition, transition, onChange, onRemove,
}: {
  identity: Identity;
  definition: RecordTypeDefinition;
  transition: StateTransitionDef;
  onChange: (transition: StateTransitionDef) => void;
  onRemove: () => void;
}) {
  const locale = useLocale();
  const t = (key: Parameters<typeof builderLabel>[1]) =>
    builderLabel(locale, key);
  const [condition, setCondition] = useState<Condition>({
    field: '', operator: 'eq', valueSource: 'constant', value: '',
  });
  const set = (patch: Partial<StateTransitionDef>) =>
    onChange({ ...transition, ...patch });
  return (
    <div className="rb-card">
      <div className="rb-grid">
        <TextField
          label={`${t('label')} (VI)`} value={transition.labels.vi ?? ''}
          onChange={(event) => {
            const vi = event.target.value;
            onChange({
              ...transition,
              labels: { ...transition.labels, vi },
              name: transition.name || slugifyCode(vi),
            });
          }}
        />
        <TextField
          label={t('code')} value={transition.name}
          onChange={(event) => set({ name: slugifyCode(event.target.value) })}
        />
        <TextField
          label={t('from')} value={transition.fromStatuses.join(', ')}
          onChange={(event) => set({
            fromStatuses: event.target.value.split(',')
              .map((s) => slugifyCode(s)).filter(Boolean),
          })}
        />
        <TextField
          label={t('to')} value={transition.toStatus}
          onChange={(event) => set({
            toStatus: slugifyCode(event.target.value),
          })}
        />
      </div>
      <CheckboxField
        label={t('actionOnly')}
        checked={transition.actionOnly === true}
        onChange={(event) => set({ actionOnly: event.target.checked })}
      />
      <GroupMultiPicker
        identity={identity}
        label={t('callerGroups')}
        value={transition.callerGroups ?? []}
        onChange={(groups) => set({ callerGroups: groups })}
      />
      <CheckboxField
        label={t('actionOnly')}
        checked={transition.actionOnly === true}
        onChange={(event) => set({
          actionOnly: event.target.checked,
        })}
      />
      <p className="rb-muted">{t('guard')}</p>
      <FieldOperatorValuePicker
        fields={definition.fields}
        value={condition}
        allowSubjectAttr
        onChange={(next) => {
          setCondition(next);
          set({
            guardExpression: conditionToExpression(
              next, definition.fields),
          });
        }}
      />
      {transition.guardExpression && (
        <p className="rb-sentence">
          {localizedLabel(transition.labels, locale, transition.name)}
          {': '}{transition.guardExpression}
        </p>
      )}
      <div>
        <IconBtn
          label={t('remove')} dataIcon="trash" danger
          icon={<CanonicalIcon action="trash" />}
          onClick={onRemove}
        />
      </div>
    </div>
  );
}
