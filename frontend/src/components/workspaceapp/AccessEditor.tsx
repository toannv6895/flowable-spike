import { t as tr } from '../../i18n';
import { useState } from 'react';
import {
  CheckCircleOutlined, CloseOutlined, DeleteOutlined, PlusOutlined,
  SyncOutlined,
} from '@ant-design/icons';
import { IconBtn } from '../ui';
import { Btn, CheckboxField, SelectField, TextField } from '../../ui';
import type {
  AccessCmp, AccessCmpOp, AccessGroup, AccessNode, AccessPolicy,
  AccessScopeType, AccessSubjectType,
} from './api';
import {
  CMP_OPS, errorAt, formatCmpValue, newCondition, newGroup, newRowRule,
  ROW_OPERATIONS, SCOPE_TYPES, SUBJECT_TYPES, validateAccess,
  withCmpOp, withCmpValue, type AccessError,
} from './accessLogic';

// Editor Quyền truy cập dùng chung app + page/menu. Pattern nhóm
// AND/OR + dòng trường–phép so–giá trị theo react-querybuilder
// (MIT, đã có trong deps) nhưng builder mỏng trên AST hợp đồng:
// thư viện cần danh sách field cố định và model riêng, không khớp
// predicate tự do + lỗi inline ở đây. Ít text, lỗi ngay tại dòng.

const SUBJECT_LABEL = {
  user: 'workspaceApp.accessSubjectUser',
  group: 'workspaceApp.accessSubjectGroup',
  role: 'workspaceApp.accessSubjectRole',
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

function valuePlaceholder(cmp: AccessCmpOp): string {
  if (cmp === 'startsWith' || cmp === 'like') return 'OUC-';
  if (cmp === 'matches') return '^OUC-.*$';
  if (cmp === 'in') return 'A1, A2';
  return 'A1';
}

function ConditionRow(props: {
  value: AccessCmp;
  path: string;
  errors: AccessError[];
  onChange: (next: AccessCmp) => void;
  onRemove: () => void;
}) {
  const { value, errors, path } = props;
  const code = errorAt(errors, path);
  const noValue = value.cmp === 'isNull' || value.cmp === 'isNotNull';
  return (
    <div className="wa-access-condition">
      <div className="wa-access-condition-row">
        <TextField
          aria-label={tr('workspaceApp.accessField')}
          placeholder="id"
          value={value.field}
          aria-invalid={code === 'emptyField' || undefined}
          onChange={(e) => props.onChange({ ...value, field: e.target.value })}
        />
        <SelectField
          aria-label={tr('workspaceApp.accessOperator')}
          value={value.cmp}
          onChange={(e) => props.onChange(
            withCmpOp(value, e.target.value as AccessCmpOp))}
        >
          {CMP_OPS.map((op) => (
            <option key={op} value={op}>{tr(CMP_LABEL[op])}</option>
          ))}
        </SelectField>
        <TextField
          aria-label={tr('workspaceApp.accessValue')}
          placeholder={valuePlaceholder(value.cmp)}
          value={formatCmpValue(value)}
          disabled={noValue}
          aria-invalid={
            code === 'emptyValue' || code === 'invalidRegex' || undefined}
          onChange={(e) => props.onChange(
            withCmpValue(value, e.target.value))}
        />
        <IconBtn label={tr('workspaceApp.accessRemoveCondition')} danger
          onClick={props.onRemove}>
          <DeleteOutlined />
        </IconBtn>
      </div>
      {code && (
        <p className="wa-access-error" role="alert">{tr(ERROR_LABEL[code])}</p>
      )}
    </div>
  );
}

function GroupEditor(props: {
  value: AccessGroup;
  path: string;
  errors: AccessError[];
  depth: number;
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
  return (
    <div className="wa-access-group" data-depth={props.depth}>
      <div className="wa-access-group-head">
        <span className="wa-access-segmented" role="group"
          aria-label={tr('workspaceApp.accessGroupMode')}>
          {(['and', 'or'] as const).map((op) => (
            <Btn key={op} type="button" size="sm"
              variant={value.op === op ? 'primary' : 'ghost'}
              aria-pressed={value.op === op}
              onClick={() => props.onChange({ ...value, op })}>
              {tr(op === 'and'
                ? 'workspaceApp.accessAnd' : 'workspaceApp.accessOr')}
            </Btn>
          ))}
        </span>
        <span className="wa-access-group-actions">
          <Btn type="button" size="sm" variant="ghost"
            onClick={() => props.onChange({
              ...value, args: [...value.args, newCondition()],
            })}>
            {tr('workspaceApp.accessAddCondition')}
          </Btn>
          <Btn type="button" size="sm" variant="ghost"
            onClick={() => props.onChange({
              ...value, args: [...value.args, newGroup()],
            })}>
            {tr('workspaceApp.accessAddGroup')}
          </Btn>
          {props.onRemove && (
            <IconBtn label={tr('workspaceApp.accessRemoveGroup')} danger
              onClick={props.onRemove}>
              <DeleteOutlined />
            </IconBtn>
          )}
        </span>
      </div>
      {code && (
        <p className="wa-access-error" role="alert">{tr(ERROR_LABEL[code])}</p>
      )}
      {value.args.map((arg, index) => {
        const argPath = `${path}.args[${index}]`;
        return arg.op === 'cmp' ? (
          <ConditionRow key={index} value={arg} path={argPath}
            errors={errors}
            onChange={(next) => patchArg(index, next)}
            onRemove={() => removeArg(index)} />
        ) : (
          <GroupEditor key={index} value={arg} path={argPath}
            errors={errors} depth={props.depth + 1}
            onChange={(next) => patchArg(index, next)}
            onRemove={() => removeArg(index)} />
        );
      })}
    </div>
  );
}

export function AccessEditor(props: {
  value: AccessPolicy;
  onChange: (next: AccessPolicy) => void;
  /** Trạng thái đồng bộ Permissions của cả form (lưu = đã đồng bộ). */
  synced: boolean;
  /** Hiện trạng thái đồng bộ (chỉ cần ở cấp app, tránh lặp mỗi page). */
  showSync?: boolean;
}) {
  const { value } = props;
  const errors = validateAccess(value);
  const [subjectType, setSubjectType] = useState<AccessSubjectType>('group');
  const [subjectId, setSubjectId] = useState('');
  const [scopeType, setScopeType] = useState<AccessScopeType>('org');
  const [scopeKey, setScopeKey] = useState('');
  const restricted = value.mode === 'restricted';

  const addSubject = () => {
    const id = subjectId.trim();
    if (!id) return;
    if (!value.subjects.some((s) => s.type === subjectType && s.id === id)) {
      props.onChange({
        ...value, subjects: [...value.subjects, { type: subjectType, id }],
      });
    }
    setSubjectId('');
  };

  const addScope = () => {
    const key = scopeKey.trim();
    if (!key) return;
    if (!value.scopes.some((s) => s.type === scopeType && s.key === key)) {
      props.onChange({
        ...value, scopes: [...value.scopes, { type: scopeType, key }],
      });
    }
    setScopeKey('');
  };

  return (
    <div className="wa-access">
      <div className="wa-access-head">
        <span className="wa-access-segmented" role="group"
          aria-label={tr('workspaceApp.access')}>
          {(['inherit', 'restricted'] as const).map((mode) => (
            <Btn key={mode} type="button" size="sm"
              variant={value.mode === mode ? 'primary' : 'ghost'}
              aria-pressed={value.mode === mode}
              onClick={() => props.onChange({ ...value, mode })}>
              {tr(mode === 'inherit'
                ? 'workspaceApp.accessInherit'
                : 'workspaceApp.accessRestricted')}
            </Btn>
          ))}
        </span>
        {props.showSync && (
          <span className={`wa-access-sync${props.synced ? ' is-synced' : ''}`}
            role="status">
            {props.synced ? <CheckCircleOutlined /> : <SyncOutlined />}
            {tr(props.synced
              ? 'workspaceApp.accessSynced' : 'workspaceApp.accessPending')}
          </span>
        )}
      </div>

      {!restricted && (
        <p className="wa-access-hint">{tr('workspaceApp.accessInheritHint')}</p>
      )}

      {restricted && (
        <>
          <div className="wa-access-block">
            <span className="wa-access-label">
              {tr('workspaceApp.accessSubjects')}
            </span>
            <div className="wa-access-chips">
              {value.subjects.map((subject) => (
                <span key={`${subject.type}:${subject.id}`}
                  className="wa-access-chip">
                  <span className="wa-access-chip-type">
                    {tr(SUBJECT_LABEL[subject.type])}
                  </span>
                  {subject.id}
                  <IconBtn
                    label={`${tr('workspaceApp.accessRemoveSubject')} ${subject.id}`}
                    onClick={() => props.onChange({
                      ...value,
                      subjects: value.subjects.filter((s) => s !== subject),
                    })}>
                    <CloseOutlined />
                  </IconBtn>
                </span>
              ))}
              {!value.subjects.length && (
                <span className="wa-access-hint">
                  {tr('workspaceApp.accessNoSubjects')}
                </span>
              )}
            </div>
            <div className="wa-access-add-row">
              <SelectField aria-label={tr('workspaceApp.accessSubjects')}
                value={subjectType}
                onChange={(e) => setSubjectType(
                  e.target.value as AccessSubjectType)}>
                {SUBJECT_TYPES.map((type) => (
                  <option key={type} value={type}>
                    {tr(SUBJECT_LABEL[type])}
                  </option>
                ))}
              </SelectField>
              <TextField aria-label={tr('workspaceApp.accessSubjectId')}
                placeholder="vd managers"
                value={subjectId}
                onChange={(e) => setSubjectId(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === 'Enter') { e.preventDefault(); addSubject(); }
                }} />
              <IconBtn label={tr('workspaceApp.accessAddSubject')}
                disabled={!subjectId.trim()} onClick={addSubject}>
                <PlusOutlined />
              </IconBtn>
            </div>
          </div>

          <div className="wa-access-block">
            <span className="wa-access-label">
              {tr('workspaceApp.accessScopes')}
            </span>
            <div className="wa-access-chips">
              {value.scopes.map((scope) => (
                <span key={`${scope.type}:${scope.key}`}
                  className="wa-access-chip">
                  <span className="wa-access-chip-type">
                    {tr(SCOPE_LABEL[scope.type])}
                  </span>
                  {scope.key}
                  <IconBtn
                    label={`${tr('workspaceApp.accessRemoveScope')} ${scope.key}`}
                    onClick={() => props.onChange({
                      ...value,
                      scopes: value.scopes.filter((s) => s !== scope),
                    })}>
                    <CloseOutlined />
                  </IconBtn>
                </span>
              ))}
            </div>
            <div className="wa-access-add-row">
              <SelectField aria-label={tr('workspaceApp.accessScopes')}
                value={scopeType}
                onChange={(e) => setScopeType(
                  e.target.value as AccessScopeType)}>
                {SCOPE_TYPES.map((type) => (
                  <option key={type} value={type}>
                    {tr(SCOPE_LABEL[type])}
                  </option>
                ))}
              </SelectField>
              <TextField aria-label={tr('workspaceApp.accessScopeKey')}
                placeholder="vd A1"
                value={scopeKey}
                onChange={(e) => setScopeKey(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === 'Enter') { e.preventDefault(); addScope(); }
                }} />
              <IconBtn label={tr('workspaceApp.accessAddScope')}
                disabled={!scopeKey.trim()} onClick={addScope}>
                <PlusOutlined />
              </IconBtn>
            </div>
          </div>

          <div className="wa-access-block">
            <div className="wa-access-block-head">
              <span className="wa-access-label">
                {tr('workspaceApp.accessRowRules')}
              </span>
              <Btn type="button" size="sm" variant="ghost"
                onClick={() => props.onChange({
                  ...value, rowAccess: [...value.rowAccess, newRowRule()],
                })}>
                {tr('workspaceApp.accessAddRowRule')}
              </Btn>
            </div>
            {value.rowAccess.map((rule, index) => {
              const path = `rowAccess[${index}]`;
              const typeCode = errorAt(errors, path);
              const patchRule = (next: typeof rule) => props.onChange({
                ...value,
                rowAccess: value.rowAccess.map(
                  (item, i) => (i === index ? next : item)),
              });
              return (
                <div key={index} className="wa-access-rule">
                  <div className="wa-access-rule-head">
                    <TextField
                      aria-label={tr('workspaceApp.accessTypeKey')}
                      placeholder="vd donHang"
                      value={rule.typeKey}
                      aria-invalid={typeCode === 'emptyTypeKey' || undefined}
                      onChange={(e) => patchRule(
                        { ...rule, typeKey: e.target.value })} />
                    <span className="wa-access-ops">
                      {ROW_OPERATIONS.map((op) => (
                        <CheckboxField key={op}
                          label={tr(OPERATION_LABEL[op])}
                          checked={rule.operations.includes(op)}
                          onChange={(e) => patchRule({
                            ...rule,
                            operations: e.target.checked
                              ? [...rule.operations, op]
                              : rule.operations.filter(
                                (item) => item !== op),
                          })} />
                      ))}
                    </span>
                    <IconBtn label={tr('workspaceApp.accessRemoveRowRule')}
                      danger
                      onClick={() => props.onChange({
                        ...value,
                        rowAccess: value.rowAccess.filter(
                          (_, i) => i !== index),
                      })}>
                      <DeleteOutlined />
                    </IconBtn>
                  </div>
                  {typeCode && (
                    <p className="wa-access-error" role="alert">
                      {tr(ERROR_LABEL[typeCode])}
                    </p>
                  )}
                  <GroupEditor value={rule.predicate}
                    path={`${path}.predicate`} errors={errors} depth={0}
                    onChange={(predicate) => patchRule({ ...rule, predicate })} />
                </div>
              );
            })}
            {value.rowAccess.length > 0 && (
              <p className="wa-access-hint">
                {tr('workspaceApp.accessLikeHint')}
              </p>
            )}
          </div>
        </>
      )}
    </div>
  );
}
