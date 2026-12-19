import { t as tr } from '../../i18n';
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
import {
  GenerateDocumentFields,
} from '../documents/GenerateDocumentFields';
import type { ComponentType, FormSchema } from '../../formspike/schema';
import { resolveLabel } from '../../formspike/schema';
import {
  CmmnGraph, CmmnNode, CmmnNodeProps, CmmnNodeType, LifecyclePreset,
  parseCaseRoles,
} from './model';
import {
  AssignmentTargetPicker, AuthorityFields,
} from '../assignment/AssignmentTargetPicker';
import { SlaDefinitionPicker } from '../sla/SlaDefinitionPicker';
import {
  assignmentTargetLabel, cmmnAssignmentPatch,
  deriveCmmnAssignmentTarget, parseAssignmentTarget,
} from '../assignment/assignmentTarget';
import {
  LIFECYCLE_AUTOMATION_DELEGATE, LifecycleStage, LifecycleStep,
  addLifecyclePreset, addLifecycleProcess,
  addLifecycleSentry, addLifecycleStage,
  deleteLifecycleNode, deleteLifecycleSentry, emailVariables,
  insertEmailVariable,
  moveLifecycleStage, moveLifecycleStep,
  moveLifecycleStepToProcess, patchLifecycleNode,
  patchLifecycleSentry, projectLifecycle, renameLifecycleNode,
} from './lifecycle';

const AUTOMATION_CHIP: Record<string, { label: string; icon: React.ReactNode }> = {
  email: { get label() { return tr('common.email'); }, icon: <MailOutlined aria-hidden /> },
  generateDocument: { get label() { return tr('cmmn.generateDocument'); }, icon: <FileTextOutlined aria-hidden /> },
  searchDuplicate: { get label() { return tr('cmmn.searchDuplicate'); }, icon: <SearchOutlined aria-hidden /> },
  updateVariables: { get label() { return tr('cmmn.updateVariables'); }, icon: <EditOutlined aria-hidden /> },
};

const STEP_ICON: Partial<Record<CmmnNodeType, React.ReactNode>> = {
  humanTask: <UserOutlined aria-hidden />,
  milestone: <FlagOutlined aria-hidden />,
  userEventListener: <ThunderboltOutlined aria-hidden />,
  timerEvent: <ClockCircleOutlined aria-hidden />,
  decisionTask: <SwapOutlined aria-hidden />,
  auditTask: <ProfileOutlined aria-hidden />,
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
        {(step.node.props.assignmentTarget || step.node.props.assignee
          || step.node.props.candidates) && (
          <span className="lifecycle-chip"><UserOutlined aria-hidden />
            {step.node.props.assignmentTarget
              ? assignmentTargetLabel(parseAssignmentTarget(
                step.node.props.assignmentTarget))
              : step.node.props.assignee || step.node.props.candidates}</span>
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
          <span className="lifecycle-chip" title={tr('cmmn.discretionaryPlanItem')}>{tr('common.discretionary')}</span>
        )}
        {step.node.props.lifecyclePreset === 'approval' && (
          <span className="lifecycle-chip">{tr('common.approval')}</span>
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
          <span className="lifecycle-chip"><MailOutlined aria-hidden />{tr('cmmn.approvalLink')}</span>
        )}
        {step.node.props.repeatable && (
          <span className="lifecycle-chip">{tr('cmmn.repeatable')}</span>
        )}
        {step.advanced && (
          <button type="button" className="lifecycle-chip advanced"
            title={tr('common.advanced')}
            onClick={(e) => { e.stopPropagation(); onOpenDiagram(step.node.id); }}>
            {tr('common.advanced')}
          </button>
        )}
      </div>
    </div>
  );

  const addMenu = (stage: LifecycleStage) => (
    <Dropdown trigger={['click']} menu={{ items: [
      { type: 'group', label: tr('work.people'), children: [
        { key: 'humanForm', label: tr('cmmn.humanTaskForm') },
        { key: 'approval', label: tr('common.approval') },
      ] },
      { type: 'group', label: tr('cmmn.auto'), children: [
        { key: 'service', label: tr('common.serviceTask') },
        { key: 'decision', label: tr('cmmn.decisionTask') },
        { key: 'email', label: tr('cmmn.sendEmail') },
        { key: 'generateDocument', label: tr('cmmn.generateDocument') },
        { key: 'searchDuplicate', label: tr('cmmn.searchDuplicate') },
        { key: 'updateVariables', label: tr('cmmn.updateVariables') },
        { key: 'process', label: tr('cmmn.processTask') },
        { key: 'case', label: tr('cmmn.caseTask') },
        { key: 'wait', label: tr('cmmn.waitTimer') },
      ] },
      { type: 'divider' },
      { key: 'planFragment', label: tr('cmmn.planFragment') },
    ], onClick: ({ key }) => {
      const added = key === 'planFragment'
        ? addLifecycleProcess(graph, stage.node.id)
        : addLifecyclePreset(graph, stage.node.id, key as LifecyclePreset);
      onChange(added.graph); setSelectedId(added.id); setFormSchema(null);
    } }}>
      <button type="button" className="lifecycle-add"
        aria-label={tr('cmmn.addTo', [stage.node.label])}>
        <PlusOutlined aria-hidden /> {tr('formBuilder.step')}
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
        <IconBtn label={tr('cmmn.deleteStage', [stage.node.label])} danger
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
      if (!schema) throw new Error(tr('cmmn.invalidFormDefinition'));
      setFormSchema(schema);
      if (!selected.props.formKey) patch({ formKey: key });
    } catch {
      setFormSchema({
        key, name: selected.label, components: [],
        outcomes: selected.props.lifecyclePreset === 'approval'
          ? [
            { value: 'approve', label: tr('cmmn.approve'), primary: true },
            { value: 'reject', label: tr('cmmn.reject'), ignoreValidation: true },
          ]
          : [{ value: 'submit', label: tr('cmmn.submit'), primary: true }],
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
      toastError(tr('cmmn.fieldAlreadyExists', [variable]));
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
      <div className="lifecycle-board" aria-label={tr('cmmn.lifecycle')}>
       <div className="lifecycle-board-inner">
        <div className="lifecycle-chevrons" role="list" aria-label={tr('cmmn.stage')}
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
                  ? tr('cmmn.stageCompletedSimulationRuntimeShowsACheck')
                  : stageStatus?.[stage.node.id] === 'active'
                    ? tr('cmmn.stageRunningShowsItsNumberNoCheck')
                    : tr('cmmn.stageNotReachedShowsItsNumber')}>
                {stageStatus?.[stage.node.id] === 'completed'
                  ? <CheckCircleOutlined aria-hidden /> : index + 1}
              </span>
              {stage.node.label}
            </button>
          ))}
          <button type="button" className="lifecycle-add-stage"
            aria-label={tr('cmmn.addStage')}
            onClick={() => {
              const added = addLifecycleStage(graph);
              onChange(added.graph); setSelectedId(added.id);
            }}>
            <PlusOutlined aria-hidden /> {tr('cmmn.stage')}
          </button>
        </div>
        <div className="lifecycle-cols"
          style={{ gridTemplateColumns: `repeat(${Math.max(projection.primary.length, 1)}, 220px) 120px` }}>
          {projection.primary.map(stageColumn)}
        </div>
        {projection.orphans.length > 0 && (
          <div className="lifecycle-orphans">
            <div className="lifecycle-process" title={tr('cmmn.stepIsNotInAnyStageDrag')}>{tr('cmmn.stepOutsideStage')} <Hint text={tr('cmmn.stepIsNotInAnyStageDrag3abe')} /></div>
            <div className="lifecycle-orphan-row">
              {projection.orphans.map((step) => (
                <span key={step.node.id} className="lifecycle-chip advanced"
                  title={tr('cmmn.stepIsNotInAnyStageDrag')}>
                  {step.node.label}
                </span>
              ))}
            </div>
          </div>
        )}
        <div className="lifecycle-alt">
          <div className="lifecycle-process">
            <SwapOutlined aria-hidden /> {tr('cmmn.alternateStage')}
            <span className="lifecycle-col-actions">
              <IconBtn label={tr('cmmn.addAlternateStage')}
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
                  <span className="lifecycle-chip" title={tr('cmmn.conditionToBranchIntoTheAlternateStage')}>
                    ⤵ {stage.node.props.lifecycleEntryCondition || 'entry condition?'}
                  </span>
                  <span aria-hidden>→</span>
                  <span className="lifecycle-chip" title={tr('cmmn.backToPrimaryStage')}>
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

      <aside className="bpmn-properties lifecycle-panel" aria-label={tr('cmmn.lifecycleProperties')}>
        {!selected && (
          <>
            <div className="bpmn-properties-title">{tr('cmmn.lifecycle')}</div>
            <p className="muted">{tr('cmmn.selectAStageStepToEditAssignee')}</p>
          </>
        )}
        {selected && (
          <>
            <div className="bpmn-properties-title">
              <span>{selected.type === 'stage' ? 'Stage' : selected.type === 'planFragment' ? 'Plan fragment' : 'Step'}</span>
              <code>{selected.id}</code>
            </div>
            {textField(tr('common.name60f6'), tr('cmmn.displayNameOnTheChevronCardAnd'),
              selected.label,
              (v) => onChange(renameLifecycleNode(graph, selected.id, v)))}
            {selected.type === 'stage' && (
              <div className="field lifecycle-check">
                <label>
                  <input type="checkbox" aria-label={tr('cmmn.alternateStage')}
                    checked={selected.props.lifecycleKind === 'alternate'}
                    onChange={(e) => patch({
                      lifecycleKind: e.target.checked ? 'alternate' : 'primary',
                    })} /> {tr('cmmn.alternateStage')}
                </label>
              </div>
            )}
            {selected.type === 'stage' && (
              <div className="field">
                <label>{tr('cmmn.stageTransition')} <Hint text={tr('cmmn.autoPreviousStageCompleteUserWaitFor')} /></label>
                <select aria-label={tr('cmmn.stageTransition')}
                  value={selected.props.lifecycleTransition ?? 'auto'}
                  onChange={(e) => patch({
                    lifecycleTransition: e.target.value as 'auto' | 'user' | 'resolve',
                  })}>
                  <option value="auto">{tr('cmmn.auto')}</option>
                  <option value="user">{tr('cmmn.userEvent')}</option>
                  <option value="resolve">{tr('cmmn.resolveCase')}</option>
                </select>
              </div>
            )}
            {selected.type === 'stage'
              && selected.props.lifecycleKind === 'alternate' && (
              <>
                {textField('Entry criterion (sentry)',
                  tr('cmmn.stageEntryCriterionSentryBranching'),
                  selected.props.lifecycleEntryCondition,
                  (v) => patch({ lifecycleEntryCondition: v || undefined }),
                  '${missingDocuments}')}
                <div className="field">
                  <label>{tr('cmmn.returnStage')} <Hint text={tr('cmmn.primaryStageToReturnToAfterThe')} /></label>
                  <select aria-label={tr('cmmn.returnStage')}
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
                  tr('cmmn.alternateExitConditionToReturn'),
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
                      <label>{tr('common.assignee')} <Hint text={tr('cmmn.assignmentTargetUserGroupRoleOrgUnitPosition7ed6')} /></label>
                      <AssignmentTargetPicker
                        identity={identity}
                        caseRoles={parseCaseRoles(graph.caseProps?.caseRoles)
                          .map((role) => role.name)}
                        value={parseAssignmentTarget(
                          selected.props.assignmentTarget)
                          ?? deriveCmmnAssignmentTarget(selected.props)}
                        onChange={(target) =>
                          patch(cmmnAssignmentPatch(target))}
                      />
                      <AuthorityFields
                        value={selected.props}
                        onChange={(authorityPatch) => patch(authorityPatch)}
                      />
                    </div>
                    {(selected.props.assigneeType === 'decision'
                      || selected.props.routingDecisionKey) && (
                      textField('Routing decision',
                        'DMN decision key; assignee = ${routingAssignee}.',
                        selected.props.routingDecisionKey,
                        (v) => patch({ routingDecisionKey: v || undefined }),
                        'routingDecision'))}
                  </>
                ) : (
                  <>
                    {textField('Assignee', tr('cmmn.planItemAssignee'),
                      selected.props.assignee,
                      (v) => patch({ assignee: v || undefined }), 'vd olivia')}
                    {textField('Candidate groups',
                      tr('cmmn.flowableCandidateGroupsCommaSeparated'),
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
                {textField('Form', tr('cmmn.formKeyAttachedToTheStep'),
                  selected.props.formKey,
                  (v) => patch({ formKey: v || undefined }), 'loanApplication')}
                <div className="field">
                  <label>SLA <Hint text={tr('cmmn.sLAAttachedToTheStepSlaReference')} /></label>
                  <SlaDefinitionPicker identity={identity}
                    value={selected.props.slaKey}
                    onChange={(slaKey) => patch({ slaKey })} />
                </div>
                {selected.props.lifecyclePreset === 'approval' && (
                  <>
                    <div className="field">
                      <label>{tr('cmmn.onApprove')} <Hint text={tr('cmmn.hintEntryApprove')} /></label>
                      <select aria-label={tr('cmmn.onApprove')}
                        value={selected.props.approvalApproveStageId ?? ''}
                        onChange={(e) => patch({ approvalApproveStageId: e.target.value || undefined })}>
                        <option value="">—</option>
                        {graph.nodes.filter((n) => n.type === 'stage').map((n) => (
                          <option key={n.id} value={n.id}>{n.label}</option>
                        ))}
                      </select>
                    </div>
                    <div className="field">
                      <label>{tr('cmmn.onReject')} <Hint text={tr('cmmn.hintEntryReject')} /></label>
                      <select aria-label={tr('cmmn.onReject')}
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
                        <input type="checkbox" aria-label={tr('cmmn.approvalLink')}
                          checked={Boolean(selected.props.approvalLinkEnabled)}
                          onChange={(e) => patch({
                            approvalLinkEnabled: e.target.checked,
                          })} />
                        {' '}{tr('cmmn.approvalLink')} <Hint text={tr('cmmn.approveViaEmailMobileLink')} />
                      </label>
                    </div>
                  </>
                )}
                {(selected.props.automationKind === 'email'
                  || selected.props.lifecyclePreset === 'email') && (
                  <>
                    {textField('To', tr('cmmn.emailRecipient'), selected.props.emailTo,
                      (v) => patch({ emailTo: v || undefined }))}
                    <div className="field">
                      <label>{tr('common.subject')} <Hint text={tr('cmmn.emailSubject')} /></label>
                      <input value={selected.props.emailSubject ?? ''}
                        aria-label={tr('common.subject')}
                        onFocus={() => setEmailFocus('subject')}
                        onChange={(e) => patch({
                          emailSubject: e.target.value || undefined,
                        })} />
                    </div>
                    <div className="field">
                      <label>{tr('common.body')} <Hint text={tr('cmmn.emailContentUseVariable')} /></label>
                      <textarea rows={3} value={selected.props.emailBody ?? ''}
                        aria-label={tr('common.body')}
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
                        aria-label={tr('cmmn.insertVariable')}>
                        <PlusOutlined aria-hidden /> {tr('cmmn.insertVariable')}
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
                      <label>{tr('cmmn.automation')} <Hint text={tr('cmmn.hintDelegateLifecycle')} /></label>
                      <select aria-label={tr('cmmn.automationKind')}
                        value={selected.props.automationKind ?? 'email'}
                        onChange={(e) => patch({
                          automationKind: e.target.value as
                            NonNullable<CmmnNodeProps['automationKind']>,
                          lifecyclePreset: e.target.value as LifecyclePreset,
                          delegateExpression: LIFECYCLE_AUTOMATION_DELEGATE,
                        })}>
                        <option value="email">{tr('cmmn.sendEmail')}</option>
                        <option value="generateDocument">{tr('cmmn.generateDocument')}</option>
                        <option value="searchDuplicate">{tr('cmmn.searchDuplicate')}</option>
                        <option value="updateVariables">{tr('cmmn.updateVariables')}</option>
                      </select>
                    </div>
                    {selected.props.automationKind === 'generateDocument' && (
                      <GenerateDocumentFields identity={identity}
                        value={{
                          documentTemplateKey:
                            selected.props.documentTemplateKey
                            ?? selected.props.documentTemplate,
                          documentOutputFormat:
                            selected.props.documentOutputFormat,
                          documentOutputVariable:
                            selected.props.documentOutputVariable,
                          documentName: selected.props.documentName,
                        }}
                        onChange={(patchValue) => patch({
                          ...patchValue, documentTemplate: undefined,
                        })} />
                    )}
                    {selected.props.automationKind === 'searchDuplicate'
                      && textField('Duplicate key fields',
                        tr('cmmn.duplicateCheckKeyFieldsCommaSeparated'),
                        selected.props.duplicateKeyFields,
                        (v) => patch({ duplicateKeyFields: v || undefined }),
                        'customerId, loanId')}
                    {selected.props.automationKind === 'updateVariables'
                      && textField('Update variables',
                        tr('cmmn.nameValueABValueCanBe'),
                        selected.props.updateVariables,
                        (v) => patch({ updateVariables: v || undefined }),
                        'status=updated')}
                  </>
                )}
                {selected.type === 'caseTask' && (
                  <>
                    {textField('Case key', tr('cmmn.cMMNCaseKeyOfTheChildCase'),
                      selected.props.caseKey,
                      (v) => patch({ caseKey: v || undefined }), 'loanCase')}
                    <div className="field lifecycle-check">
                      <label>
                        <input type="checkbox" aria-label={tr('cmmn.waitForChildCase')}
                          checked={selected.props.waitForChild
                            ?? selected.props.blocking !== false}
                          onChange={(e) => patch({
                            waitForChild: e.target.checked,
                          })} />
                        {' '}{tr('cmmn.waitForChildCase')} <Hint text={tr('cmmn.blockingWaitForTheChildCaseTo')} />
                      </label>
                    </div>
                    {textField('Data in', tr('cmmn.sourceTargetABParentVariablesInto'),
                      selected.props.mappingIn,
                      (v) => patch({ mappingIn: v || undefined }))}
                    {textField('Data out', tr('cmmn.sourceTargetABChildCaseVariables'),
                      selected.props.mappingOut,
                      (v) => patch({ mappingOut: v || undefined }))}
                  </>
                )}
                {selected.type === 'humanTask' && identity && (
                  <div className="field">
                    <button type="button" className="btn secondary" disabled={formBusy}
                      aria-label={tr('cmmn.configureForm')}
                      onClick={() => void loadStepForm()}>
                      <FormOutlined aria-hidden /> {tr('cmmn.configureForm')}
                    </button>
                    {formSchema && (
                      <div className="lifecycle-form-config">
                        <div className="lifecycle-chips">
                          {formSchema.components.filter((c) => c.variable).map((c) => (
                            <span key={c.id} className="lifecycle-chip">
                              {resolveLabel(c.label, 'vi')} · {c.type}
                              {c.required ? ' *' : ''}
                              <button type="button" aria-label={tr('cmmn.deleteField', [c.variable])}
                                onClick={() => {
                                  const next = { ...formSchema, components: formSchema.components.filter((x) => x.id !== c.id) };
                                  setFormSchema(next); void deployStepForm(next);
                                }}>×</button>
                            </span>
                          ))}
                        </div>
                        <input aria-label={tr('cmmn.fieldVariable')} placeholder="variable"
                          value={fieldDraft.variable}
                          onChange={(e) => setFieldDraft({ ...fieldDraft, variable: e.target.value })} />
                        <input aria-label={tr('cmmn.fieldLabel')} placeholder={tr('common.label')}
                          value={fieldDraft.label}
                          onChange={(e) => setFieldDraft({ ...fieldDraft, label: e.target.value })} />
                        <select aria-label={tr('cmmn.fieldType')} value={fieldDraft.type}
                          onChange={(e) => setFieldDraft({ ...fieldDraft, type: e.target.value as ComponentType })}>
                          {(['text', 'number', 'date', 'select', 'checkbox', 'textarea', 'file'] as ComponentType[])
                            .map((type) => <option key={type} value={type}>{type}</option>)}
                        </select>
                        <label><input type="checkbox" aria-label={tr('cmmn.fieldRequired')}
                          checked={fieldDraft.required}
                          onChange={(e) => setFieldDraft({ ...fieldDraft, required: e.target.checked })} /> {tr('common.required')}</label>
                        <label><input type="checkbox" aria-label={tr('cmmn.fieldReadOnly')}
                          checked={fieldDraft.readOnly}
                          onChange={(e) => setFieldDraft({ ...fieldDraft, readOnly: e.target.checked })} /> {tr('cmmn.readOnly')}</label>
                        <div className="row">
                          <button type="button" className="btn secondary" disabled={formBusy}
                            aria-label={tr('cmmn.addField')} onClick={addFormField}>
                            <PlusOutlined aria-hidden /> {tr('common.field')}
                          </button>
                          <button type="button" className="btn secondary" disabled={formBusy}
                            aria-label={tr('cmmn.saveForm')} onClick={() => void deployStepForm(formSchema)}>
                            {tr('cmmn.saveForm')}
                          </button>
                          {onOpenForm && (
                            <button type="button" className="btn secondary"
                              aria-label={tr('cmmn.openFormBuilder')}
                              onClick={() => onOpenForm(formSchema.key)}>
                              {tr('cmmn.formBuilder')}
                            </button>
                          )}
                        </div>
                      </div>
                    )}
                  </div>
                )}
                {textField('Entry criterion (sentry)',
                  tr('cmmn.sentryIfPartForThePlanItemTo'),
                  selected.props.lifecycleCondition,
                  (v) => patch({ lifecycleCondition: v || undefined }),
                  '${approved}')}
                <div className="field">
                  <label>{tr('cmmn.planFragment')} <Hint text={tr('cmmn.hintPlanFragment')} /></label>
                  <select aria-label={tr('cmmn.planFragment')}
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
                    <option value="">{tr('cmmn.stage')}</option>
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
                    <input type="checkbox" aria-label={tr('common.discretionary')}
                      checked={Boolean(selected.props.discretionary)}
                      onChange={(e) => patch({ discretionary: e.target.checked })} />
                    {' '}{tr('common.discretionary')} <Hint text={tr('cmmn.discretionaryItemInTheStagePlanningTable')} />
                  </label>
                </div>
                <div className="field lifecycle-check">
                  <label>
                    <input type="checkbox" aria-label={tr('cmmn.repeatable')}
                      checked={Boolean(selected.props.repeatable)}
                      onChange={(e) => patch({ repeatable: e.target.checked })} />
                    {' '}{tr('cmmn.repeatable')}
                  </label>
                </div>
                {selectedStep?.advanced && (
                  <p className="lifecycle-note">
                    <CheckCircleOutlined aria-hidden /> {tr('cmmn.advancedEditInDepthIn')}{' '}
                    <button type="button" className="lifecycle-link"
                      onClick={() => onOpenDiagram(selected.id)}>{tr('cmmn.diagram')}</button>.
                  </p>
                )}
              </>
            )}
            <details className="lifecycle-full-config" open>
              <summary>{tr('common.add9b1c')}</summary>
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
                <div key={key}>{textField(label, tr('cmmn.propertyOfTheCMMNNode', [key]),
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
                <div className="lifecycle-process">{tr('cmmn.sentry')}</div>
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
                      placeholder={tr('cmmn.condition')}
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
                    <IconBtn label={tr('cmmn.deleteSentry', [edge.id])} danger
                      onClick={() => onChange(deleteLifecycleSentry(graph, edge.id))}>
                      <DeleteOutlined /></IconBtn>
                  </div>
                ))}
                <div className="field">
                  <label>{tr('cmmn.addSentryFrom')}</label>
                  <select aria-label={tr('cmmn.addSentryFrom')} defaultValue=""
                    onChange={(e) => {
                      if (e.target.value) {
                        onChange(addLifecycleSentry(graph, e.target.value, selected.id));
                      }
                      e.target.value = '';
                    }}>
                    <option value="">{tr('cmmn.selectSource')}</option>
                    {graph.nodes.filter((n) => n.id !== selected.id).map((n) => (
                      <option key={n.id} value={n.id}>{n.label}</option>
                    ))}
                  </select>
                </div>
              </div>
            </details>
            <IconBtn label={tr('common.delete0514', [selected.label])} danger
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
