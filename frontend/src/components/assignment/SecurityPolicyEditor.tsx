// Security policy editor tối thiểu: rules action -> AssignmentTarget.
// Chưa có registry/backend riêng cho security policy (chỉ có
// securityPolicyKey trên case/stage/task) nên rules lưu JSON cạnh key
// trong model (caseProps.securityPolicyRules, sr:reference round-trip).
import { Select } from 'antd';
import {
  DeleteOutlined, PlusOutlined, SafetyCertificateOutlined,
} from '@ant-design/icons';
import type { Identity } from '../../api/types';
import { AssignmentTargetPicker } from './AssignmentTargetPicker';
import {
  AssignmentTarget, SecurityPolicyRule, normalizeSecurityPolicyRules,
} from './assignmentTarget';

export const SECURITY_POLICY_ACTIONS = [
  'view', 'edit', 'approve', 'assign', 'start', 'complete', 'admin',
] as const;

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
    <div className="security-policy-editor" aria-label="Security policy rules">
      <div className="security-policy-head">
        <SafetyCertificateOutlined aria-hidden /> Policy
        <button type="button" className="assignment-add-fallback"
          aria-label="Add security policy rule"
          onClick={() => update([
            ...rules, { action: 'view', target: { type: 'group' } },
          ])}>
          <PlusOutlined aria-hidden />
        </button>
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
            <button type="button" className="assignment-clear"
              aria-label={`Remove security policy rule ${index + 1}`}
              title="Remove rule"
              onClick={() => update(rules.filter((_, i) => i !== index))}>
              <DeleteOutlined aria-hidden />
            </button>
          </div>
          <AssignmentTargetPicker
            identity={identity}
            value={rule.target}
            caseRoles={caseRoles}
            allowClear={false}
            ariaLabel={`Security policy target ${index + 1}`}
            onChange={(target: AssignmentTarget | null) => {
              if (target) patchRule(index, { target });
            }}
          />
        </div>
      ))}
    </div>
  );
}
