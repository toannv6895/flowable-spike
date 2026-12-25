import { t as tr } from '../../i18n';
import { useId, useMemo, useRef, useState } from 'react';
import {
  AppstoreOutlined, CloseOutlined, DeleteOutlined, DownOutlined,
  IdcardOutlined, RightOutlined, TeamOutlined, UserOutlined,
  WarningOutlined,
} from '@ant-design/icons';
import { IconBtn } from '../ui';
import { Btn, CheckboxField, Chip, SelectField, TextField } from '../../ui';
import type {
  AccessCmp, AccessCmpOp, AccessDirectory, AccessDirectoryOption,
  AccessGroup, AccessNode, AccessPolicy, AccessRowRule, AccessScope,
  AccessSubject, AccessSubjectType,
} from './api';
import { EMPTY_ACCESS_DIRECTORY } from './api';
import {
  CMP_OPS, accessWarnings, countConditions, errorAt, formatCmpValue,
  humanizeKey, matchesSearch, newCondition, newGroup, newRowRule,
  predicateText, ROW_OPERATIONS, SUBJECT_TYPES, validateAccess,
  withCmpOp, withCmpValue, type AccessError,
} from './accessLogic';

// Editor Quyền truy cập dùng chung app + page/menu (desktop).
// Đối tượng/phạm vi chọn theo id từ danh bạ thật (combobox tìm kiếm
// + tab loại); nhập mã thủ công chỉ là đường dự phòng khi danh bạ
// chưa tải được/chưa có mục, hiện rõ trạng thái đó. Điều kiện dạng
// câu trường–phép so–giá trị, VÀ/HOẶC ở rail trái thay hộp lồng hộp.
// Server vẫn là nơi enforce + đồng bộ; client chỉ soạn thảo.

const SUBJECT_LABEL = {
  user: 'workspaceApp.accessSubjectUser',
  group: 'workspaceApp.accessSubjectGroup',
  role: 'workspaceApp.accessSubjectRole',
} as const;

const SUBJECT_ICON = {
  user: <UserOutlined aria-hidden />,
  group: <TeamOutlined aria-hidden />,
  role: <IdcardOutlined aria-hidden />,
} as const;

const SCOPE_LABEL = {
  tenant: 'workspaceApp.accessScopeTenant',
  app: 'workspaceApp.accessScopeApp',
  menu: 'workspaceApp.accessScopeMenu',
  page: 'workspaceApp.accessScopePage',
  org: 'workspaceApp.accessScopeOrg',
} as const;

const OPERATION_LABEL = {
  read: 'workspaceApp.accessOpRead',
  search: 'workspaceApp.accessOpSearch',
  export: 'workspaceApp.accessOpExport',
} as const;

const CMP_LABEL = {
  eq: 'workspaceApp.accessCmpEq',
  ne: 'workspaceApp.accessCmpNe',
  in: 'workspaceApp.accessCmpIn',
  startsWith: 'workspaceApp.accessCmpStartsWith',
  contains: 'workspaceApp.accessCmpContains',
  endsWith: 'workspaceApp.accessCmpEndsWith',
  like: 'workspaceApp.accessCmpLike',
  matches: 'workspaceApp.accessCmpMatches',
  isNull: 'workspaceApp.accessCmpIsNull',
  isNotNull: 'workspaceApp.accessCmpIsNotNull',
} as const;

const ERROR_LABEL = {
  emptyTypeKey: 'workspaceApp.accessErrEmptyTypeKey',
  noOperations: 'workspaceApp.accessErrNoOperations',
  emptyField: 'workspaceApp.accessErrEmptyField',
  emptyValue: 'workspaceApp.accessErrEmptyValue',
  invalidRegex: 'workspaceApp.accessErrInvalidRegex',
  emptyPredicate: 'workspaceApp.accessErrEmptyPredicate',
} as const;

const WARNING_LABEL = {
  noSubjects: 'workspaceApp.accessNoSubjects',
  directUser: 'workspaceApp.accessWarnDirectUser',
  exportEnabled: 'workspaceApp.accessWarnExport',
} as const;

function optionLabel(
  options: AccessDirectoryOption[], id: string,
): string {
  return options.find((option) => option.id === id)?.label ?? id;
}

export function subjectLabel(
  subject: AccessSubject, directory: AccessDirectory,
): string {
  const options = subject.type === 'group' ? directory.groups
    : subject.type === 'role' ? directory.roles : directory.users;
  return optionLabel(options, subject.id);
}

export function scopeLabel(
  scope: AccessScope, directory: AccessDirectory,
  menuPages: AccessDirectoryOption[],
): string {
  if (scope.type === 'org') return optionLabel(directory.orgUnits, scope.key);
  if (scope.type === 'menu' || scope.type === 'page') {
    return optionLabel(menuPages, scope.key);
  }
  return scope.key;
}

export function recordTypeLabel(
  typeKey: string, directory: AccessDirectory,
): string {
  const found = directory.recordTypes.find((type) => type.typeKey === typeKey);
  return found?.label ?? humanizeKey(typeKey);
}

function fieldLabel(
  typeKey: string, field: string, directory: AccessDirectory,
): string {
  const type = directory.recordTypes.find((item) => item.typeKey === typeKey);
  const found = type?.fields.find((item) => item.name === field);
  return found?.label ?? humanizeKey(field);
}

/** Câu hiệu lực tiếng Việt/EN cho cột tóm tắt (oracle của người sửa). */
export function accessSummarySentences(
  policy: AccessPolicy,
  directory: AccessDirectory = EMPTY_ACCESS_DIRECTORY,
  menuPages: AccessDirectoryOption[] = [],
): string[] {
  if (policy.mode !== 'restricted') {
    return [tr('workspaceApp.accessInheritHint')];
  }
  const sentences: string[] = [];
  if (!policy.subjects.length) {
    sentences.push(tr('workspaceApp.accessSummaryNoSubjects'));
  } else {
    const names = policy.subjects.map((subject) =>
      `${tr(SUBJECT_LABEL[subject.type]).toLowerCase()} `
      + subjectLabel(subject, directory));
    const joined = names.length > 1
      ? `${names.slice(0, -1).join(', ')} `
        + `${tr('workspaceApp.accessAnd').toLowerCase()} `
        + names[names.length - 1]
      : names[0];
    const org = policy.scopes.filter((scope) => scope.type === 'org');
    const menu = policy.scopes.filter(
      (scope) => scope.type === 'menu' || scope.type === 'page');
    let suffix = '';
    if (org.length) {
      suffix += tr('workspaceApp.accessSummaryScopeOrg', [
        org.map((scope) => scopeLabel(scope, directory, menuPages))
          .join(', '),
      ]);
    }
    if (menu.length) {
      suffix += tr('workspaceApp.accessSummaryScopeMenu', [
        menu.map((scope) => scopeLabel(scope, directory, menuPages))
          .join(', '),
      ]);
    }
    sentences.push(tr('workspaceApp.accessSummaryRestricted', [joined, suffix]));
  }
  for (const rule of policy.rowAccess) {
    const operations = rule.operations
      .map((op) => tr(OPERATION_LABEL[op])).join(', ');
    const condition = predicateText(
      rule.predicate,
      (field) => fieldLabel(rule.typeKey, field, directory),
      (op) => tr(CMP_LABEL[op]),
      (op) => tr(op === 'and'
        ? 'workspaceApp.accessAnd' : 'workspaceApp.accessOr'),
    );
    sentences.push(condition
      ? tr('workspaceApp.accessSummaryRow', [
        recordTypeLabel(rule.typeKey, directory), operations, condition,
      ])
      : tr('workspaceApp.accessSummaryRowPlain', [
        recordTypeLabel(rule.typeKey, directory), operations,
      ]));
  }
  return sentences;
}

export function accessWarningLabels(policy: AccessPolicy): string[] {
  // noSubjects đã nằm trong câu hiệu lực, không lặp ở khối cảnh báo.
  return accessWarnings(policy)
    .filter((code) => code !== 'noSubjects')
    .map((code) => tr(WARNING_LABEL[code]));
}

interface PickerOption extends AccessDirectoryOption {
  typeLabel?: string;
  subjectType?: AccessSubjectType;
}

/**
 * Combobox tìm kiếm một ô: gõ lọc không dấu, ↑↓/Enter/Esc, chọn
 * theo id thật. Danh sách rỗng hiện trạng thái trong dropdown,
 * không bày ô text tự do thay picker.
 */
function OptionPicker(props: {
  label: string;
  placeholder: string;
  options: PickerOption[];
  disabled?: boolean;
  onPick: (option: PickerOption) => void;
}) {
  const [query, setQuery] = useState('');
  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(0);
  const listId = useId().replace(/:/g, '');
  const inputRef = useRef<HTMLInputElement>(null);
  const filtered = useMemo(
    () => props.options
      .filter((option) => matchesSearch(
        query, option.label, option.id, option.sub ?? ''))
      .slice(0, 30),
    [props.options, query],
  );
  const pick = (option: PickerOption) => {
    props.onPick(option);
    setQuery('');
    setOpen(false);
    setActive(0);
    inputRef.current?.focus();
  };
  return (
    <div className="wa-access-picker">
      <TextField
        ref={inputRef}
        type="search"
        aria-label={props.label}
        placeholder={props.placeholder}
        value={query}
        disabled={props.disabled}
        role="combobox"
        aria-expanded={open}
        aria-controls={listId}
        aria-autocomplete="list"
        autoComplete="off"
        onFocus={() => setOpen(true)}
        onBlur={() => window.setTimeout(() => setOpen(false), 120)}
        onChange={(event) => {
          setQuery(event.target.value);
          setOpen(true);
          setActive(0);
        }}
        onKeyDown={(event) => {
          if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
            event.preventDefault();
            setOpen(true);
            setActive((current) => {
              const delta = event.key === 'ArrowDown' ? 1 : -1;
              return Math.max(0, Math.min(filtered.length - 1, current + delta));
            });
          } else if (event.key === 'Enter') {
            event.preventDefault();
            if (open && filtered[active]) pick(filtered[active]);
          } else if (event.key === 'Escape') {
            setOpen(false);
          }
        }}
      />
      {open && !props.disabled && (
        <ul className="wa-access-picker-list" id={listId} role="listbox"
          aria-label={props.label}>
          {filtered.map((option, index) => (
            <li key={`${option.typeLabel ?? ''}:${option.id}`}
              role="option" aria-selected={index === active}
              className={`wa-access-picker-item${index === active ? ' is-active' : ''}`}
              onMouseDown={(event) => {
                event.preventDefault();
                pick(option);
              }}
              onMouseEnter={() => setActive(index)}>
              <span className="wa-access-picker-name" title={option.label}>
                {option.label}
              </span>
              {option.typeLabel && (
                <span className="wa-access-chip-type">{option.typeLabel}</span>
              )}
              {option.label !== option.id && (
                <span className="wa-access-key">{option.id}</span>
              )}
              {option.sub && option.sub !== option.id && (
                <span className="wa-access-key">{option.sub}</span>
              )}
            </li>
          ))}
          {!filtered.length && (
            <li className="wa-access-picker-empty" role="option"
              aria-selected={false} aria-disabled="true">
              {props.options.length
                ? tr('workspaceApp.accessNoResults')
                : tr('workspaceApp.accessDirectoryEmpty')}
            </li>
          )}
        </ul>
      )}
    </div>
  );
}

function ManualAdd(props: {
  typeLabel?: string;
  disabled?: boolean;
  onAdd: (code: string) => void;
}) {
  const [code, setCode] = useState('');
  const add = () => {
    const trimmed = code.trim();
    if (!trimmed) return;
    props.onAdd(trimmed);
    setCode('');
  };
  return (
    <div className="wa-access-manual">
      <TextField
        aria-label={tr('workspaceApp.accessManualCode')}
        placeholder={tr('workspaceApp.accessManualCode')}
        value={code}
        disabled={props.disabled}
        onChange={(event) => setCode(event.target.value)}
        onKeyDown={(event) => {
          if (event.key === 'Enter') { event.preventDefault(); add(); }
        }}
      />
      <Btn type="button" size="sm" variant="secondary"
        disabled={props.disabled || !code.trim()} onClick={add}>
        {tr('workspaceApp.accessAddManual')}
      </Btn>
    </div>
  );
}

function SubjectPicker(props: {
  value: AccessPolicy;
  directory: AccessDirectory;
  disabled?: boolean;
  onChange: (next: AccessPolicy) => void;
}) {
  const { value, directory } = props;
  const [tab, setTab] = useState<'all' | AccessSubjectType>('all');
  const [manualType, setManualType] = useState<AccessSubjectType>('group');
  const byType: Record<AccessSubjectType, AccessDirectoryOption[]> = {
    group: directory.groups,
    role: directory.roles,
    user: directory.users,
  };
  const options: PickerOption[] = (['group', 'role', 'user'] as const)
    .filter((type) => tab === 'all' || tab === type)
    .flatMap((type) => byType[type]
      .filter((option) => !value.subjects.some(
        (subject) => subject.type === type && subject.id === option.id))
      .map((option) => ({
        ...option,
        typeLabel: tr(SUBJECT_LABEL[type]),
        subjectType: type,
      })));
  const directoryForTab = tab === 'all'
    ? SUBJECT_TYPES.reduce((sum, type) => sum + byType[type].length, 0)
    : byType[tab].length;
  const addSubject = (type: AccessSubjectType, id: string) => {
    if (value.subjects.some((s) => s.type === type && s.id === id)) return;
    props.onChange({
      ...value, subjects: [...value.subjects, { type, id }],
    });
  };
  return (
    <div className="wa-access-picker-block">
      <div className="wa-access-tabs" role="group"
        aria-label={tr('workspaceApp.accessSubjects')}>
        {(['all', 'group', 'role', 'user'] as const).map((item) => (
          <Chip key={item} active={tab === item} disabled={props.disabled}
            onClick={() => setTab(item)}>
            {item === 'all'
              ? tr('workspaceApp.accessAllTypes')
              : tr(SUBJECT_LABEL[item])}
          </Chip>
        ))}
        <span className="wa-access-count">
          {tr('workspaceApp.accessSelectedCount', [value.subjects.length])}
        </span>
      </div>
      <OptionPicker
        label={tr('workspaceApp.accessSearchSubject')}
        placeholder={tr('workspaceApp.accessSearchSubject')}
        options={options}
        disabled={props.disabled}
        onPick={(option) => addSubject(
          option.subjectType as AccessSubjectType, option.id)}
      />
      {directoryForTab === 0 && !props.disabled && (
        <>
          <p className="wa-access-hint" role="status">
            {directory.failed.length
              ? tr('workspaceApp.accessDirectoryFailed')
              : tr('workspaceApp.accessDirectoryEmpty')}
          </p>
          <div className="wa-access-manual-row">
            <SelectField aria-label={tr('workspaceApp.accessSubjects')}
              value={tab === 'all' ? manualType : tab}
              disabled={tab !== 'all'}
              onChange={(event) => setManualType(
                event.target.value as AccessSubjectType)}>
              {SUBJECT_TYPES.map((type) => (
                <option key={type} value={type}>
                  {tr(SUBJECT_LABEL[type])}
                </option>
              ))}
            </SelectField>
            <ManualAdd disabled={props.disabled}
              onAdd={(code) => addSubject(
                tab === 'all' ? manualType : tab, code)} />
          </div>
        </>
      )}
    </div>
  );
}

function ScopeGroup(props: {
  title: string;
  emptyText: string;
  searchLabel: string;
  scopes: AccessScope[];
  options: AccessDirectoryOption[];
  directory: AccessDirectory;
  menuPages: AccessDirectoryOption[];
  disabled?: boolean;
  onAdd: (key: string) => void;
  onRemove: (scope: AccessScope) => void;
}) {
  const available = props.options.filter((option) =>
    !props.scopes.some((scope) => scope.key === option.id));
  return (
    <div className="wa-access-scope-group">
      <span className="wa-access-sublabel">{props.title}</span>
      <div className="wa-access-chips">
        {props.scopes.map((scope) => {
          const label = scopeLabel(scope, props.directory, props.menuPages);
          return (
            <span key={`${scope.type}:${scope.key}`} className="wa-access-chip"
              title={`${tr(SCOPE_LABEL[scope.type])} ${label}`}>
              <AppstoreOutlined aria-hidden />
              <span className="wa-access-chip-type">
                {tr(SCOPE_LABEL[scope.type])}
              </span>
              <span className="wa-access-chip-name">{label}</span>
              {label !== scope.key && (
                <span className="wa-access-key">{scope.key}</span>
              )}
              {!props.disabled && (
                <IconBtn
                  label={`${tr('workspaceApp.accessRemoveScope')} ${label}`}
                  onClick={() => props.onRemove(scope)}>
                  <CloseOutlined />
                </IconBtn>
              )}
            </span>
          );
        })}
        {!props.scopes.length && (
          <span className="wa-access-empty">{props.emptyText}</span>
        )}
      </div>
      {!props.disabled && (
        <>
          <OptionPicker
            label={props.searchLabel}
            placeholder={props.searchLabel}
            options={available}
            onPick={(option) => props.onAdd(option.id)}
          />
          {props.options.length === 0 && (
            <ManualAdd onAdd={props.onAdd} />
          )}
        </>
      )}
    </div>
  );
}

function valuePlaceholder(cmp: AccessCmpOp): string {
  if (cmp === 'startsWith' || cmp === 'like') return 'OUC-';
  if (cmp === 'matches') return '^OUC-.*$';
  if (cmp === 'in') return 'A1';
  return 'A1';
}

function InValueInput(props: {
  value: AccessCmp;
  disabled?: boolean;
  error?: string;
  onChange: (next: AccessCmp) => void;
}) {
  const [draft, setDraft] = useState('');
  const items = formatCmpValue(props.value)
    .split(',').map((item) => item.trim()).filter(Boolean);
  const commit = (next: string[]) =>
    props.onChange({ ...props.value, value: next.join(', ') });
  const addDraft = () => {
    const parts = draft.split(',').map((item) => item.trim()).filter(Boolean);
    if (!parts.length) return;
    commit([...new Set([...items, ...parts])]);
    setDraft('');
  };
  return (
    <div className="wa-access-in-value">
      {items.map((item) => (
        <span key={item} className="wa-access-chip is-value" title={item}>
          <span className="wa-access-chip-name">{item}</span>
          {!props.disabled && (
            <IconBtn label={`${tr('workspaceApp.accessRemoveScope')} ${item}`}
              onClick={() => commit(items.filter((entry) => entry !== item))}>
              <CloseOutlined />
            </IconBtn>
          )}
        </span>
      ))}
      <TextField
        aria-label={tr('workspaceApp.accessValue')}
        placeholder={valuePlaceholder('in')}
        value={draft}
        disabled={props.disabled}
        error={props.error}
        onChange={(event) => setDraft(event.target.value)}
        onBlur={addDraft}
        onKeyDown={(event) => {
          if (event.key === 'Enter' || event.key === ',') {
            event.preventDefault();
            addDraft();
          }
        }}
      />
    </div>
  );
}

function ConditionRow(props: {
  value: AccessCmp;
  path: string;
  errors: AccessError[];
  fieldOptions: { name: string; label: string }[];
  disabled?: boolean;
  onChange: (next: AccessCmp) => void;
  onRemove: () => void;
}) {
  const { value, errors, path } = props;
  const code = errorAt(errors, path);
  const noValue = value.cmp === 'isNull' || value.cmp === 'isNotNull';
  const fieldError = code === 'emptyField' ? tr(ERROR_LABEL[code]) : undefined;
  const valueError = code === 'emptyValue' || code === 'invalidRegex'
    ? tr(ERROR_LABEL[code]) : undefined;
  const hint = value.cmp === 'like'
    ? tr('workspaceApp.accessLikeHintOnly')
    : value.cmp === 'matches' ? tr('workspaceApp.accessRegexHint')
      : undefined;
  const knownField = props.fieldOptions.some(
    (field) => field.name === value.field);
  return (
    <div className="wa-access-condition-row">
      {props.fieldOptions.length ? (
        <SelectField
          aria-label={tr('workspaceApp.accessField')}
          value={value.field}
          disabled={props.disabled}
          error={fieldError}
          onChange={(event) => props.onChange(
            { ...value, field: event.target.value })}>
          <option value="">{tr('workspaceApp.accessField')}</option>
          {!knownField && value.field && (
            <option value={value.field}>{humanizeKey(value.field)}</option>
          )}
          {props.fieldOptions.map((field) => (
            <option key={field.name} value={field.name}>
              {field.label === field.name
                ? field.label : `${field.label} (${field.name})`}
            </option>
          ))}
        </SelectField>
      ) : (
        <TextField
          aria-label={tr('workspaceApp.accessField')}
          placeholder={tr('workspaceApp.accessField')}
          value={value.field}
          disabled={props.disabled}
          error={fieldError}
          onChange={(event) => props.onChange(
            { ...value, field: event.target.value })}
        />
      )}
      <SelectField
        aria-label={tr('workspaceApp.accessOperator')}
        value={value.cmp}
        disabled={props.disabled}
        onChange={(event) => props.onChange(
          withCmpOp(value, event.target.value as AccessCmpOp))}>
        {CMP_OPS.map((op) => (
          <option key={op} value={op}>{tr(CMP_LABEL[op])}</option>
        ))}
      </SelectField>
      {value.cmp === 'in' ? (
        <InValueInput value={value} disabled={props.disabled}
          error={valueError} onChange={props.onChange} />
      ) : (
        <TextField
          aria-label={tr('workspaceApp.accessValue')}
          placeholder={valuePlaceholder(value.cmp)}
          value={formatCmpValue(value)}
          disabled={props.disabled || noValue}
          error={valueError}
          hint={hint}
          onChange={(event) => props.onChange(
            withCmpValue(value, event.target.value))}
        />
      )}
      {!props.disabled && (
        <span className="wa-access-row-action">
          <IconBtn label={tr('workspaceApp.accessRemoveCondition')}
            onClick={props.onRemove}>
            <DeleteOutlined />
          </IconBtn>
        </span>
      )}
    </div>
  );
}

function GroupEditor(props: {
  value: AccessGroup;
  path: string;
  errors: AccessError[];
  depth: number;
  fieldOptions: { name: string; label: string }[];
  disabled?: boolean;
  onChange: (next: AccessGroup) => void;
  onRemove?: () => void;
}) {
  const { value, path, errors } = props;
  const patchArg = (index: number, next: AccessNode) =>
    props.onChange({
      ...value,
      args: value.args.map((arg, i) => (i === index ? next : arg)),
    });
  const removeArg = (index: number) =>
    props.onChange({
      ...value, args: value.args.filter((_, i) => i !== index),
    });
  const code = errorAt(errors, path);
  const modeLabel = tr(value.op === 'and'
    ? 'workspaceApp.accessAnd' : 'workspaceApp.accessOr');
  return (
    <div className="wa-access-group" data-depth={props.depth}>
      <button type="button" className="wa-access-rail"
        disabled={props.disabled}
        aria-label={`${tr('workspaceApp.accessGroupMode')}: ${modeLabel}`}
        title={tr('workspaceApp.accessGroupMode')}
        onClick={() => props.onChange({
          ...value, op: value.op === 'and' ? 'or' : 'and',
        })}>
        <span className="wa-access-rail-label">{modeLabel}</span>
      </button>
      <div className="wa-access-group-body">
        {code && (
          <p className="wa-access-error" role="alert">
            {tr(ERROR_LABEL[code])}
          </p>
        )}
        {value.args.map((arg, index) => {
          const argPath = `${path}.args[${index}]`;
          return arg.op === 'cmp' ? (
            <ConditionRow key={index} value={arg} path={argPath}
              errors={errors} fieldOptions={props.fieldOptions}
              disabled={props.disabled}
              onChange={(next) => patchArg(index, next)}
              onRemove={() => removeArg(index)} />
          ) : (
            <GroupEditor key={index} value={arg} path={argPath}
              errors={errors} depth={props.depth + 1}
              fieldOptions={props.fieldOptions} disabled={props.disabled}
              onChange={(next) => patchArg(index, next)}
              onRemove={() => removeArg(index)} />
          );
        })}
        {!props.disabled && (
          <div className="wa-access-group-actions">
            <Btn type="button" size="sm" variant="secondary"
              onClick={() => props.onChange({
                ...value, args: [...value.args, newCondition()],
              })}>
              {tr('workspaceApp.accessAddCondition')}
            </Btn>
            <Btn type="button" size="sm" variant="secondary"
              onClick={() => props.onChange({
                ...value, args: [...value.args, newGroup()],
              })}>
              {tr('workspaceApp.accessAddGroup')}
            </Btn>
            {props.onRemove && (
              <Btn type="button" size="sm" variant="ghost"
                className="wa-access-remove-group"
                onClick={props.onRemove}>
                {tr('workspaceApp.accessRemoveGroup')}
              </Btn>
            )}
          </div>
        )}
      </div>
    </div>
  );
}

function RowRuleCard(props: {
  rule: AccessRowRule;
  path: string;
  errors: AccessError[];
  directory: AccessDirectory;
  disabled?: boolean;
  onChange: (next: AccessRowRule) => void;
  onRemove: () => void;
}) {
  const { rule, directory } = props;
  const ruleErrors = props.errors.filter(
    (error) => error.path.startsWith(props.path));
  const [open, setOpen] = useState(true);
  const expanded = open || ruleErrors.length > 0;
  const label = rule.typeKey
    ? recordTypeLabel(rule.typeKey, directory)
    : tr('workspaceApp.accessTypeKey');
  const type = directory.recordTypes.find(
    (item) => item.typeKey === rule.typeKey);
  const fieldOptions = (type?.fields ?? [])
    .filter((field) => !field.sensitive)
    .map((field) => ({ name: field.name, label: field.label }));
  const typeCode = errorAt(props.errors, props.path);
  const summary = predicateText(
    rule.predicate,
    (field) => fieldLabel(rule.typeKey, field, directory),
    (op) => tr(CMP_LABEL[op]),
    (op) => tr(op === 'and'
      ? 'workspaceApp.accessAnd' : 'workspaceApp.accessOr'),
  );
  return (
    <div className="wa-access-rule">
      <div className="wa-access-rule-head">
        <IconBtn
          label={tr(expanded
            ? 'workspaceApp.accessCollapseRule'
            : 'workspaceApp.accessExpandRule', [label])}
          onClick={() => setOpen(!expanded)}>
          {expanded ? <DownOutlined /> : <RightOutlined />}
        </IconBtn>
        <span className="wa-access-rule-title" title={label}>
          {label}
          {rule.typeKey && label !== rule.typeKey && (
            <span className="wa-access-key">{rule.typeKey}</span>
          )}
          <span className="wa-access-count">
            {tr('workspaceApp.accessConditionCount', [
              countConditions(rule.predicate),
            ])}
          </span>
          {ruleErrors.length > 0 && (
            <span className="wa-access-error-count" role="status">
              <WarningOutlined aria-hidden />
              {tr('workspaceApp.accessErrorCount', [ruleErrors.length])}
            </span>
          )}
        </span>
        <span className="wa-access-ops">
          {ROW_OPERATIONS.map((op) => (
            <CheckboxField key={op}
              label={tr(OPERATION_LABEL[op])}
              checked={rule.operations.includes(op)}
              disabled={props.disabled}
              onChange={(event) => props.onChange({
                ...rule,
                operations: event.target.checked
                  ? [...rule.operations, op]
                  : rule.operations.filter((item) => item !== op),
              })} />
          ))}
        </span>
        {!props.disabled && (
          <span className="wa-access-row-action">
            <IconBtn label={`${tr('workspaceApp.accessRemoveRowRule')} ${label}`}
              onClick={props.onRemove}>
              <DeleteOutlined />
            </IconBtn>
          </span>
        )}
      </div>
      {!expanded && summary && (
        <p className="wa-access-rule-summary" title={summary}>{summary}</p>
      )}
      {expanded && (
        <div className="wa-access-rule-body">
          <div className="wa-access-rule-type">
            {directory.recordTypes.length ? (
              <SelectField
                aria-label={tr('workspaceApp.accessTypeKey')}
                value={rule.typeKey}
                disabled={props.disabled}
                error={typeCode === 'emptyTypeKey'
                  ? tr(ERROR_LABEL[typeCode]) : undefined}
                onChange={(event) => props.onChange(
                  { ...rule, typeKey: event.target.value })}>
                <option value="">{tr('workspaceApp.accessTypeKey')}</option>
                {!type && rule.typeKey && (
                  <option value={rule.typeKey}>
                    {humanizeKey(rule.typeKey)}
                  </option>
                )}
                {directory.recordTypes.map((item) => (
                  <option key={item.typeKey} value={item.typeKey}>
                    {item.label === item.typeKey
                      ? item.label : `${item.label} (${item.typeKey})`}
                  </option>
                ))}
              </SelectField>
            ) : (
              <TextField
                aria-label={tr('workspaceApp.accessTypeKey')}
                placeholder={tr('workspaceApp.accessTypeKey')}
                value={rule.typeKey}
                disabled={props.disabled}
                error={typeCode === 'emptyTypeKey'
                  ? tr(ERROR_LABEL[typeCode]) : undefined}
                onChange={(event) => props.onChange(
                  { ...rule, typeKey: event.target.value })} />
            )}
          </div>
          {typeCode === 'noOperations' && (
            <p className="wa-access-error" role="alert">
              {tr(ERROR_LABEL[typeCode])}
            </p>
          )}
          <GroupEditor value={rule.predicate}
            path={`${props.path}.predicate`} errors={props.errors}
            depth={0} fieldOptions={fieldOptions}
            disabled={props.disabled}
            onChange={(predicate) => props.onChange({ ...rule, predicate })} />
        </div>
      )}
    </div>
  );
}

export function AccessEditor(props: {
  value: AccessPolicy;
  onChange: (next: AccessPolicy) => void;
  directory?: AccessDirectory;
  /** Trang/menu của ứng dụng cho phạm vi Menu/Trang (id = pageKey). */
  menuPages?: AccessDirectoryOption[];
  readonly?: boolean;
}) {
  const { value } = props;
  const directory = props.directory ?? EMPTY_ACCESS_DIRECTORY;
  const menuPages = props.menuPages ?? [];
  const errors = validateAccess(value);
  const restricted = value.mode === 'restricted';
  const disabled = props.readonly === true;
  const orgScopes = value.scopes.filter((scope) => scope.type === 'org');
  const menuScopes = value.scopes.filter(
    (scope) => scope.type === 'menu' || scope.type === 'page');
  const otherScopes = value.scopes.filter(
    (scope) => scope.type !== 'org' && scope.type !== 'menu'
      && scope.type !== 'page');
  const addScope = (scope: AccessScope) => {
    if (value.scopes.some(
      (item) => item.type === scope.type && item.key === scope.key)) return;
    props.onChange({ ...value, scopes: [...value.scopes, scope] });
  };
  const removeScope = (scope: AccessScope) => props.onChange({
    ...value,
    scopes: value.scopes.filter((item) => item !== scope),
  });

  return (
    <div className="wa-access">
      <div className="wa-access-head">
        <span className="wa-access-segmented" role="group"
          aria-label={tr('workspaceApp.access')}>
          {(['inherit', 'restricted'] as const).map((mode) => (
            <Btn key={mode} type="button" size="sm"
              variant={value.mode === mode ? 'primary' : 'ghost'}
              aria-pressed={value.mode === mode}
              disabled={disabled}
              onClick={() => props.onChange({ ...value, mode })}>
              {tr(mode === 'inherit'
                ? 'workspaceApp.accessInherit'
                : 'workspaceApp.accessRestricted')}
            </Btn>
          ))}
        </span>
        {disabled && (
          <span className="wa-access-badge">
            {tr('workspaceApp.accessReadonly')}
          </span>
        )}
      </div>

      {!restricted && (
        <p className="wa-access-hint">{tr('workspaceApp.accessInheritHint')}</p>
      )}

      {restricted && (
        <>
          <section className="wa-access-block"
            aria-label={tr('workspaceApp.accessSubjects')}>
            <h4 className="wa-access-label">
              {tr('workspaceApp.accessSubjects')}
            </h4>
            <div className="wa-access-chips">
              {value.subjects.map((subject) => {
                const label = subjectLabel(subject, directory);
                return (
                  <span key={`${subject.type}:${subject.id}`}
                    className="wa-access-chip"
                    title={`${tr(SUBJECT_LABEL[subject.type])} ${label}`}>
                    {SUBJECT_ICON[subject.type]}
                    <span className="wa-access-chip-type">
                      {tr(SUBJECT_LABEL[subject.type])}
                    </span>
                    <span className="wa-access-chip-name">{label}</span>
                    {label !== subject.id && (
                      <span className="wa-access-key">{subject.id}</span>
                    )}
                    {subject.type === 'user' && (
                      <span className="wa-access-badge is-warning">
                        {tr('workspaceApp.accessDirect')}
                      </span>
                    )}
                    {!disabled && (
                      <IconBtn
                        label={`${tr('workspaceApp.accessRemoveSubject')} ${label}`}
                        onClick={() => props.onChange({
                          ...value,
                          subjects: value.subjects.filter(
                            (item) => item !== subject),
                        })}>
                        <CloseOutlined />
                      </IconBtn>
                    )}
                  </span>
                );
              })}
              {!value.subjects.length && (
                <span className="wa-access-empty" role="status">
                  {tr('workspaceApp.accessNoSubjects')}
                </span>
              )}
            </div>
            {!disabled && (
              <SubjectPicker value={value} directory={directory}
                onChange={props.onChange} />
            )}
          </section>

          <section className="wa-access-block"
            aria-label={tr('workspaceApp.accessScopes')}>
            <h4 className="wa-access-label">
              {tr('workspaceApp.accessScopes')}
            </h4>
            <ScopeGroup
              title={tr('workspaceApp.accessScopeOrg')}
              emptyText={tr('workspaceApp.accessScopeOrgEmpty')}
              searchLabel={tr('workspaceApp.accessSearchOrg')}
              scopes={orgScopes}
              options={directory.orgUnits}
              directory={directory}
              menuPages={menuPages}
              disabled={disabled}
              onAdd={(key) => addScope({ type: 'org', key })}
              onRemove={removeScope}
            />
            <p className="wa-access-scope-relation">
              {tr('workspaceApp.accessScopeRelation')}
            </p>
            <ScopeGroup
              title={tr('workspaceApp.accessMenuPageScope')}
              emptyText={tr('workspaceApp.accessScopeMenuEmpty')}
              searchLabel={tr('workspaceApp.accessSearchMenuPage')}
              scopes={[...menuScopes, ...otherScopes]}
              options={menuPages}
              directory={directory}
              menuPages={menuPages}
              disabled={disabled}
              onAdd={(key) => addScope({ type: 'page', key })}
              onRemove={removeScope}
            />
          </section>

          <section className="wa-access-block"
            aria-label={tr('workspaceApp.accessRowRules')}>
            <div className="wa-access-block-head">
              <h4 className="wa-access-label">
                {tr('workspaceApp.accessRowRules')}
              </h4>
              {!disabled && (
                <Btn type="button" size="sm" variant="secondary"
                  onClick={() => props.onChange({
                    ...value,
                    rowAccess: [...value.rowAccess, newRowRule()],
                  })}>
                  {tr('workspaceApp.accessAddRowRule')}
                </Btn>
              )}
            </div>
            {value.rowAccess.map((rule, index) => (
              <RowRuleCard key={index} rule={rule}
                path={`rowAccess[${index}]`} errors={errors}
                directory={directory} disabled={disabled}
                onChange={(next) => props.onChange({
                  ...value,
                  rowAccess: value.rowAccess.map(
                    (item, i) => (i === index ? next : item)),
                })}
                onRemove={() => props.onChange({
                  ...value,
                  rowAccess: value.rowAccess.filter(
                    (_, i) => i !== index),
                })} />
            ))}
          </section>
        </>
      )}
    </div>
  );
}
