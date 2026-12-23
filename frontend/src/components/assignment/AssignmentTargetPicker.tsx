// AssignmentTargetPicker: chọn target giao việc, ít chữ — type
// icon+nhãn ngắn, search options kèm badge nguồn/memberCount/cảnh báo
// trống, expression/amount khi cần, fallback một cấp, preview resolve
// với initiator mẫu. Dùng chung BPMN/CMMN/Lifecycle/SLA/security/form.
import { t as tr } from '../../i18n';
import { useEffect, useMemo, useRef, useState } from 'react';
import { Input, Select, Switch, Tooltip } from 'antd';
import {
  ApartmentOutlined, CloseOutlined, ContactsOutlined, DollarCircleOutlined,
  EyeOutlined, FunctionOutlined, IdcardOutlined, PlusOutlined, TagsOutlined,
  TeamOutlined, UserOutlined, UserSwitchOutlined, WarningOutlined,
} from '@ant-design/icons';
import type { Identity } from '../../api/types';
import { Hint } from '../ui';
import { assignmentApi } from './api';
import {
  ASSIGNMENT_TARGET_TYPES, AssignmentOption, AssignmentPreview,
  AssignmentTarget, AssignmentTargetType, AuthorityConfig,
  KEY_TARGET_TYPES, localAssignmentPreview, normalizeAssignmentTarget,
} from './assignmentTarget';
import { Btn } from '../../ui';
export const ASSIGNMENT_TYPE_META: Record<AssignmentTargetType, {
  label: string; icon: React.ReactNode;
}> = {
  user: { get label() { return tr('common.user'); }, icon: <UserOutlined aria-hidden /> },
  group: { get label() { return tr('common.groups'); }, icon: <TeamOutlined aria-hidden /> },
  role: { get label() { return tr('identity.roles'); }, icon: <IdcardOutlined aria-hidden /> },
  orgUnit: { get label() { return tr('common.unit'); }, icon: <ApartmentOutlined aria-hidden /> },
  position: { get label() { return tr('common.position893e'); }, icon: <ContactsOutlined aria-hidden /> },
  managerOf: { get label() { return tr('assignment.managerOf'); }, icon: <UserSwitchOutlined aria-hidden /> },
  orgUnitManager: { get label() { return tr('assignment.unitManager'); }, icon: <ApartmentOutlined aria-hidden /> },
  authority: { get label() { return tr('assignment.approvalLimit'); }, icon: <DollarCircleOutlined aria-hidden /> },
  caseRole: { get label() { return tr('assignment.caseRole'); }, icon: <TagsOutlined aria-hidden /> },
  expression: { get label() { return tr('common.expression'); }, icon: <FunctionOutlined aria-hidden /> },
};

// Placeholder says what to choose in the user's language, never a raw
// internal type name such as "user".
const keyPlaceholder = (type: AssignmentTargetType): string =>
  tr('assignment.chooseTarget', [
    ASSIGNMENT_TYPE_META[type].label.toLowerCase()]);

export function AssignmentTargetPicker({
  identity, value, onChange, types, caseRoles, allowClear = true,
  showPreview = true, depth = 0, ariaLabel = tr('assignment.target'),
}: {
  identity?: Identity;
  value: AssignmentTarget | null;
  onChange: (target: AssignmentTarget | null) => void;
  /** Giới hạn type hiển thị (vd form picker chỉ user/group). */
  types?: AssignmentTargetType[];
  /** Case role names sẵn có (CMMN caseRoles) cho type caseRole. */
  caseRoles?: string[];
  allowClear?: boolean;
  showPreview?: boolean;
  depth?: number;
  ariaLabel?: string;
}) {
  const target = normalizeAssignmentTarget(value) ?? { type: 'user' as const };
  const [options, setOptions] = useState<AssignmentOption[]>([]);
  const [loading, setLoading] = useState(false);
  const [query, setQuery] = useState('');
  const [preview, setPreview] = useState<AssignmentPreview | null>(null);
  const [initiator, setInitiator] = useState(identity?.user || 'initiator');
  const [showFallback, setShowFallback] = useState(Boolean(target.fallback));
  const searchTimer = useRef<number | undefined>(undefined);
  const typeOptions = (types?.length ? types : ASSIGNMENT_TARGET_TYPES)
    .filter((type) => ASSIGNMENT_TARGET_TYPES.includes(type));
  const needsKey = KEY_TARGET_TYPES.includes(target.type)
    || target.type === 'managerOf' || target.type === 'orgUnitManager';

  const loadOptions = (type: AssignmentTargetType, q: string) => {
    if (!identity) {
      setOptions([]);
      return;
    }
    setLoading(true);
    assignmentApi.options(identity, type, q)
      .then(setOptions)
      .catch(() => setOptions([]))
      .finally(() => setLoading(false));
  };

  useEffect(() => {
    if (needsKey) loadOptions(target.type, '');
    else setOptions([]);
    setQuery('');
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [target.type, identity?.tenant, identity?.user]);

  const targetJson = JSON.stringify(target);
  useEffect(() => {
    if (!showPreview || depth > 0) return;
    const parsed = normalizeAssignmentTarget(JSON.parse(targetJson));
    if (!parsed) return;
    if (!identity) {
      setPreview(localAssignmentPreview(parsed));
      return;
    }
    const timer = window.setTimeout(() => {
      assignmentApi.preview(identity, parsed, {
        initiator, amount: parsed.amount ?? 1000000,
      }).then(setPreview).catch(() => setPreview(localAssignmentPreview(parsed)));
    }, 350);
    return () => window.clearTimeout(timer);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [targetJson, initiator, showPreview, depth]);

  const patch = (next: Partial<AssignmentTarget>) => {
    const merged = normalizeAssignmentTarget({ ...target, ...next });
    if (merged) onChange(merged);
  };

  const changeType = (type: AssignmentTargetType) => {
    const keepKey = KEY_TARGET_TYPES.includes(type)
      && KEY_TARGET_TYPES.includes(target.type);
    onChange(normalizeAssignmentTarget({
      type,
      key: keepKey ? target.key : undefined,
      expression: type === 'expression' ? target.expression : undefined,
      amount: type === 'authority' ? target.amount : undefined,
      amountVariable: type === 'authority'
        ? target.amountVariable ?? 'amount' : undefined,
      fallback: target.fallback,
    }));
  };

  const selectOptions = useMemo(() => {
    const merged = [...options];
    if (target.type === 'caseRole') {
      for (const role of caseRoles ?? []) {
        if (!merged.some((o) => o.key === role)) {
          merged.unshift({
            type: 'caseRole', key: role, label: role, source: 'case',
          });
        }
      }
    }
    if (target.key && !merged.some((o) => o.key === target.key)) {
      merged.unshift({
        type: target.type, key: target.key, label: target.key,
      });
    }
    if (query.trim() && !merged.some((o) => o.key === query.trim())) {
      merged.push({
        type: target.type, key: query.trim(), label: query.trim(),
        source: 'custom',
      });
    }
    return merged.map((option) => ({
      value: option.key,
      label: (
        <span className="assignment-option">
          <span className="assignment-option-label">{option.label}</span>
          {option.label !== option.key && <code>{option.key}</code>}
          {option.memberCount != null && (
            <span className="badge" title={tr('common.members')}>
              <TeamOutlined aria-hidden /> {option.memberCount}
            </span>
          )}
          {option.empty && (
            <Tooltip title={tr('assignment.emptyNoRecipients')}>
              <WarningOutlined className="assignment-empty" aria-label={tr('common.empty8fc0')} />
            </Tooltip>
          )}
        </span>
      ),
      title: option.key,
    }));
  }, [options, query, target.key, target.type, caseRoles]);

  const selectedOption = options.find((o) => o.key === target.key);

  return (
    <div data-region="assignment.picker" className="assignment-picker" aria-label={ariaLabel}>
      <div className="assignment-row">
        <Select<AssignmentTargetType>
          aria-label={tr('assignment.targetType')}
          value={target.type}
          onChange={changeType}
          popupMatchSelectWidth={false}
          options={typeOptions.map((type) => ({
            value: type,
            label: (
              <span className="assignment-type">
                {ASSIGNMENT_TYPE_META[type].icon}
                {ASSIGNMENT_TYPE_META[type].label}
              </span>
            ),
          }))}
        />
        {needsKey && (
          <Select<string>
            aria-label={tr('assignment.targetKey')}
            showSearch
            allowClear={target.type === 'managerOf'
              || target.type === 'orgUnitManager'}
            loading={loading}
            value={target.key}
            placeholder={keyPlaceholder(target.type)}
            filterOption={false}
            options={selectOptions}
            onSearch={(q) => {
              setQuery(q);
              window.clearTimeout(searchTimer.current);
              searchTimer.current = window.setTimeout(
                () => loadOptions(target.type, q), 250);
            }}
            onChange={(key) => patch({ key: key || undefined })}
            notFoundContent={loading ? '…' : '—'}
          />
        )}
        {selectedOption?.empty && (
          <Tooltip title={tr('assignment.emptyNoRecipients')}>
            <WarningOutlined className="assignment-empty" aria-label={tr('assignment.emptyTarget')} />
          </Tooltip>
        )}
        {allowClear && value && depth === 0 && (
          <Btn variant="ghost" type="button" className="assignment-clear"
            aria-label={tr('assignment.clearAssignmentTarget')} title={tr('form.clear')}
            onClick={() => onChange(null)}>
            <CloseOutlined aria-hidden />
          </Btn>
        )}
      </div>

      {target.type === 'expression' && (
        <Input
          aria-label={`${ariaLabel} expression`}
          value={target.expression ?? ''}
          placeholder={tr('assignment.managerId')}
          onChange={(e) => patch({ expression: e.target.value || undefined })}
        />
      )}
      {target.type === 'authority' && (
        <div className="assignment-row">
          <Input
            aria-label={`${ariaLabel} amount variable`}
            value={target.amountVariable ?? ''}
            placeholder="amount"
            onChange={(e) => patch({
              amountVariable: e.target.value || undefined,
            })}
          />
          <Input
            aria-label={`${ariaLabel} amount`}
            type="number"
            value={target.amount ?? ''}
            placeholder={tr('assignment.limit')}
            onChange={(e) => patch({
              amount: e.target.value ? Number(e.target.value) : undefined,
            })}
          />
        </div>
      )}

      {depth === 0 && (
        showFallback || target.fallback ? (
          <div className="assignment-fallback">
            <span className="assignment-fallback-label">
              {tr('assignment.ifEmptyAssignTo')}
              <Btn variant="ghost" type="button" className="assignment-clear"
                aria-label={tr('assignment.dropFallback')} title={tr('assignment.dropFallback')}
                onClick={() => {
                  setShowFallback(false);
                  patch({ fallback: undefined });
                }}>
                <CloseOutlined aria-hidden />
              </Btn>
            </span>
            <AssignmentTargetPicker
              identity={identity}
              value={target.fallback ?? { type: 'user' }}
              types={types}
              caseRoles={caseRoles}
              allowClear={false}
              showPreview={false}
              depth={depth + 1}
              ariaLabel={`${ariaLabel} fallback`}
              onChange={(fallback) => patch({
                fallback: fallback ?? undefined,
              })}
            />
          </div>
        ) : (
          <Btn variant="ghost" type="button" className="assignment-add-fallback"
            onClick={() => setShowFallback(true)}>
            <PlusOutlined aria-hidden /> {tr('assignment.ifEmpty')}
          </Btn>
        )
      )}

      {showPreview && depth === 0 && normalizeAssignmentTarget(value) && (
        <div className="assignment-preview" aria-label={tr('assignment.previewRecipients')}>
          <span className="assignment-preview-label">
            <EyeOutlined aria-hidden /> {tr('assignment.recipient')}
          </span>
          <Input
            aria-label={tr('assignment.sampleInitiatorForPreview')}
            size="small"
            value={initiator}
            placeholder={tr('assignment.sampleInitiator')}
            onChange={(e) => setInitiator(e.target.value)}
          />
          <span className="assignment-preview-result">
            {preview?.assignee && preview.assignee !== initiator.trim() && (
              <span className="badge" title={tr('common.assignee')}>
                <UserOutlined aria-hidden /> {preview.assignee}
              </span>
            )}
            {preview?.candidateGroups.map((group) => (
              <span key={group} className="badge" title={tr('assignment.candidateGroup')}>
                <TeamOutlined aria-hidden /> {group}
              </span>
            ))}
            {preview?.candidateUsers.map((user) => (
              <span key={user} className="badge" title={tr('assignment.candidateUser')}>
                <UserOutlined aria-hidden /> {user}
              </span>
            ))}
            {preview?.empty && (
              <span className="badge warning">
                <WarningOutlined aria-hidden /> {tr('assignment.noRecipientsYet')}
              </span>
            )}
            {preview?.warnings.map((warning) => {
              const org = /^User (.+) has no org profile; assigned as-is$/.exec(warning);
              const text = org ? tr('assignment.noOrgProfile', [org[1]])
                : /target requires key/.test(warning)
                  ? tr('assignment.targetRequiresKey')
                  : /user not found|no target resolved/i.test(warning)
                    ? tr('assignment.userNotFound')
                    : tr('assignment.warningGeneric');
              return (
              <span key={warning} className="badge warning assignment-warning">
                <WarningOutlined aria-hidden /> {text}
              </span>);
            })}
          </span>
        </div>
      )}
    </div>
  );
}

/** Authority: enforce toggle + amount variable + segregation of duties. */
export function AuthorityFields({ value, onChange }: {
  value: AuthorityConfig;
  onChange: (patch: AuthorityConfig) => void;
}) {
  return (
    <div className="authority-fields">
      <label className="authority-check">
        <Switch
          size="small"
          aria-label={tr('assignment.authorityEnforce')}
          checked={Boolean(value.authorityEnforce)}
          onChange={(checked) => onChange({ authorityEnforce: checked })}
        />
        {tr('assignment.authority')}
        <Hint text={tr('assignment.blockCompletionWhenTheApproverExceedsThe')} />
      </label>
      {value.authorityEnforce && (
        <Input
          aria-label={tr('assignment.authorityAmountVariable')}
          value={value.authorityAmountVariable ?? ''}
          placeholder="amount"
          onChange={(e) => onChange({
            authorityAmountVariable: e.target.value || undefined,
          })}
        />
      )}
      <label className="authority-check">
        <Switch
          size="small"
          aria-label={tr('assignment.segregationOfDuties')}
          checked={Boolean(value.segregationOfDuties)}
          onChange={(checked) => onChange({ segregationOfDuties: checked })}
        />
        {tr('assignment.segregationOfDuties')}
        <Hint text={tr('assignment.segregationOfDutiesTheInitiatorCannotApprove')} />
      </label>
    </div>
  );
}
