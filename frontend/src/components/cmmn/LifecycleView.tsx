import { useMemo, useState } from 'react';
import { Dropdown } from 'antd';
import {
  ApartmentOutlined, CheckCircleOutlined, ClockCircleOutlined,
  DeleteOutlined, EditOutlined, FileTextOutlined, FlagOutlined,
  FormOutlined, MailOutlined, PlusOutlined, ProfileOutlined,
  SearchOutlined, SwapOutlined, ThunderboltOutlined, UserOutlined,
} from '@ant-design/icons';
import { Hint, IconBtn, toastError, toastSuccess } from '../ui';
import type { Identity } from '../../api/types';
import { describeError, workApi } from '../../formspike/api';
import { normalizeFormDefinition } from '../../formspike/normalize';
import type { ComponentType, FormSchema } from '../../formspike/schema';
import { resolveLabel } from '../../formspike/schema';
import { CmmnGraph, CmmnNode, CmmnNodeProps, CmmnNodeType, LifecyclePreset } from './model';
import {
  AssigneeType, LIFECYCLE_AUTOMATION_DELEGATE, LifecycleStage, LifecycleStep,
  addLifecyclePreset, addLifecycleProcess,
  addLifecycleSentry, addLifecycleStage,
  deleteLifecycleNode, deleteLifecycleSentry, emailVariables,
  expressionAssignee, insertEmailVariable,
  moveLifecycleStage, moveLifecycleStep,
  moveLifecycleStepToProcess, patchAssigneeRouting, patchLifecycleNode,
  patchLifecycleSentry, projectLifecycle, renameLifecycleNode,
} from './lifecycle';

const AUTOMATION_CHIP: Record<string, { label: string; icon: React.ReactNode }> = {
  email: { label: 'Email', icon: <MailOutlined aria-hidden /> },
  generateDocument: { label: 'Generate document', icon: <FileTextOutlined aria-hidden /> },
  searchDuplicate: { label: 'Search duplicate', icon: <SearchOutlined aria-hidden /> },
  updateVariables: { label: 'Update variables', icon: <EditOutlined aria-hidden /> },
};

const STEP_ICON: Partial<Record<CmmnNodeType, React.ReactNode>> = {
  humanTask: <UserOutlined aria-hidden />,
  milestone: <FlagOutlined aria-hidden />,
  userEventListener: <ThunderboltOutlined aria-hidden />,
  timerEvent: <ClockCircleOutlined aria-hidden />,
  decisionTask: <SwapOutlined aria-hidden />,
  processTask: <ApartmentOutlined aria-hidden />,
};

export function LifecycleView({ graph, onChange, onOpenDiagram, stageStatus, identity, onOpenForm }: {
  graph: CmmnGraph;
  stageStatus?: Record<string, string>;
  identity?: Identity;
  onChange: (graph: CmmnGraph) => void;
  onOpenDiagram: (nodeId?: string) => void;
  onOpenForm?: (formKey: string) => void;
}) {
  const projection = useMemo(() => projectLifecycle(graph), [graph]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [formSchema, setFormSchema] = useState<FormSchema | null>(null);
  const [formBusy, setFormBusy] = useState(false);
  const [emailFocus, setEmailFocus] = useState<'subject' | 'body'>('body');
  const [fieldDraft, setFieldDraft] = useState({
    variable: '', label: '', type: 'text' as ComponentType,
    required: false, readOnly: false,
  });
  const selected = graph.nodes.find((n) => n.id === selectedId) || null;
  const selectedStep = [...projection.primary, ...projection.alternate]
    .flatMap((s) => s.steps).concat(projection.orphans)
    .find((s) => s.node.id === selectedId);

  const dropStep = (stageId: string, beforeId?: string) => (
    event: React.DragEvent,
  ) => {
    event.preventDefault();
    const stepId = event.dataTransfer.getData('application/x-lifecycle-step');
    const stageDragId = event.dataTransfer.getData('application/x-lifecycle-stage');
    if (stepId) onChange(moveLifecycleStep(graph, stepId, stageId, beforeId));
    else if (stageDragId) onChange(moveLifecycleStage(graph, stageDragId, stageId));
  };

  const stepCard = (stage: LifecycleStage, step: LifecycleStep) => (
    <div key={step.node.id}
      className={`lifecycle-step${selectedId === step.node.id ? ' selected' : ''}`}
      role="button" tabIndex={0} draggable
      aria-label={`Step ${step.node.label}`}
      onClick={() => setSelectedId(step.node.id)}
      onKeyDown={(e) => { if (e.key === 'Enter') setSelectedId(step.node.id); }}
      onDragStart={(e) => e.dataTransfer.setData(
        'application/x-lifecycle-step', step.node.id)}
      onDragOver={(e) => e.preventDefault()}
      onDrop={dropStep(stage.node.id, step.node.id)}>
      <div className="lifecycle-step-title">
        <span className="lifecycle-step-icon">
          {STEP_ICON[step.node.type] || <ProfileOutlined aria-hidden />}
        </span>
        <span>{step.node.label}</span>
      </div>
      <div className="lifecycle-chips">
        {(step.node.props.assignee || step.node.props.candidates) && (
          <span className="lifecycle-chip"><UserOutlined aria-hidden />
            {step.node.props.assignee || step.node.props.candidates}</span>
        )}
        {step.node.props.formKey && (
          <span className="lifecycle-chip"><FormOutlined aria-hidden />
            {step.node.props.formKey}</span>
        )}
        {step.node.props.slaKey && (
          <span className="lifecycle-chip sla"><ClockCircleOutlined aria-hidden />
            {step.node.props.slaKey}</span>
        )}
        {step.node.props.discretionary && (
          <span className="lifecycle-chip" title="Discretionary plan item">Discretionary</span>
        )}
        {step.node.props.lifecyclePreset === 'approval' && (
          <span className="lifecycle-chip">Approval</span>
        )}
        {AUTOMATION_CHIP[step.node.props.automationKind
          || (step.node.props.lifecyclePreset === 'email' ? 'email' : '')] && (
          <span className="lifecycle-chip">
            {AUTOMATION_CHIP[step.node.props.automationKind
              || 'email'].icon}
            {AUTOMATION_CHIP[step.node.props.automationKind
              || 'email'].label}
          </span>
        )}
        {step.node.props.approvalLinkEnabled && (
          <span className="lifecycle-chip"><MailOutlined aria-hidden />Approval link</span>
        )}
        {step.node.props.repeatable && (
          <span className="lifecycle-chip">Repeatable</span>
        )}
        {step.advanced && (
          <button type="button" className="lifecycle-chip advanced"
            title="Advanced"
            onClick={(e) => { e.stopPropagation(); onOpenDiagram(step.node.id); }}>
            Advanced
          </button>
        )}
      </div>
    </div>
  );

  const addMenu = (stage: LifecycleStage) => (
    <Dropdown trigger={['click']} menu={{ items: [
      { type: 'group', label: 'Người', children: [
        { key: 'humanForm', label: 'Human task · Form' },
        { key: 'approval', label: 'Approval' },
      ] },
      { type: 'group', label: 'Tự động', children: [
        { key: 'service', label: 'Service task' },
        { key: 'decision', label: 'Decision task' },
        { key: 'email', label: 'Send email' },
        { key: 'generateDocument', label: 'Generate document' },
        { key: 'searchDuplicate', label: 'Search duplicate' },
        { key: 'updateVariables', label: 'Update variables' },
        { key: 'process', label: 'Process task' },
        { key: 'case', label: 'Case task' },
        { key: 'wait', label: 'Wait · Timer' },
      ] },
      { type: 'divider' },
      { key: 'planFragment', label: 'Plan fragment' },
    ], onClick: ({ key }) => {
      const added = key === 'planFragment'
        ? addLifecycleProcess(graph, stage.node.id)
        : addLifecyclePreset(graph, stage.node.id, key as LifecyclePreset);
      onChange(added.graph); setSelectedId(added.id); setFormSchema(null);
    } }}>
      <button type="button" className="lifecycle-add"
        aria-label={`Thêm vào ${stage.node.label}`}>
        <PlusOutlined aria-hidden /> Step
      </button>
    </Dropdown>
  );

  const stageColumn = (stage: LifecycleStage) => (
    <div key={stage.node.id}
      className={`lifecycle-col${selectedId === stage.node.id
        || stageStatus?.[stage.node.id] === 'active' ? ' current' : ''}`}
      onDragOver={(e) => e.preventDefault()}
      onDrop={dropStep(stage.node.id)}>
      {stage.processes.map((process) => (
        <div key={process.id} className="lifecycle-group">
          <button type="button" className="lifecycle-group-label"
            aria-label={`Plan fragment ${process.label}`}
            onClick={() => process.fragment && setSelectedId(process.id)}>
            {process.label}
          </button>
          {[...process.steps]
            .sort((a, b) => (a.node.props.lifecycleOrder ?? 0)
              - (b.node.props.lifecycleOrder ?? 0))
            .map((step) => stepCard(stage, step))}
        </div>
      ))}
      <div className="lifecycle-stage-actions">
        {addMenu(stage)}
        <IconBtn label={`Xóa stage ${stage.node.label}`} danger
          onClick={() => onChange(deleteLifecycleNode(graph, stage.node.id))}>
          <DeleteOutlined /></IconBtn>
      </div>
    </div>
  );

  const patch = (value: Partial<CmmnNodeProps>) => {
    if (selected) onChange(patchLifecycleNode(graph, selected.id, value));
  };
  const textField = (
    label: string, hint: string, value: string | undefined,
    onValue: (v: string) => void, placeholder = '',
  ) => (
    <div className="field">
      <label>{label} <Hint text={hint} /></label>
      <input value={value ?? ''} placeholder={placeholder} aria-label={label}
        onChange={(e) => onValue(e.target.value)} />
    </div>
  );


  const formKeyForSelected = () => selected?.props.formKey
    || `${selected?.id.replace(/[^A-Za-z0-9_]/g, '') || 'step'}Form`;
  const loadStepForm = async () => {
    if (!selected || !identity) return;
    const key = formKeyForSelected();
    setFormBusy(true);
    try {
      const payload = await workApi.getFormDefinition(identity, key);
      const schema = normalizeFormDefinition(payload, key);
      if (!schema) throw new Error('Form definition không hợp lệ');
      setFormSchema(schema);
      if (!selected.props.formKey) patch({ formKey: key });
    } catch {
      setFormSchema({
        key, name: selected.label, components: [],
        outcomes: selected.props.lifecyclePreset === 'approval'
          ? [
            { value: 'approve', label: 'Approve', primary: true },
            { value: 'reject', label: 'Reject', ignoreValidation: true },
          ]
          : [{ value: 'submit', label: 'Submit', primary: true }],
      });
      if (!selected.props.formKey) patch({ formKey: key });
    } finally { setFormBusy(false); }
  };
  const deployStepForm = async (schema: FormSchema) => {
    if (!identity) return;
    setFormBusy(true);
    try {
      const deployed = normalizeFormDefinition(
        await workApi.deployFormDefinition(identity, schema), schema.key);
      setFormSchema(deployed ?? schema);
      patch({ formKey: schema.key });
      toastSuccess(`✓ Form ${schema.key}`);
    } catch (error) {
      toastError(describeError(error));
    } finally { setFormBusy(false); }
  };
  const addFormField = () => {
    if (!formSchema || !fieldDraft.variable.trim()) return;
    const variable = fieldDraft.variable.trim();
    if (formSchema.components.some((c) => c.variable === variable)) {
      toastError(`Field ${variable} đã có`);
      return;
    }
    const next: FormSchema = {
      ...formSchema,
      components: [...formSchema.components, {
        id: `f_${variable}`, type: fieldDraft.type,
        label: fieldDraft.label.trim() || variable, variable,
        required: fieldDraft.required || undefined,
        disabled: fieldDraft.readOnly || undefined,
        ...(fieldDraft.type === 'select' ? {
          datasource: { type: 'static' as const, options: [] },
        } : {}),
      }],
    };
    setFormSchema(next);
    setFieldDraft({ ...fieldDraft, variable: '', label: '' });
    void deployStepForm(next);
  };

  return (
    <div className="lifecycle-layout">
      <div className="lifecycle-board" aria-label="Lifecycle">
       <div className="lifecycle-board-inner">
        <div className="lifecycle-chevrons" role="list" aria-label="Stage"
          style={{ gridTemplateColumns: `repeat(${Math.max(projection.primary.length, 1)}, 220px) 120px` }}>
          {projection.primary.map((stage, index) => (
            <button key={stage.node.id} type="button" draggable
              role="listitem"
              className={`lifecycle-chevron${selectedId === stage.node.id ? ' selected' : ''}${stageStatus?.[stage.node.id] === 'completed' ? ' done' : ''}${stageStatus?.[stage.node.id] === 'active' ? ' now' : ''}`}
              aria-label={`Stage ${stage.node.label}`}
              onClick={() => setSelectedId(stage.node.id)}
              onDragStart={(e) => e.dataTransfer.setData(
                'application/x-lifecycle-stage', stage.node.id)}
              onDragOver={(e) => e.preventDefault()}
              onDrop={dropStep(stage.node.id)}>
              <span className="lifecycle-chevron-num"
                title={stageStatus?.[stage.node.id] === 'completed'
                  ? 'Stage đã hoàn thành (simulation/runtime) — hiện dấu check'
                  : stageStatus?.[stage.node.id] === 'active'
                    ? 'Stage đang chạy — hiện số thứ tự, chưa check'
                    : 'Stage chưa tới — hiện số thứ tự'}>
                {stageStatus?.[stage.node.id] === 'completed'
                  ? <CheckCircleOutlined aria-hidden /> : index + 1}
              </span>
              {stage.node.label}
            </button>
          ))}
          <button type="button" className="lifecycle-add-stage"
            aria-label="Thêm stage"
            onClick={() => {
              const added = addLifecycleStage(graph);
              onChange(added.graph); setSelectedId(added.id);
            }}>
            <PlusOutlined aria-hidden /> Stage
          </button>
        </div>
        <div className="lifecycle-cols"
          style={{ gridTemplateColumns: `repeat(${Math.max(projection.primary.length, 1)}, 220px) 120px` }}>
          {projection.primary.map(stageColumn)}
        </div>
        {projection.orphans.length > 0 && (
          <div className="lifecycle-orphans">
            <div className="lifecycle-process" title="Step chưa thuộc stage nào; kéo vào một stage">Step ngoài stage <Hint text="Step chưa thuộc stage nào; kéo vào một stage." /></div>
            <div className="lifecycle-orphan-row">
              {projection.orphans.map((step) => (
                <span key={step.node.id} className="lifecycle-chip advanced"
                  title="Step chưa thuộc stage nào; kéo vào một stage">
                  {step.node.label}
                </span>
              ))}
            </div>
          </div>
        )}
        <div className="lifecycle-alt">
          <div className="lifecycle-process">
            <SwapOutlined aria-hidden /> Alternate stage
            <span className="lifecycle-col-actions">
              <IconBtn label="Thêm alternate stage"
                onClick={() => {
                  const added = addLifecycleStage(graph, true);
                  onChange(added.graph); setSelectedId(added.id);
                }}><PlusOutlined /></IconBtn>
            </span>
          </div>
          {projection.alternate.length === 0
            && <p className="muted lifecycle-empty">—</p>}
          <div className="lifecycle-alt-row">
            {projection.alternate.map((stage) => (
              <div key={stage.node.id} className="lifecycle-alt-box"
                onDragOver={(e) => e.preventDefault()}
                onDrop={dropStep(stage.node.id)}>
                <button type="button" className="lifecycle-alt-title"
                  aria-label={`Alternate stage ${stage.node.label}`}
                  onClick={() => setSelectedId(stage.node.id)}>
                  <SwapOutlined aria-hidden /> {stage.node.label}
                  <span className="muted"> · {stage.steps.length} step</span>
                </button>
                <div className="lifecycle-alt-flow">
                  <span className="lifecycle-chip" title="Điều kiện rẽ vào alternate stage">
                    ⤵ {stage.node.props.lifecycleEntryCondition || 'entry condition?'}
                  </span>
                  <span aria-hidden>→</span>
                  <span className="lifecycle-chip" title="Quay lại primary stage">
                    ↩ {graph.nodes.find((n) => n.id
                      === stage.node.props.lifecycleReturnStageId)?.label
                      || 'return stage?'}
                  </span>
                </div>
                {stage.processes.map((process) => (
                  <div key={process.id} className="lifecycle-group">
                    <button type="button" className="lifecycle-group-label"
                      aria-label={`Plan fragment ${process.label}`}
                      onClick={() => process.fragment && setSelectedId(process.id)}>
                      {process.label}
                    </button>
                    {process.steps.map((step) => stepCard(stage, step))}
                  </div>
                ))}
                <div className="lifecycle-stage-actions">{addMenu(stage)}</div>
              </div>
            ))}
          </div>
        </div>
       </div>
      </div>

      <aside className="bpmn-properties lifecycle-panel" aria-label="Lifecycle properties">
        {!selected && (
          <>
            <div className="bpmn-properties-title">Lifecycle</div>
            <p className="muted">Chọn stage/step để sửa assignee, form, SLA, entry criterion.</p>
          </>
        )}
        {selected && (
          <>
            <div className="bpmn-properties-title">
              <span>{selected.type === 'stage' ? 'Stage' : selected.type === 'planFragment' ? 'Plan fragment' : 'Step'}</span>
              <code>{selected.id}</code>
            </div>
            {textField('Tên', 'Tên hiển thị trên chevron/card và Diagram.',
              selected.label,
              (v) => onChange(renameLifecycleNode(graph, selected.id, v)))}
            {selected.type === 'stage' && (
              <div className="field lifecycle-check">
                <label>
                  <input type="checkbox" aria-label="Alternate stage"
                    checked={selected.props.lifecycleKind === 'alternate'}
                    onChange={(e) => patch({
                      lifecycleKind: e.target.checked ? 'alternate' : 'primary',
                    })} /> Alternate stage
                </label>
              </div>
            )}
            {selected.type === 'stage' && (
              <div className="field">
                <label>Stage transition <Hint text="Auto: stage trước complete. User: chờ user event. Resolve: kết thúc case." /></label>
                <select aria-label="Stage transition"
                  value={selected.props.lifecycleTransition ?? 'auto'}
                  onChange={(e) => patch({
                    lifecycleTransition: e.target.value as 'auto' | 'user' | 'resolve',
                  })}>
                  <option value="auto">Auto</option>
                  <option value="user">User event</option>
                  <option value="resolve">Resolve case</option>
                </select>
              </div>
            )}
            {selected.type === 'stage'
              && selected.props.lifecycleKind === 'alternate' && (
              <>
                {textField('Entry criterion (sentry)',
                  'Stage + entry criterion (sentry) rẽ nhánh.',
                  selected.props.lifecycleEntryCondition,
                  (v) => patch({ lifecycleEntryCondition: v || undefined }),
                  '${missingDocuments}')}
                <div className="field">
                  <label>Return stage <Hint text="Primary stage quay lại sau alternate." /></label>
                  <select aria-label="Return stage"
                    value={selected.props.lifecycleReturnStageId ?? ''}
                    onChange={(e) => patch({
                      lifecycleReturnStageId: e.target.value || undefined,
                    })}>
                    <option value="">—</option>
                    {projection.primary.map((stage) => (
                      <option key={stage.node.id} value={stage.node.id}>
                        {stage.node.label}
                      </option>
                    ))}
                  </select>
                </div>
                {textField('Return condition',
                  'Điều kiện kết thúc alternate để quay lại.',
                  selected.props.lifecycleReturnCondition,
                  (v) => patch({ lifecycleReturnCondition: v || undefined }),
                  '${documentsComplete}')}
              </>
            )}
            {selected.type !== 'stage' && (
              <>
                {selected.type === 'humanTask' ? (
                  <>
                    <div className="field">
                      <label>Assignee type <Hint text="User/Group/Expression/Decision/Initiator." /></label>
                      <select aria-label="Assignee type"
                        value={selected.props.assigneeType ?? 'user'}
                        onChange={(e) => onChange(patchAssigneeRouting(
                          graph, selected.id, e.target.value as AssigneeType))}>
                        <option value="user">User</option>
                        <option value="group">Group</option>
                        <option value="expression">Expression</option>
                        <option value="decision">Decision</option>
                        <option value="initiator">Initiator</option>
                      </select>
                    </div>
                    {(selected.props.assigneeType ?? 'user') === 'user'
                      && textField('Assignee', 'CMMN humanTask assignee.',
                        selected.props.assignee,
                        (v) => patch({ assignee: v || undefined }), 'vd olivia')}
                    {selected.props.assigneeType === 'group'
                      && textField('Candidate groups',
                        'flowable:candidateGroups, cách nhau dấu phẩy.',
                        selected.props.candidates,
                        (v) => patch({ candidates: v || undefined }))}
                    {selected.props.assigneeType === 'expression'
                      && textField('Assignee expression',
                        'Biến/biểu thức xác định assignee; assignee = ${...}.',
                        selected.props.assigneeExpression,
                        (v) => patch({
                          assigneeExpression: v || undefined,
                          assignee: expressionAssignee(v),
                        }), 'managerId')}
                    {selected.props.assigneeType === 'decision' && (
                      <>
                        {textField('Routing decision',
                          'DMN decision key; assignee = ${routingAssignee}.',
                          selected.props.routingDecisionKey,
                          (v) => patch({
                            routingDecisionKey: v || undefined,
                            assignee: '${routingAssignee}',
                          }), 'routingDecision')}
                        <p className="lifecycle-note">
                          Thêm Decision task trước step này để decision
                          gán routingAssignee.
                        </p>
                      </>
                    )}
                    {selected.props.assigneeType === 'initiator' && (
                      <p className="lifecycle-note">
                        Assignee = {'${initiator}'} (người khởi tạo case).
                      </p>
                    )}
                  </>
                ) : (
                  <>
                    {textField('Assignee', 'Người xử lý plan item.',
                      selected.props.assignee,
                      (v) => patch({ assignee: v || undefined }), 'vd olivia')}
                    {textField('Candidate groups',
                      'flowable:candidateGroups, cách nhau dấu phẩy.',
                      selected.props.candidates,
                      (v) => patch({ candidates: v || undefined }))}
                  </>
                )}
                {textField('Case roles',
                  'cmmn:caseRoles/role; role:group1,group2; role2.',
                  graph.caseProps?.caseRoles,
                  (v) => onChange({
                    ...graph,
                    caseProps: { ...graph.caseProps, caseRoles: v || undefined },
                  }), 'reviewer:loan-reviewers; approver')}
                {textField('Form', 'Form key gắn với step.',
                  selected.props.formKey,
                  (v) => patch({ formKey: v || undefined }), 'loanApplication')}
                {textField('SLA', 'SLA key gắn với step.',
                  selected.props.slaKey,
                  (v) => patch({ slaKey: v || undefined }), 'loanApplicationSLA')}
                {selected.props.lifecyclePreset === 'approval' && (
                  <>
                    <div className="field">
                      <label>On approve <Hint text="Entry criterion outcome=approve." /></label>
                      <select aria-label="On approve"
                        value={selected.props.approvalApproveStageId ?? ''}
                        onChange={(e) => patch({ approvalApproveStageId: e.target.value || undefined })}>
                        <option value="">—</option>
                        {graph.nodes.filter((n) => n.type === 'stage').map((n) => (
                          <option key={n.id} value={n.id}>{n.label}</option>
                        ))}
                      </select>
                    </div>
                    <div className="field">
                      <label>On reject <Hint text="Entry criterion outcome=reject." /></label>
                      <select aria-label="On reject"
                        value={selected.props.approvalRejectStageId ?? ''}
                        onChange={(e) => patch({ approvalRejectStageId: e.target.value || undefined })}>
                        <option value="">—</option>
                        {graph.nodes.filter((n) => n.type === 'stage').map((n) => (
                          <option key={n.id} value={n.id}>{n.label}</option>
                        ))}
                      </select>
                    </div>
                    <div className="field lifecycle-check">
                      <label>
                        <input type="checkbox" aria-label="Approval link"
                          checked={Boolean(selected.props.approvalLinkEnabled)}
                          onChange={(e) => patch({
                            approvalLinkEnabled: e.target.checked,
                          })} />
                        {' '}Approval link <Hint text="Duyệt qua link email/mobile." />
                      </label>
                    </div>
                  </>
                )}
                {(selected.props.automationKind === 'email'
                  || selected.props.lifecyclePreset === 'email') && (
                  <>
                    {textField('To', 'Người nhận email.', selected.props.emailTo,
                      (v) => patch({ emailTo: v || undefined }))}
                    <div className="field">
                      <label>Subject <Hint text="Tiêu đề email." /></label>
                      <input value={selected.props.emailSubject ?? ''}
                        aria-label="Subject"
                        onFocus={() => setEmailFocus('subject')}
                        onChange={(e) => patch({
                          emailSubject: e.target.value || undefined,
                        })} />
                    </div>
                    <div className="field">
                      <label>Body <Hint text="Nội dung email, dùng ${biến}." /></label>
                      <textarea rows={3} value={selected.props.emailBody ?? ''}
                        aria-label="Body"
                        onFocus={() => setEmailFocus('body')}
                        onChange={(e) => patch({
                          emailBody: e.target.value || undefined,
                        })} />
                    </div>
                    <Dropdown trigger={['click']} menu={{
                      items: emailVariables(graph).map((name) => ({
                        key: name, label: `\${${name}}`,
                      })),
                      onClick: ({ key }) => patch(emailFocus === 'subject'
                        ? { emailSubject: insertEmailVariable(
                          selected.props.emailSubject, key) }
                        : { emailBody: insertEmailVariable(
                          selected.props.emailBody, key) }),
                    }}>
                      <button type="button" className="btn secondary"
                        aria-label="Insert variable">
                        <PlusOutlined aria-hidden /> Insert variable
                      </button>
                    </Dropdown>
                  </>
                )}
                {selected.type === 'serviceTask'
                  && (selected.props.automationKind
                    || ['generateDocument', 'searchDuplicate',
                      'updateVariables'].includes(
                      selected.props.lifecyclePreset || '')) && (
                  <>
                    <div className="field">
                      <label>Automation <Hint text="Delegate lifecycleAutomationTask." /></label>
                      <select aria-label="Automation kind"
                        value={selected.props.automationKind ?? 'email'}
                        onChange={(e) => patch({
                          automationKind: e.target.value as
                            NonNullable<CmmnNodeProps['automationKind']>,
                          lifecyclePreset: e.target.value as LifecyclePreset,
                          delegateExpression: LIFECYCLE_AUTOMATION_DELEGATE,
                        })}>
                        <option value="email">Send email</option>
                        <option value="generateDocument">Generate document</option>
                        <option value="searchDuplicate">Search duplicate</option>
                        <option value="updateVariables">Update variables</option>
                      </select>
                    </div>
                    {selected.props.automationKind === 'generateDocument'
                      && textField('Document template',
                        'Document template key.',
                        selected.props.documentTemplate,
                        (v) => patch({ documentTemplate: v || undefined }),
                        'loanContract')}
                    {selected.props.automationKind === 'searchDuplicate'
                      && textField('Duplicate key fields',
                        'Field khóa tìm trùng, cách nhau dấu phẩy.',
                        selected.props.duplicateKeyFields,
                        (v) => patch({ duplicateKeyFields: v || undefined }),
                        'customerId, loanId')}
                    {selected.props.automationKind === 'updateVariables'
                      && textField('Update variables',
                        'name=value; a=b — value có thể là ${biến}.',
                        selected.props.updateVariables,
                        (v) => patch({ updateVariables: v || undefined }),
                        'status=updated')}
                  </>
                )}
                {selected.type === 'caseTask' && (
                  <>
                    {textField('Case key', 'CMMN case key của case con.',
                      selected.props.caseKey,
                      (v) => patch({ caseKey: v || undefined }), 'loanCase')}
                    <div className="field lifecycle-check">
                      <label>
                        <input type="checkbox" aria-label="Wait for child case"
                          checked={selected.props.waitForChild
                            ?? selected.props.blocking !== false}
                          onChange={(e) => patch({
                            waitForChild: e.target.checked,
                          })} />
                        {' '}Wait for child case <Hint text="Blocking: chờ case con hoàn thành." />
                      </label>
                    </div>
                    {textField('Data in', 'source=target; a=b — biến cha vào case con.',
                      selected.props.mappingIn,
                      (v) => patch({ mappingIn: v || undefined }))}
                    {textField('Data out', 'source=target; a=b — biến case con về cha.',
                      selected.props.mappingOut,
                      (v) => patch({ mappingOut: v || undefined }))}
                  </>
                )}
                {selected.type === 'humanTask' && identity && (
                  <div className="field">
                    <button type="button" className="btn secondary" disabled={formBusy}
                      aria-label="Configure form"
                      onClick={() => void loadStepForm()}>
                      <FormOutlined aria-hidden /> Configure form
                    </button>
                    {formSchema && (
                      <div className="lifecycle-form-config">
                        <div className="lifecycle-chips">
                          {formSchema.components.filter((c) => c.variable).map((c) => (
                            <span key={c.id} className="lifecycle-chip">
                              {resolveLabel(c.label, 'vi')} · {c.type}
                              {c.required ? ' *' : ''}
                              <button type="button" aria-label={`Xóa field ${c.variable}`}
                                onClick={() => {
                                  const next = { ...formSchema, components: formSchema.components.filter((x) => x.id !== c.id) };
                                  setFormSchema(next); void deployStepForm(next);
                                }}>×</button>
                            </span>
                          ))}
                        </div>
                        <input aria-label="Field variable" placeholder="variable"
                          value={fieldDraft.variable}
                          onChange={(e) => setFieldDraft({ ...fieldDraft, variable: e.target.value })} />
                        <input aria-label="Field label" placeholder="Label"
                          value={fieldDraft.label}
                          onChange={(e) => setFieldDraft({ ...fieldDraft, label: e.target.value })} />
                        <select aria-label="Field type" value={fieldDraft.type}
                          onChange={(e) => setFieldDraft({ ...fieldDraft, type: e.target.value as ComponentType })}>
                          {(['text', 'number', 'date', 'select', 'checkbox', 'textarea', 'file'] as ComponentType[])
                            .map((type) => <option key={type} value={type}>{type}</option>)}
                        </select>
                        <label><input type="checkbox" aria-label="Field required"
                          checked={fieldDraft.required}
                          onChange={(e) => setFieldDraft({ ...fieldDraft, required: e.target.checked })} /> Required</label>
                        <label><input type="checkbox" aria-label="Field read-only"
                          checked={fieldDraft.readOnly}
                          onChange={(e) => setFieldDraft({ ...fieldDraft, readOnly: e.target.checked })} /> Read-only</label>
                        <div className="row">
                          <button type="button" className="btn secondary" disabled={formBusy}
                            aria-label="Thêm field" onClick={addFormField}>
                            <PlusOutlined aria-hidden /> Field
                          </button>
                          <button type="button" className="btn secondary" disabled={formBusy}
                            aria-label="Lưu form" onClick={() => void deployStepForm(formSchema)}>
                            Lưu form
                          </button>
                          {onOpenForm && (
                            <button type="button" className="btn secondary"
                              aria-label="Mở form builder"
                              onClick={() => onOpenForm(formSchema.key)}>
                              Form builder
                            </button>
                          )}
                        </div>
                      </div>
                    )}
                  </div>
                )}
                {textField('Entry criterion (sentry)',
                  'Sentry ifPart ${...} để plan item bắt đầu.',
                  selected.props.lifecycleCondition,
                  (v) => patch({ lifecycleCondition: v || undefined }),
                  '${approved}')}
                <div className="field">
                  <label>Plan fragment <Hint text="CMMN planFragment/stage grouping." /></label>
                  <select aria-label="Plan fragment"
                    value={graph.nodes.find((n) => n.id === selected.props.parentId
                      && n.type === 'planFragment')?.id ?? ''}
                    onChange={(e) => {
                      const fragmentId = e.target.value;
                      if (fragmentId) {
                        onChange(moveLifecycleStepToProcess(
                          graph, selected.id, fragmentId));
                      } else {
                        const stage = [...projection.primary, ...projection.alternate]
                          .find((item) => item.steps.some(
                            (step) => step.node.id === selected.id));
                        if (stage) {
                          onChange(moveLifecycleStep(
                            graph, selected.id, stage.node.id));
                        }
                      }
                    }}>
                    <option value="">Stage</option>
                    {graph.nodes.filter((n) => n.type === 'planFragment'
                      && [...projection.primary, ...projection.alternate].some(
                        (stage) => stage.node.id === n.props.parentId
                          && stage.steps.some(
                            (step) => step.node.id === selected.id)))
                      .map((fragment) => (
                        <option key={fragment.id} value={fragment.id}>
                          {fragment.label}
                        </option>
                      ))}
                  </select>
                </div>
                <div className="field lifecycle-check">
                  <label>
                    <input type="checkbox" aria-label="Discretionary"
                      checked={Boolean(selected.props.discretionary)}
                      onChange={(e) => patch({ discretionary: e.target.checked })} />
                    {' '}Discretionary <Hint text="Discretionary item trong planning table của stage." />
                  </label>
                </div>
                <div className="field lifecycle-check">
                  <label>
                    <input type="checkbox" aria-label="Repeatable"
                      checked={Boolean(selected.props.repeatable)}
                      onChange={(e) => patch({ repeatable: e.target.checked })} />
                    {' '}Repeatable
                  </label>
                </div>
                {selectedStep?.advanced && (
                  <p className="lifecycle-note">
                    <CheckCircleOutlined aria-hidden /> Advanced — sửa sâu ở{' '}
                    <button type="button" className="lifecycle-link"
                      onClick={() => onOpenDiagram(selected.id)}>Diagram</button>.
                  </p>
                )}
              </>
            )}
            <details className="lifecycle-full-config" open>
              <summary>Thêm</summary>
              {([
                ['Service', 'serviceKey'],
                ['Operation', 'operationKey'], ['Event', 'eventKey'],
                ['Data object', 'dataObjectKey'], ['Process key', 'processKey'],
                ['Case key', 'caseKey'], ['Decision key', 'decisionKey'],
                ['Mapping in', 'mappingIn'], ['Mapping out', 'mappingOut'],
                ['Timer', 'timerDuration'], ['Timer cycle', 'timerCycle'],
                ['Signal', 'signalRef'], ['Variable', 'variableName'],
                ['Channel', 'channelKey'], ['Correlation', 'correlation'],
                ['Delegate', 'delegateExpression'], ['Class', 'className'],
                ['Expression', 'expression'], ['Script format', 'scriptFormat'],
                ['Script', 'script'], ['HTTP method', 'httpMethod'],
                ['HTTP URL', 'httpUrl'], ['HTTP headers', 'httpHeaders'],
                ['HTTP body', 'httpBody'],
                ['Definition type', 'definitionType'],
                ['Multiplicity', 'multiplicity'],
                ['Applicability', 'applicabilityRule'],
                ['Completion neutral', 'completionNeutralRule'],
                ['Completion condition', 'completionCondition'],
                ['Security policy', 'securityPolicyKey'],
                ['Sequence', 'sequenceKey'],
                ['Business status', 'businessStatus'],
                ['Case view page', 'caseViewPageKey'],
                ['Category', 'category'], ['Documentation', 'documentation'],
              ] as [string, keyof CmmnNodeProps][])
                .filter(([, key]) => !(selected.type === 'caseTask'
                  && ['caseKey', 'mappingIn', 'mappingOut'].includes(key)))
                .map(([label, key]) => (
                <div key={key}>{textField(label, `Thuộc tính ${key} của CMMN node.`,
                  selected.props[key] as string | undefined,
                  (v) => patch({ [key]: v || undefined } as Partial<CmmnNodeProps>))}</div>
              ))}
              {([
                ['Required', 'required'], ['Manual activation', 'manualActivation'],
                ['Auto complete', 'autoComplete'], ['Blocking', 'blocking'],
              ] as [string, keyof CmmnNodeProps][])
                .filter(([, key]) => !(selected.type === 'caseTask'
                  && ['caseKey', 'mappingIn', 'mappingOut'].includes(key)))
                .map(([label, key]) => (
                <div className="field lifecycle-check" key={key}>
                  <label>
                    <input type="checkbox" aria-label={label}
                      checked={key === 'blocking'
                        ? selected.props.blocking !== false
                        : Boolean(selected.props[key])}
                      onChange={(e) => patch(
                        { [key]: e.target.checked } as Partial<CmmnNodeProps>)} />
                    {' '}{label}
                  </label>
                </div>
              ))}
              <div className="lifecycle-sentries">
                <div className="lifecycle-process">Sentry</div>
                {graph.edges.filter((e) => e.source === selected.id
                  || e.target === selected.id).map((edge) => (
                  <div key={edge.id} className="lifecycle-sentry">
                    <span className="lifecycle-chip">
                      {edge.kind}{edge.generated ? ' · generated' : ''}
                    </span>
                    <span className="muted">
                      {graph.nodes.find((n) => n.id === edge.source)?.label}
                      {' → '}
                      {graph.nodes.find((n) => n.id === edge.target)?.label}
                    </span>
                    <input aria-label={`Sentry condition ${edge.id}`}
                      placeholder="condition ${...}"
                      value={edge.condition ?? ''}
                      onChange={(e) => onChange(patchLifecycleSentry(
                        graph, edge.id, { condition: e.target.value || undefined }))} />
                    <input aria-label={`Sentry standard event ${edge.id}`}
                      placeholder="standardEvent"
                      value={edge.standardEvent ?? ''}
                      onChange={(e) => onChange(patchLifecycleSentry(
                        graph, edge.id, { standardEvent: e.target.value || undefined }))} />
                    <select aria-label={`Sentry kind ${edge.id}`} value={edge.kind}
                      onChange={(e) => onChange(patchLifecycleSentry(
                        graph, edge.id,
                        { kind: e.target.value as 'entry' | 'exit' }))}>
                      <option value="entry">entry</option>
                      <option value="exit">exit</option>
                    </select>
                    <IconBtn label={`Xóa sentry ${edge.id}`} danger
                      onClick={() => onChange(deleteLifecycleSentry(graph, edge.id))}>
                      <DeleteOutlined /></IconBtn>
                  </div>
                ))}
                <div className="field">
                  <label>Thêm sentry từ</label>
                  <select aria-label="Thêm sentry từ" defaultValue=""
                    onChange={(e) => {
                      if (e.target.value) {
                        onChange(addLifecycleSentry(graph, e.target.value, selected.id));
                      }
                      e.target.value = '';
                    }}>
                    <option value="">— chọn source —</option>
                    {graph.nodes.filter((n) => n.id !== selected.id).map((n) => (
                      <option key={n.id} value={n.id}>{n.label}</option>
                    ))}
                  </select>
                </div>
              </div>
            </details>
            <IconBtn label={`Xóa ${selected.label}`} danger
              onClick={() => {
                onChange(deleteLifecycleNode(graph, selected.id));
                setSelectedId(null);
              }}><DeleteOutlined /></IconBtn>
          </>
        )}
      </aside>
    </div>
  );
}

export type { CmmnNode };
