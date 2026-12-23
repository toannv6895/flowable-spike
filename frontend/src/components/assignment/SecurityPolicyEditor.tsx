// ABAC policy editor ít chữ: action + allow/deny + relation + subject
// AssignmentTarget + SoD/authority. Rules lưu JSON cạnh securityPolicyKey
// trong model và sync lên registry backend (POST security-policies {rules}).
import { t as tr } from '../../i18n';
import { Checkbox, Input, Select } from 'antd';
import {
  DeleteOutlined, PlusOutlined, SafetyCertificateOutlined,
} from '@ant-design/icons';
import type { Identity } from '../../api/types';
import { AssignmentTargetPicker } from './AssignmentTargetPicker';
import {
  AssignmentTarget, SECURITY_POLICY_ACTIONS, SECURITY_POLICY_RELATIONS,
  SecurityPolicyRule, normalizeSecurityPolicyRules,
} from './assignmentTarget';
import { Btn } from '../../ui';
export { SECURITY_POLICY_ACTIONS };

export function parseSecurityPolicyRules(
  raw: string | undefined,
): SecurityPolicyRule[] {
  if (!raw?.trim()) return [];
  try {
    return normalizeSecurityPolicyRules(JSON.parse(raw));
  } catch {
    return [];
  }
}

export function serializeSecurityPolicyRules(
  rules: SecurityPolicyRule[],
): string | undefined {
  const normalized = normalizeSecurityPolicyRules(rules);
  return normalized.length ? JSON.stringify(normalized) : undefined;
}

export function SecurityPolicyEditor({ identity, value, onChange, caseRoles }: {
  identity?: Identity;
  /** JSON string rules (model props). */
  value?: string;
  onChange: (value: string | undefined) => void;
  caseRoles?: string[];
}) {
  const rules = parseSecurityPolicyRules(value);
  const update = (next: SecurityPolicyRule[]) =>
    onChange(serializeSecurityPolicyRules(next));
  const patchRule = (index: number, patch: Partial<SecurityPolicyRule>) =>
    update(rules.map((rule, i) => (i === index ? { ...rule, ...patch } : rule)));

  return (
    <div data-region="assignment.security-policy" className="security-policy-editor" aria-label={tr('assignment.securityPolicyRules')}>
      <div className="security-policy-head">
        <SafetyCertificateOutlined aria-hidden /> {tr('assignment.policy')}
        <Btn variant="ghost" type="button" className="assignment-add-fallback"
          aria-label={tr('assignment.addSecurityPolicyRule')}
          onClick={() => update([
            ...rules, { action: 'view', relation: 'candidate' },
          ])}>
          <PlusOutlined aria-hidden />
        </Btn>
      </div>
      {rules.map((rule, index) => (
        <div key={index} className="security-policy-rule">
          <div className="assignment-row">
            <Select<string>
              aria-label={`Security policy action ${index + 1}`}
              value={rule.action}
              onChange={(action) => patchRule(index, { action })}
              options={SECURITY_POLICY_ACTIONS.map((action) => ({
                value: action, label: action,
              }))}
            />
            <Select<string>
              aria-label={`Security policy effect ${index + 1}`}
              value={rule.effect ?? 'allow'}
              onChange={(effect) => patchRule(index, {
                effect: effect === 'deny' ? 'deny' : undefined,
              })}
              options={[
                { value: 'allow', label: 'allow' },
                { value: 'deny', label: 'deny' },
              ]}
            />
            <Btn variant="ghost" type="button" className="assignment-clear"
              aria-label={`Remove security policy rule ${index + 1}`}
              title={tr('assignment.removeRule')}
              onClick={() => update(rules.filter((_, i) => i !== index))}>
              <DeleteOutlined aria-hidden />
            </Btn>
          </div>
          <div className="assignment-row">
            <Select<string>
              aria-label={`Security policy relation ${index + 1}`}
              value={rule.relation}
              allowClear
              placeholder="relation"
              onChange={(relation) => patchRule(index, { relation })}
              options={SECURITY_POLICY_RELATIONS.map((relation) => ({
                value: relation, label: relation,
              }))}
            />
            <Checkbox
              aria-label={`Security policy SoD ${index + 1}`}
              checked={Boolean(rule.sod)}
              onChange={(e) => patchRule(index, {
                sod: e.target.checked || undefined,
              })}
            >{tr('assignment.soD')}</Checkbox>
            <Checkbox
              aria-label={`Security policy authority ${index + 1}`}
              checked={Boolean(rule.authority)}
              onChange={(e) => patchRule(index, {
                authority: e.target.checked || undefined,
              })}
            >{tr('assignment.authority')}</Checkbox>
          </div>
          {rule.authority && (
            <Input
              aria-label={`Security policy amount variable ${index + 1}`}
              placeholder="amountVariable"
              value={rule.amountVariable ?? ''}
              onChange={(e) => patchRule(index, {
                amountVariable: e.target.value.trim() || undefined,
              })}
            />
          )}
          <AssignmentTargetPicker
            identity={identity}
            value={rule.target ?? null}
            caseRoles={caseRoles}
            allowClear
            showPreview={false}
            ariaLabel={`Security policy target ${index + 1}`}
            onChange={(target: AssignmentTarget | null) =>
              patchRule(index, { target: target ?? undefined })}
          />
        </div>
      ))}
    </div>
  );
}
