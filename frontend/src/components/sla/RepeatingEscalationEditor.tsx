import { t as tr, useLocale } from '../../i18n';
import { useState } from 'react';
import {
  Button, Input, InputNumber, Select, Space,
} from 'antd';
import {
  ArrowDownOutlined, ArrowUpOutlined, CheckCircleOutlined,
  DeleteOutlined, EyeOutlined, PlusOutlined, ReloadOutlined,
  WarningOutlined,
} from '@ant-design/icons';
import {
  slaClient, SlaApiError,
  type ExpandedTemplate, type RepeatingTemplateInput,
} from '../../api/slaClient';
import type { Identity } from '../../api/types';
import { toastSuccess } from '../ui';
import {
  SLA_ACTIONS, SLA_ACTION_LABELS, type SlaDoc,
} from './slaEditorLogic';
import {
  TEMPLATE_PROBLEM_KEYS, applyExpandedSteps, defaultTemplate,
  existingEscalationStepIds, expandErrorLabel, missingByStep,
  templateProblems, unitLabel, type TemplateProblem,
} from './repeatingTemplateLogic';

/**
 * Mẫu leo thang lặp sau hạn (pha 1): khai một lần "mỗi X, tối đa N
 * lần, thang hành động tăng dần", xem trước qua API expand (deployable
 * + trường còn thiếu hiện rõ), rồi áp bước vào thang leo thang của
 * definition. Mã mẫu trống bị chặn ngay tại trường — không để server
 * tự thay mã mặc định. Ít chữ: nhãn ngắn, chi tiết ở danh sách bước.
 */
export function RepeatingEscalationEditor({ identity, doc, onChange }: {
  identity: Identity;
  doc: SlaDoc;
  onChange: (doc: SlaDoc) => void;
}) {
  useLocale();
  const [open, setOpen] = useState(false);
  const [input, setInput] = useState<RepeatingTemplateInput>(defaultTemplate);
  const [problems, setProblems] = useState<TemplateProblem[]>([]);
  const [expanded, setExpanded] = useState<ExpandedTemplate | null>(null);
  const [failed, setFailed] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const patch = (next: Partial<RepeatingTemplateInput>) => {
    setInput((current) => ({ ...current, ...next }));
    setExpanded(null);
    setFailed(null);
  };

  const preview = async () => {
    const found = templateProblems(input);
    setProblems(found);
    if (found.length > 0) return;
    setBusy(true);
    setFailed(null);
    try {
      const result = await slaClient.expandTemplate(identity, {
        ...input,
        templateKey: input.templateKey.trim(),
        // Bước của chính mẫu này (áp lại) không tính là trùng.
        existingStepIds: existingEscalationStepIds(doc)
          .filter((id) => !id.startsWith(`${input.templateKey.trim()}-r`)),
      });
      setExpanded(result);
    } catch (error) {
      setExpanded(null);
      // 422 từ server dịch theo trường đã biết; không hiện nguyên
      // văn tiếng Anh/mã trường thô ra UI.
      setFailed(error instanceof SlaApiError && error.validation
        ? expandErrorLabel(error.message)
        : tr('sla.tplExpandFailed'));
    } finally {
      setBusy(false);
    }
  };

  const apply = () => {
    if (!expanded) return;
    onChange(applyExpandedSteps(doc, expanded.steps));
    toastSuccess(tr('sla.tplApplied', [expanded.steps.length]));
  };

  const problemText = (problem: TemplateProblem) =>
    tr(TEMPLATE_PROBLEM_KEYS[problem]);
  const keyProblem = problems.find(
    (p) => p === 'keyRequired' || p === 'keyInvalid');
  const missing = expanded ? missingByStep(expanded) : null;

  const moveRung = (index: number, delta: -1 | 1) => {
    const ladder = [...input.actionLadder];
    const target = index + delta;
    if (target < 0 || target >= ladder.length) return;
    [ladder[index], ladder[target]] = [ladder[target], ladder[index]];
    patch({ actionLadder: ladder });
  };

  return (
    <div className="card sla9-tpl" style={{ marginBottom: 12, padding: 16 }}>
      <style>{`
        .sla9-tpl-interval{grid-column:span 2}
        @media (max-width:640px){
        .sla9-tpl .ant-btn{min-height:40px;min-width:40px}
        .sla9-tpl .ant-input,.sla9-tpl .ant-input-number,
        .sla9-tpl .ant-select{min-height:40px}
        /* Vòng 5: lưới mẫu một cột, select không cắt "Hoàn thành";
           hàng chuỗi xuống dòng thay vì ép select còn ~140px. */
        .sla9-tpl-grid{grid-template-columns:minmax(0,1fr)!important}
        .sla9-tpl-interval{grid-column:auto}
        .sla9-tpl-rung{flex-wrap:wrap!important}
        .sla9-tpl-rung .ant-select{flex:1 1 180px!important}
      }`}</style>
      <div className="row" style={{ justifyContent: 'space-between' }}>
        <strong>
          <ReloadOutlined aria-hidden /> {tr('sla.tplTitle')}
        </strong>
        <Button size="small" aria-expanded={open}
          onClick={() => setOpen(!open)}>
          {open ? tr('common.close') : tr('common.open')}
        </Button>
      </div>
      {open && (
        <div style={{ marginTop: 12, display: 'grid', gap: 12 }}>
          <div className="sla9-tpl-grid" style={{
            display: 'grid', gap: 12,
            gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))',
          }}>
            <label className="sla-field">
              <span>{tr('sla.tplKey')}</span>
              <Input aria-label={tr('sla.tplKey')}
                aria-invalid={Boolean(keyProblem)}
                value={input.templateKey}
                status={keyProblem ? 'error' : undefined}
                onChange={(e) => patch({ templateKey: e.target.value })} />
              {keyProblem && (
                <span className="sla-inline-error" role="alert">
                  {problemText(keyProblem)}
                </span>
              )}
            </label>
            <label className="sla-field">
              <span>{tr('sla.escalationType')}</span>
              <Select aria-label={tr('sla.escalationType')}
                value={input.dueKind} style={{ width: '100%' }}
                options={[
                  { value: 'completion', label: tr('sla.completion') },
                  { value: 'inProgressStart', label: tr('sla.typeInProgressStart') },
                ]}
                onChange={(dueKind) => patch({ dueKind })} />
            </label>
            <label className="sla-field sla9-tpl-interval">
              <span>{tr('sla.tplInterval')}</span>
              <Space.Compact style={{ width: '100%' }}>
                <InputNumber aria-label={tr('sla.tplInterval')}
                  min={1} value={input.intervalValue}
                  style={{ width: '55%' }}
                  onChange={(v) => patch({ intervalValue: v ?? 0 })} />
                <Select aria-label={tr('sla.escalationUnit')}
                  value={input.intervalUnit} style={{ width: '45%' }}
                  options={(['minute', 'hour', 'day'] as const).map((u) => ({
                    value: u, label: unitLabel(u, input.intervalValue),
                  }))}
                  onChange={(intervalUnit) => patch({ intervalUnit })} />
              </Space.Compact>
            </label>
            <label className="sla-field">
              <span>{tr('sla.tplMaxRepeats')}</span>
              <InputNumber aria-label={tr('sla.tplMaxRepeats')}
                min={1} max={20} value={input.maxRepeats}
                style={{ width: '100%' }}
                onChange={(v) => patch({ maxRepeats: v ?? 0 })} />
            </label>
            <label className="sla-field">
              <span>{tr('sla.tplBasePriority')}</span>
              <InputNumber aria-label={tr('sla.tplBasePriority')}
                min={0} max={100} value={input.basePriority}
                style={{ width: '100%' }}
                onChange={(v) => patch({ basePriority: v ?? -1 })} />
            </label>
            <label className="sla-field">
              <span>{tr('sla.tplUrgencyStep')}</span>
              <InputNumber aria-label={tr('sla.tplUrgencyStep')}
                min={0} max={50} value={input.urgencyIncrement}
                style={{ width: '100%' }}
                onChange={(v) => patch({ urgencyIncrement: v ?? -1 })} />
            </label>
          </div>

          <div>
            <span className="muted">{tr('sla.tplLadder')}</span>
            <div style={{ display: 'grid', gap: 8, marginTop: 8 }}>
              {input.actionLadder.map((action, index) => (
                <div key={index} className="row sla9-tpl-rung"
                  style={{ gap: 8, flexWrap: 'nowrap' }}>
                  <span aria-hidden style={{ fontWeight: 700, minWidth: 20, textAlign: 'center', fontVariantNumeric: 'tabular-nums' }}>{index + 1}</span>
                  <Select aria-label={`${tr('sla.tplLadder')} ${index + 1}`}
                    value={action} style={{ flex: 1, minWidth: 0 }}
                    options={SLA_ACTIONS.map((a) => ({
                      value: a, label: SLA_ACTION_LABELS[a],
                    }))}
                    onChange={(next) => patch({
                      actionLadder: input.actionLadder.map(
                        (a, i) => (i === index ? next : a)),
                    })} />
                  <Button size="small" aria-label={tr('sla.moveStepUp')}
                    disabled={index === 0}
                    icon={<ArrowUpOutlined />}
                    onClick={() => moveRung(index, -1)} />
                  <Button size="small" aria-label={tr('sla.moveStepDown')}
                    disabled={index === input.actionLadder.length - 1}
                    icon={<ArrowDownOutlined />}
                    onClick={() => moveRung(index, 1)} />
                  <Button size="small" danger aria-label={tr('sla.removeStep')}
                    icon={<DeleteOutlined />}
                    onClick={() => patch({
                      actionLadder: input.actionLadder.filter(
                        (_, i) => i !== index),
                    })} />
                </div>
              ))}
              <div>
                <Button size="small" icon={<PlusOutlined />}
                  onClick={() => patch({
                    actionLadder: [...input.actionLadder, 'email'],
                  })}>
                  {tr('sla.tplAddRung')}
                </Button>
              </div>
            </div>
          </div>

          {problems.filter((p) => p !== keyProblem).map((problem) => (
            <span key={problem} className="sla-inline-error" role="alert">
              {problemText(problem)}
            </span>
          ))}
          {failed && (
            <span className="sla-inline-error" role="alert">{failed}</span>
          )}

          <div className="row" style={{ gap: 8, flexWrap: 'wrap', alignItems: 'center' }}>
            <Button icon={<EyeOutlined />} loading={busy}
              onClick={() => void preview()}>
              {tr('common.preview')}
            </Button>
            {expanded && (
              <>
                {expanded.deployable ? (
                  <span style={{ fontWeight: 600 }}>
                    <CheckCircleOutlined aria-hidden /> {tr('sla.tplDeployable')}
                  </span>
                ) : (
                  <span style={{ fontWeight: 600,
                    color: 'var(--ds-warning,#b54708)' }}>
                    <WarningOutlined aria-hidden /> {tr('sla.tplNotDeployable')}
                  </span>
                )}
                <Button type="primary" disabled={!expanded.deployable}
                  title={expanded.deployable
                    ? undefined : tr('sla.tplApplyBlocked')}
                  onClick={apply}>
                  {tr('sla.tplApply')}
                </Button>
                {!expanded.deployable && (
                  <span className="muted">{tr('sla.tplApplyBlocked')}</span>
                )}
              </>
            )}
          </div>

          {expanded && (
            <ol style={{ margin: 0, paddingLeft: 20, display: 'grid', gap: 4 }}>
              {expanded.steps.map((step, index) => (
                <li key={step.stepId}>
                  {tr('sla.tplStepAt', [
                    index + 1,
                    step.escalationTimeValue ?? '',
                    unitLabel(step.escalationTimeUnit ?? 'hour',
                      Number(step.escalationTimeValue) || undefined),
                    SLA_ACTION_LABELS[step.action]
                      ?? tr('sla.actionOther'),
                  ])}
                  {missing?.has(step.stepId) && (
                    <span style={{ marginLeft: 8, fontWeight: 600,
                      color: 'var(--ds-warning,#b54708)' }}>
                      <WarningOutlined aria-hidden />{' '}
                      {tr('sla.tplMissing', [
                        missing.get(step.stepId)!.join(', '),
                      ])}
                    </span>
                  )}
                </li>
              ))}
            </ol>
          )}
        </div>
      )}
    </div>
  );
}
