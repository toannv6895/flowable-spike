import { useCallback, useEffect, useMemo, useState } from 'react';
import { useLocale } from '../../i18n';
import {
  Btn, CheckboxField, IconBtn, SelectField, TextField,
} from '../../ui';
import { CanonicalIcon } from '../../icons';
import {
  recordBuilderApi,
  type PolicyGrant,
  type PolicySummary,
  type RecordActionDraft,
  type RecordTypeDefinition,
} from '../../api/recordBuilder';
import type { Identity } from '../../api/types';
import {
  MAX_GRANTS, POLICY_OPERATIONS, conditionsToPredicate, designerAccess,
  draftHash, grantWarnings, legacyGrants, predicateToConditions,
  slugifyCode, type Condition,
} from './builderLogic';
import { builderLabel, localizedLabel } from './labels';
import { FieldOperatorValuePicker } from './shared/FieldOperatorValuePicker';
import { ReadableSentence } from './shared/ReadableSentence';
import { SubjectPicker, type SubjectKind } from './shared/SubjectPicker';
import { PolicySimulatePanel } from './PolicySimulatePanel';
import './recordbuilder.css';

/**
 * Soạn chính sách quyền (§4.5): grant chủ thể × loại × thao tác,
 * predicate dựng bằng picker (VÀ/HOẶC/phủ định), bảng trường ×
 * mức ẩn/đọc/ghi, cảnh báo luôn-đúng+export và grant mồ côi.
 * Mô phỏng bắt buộc trước publish ở tầng UI (§3.1): nút publish
 * khoá tới khi mô phỏng chạy trên đúng hash draft hiện tại; sửa
 * draft sau mô phỏng thì phải mô phỏng lại.
 */
export interface DataAccessPolicyBuilderPanelProps {
  identity: Identity;
  policyKey?: string;
  onPublished?: (policy: PolicySummary) => void;
}

const SUBJECT_KINDS: SubjectKind[] = [
  // orgUnit không là chủ thể v1: phạm vi đơn vị đi qua điều kiện
  // thuộc tính orgUnit trong phạm vi hàng (cổng GĐ5).
  'group', 'user', 'tenantRole', 'automation', 'agent',
];

function emptyGrant(typeKey: string): PolicyGrant {
  return {
    subject: { kind: 'group', key: '' },
    typeKey,
    operations: ['read'],
    rowPredicate: null,
    fields: { default: 'read', overrides: {} },
    actions: [],
  };
}

export function DataAccessPolicyBuilderPanel({
  identity, policyKey, onPublished,
}: DataAccessPolicyBuilderPanelProps) {
  const locale = useLocale();
  const t = (key: Parameters<typeof builderLabel>[1]) =>
    builderLabel(locale, key);
  const [policies, setPolicies] = useState<PolicySummary[]>([]);
  const [types, setTypes] = useState<RecordTypeDefinition[]>([]);
  const [actionDefs, setActionDefs] = useState<RecordActionDraft[]>([]);
  const [key, setKey] = useState(policyKey ?? '');
  const [grants, setGrants] = useState<PolicyGrant[]>([]);
  const [simulatedHash, setSimulatedHash] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const { isAdmin } = designerAccess(identity.groups);
  const currentHash = useMemo(
    () => draftHash({ key, grants }), [key, grants]);
  const publishLocked = simulatedHash !== currentHash;
  // Cổng chỉ áp policyKey record-data; mã khác publish từng
  // thành công mà không enforce (bẫy cấu hình) nên cảnh báo +
  // khoá publish ngay ở UI, backend cũng chặn.
  const keyNotEnforced = key !== '' && key !== 'record-data';

  const load = useCallback(async () => {
    try {
      const [list, typeList, actionList] = await Promise.all([
        recordBuilderApi.listPolicies(identity),
        recordBuilderApi.listTypes(identity),
        recordBuilderApi.listActions(identity).catch(() => []),
      ]);
      setPolicies(list);
      setTypes(typeList);
      setActionDefs(actionList);
      if (policyKey) {
        const policy = await recordBuilderApi.getPolicy(identity, policyKey);
        setKey(policy.policyKey);
        setGrants(policy.grants ?? []);
      }
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }, [identity, policyKey]);

  useEffect(() => { void load(); }, [load]);

  const edit = (next: PolicyGrant[]) => setGrants(next);

  const save = async (): Promise<boolean> => {
    try {
      await recordBuilderApi.savePolicyDraft(identity, key, grants);
      setNotice(t('saved'));
      return true;
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
      return false;
    }
  };

  return (
    <section className="rb-panel" aria-label={t('policy')}>
      <div className="rb-row">
        <div className="rb-grow">
          <SelectField
            label={t('selectPolicy')} value={key}
            placeholder={t('selectPolicy')}
            options={policies.map((policy) => ({
              value: policy.policyKey,
              label: `${policy.policyKey} · ${policy.status} · ${t('version')} ${policy.version}`,
            }))}
            onChange={(event) => {
              recordBuilderApi.getPolicy(identity, event.target.value)
                .then((policy) => {
                  setKey(policy.policyKey);
                  setGrants(policy.grants ?? []);
                  setSimulatedHash(null);
                })
                .catch((e) => setError(
                  e instanceof Error ? e.message : String(e)));
            }}
          />
        </div>
        {isAdmin && (
          <Btn
            variant="primary" dataIcon="plus"
            icon={<CanonicalIcon action="plus" context="primary" />}
            onClick={() => {
              setKey('');
              setGrants([]);
              setSimulatedHash(null);
            }}
          >
            {t('newPolicy')}
          </Btn>
        )}
      </div>
      {!isAdmin && <p className="rb-muted">{t('adminOnlyPolicy')}</p>}
      {notice && <p className="rb-ok">{notice}</p>}
      {error && <p className="rb-error" role="alert">{error}</p>}
      <TextField
        label={t('policyKey')} value={key}
        onChange={(event) => setKey(slugifyCode(event.target.value))}
      />
      <p className="rb-muted">{t('grantLimit')}</p>
      {keyNotEnforced && (
        <p className="rb-warn" role="alert">
          {t('policyKeyNotEnforced')}
        </p>
      )}

      {grants.map((grant, index) => (
        <GrantEditor
          key={index}
          identity={identity}
          grant={grant}
          types={types}
          actionDefs={actionDefs}
          onChange={(next) => edit(
            grants.map((item, i) => (i === index ? next : item)))}
          onRemove={() => edit(grants.filter((_, i) => i !== index))}
        />
      ))}
      <div className="rb-row">
        <Btn
          variant="secondary" disabled={!isAdmin || grants.length >= MAX_GRANTS}
          onClick={() => edit([...grants, emptyGrant(types[0]?.typeKey ?? '')])}
        >
          {t('addGrant')}
        </Btn>
        <Btn
          variant="ghost" disabled={!isAdmin}
          onClick={() => edit([...grants, ...legacyGrants(types)])}
        >
          {t('legacyGrant')}
        </Btn>
      </div>

      <PolicySimulatePanel
        identity={identity}
        types={types}
        onSimulated={() => setSimulatedHash(currentHash)}
      />
      {publishLocked && (
        <p className="rb-warn">
          {simulatedHash ? t('simulateStale') : t('simulateFirst')}
        </p>
      )}
      <div className="rb-row">
        <Btn
          variant="secondary" disabled={!isAdmin || !key}
          onClick={() => void save()}
        >
          {t('saveDraft')}
        </Btn>
        <Btn
          variant="primary" dataIcon="check"
          icon={<CanonicalIcon action="check" context="primary" />}
          disabled={!isAdmin || !key || publishLocked || keyNotEnforced}
          onClick={async () => {
            if (!(await save())) return;
            try {
              const published = await recordBuilderApi.publishPolicy(
                identity, key);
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
        <Btn
          variant="ghost" disabled={!isAdmin || !key}
          onClick={async () => {
            try {
              await recordBuilderApi.retirePolicy(identity, key);
              await load();
            } catch (e) {
              setError(e instanceof Error ? e.message : String(e));
            }
          }}
        >
          {t('retire')}
        </Btn>
      </div>
    </section>
  );
}

function GrantEditor({
  identity, grant, types, actionDefs, onChange, onRemove,
}: {
  identity: Identity;
  grant: PolicyGrant;
  types: RecordTypeDefinition[];
  actionDefs: RecordActionDraft[];
  onChange: (grant: PolicyGrant) => void;
  onRemove: () => void;
}) {
  const locale = useLocale();
  const t = (key: Parameters<typeof builderLabel>[1]) =>
    builderLabel(locale, key);
  const definition = types.find((type) => type.typeKey === grant.typeKey);
  const parsed = predicateToConditions(grant.rowPredicate);
  const [rows, setRows] = useState(parsed.rows);
  const [joiner, setJoiner] = useState<'and' | 'or'>(parsed.joiner);
  const warnings = grantWarnings(grant, definition, null);

  const applyPredicate = (
    nextRows: typeof rows, nextJoiner: 'and' | 'or',
  ) => {
    setRows(nextRows);
    setJoiner(nextJoiner);
    onChange({
      ...grant,
      rowPredicate: conditionsToPredicate(
        nextRows, nextJoiner, definition?.fields ?? []),
    });
  };

  return (
    <div className="rb-card">
      <div className="rb-row">
        <strong className="rb-grow">
          {grant.subject.kind}: {grant.subject.key || '—'}
          {' · '}{grant.typeKey}
        </strong>
        <IconBtn
          label={t('remove')} dataIcon="trash" danger
          icon={<CanonicalIcon action="trash" />}
          onClick={onRemove}
        />
      </div>
      {warnings.map((warning) => (
        <p key={warning} className="rb-warn">{t(warning)}</p>
      ))}
      <div className="rb-grid">
        <SelectField
          label={t('subject')} value={grant.subject.kind}
          options={SUBJECT_KINDS.map((kind) => ({
            value: kind,
            label: t(kind === 'group' ? 'group'
              : kind === 'user' ? 'user'
                : kind === 'orgUnit' ? 'orgUnit'
                  : kind === 'tenantRole' ? 'role'
                    : kind === 'automation' ? 'automation' : 'agent'),
          }))}
          onChange={(event) => onChange({
            ...grant,
            subject: { kind: event.target.value, key: '' },
          })}
        />
        <SubjectPicker
          identity={identity}
          kind={grant.subject.kind as SubjectKind}
          value={grant.subject.key}
          onChange={(subjectKey) => onChange({
            ...grant,
            subject: { ...grant.subject, key: subjectKey },
          })}
        />
        <SelectField
          label={t('types')} value={grant.typeKey}
          placeholder={t('selectType')}
          options={types.map((type) => ({
            value: type.typeKey,
            label: localizedLabel(type.labels, locale, type.typeKey),
          }))}
          onChange={(event) => onChange({
            ...grant, typeKey: event.target.value,
          })}
        />
      </div>
      <p className="rb-muted">{t('operations')}</p>
      <div className="rb-checks">
        {POLICY_OPERATIONS.map((op) => (
          <CheckboxField
            key={op}
            label={t(op === 'read' ? 'readOp'
              : op === 'create' ? 'createOp'
                : op === 'update' ? 'updateOp'
                  : op === 'delete' ? 'deleteOp'
                    : op === 'transition' ? 'transitionOp'
                      : op === 'export' ? 'exportOp'
                        : op === 'aggregate' ? 'aggregateOp' : 'searchOp')}
            checked={grant.operations.includes(op)}
            onChange={(event) => onChange({
              ...grant,
              operations: event.target.checked
                ? [...grant.operations, op]
                : grant.operations.filter((item) => item !== op),
            })}
          />
        ))}
      </div>
      <p className="rb-muted">{t('rowScope')}</p>
      {rows.map((row, index) => (
        <div key={index}>
          <FieldOperatorValuePicker
            fields={definition?.fields ?? []}
            value={row.condition}
            allowSubjectAttr
            onChange={(condition: Condition) => applyPredicate(
              rows.map((item, i) => i === index
                ? { ...item, condition } : item), joiner)}
          />
          <div className="rb-row">
            <CheckboxField
              label={t('not')} checked={row.negate}
              onChange={(event) => applyPredicate(
                rows.map((item, i) => i === index
                  ? { ...item, negate: event.target.checked } : item),
                joiner)}
            />
            <IconBtn
              label={t('remove')} dataIcon="trash" danger
              icon={<CanonicalIcon action="trash" />}
              onClick={() => applyPredicate(
                rows.filter((_, i) => i !== index), joiner)}
            />
          </div>
        </div>
      ))}
      <div className="rb-row">
        <Btn
          variant="secondary"
          onClick={() => applyPredicate([...rows, {
            negate: false,
            condition: {
              field: definition?.fields[0]?.name ?? '',
              operator: 'eq', valueSource: 'constant', value: '',
            },
          }], joiner)}
        >
          {t('addField')}
        </Btn>
        {rows.length > 1 && (
          <SelectField
            label={`${t('and')} / ${t('or')}`} value={joiner}
            options={[
              { value: 'and', label: t('and') },
              { value: 'or', label: t('or') },
            ]}
            onChange={(event) => applyPredicate(
              rows, event.target.value as 'and' | 'or')}
          />
        )}
      </div>
      <ReadableSentence
        predicateJson={grant.rowPredicate}
        fields={definition?.fields ?? []}
      />
      <p className="rb-muted">{t('actions')}</p>
      <div className="rb-checks">
        {actionDefs
          .filter((action) => !action.targetTypeKey
            || action.targetTypeKey === grant.typeKey)
          .map((action) => (
            <CheckboxField
              key={action.actionKey}
              label={localizedLabel(action.labels, locale, action.actionKey)}
              checked={(grant.actions ?? []).includes(action.actionKey)}
              onChange={(event) => onChange({
                ...grant,
                actions: event.target.checked
                  ? [...(grant.actions ?? []), action.actionKey]
                  : (grant.actions ?? []).filter(
                    (item) => item !== action.actionKey),
              })}
            />
          ))}
        {actionDefs.length === 0 && (
          <span className="rb-muted">{t('empty')}</span>
        )}
      </div>
      <p className="rb-muted">{t('fieldAccess')}</p>
      <div className="rb-table-wrap">
        <table className="rb-table">
          <tbody>
            {(definition?.fields ?? []).map((field) => {
              const access = grant.fields?.overrides[field.name]
                ?? grant.fields?.default ?? 'hidden';
              return (
                <tr key={field.name}>
                  <td>
                    {localizedLabel(field.labels, locale, field.name)}
                    {field.sensitive
                      ? <span className="rb-warn"> · {t('sensitive')}</span>
                      : null}
                  </td>
                  <td>
                    <SelectField
                      label={t('fieldAccess')} value={access}
                      options={[
                        { value: 'hidden', label: t('hidden') },
                        { value: 'read', label: t('read') },
                        { value: 'write', label: t('write') },
                      ]}
                      onChange={(event) => onChange({
                        ...grant,
                        fields: {
                          default: grant.fields?.default ?? 'hidden',
                          overrides: {
                            ...(grant.fields?.overrides ?? {}),
                            [field.name]: event.target.value,
                          },
                        },
                      })}
                    />
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
      {definition?.fields.some((field) => field.sensitive) && (
        <p className="rb-muted">{t('sensitiveHint')}</p>
      )}
    </div>
  );
}
