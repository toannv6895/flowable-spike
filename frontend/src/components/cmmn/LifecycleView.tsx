import { t as tr, useLocale } from '../../i18n';
import { Btn, CheckboxField, SelectField, TextAreaField, TextField } from '../../ui';
import { useEffect, useMemo, useRef, useState } from 'react';
import { Dropdown, Popconfirm } from 'antd';
import {
  ApartmentOutlined, CheckCircleOutlined, ClockCircleOutlined,
  DeleteOutlined, EditOutlined, FileTextOutlined, FlagOutlined,
  FormOutlined, MailOutlined, PlusOutlined, ProfileOutlined,
  SearchOutlined, SwapOutlined, ThunderboltOutlined, UserOutlined,
  CheckCircleOutlined as ApprovalIcon,
  CloseOutlined, ClusterOutlined, RobotOutlined,
} from '@ant-design/icons';
import { Hint, IconBtn, toastError, toastSuccess } from '../ui';
import { CanonicalIcon } from '../../icons';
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
  defaultStandardEvent, parseCaseRoles, standardEventsFor,
} from './model';
import {
  AssignmentTargetPicker, AuthorityFields,
} from '../assignment/AssignmentTargetPicker';
import { SlaDefinitionPicker } from '../sla/SlaDefinitionPicker';
import { CaseRolesEditor } from './CaseRolesEditor';
import { FormDefinitionPicker } from '../FormDefinitionPicker';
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
  lifecycleBoardMinWidth, lifecycleStageColumns,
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

/** Advanced fields that apply to one element type (progressive
 * disclosure: a stage/fragment never shows HTTP/script/delegate…). */
const ADVANCED_FIELDS: Record<string, string[]> = {
  // completionCondition + manual completion live in the main panel
  // (same fields as Diagram), not duplicated under Advanced.
  stage: ['securityPolicyKey', 'businessStatus',
    'caseViewPageKey', 'category', 'documentation', 'sequenceKey'],
  planFragment: ['category', 'documentation'],
  humanTask: ['applicabilityRule', 'completionNeutralRule',
    'securityPolicyKey', 'category', 'documentation'],
  task: ['applicabilityRule', 'completionNeutralRule', 'category',
    'documentation'],
  serviceTask: ['serviceKey', 'operationKey', 'delegateExpression',
    'className', 'expression', 'mappingIn', 'mappingOut',
    'applicabilityRule', 'completionNeutralRule', 'category',
    'documentation'],
  scriptTask: ['scriptFormat', 'script', 'applicabilityRule',
    'completionNeutralRule', 'category', 'documentation'],
  httpTask: ['httpMethod', 'httpUrl', 'httpHeaders', 'httpBody',
    'applicabilityRule', 'completionNeutralRule', 'category',
    'documentation'],
  processTask: ['processKey', 'mappingIn', 'mappingOut',
    'applicabilityRule', 'completionNeutralRule', 'category',
    'documentation'],
  caseTask: ['applicabilityRule', 'completionNeutralRule', 'category',
    'documentation'],
  decisionTask: ['decisionKey', 'mappingIn', 'mappingOut',
    'applicabilityRule', 'completionNeutralRule', 'category',
    'documentation'],
  auditTask: ['category', 'documentation'],
  userEventListener: ['applicabilityRule', 'completionNeutralRule',
    'category', 'documentation'],
  timerEvent: ['timerDuration', 'timerCycle', 'category',
    'documentation'],
  signalEventListener: ['signalRef', 'category', 'documentation'],
  variableEventListener: ['variableName', 'category', 'documentation'],
  genericEventListener: ['eventKey', 'channelKey', 'correlation',
    'mappingOut', 'category', 'documentation'],
  milestone: ['category', 'documentation'],
  caseFileItem: ['dataObjectKey', 'definitionType', 'multiplicity',
    'category', 'documentation'],
};

export function advancedFieldApplies(
  type: CmmnNodeType, key: keyof CmmnNodeProps,
): boolean {
  return (ADVANCED_FIELDS[type] ?? ['category', 'documentation'])
    .includes(key as string);
}

export function advancedFlagApplies(
  type: CmmnNodeType, key: keyof CmmnNodeProps,
): boolean {
  // autoComplete (manual completion) is a main-panel field now.
  if (key === 'autoComplete') return false;
  if (key === 'blocking') {
    return ['humanTask', 'task', 'serviceTask', 'scriptTask', 'httpTask',
      'processTask', 'caseTask', 'decisionTask', 'auditTask']
      .includes(type);
  }
  // required / manualActivation: plan items, not fragments/case file.
  return type !== 'planFragment' && type !== 'caseFileItem';
}

export function LifecycleView({ graph, onChange, onOpenDiagram, stageStatus, identity, onOpenForm, selectedId: externalSelectedId, onSelect }: {
  graph: CmmnGraph;
  stageStatus?: Record<string, string>;
  identity?: Identity;
  onChange: (graph: CmmnGraph) => void;
  onOpenDiagram: (nodeId?: string) => void;
  onOpenForm?: (formKey: string) => void;
  /** Selection shared with Diagram so mode switches keep context. */
  selectedId?: string | null;
  onSelect?: (id: string | null) => void;
}) {
  const locale = useLocale();
  // Locale trong deps: nhãn nhóm "Bước/Steps" sinh trong projection,
  // đổi VI/EN phải chiếu lại thay vì giữ nhãn cũ.
  const projection = useMemo(
    () => projectLifecycle(graph), [graph, locale]);
  const [selectedId, setSelectedIdState] = useState<string | null>(
    externalSelectedId ?? null);
  const setSelectedId = (id: string | null) => {
    setSelectedIdState(id);
    onSelect?.(id);
  };
  useEffect(() => {
    if (externalSelectedId
      && graph.nodes.some((n) => n.id === externalSelectedId)) {
      setSelectedIdState(externalSelectedId);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [externalSelectedId]);
  const [formSchema, setFormSchema] = useState<FormSchema | null>(null);
  const [formBusy, setFormBusy] = useState(false);
  const [emailFocus, setEmailFocus] = useState<'subject' | 'body'>('body');
  const [fieldDraft, setFieldDraft] = useState({
    variable: '', label: '', type: 'text' as ComponentType,
    required: false, readOnly: false,
  });
  const [stepSearch, setStepSearch] = useState('');
  // +Bước menu: mở phía đủ chỗ cho chiều cao menu thật (~560px),
  // không chỉ xét nửa viewport — nút ở 40% màn hình mà menu cao hơn
  // phần còn lại vẫn tràn đáy. Menu tự cuộn trong max-height kèm
  // scrollbar nhìn thấy khi cả hai phía đều chật.
  const [addPlacement, setAddPlacement] =
    useState<'bottomLeft' | 'topLeft'>('bottomLeft');
  const [addMenuMaxHeight, setAddMenuMaxHeight] = useState(520);
  const chooseAddPlacement = (el: HTMLElement) => {
    // Neo menu vào phía còn đủ chỗ thật và giới hạn chiều cao theo
    // khoảng trống đó: menu mở lên trên mà cao hơn khoảng trên nút
    // sẽ che header và cắt nhóm đầu khỏi viewport. Thiếu chỗ thì
    // menu tự cuộn (scrollbar nhìn thấy), nhóm đầu vẫn thấy trước.
    const rect = el.getBoundingClientRect();
    const spaceBelow = window.innerHeight - rect.bottom - 12;
    const spaceAbove = rect.top - 12;
    const below = spaceBelow >= 170 || spaceBelow >= spaceAbove;
    setAddPlacement(below ? 'bottomLeft' : 'topLeft');
    // Two-column menu is ~400px tall; cap there so it stays next to
    // the button instead of reaching the toolbar when opening up.
    setAddMenuMaxHeight(Math.max(220,
      Math.min(430, below ? spaceBelow : spaceAbove)));
  };
  const totalSteps = useMemo(
    () => [...projection.primary, ...projection.alternate]
      .reduce((sum, stage) => sum + stage.steps.length, 0)
      + projection.orphans.length,
    [projection]);
  const searchQuery = stepSearch.trim().toLowerCase()
    .normalize('NFD').replace(/[\u0300-\u036f]/g, '');
  const matchesSearch = (label: string) => !searchQuery
    || label.toLowerCase().normalize('NFD')
      .replace(/[\u0300-\u036f]/g, '').includes(searchQuery);
  const matchedSteps = useMemo(
    () => [...projection.primary, ...projection.alternate]
      .flatMap((stage) => stage.steps).concat(projection.orphans)
      .filter((step) => matchesSearch(step.node.label)).length,
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [projection, searchQuery]);
  // Search: hide stage columns with no matching step (and no label
  // match) so the match is in the viewport instead of off-screen
  // behind empty columns.
  const stageMatches = (stage: LifecycleStage) => !searchQuery
    || matchesSearch(stage.node.label)
    || stage.steps.some((step) => matchesSearch(step.node.label));
  const visiblePrimary = projection.primary.filter(stageMatches);
  const visibleAlternate = projection.alternate.filter(stageMatches);
  const visibleProcesses = (stage: LifecycleStage) => stage.processes
    .map((process) => ({
      ...process,
      steps: process.steps.filter((step) => matchesSearch(step.node.label)),
    }))
    .filter((process) => !searchQuery || process.steps.length > 0);
  // Panel không trống khi vào editor: chọn stage/step đầu tiên.
  useEffect(() => {
    if (selectedId && graph.nodes.some((n) => n.id === selectedId)) return;
    const first = projection.primary[0]?.node.id
      ?? projection.orphans[0]?.node.id
      ?? projection.alternate[0]?.node.id ?? null;
    if (first) setSelectedId(first);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [graph.nodes.length]);
  const boardRef = useRef<HTMLDivElement>(null);
  // Many stages overflow the board horizontally: the selected stage
  // (e.g. just added) must scroll into view instead of sitting
  // off-screen while the panel already shows it.
  useEffect(() => {
    const board = boardRef.current;
    if (!board || !selectedId) return;
    const el = board.querySelector<HTMLElement>(
      `.lifecycle-chevron[data-node-id="${selectedId}"]`);
    if (!el) return;
    const boardRect = board.getBoundingClientRect();
    const elRect = el.getBoundingClientRect();
    if (elRect.right > boardRect.right - 148) {
      board.scrollLeft += elRect.right - (boardRect.right - 148) + 16;
    } else if (elRect.left < boardRect.left) {
      board.scrollLeft -= boardRect.left - elRect.left + 16;
    }
  }, [selectedId, graph.nodes.length]);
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
    <div key={step.node.id} data-node-id={step.node.id}
      className={`lifecycle-step${selectedId === step.node.id ? ' selected' : ''}`}
      role="button" tabIndex={0} draggable
      aria-label={`${tr('common.step')} ${step.node.label}`}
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
        <span className="lifecycle-step-name" title={step.node.label}>
          {step.node.label}</span>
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
            {tr('common.form')}</span>
        )}
        {step.node.props.slaKey && (
          <span className="lifecycle-chip sla"><ClockCircleOutlined aria-hidden />
            SLA</span>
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
          <Btn variant="ghost" size="sm" className="lifecycle-chip advanced"
            title={tr('common.advanced')}
            onClick={(e) => { e.stopPropagation(); onOpenDiagram(step.node.id); }}>
            {tr('common.advanced')}
          </Btn>
        )}
      </div>
    </div>
  );

  const addMenu = (stage: LifecycleStage) => (
    <Dropdown trigger={['click']} placement={addPlacement} destroyOnHidden
      autoAdjustOverflow={{ adjustX: 1, adjustY: 0 }}
      styles={{ root: {
        '--lifecycle-add-menu-max': `${addMenuMaxHeight}px`,
      } as React.CSSProperties }}
      getPopupContainer={() => document.body}
      classNames={{ root: 'lifecycle-add-menu' }} menu={{ items: [
      { type: 'group', label: tr('work.people'), children: [
        { key: 'humanForm', icon: <UserOutlined aria-hidden />,
          label: tr('cmmn.humanTaskForm') },
        { key: 'approval', icon: <ApprovalIcon aria-hidden />,
          label: tr('common.approval') },
      ] },
      { type: 'group', label: tr('cmmn.auto'), children: [
        { key: 'service', icon: <RobotOutlined aria-hidden />,
          label: tr('common.serviceTask') },
        { key: 'decision', icon: <SwapOutlined aria-hidden />,
          label: tr('cmmn.decisionTask') },
        { key: 'email', icon: <MailOutlined aria-hidden />,
          label: tr('cmmn.sendEmail') },
        { key: 'generateDocument', icon: <FileTextOutlined aria-hidden />,
          label: tr('cmmn.generateDocument') },
        { key: 'searchDuplicate', icon: <SearchOutlined aria-hidden />,
          label: tr('cmmn.searchDuplicate') },
        { key: 'updateVariables', icon: <EditOutlined aria-hidden />,
          label: tr('cmmn.updateVariables') },
        { key: 'process', icon: <ApartmentOutlined aria-hidden />,
          label: tr('cmmn.processTask') },
        { key: 'case', icon: <ProfileOutlined aria-hidden />,
          label: tr('cmmn.caseTask') },
        { key: 'wait', icon: <ClockCircleOutlined aria-hidden />,
          label: tr('cmmn.waitTimer') },
      ] },
      { type: 'group', label: tr('cmmn.milestone'), children: [
        { key: 'milestone', icon: <FlagOutlined aria-hidden />,
          label: tr('cmmn.milestone') },
        { key: 'userEvent', icon: <ThunderboltOutlined aria-hidden />,
          label: tr('cmmn.userEvent') },
        { key: 'discretionary', icon: <ProfileOutlined aria-hidden />,
          label: tr('common.discretionary') },
      ] },
      { type: 'divider' },
      { key: 'planFragment', icon: <ClusterOutlined aria-hidden />,
        label: tr('cmmn.planFragment') },
      // Sentry is an edge, not a step: clear path to Diagram where
      // it is drawn (also addable from the panel's Sentry section).
      { key: 'sentryDiagram', icon: <SwapOutlined aria-hidden />,
        label: tr('cmmn.connectSentry') },
    ], onClick: ({ key }) => {
      if (key === 'sentryDiagram') {
        onOpenDiagram(stage.node.id);
        return;
      }
      const added = key === 'planFragment'
        ? addLifecycleProcess(graph, stage.node.id)
        : addLifecyclePreset(graph, stage.node.id, key as LifecyclePreset);
      onChange(added.graph); setSelectedId(added.id); setFormSchema(null);
    } }}>
      <Btn variant="ghost" size="sm" className="lifecycle-add"
        aria-label={tr('cmmn.addTo', [stage.node.label])}
        onMouseDown={(e) => chooseAddPlacement(e.currentTarget)}
        onFocus={(e) => chooseAddPlacement(e.currentTarget)}>
        <PlusOutlined aria-hidden /> {tr('formBuilder.step')}
      </Btn>
    </Dropdown>
  );

  const stageColumn = (stage: LifecycleStage) => (
    <div key={stage.node.id}
      className={`lifecycle-col${selectedId === stage.node.id
        || stageStatus?.[stage.node.id] === 'active' ? ' current' : ''}`}
      onDragOver={(e) => e.preventDefault()}
      onDrop={dropStep(stage.node.id)}>
      {visibleProcesses(stage).map((process) => (
        <div key={process.id} className="lifecycle-group"
          style={{ marginLeft: (process.depth ?? 0) * 14 }}>
          <Btn variant="ghost" size="sm" className="lifecycle-group-label"
            title={process.label}
            aria-label={`${process.nestedStage
              ? tr('cmmn.nestedStage') : tr('cmmn.planFragment')} ${process.label}`}
            onClick={() => process.fragment && setSelectedId(process.id)}>
            <span className="lifecycle-group-name">{process.label}</span>
            {(process.nestedStage || (process.depth ?? 0) >= 2) && (
              <span className="lifecycle-chip advanced">
                {tr('common.advanced')}</span>
            )}
          </Btn>
          {[...process.steps]
            .sort((a, b) => (a.node.props.lifecycleOrder ?? 0)
              - (b.node.props.lifecycleOrder ?? 0))
            .map((step) => stepCard(stage, step))}
        </div>
      ))}
      <div className="lifecycle-stage-actions">
        {addMenu(stage)}
      </div>
    </div>
  );

  const patch = (value: Partial<CmmnNodeProps>) => {
    if (selected) onChange(patchLifecycleNode(graph, selected.id, value));
  };
  // Hint (?) only on hard fields; a ? on every label is noise.
  const textField = (
    label: string, hint: string, value: string | undefined,
    onValue: (v: string) => void, placeholder = '', withHint = false,
  ) => (
    <div className="field">
      <label>{label}{withHint ? <> <Hint text={hint} /></> : null}</label>
      <TextField size="sm" value={value ?? ''} placeholder={placeholder} aria-label={label}
        onChange={(e) => onValue(e.target.value)}  />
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
      toastSuccess(tr('cmmn.savedOk'));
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
    <div className={`lifecycle-layout${graph.nodes.length === 0 ? ' lifecycle-layout-empty' : ''}`}>
      <div className="lifecycle-board" data-region="cmmn.lifecycle" ref={boardRef}
        aria-label={tr('cmmn.lifecycle')}>
       {totalSteps > 0 && (
       <div className="lifecycle-board-tools">
        {(totalSteps > 8 || searchQuery) && (
        <span className="bpmn-search">
          <SearchOutlined aria-hidden />
          <TextField size="sm" value={stepSearch} aria-label={tr('cmmn.searchSteps')}
            placeholder={tr('cmmn.searchSteps')}
            onChange={(e) => setStepSearch(e.target.value)}  />
          {stepSearch && (
            <Btn variant="ghost" size="sm" className="lifecycle-search-clear"
              aria-label={tr('work.clearSearch')} title={tr('work.clearSearch')}
              onClick={() => setStepSearch('')}>
              <CloseOutlined aria-hidden />
            </Btn>
          )}
        </span>
        )}
        <span className="muted" aria-live="polite">
          {searchQuery
            ? `${matchedSteps}/${totalSteps} ${tr('cmmn.steps').toLowerCase()}`
            : totalSteps === 1 ? tr('cmmn.stepTotalOne')
              : tr('cmmn.stepTotal', [totalSteps])}
        </span>
       </div>
       )}
       {projection.primary.length === 0 && projection.alternate.length === 0
        && projection.orphans.length === 0 ? (
        <div className="lifecycle-empty-state">
          <p className="muted">{tr('cmmn.noStageYet')}</p>
          <Btn variant="primary" size="sm" className="builder-mini"
            onClick={() => {
              const added = addLifecycleStage(graph);
              onChange(added.graph); setSelectedId(added.id);
            }}>
            <PlusOutlined aria-hidden /> {tr('cmmn.addFirstStage')}
          </Btn>
        </div>
       ) : searchQuery && matchedSteps === 0 ? (
        <div className="lifecycle-empty-state" role="status">
          <p className="muted">
            {tr('work.noResultsFor', [stepSearch.trim()])}</p>
          <Btn variant="primary" size="sm" className="builder-mini"
            onClick={() => setStepSearch('')}>
            {tr('work.clearSearch')}
          </Btn>
        </div>
       ) : (
       <div className="lifecycle-board-inner"
         style={{
           minWidth: searchQuery ? undefined
             : projection.primary.length <= 1 ? 0
             : lifecycleBoardMinWidth(projection.primary.length),
           width: '100%',
           maxWidth: '100%',
         }}>
        {/* UI-CMMN-01: một stage = một khối DOM chevron + cột của
            chính nó (desktop lưới cột như cũ, mobile chevron kề ngay
            trên cột, +Stage cuối danh sách) — không còn hai hàng
            DOM riêng tách chevron khỏi cột ở mobile. */}
        <div className="lifecycle-stages" role="list"
          aria-label={tr('cmmn.stage')}
          style={{ gridTemplateColumns: lifecycleStageColumns(visiblePrimary.length) }}>
          {visiblePrimary.map((stage) => {
            const index = projection.primary.indexOf(stage);
            return (
            <div key={stage.node.id} className="lifecycle-stage"
              role="listitem">
              <Btn variant="ghost" size="sm" key={stage.node.id} draggable data-node-id={stage.node.id}
                className={`lifecycle-chevron${stage === visiblePrimary[0] ? ' first' : ''}${selectedId === stage.node.id ? ' selected' : ''}${stageStatus?.[stage.node.id] === 'completed' ? ' done' : ''}${stageStatus?.[stage.node.id] === 'active' ? ' now' : ''}`}
                title={stage.node.label}
                aria-label={`${tr('cmmn.stage')} ${stage.node.label}`}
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
                <span className="lifecycle-chevron-label">{stage.node.label}</span>
              </Btn>

              {stageColumn(stage)}
            </div>
            );
          })}
          <div className="lifecycle-stage lifecycle-stage-add">
            <Btn variant="ghost" size="sm" className="lifecycle-add-stage"
              aria-label={tr('cmmn.addStage')}
              onClick={() => {
                const added = addLifecycleStage(graph);
                onChange(added.graph); setSelectedId(added.id);
              }}>
              <PlusOutlined aria-hidden /> {tr('cmmn.stage')}
            </Btn>
          </div>
        </div>
        {projection.orphans.some((step) => matchesSearch(step.node.label)) && (
          <div className="lifecycle-orphans">
            <div className="lifecycle-process" title={tr('cmmn.stepIsNotInAnyStageDrag')}>{tr('cmmn.stepOutsideStage')} <Hint text={tr('cmmn.stepIsNotInAnyStageDrag3abe')} /></div>
            <div className="lifecycle-orphan-row">
              {projection.orphans
                .filter((step) => matchesSearch(step.node.label))
                .map((step) => stepCard(
                { node: step.node, alternate: false, steps: [], processes: [] }, step))}
            </div>
          </div>
        )}
        {projection.alternate.length === 0 ? (
          <div className="lifecycle-alt-empty">
            <Btn variant="secondary" size="sm" className="builder-mini"
              onClick={() => {
                const added = addLifecycleStage(graph, true);
                onChange(added.graph); setSelectedId(added.id);
              }}>
              <PlusOutlined aria-hidden /> {tr('cmmn.addAlternateStage')}
            </Btn>
          </div>
        ) : (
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
          <div className="lifecycle-alt-row">
            {visibleAlternate.map((stage) => (
              <div key={stage.node.id} className="lifecycle-alt-box"
                onDragOver={(e) => e.preventDefault()}
                onDrop={dropStep(stage.node.id)}>
                <Btn variant="ghost" size="sm" className="lifecycle-alt-title"
                  title={stage.node.label}
                  aria-label={`${tr('cmmn.alternateStage')} ${stage.node.label}`}
                  onClick={() => setSelectedId(stage.node.id)}>
                  <SwapOutlined aria-hidden />
                  <span className="lifecycle-chevron-label">{stage.node.label}</span>
                  <span className="muted"> · {stage.steps.length === 1 ? tr('cmmn.stepTotalOne')
                    : tr('cmmn.stepTotal', [stage.steps.length])}</span>
                </Btn>
                <div className="lifecycle-alt-flow">
                  <span className="lifecycle-chip" title={tr('cmmn.conditionToBranchIntoTheAlternateStage')}>
                    <CanonicalIcon action="chevronDown" context="inline" />{' '}
                    {stage.node.props.lifecycleEntryCondition || tr('cmmn.fieldEntryCriterion')}
                  </span>
                  <CanonicalIcon action="arrowRight" context="inline" />
                  <span className="lifecycle-chip" title={tr('cmmn.backToPrimaryStage')}>
                    <CanonicalIcon action="return" context="inline" />{' '}
                    {graph.nodes.find((n) => n.id
                      === stage.node.props.lifecycleReturnStageId)?.label
                      || tr('cmmn.returnStage')}
                  </span>
                </div>
                {visibleProcesses(stage).map((process) => (
                  <div key={process.id} className="lifecycle-group"
                    style={{ marginLeft: (process.depth ?? 0) * 14 }}>
                    <Btn variant="ghost" size="sm" className="lifecycle-group-label"
                      title={process.label}
                      aria-label={`${process.nestedStage
                        ? tr('cmmn.nestedStage')
                        : tr('cmmn.planFragment')} ${process.label}`}
                      onClick={() => process.fragment && setSelectedId(process.id)}>
                      <span className="lifecycle-group-name">{process.label}</span>
                      {(process.nestedStage || (process.depth ?? 0) >= 2) && (
                        <span className="lifecycle-chip advanced">
                          {tr('common.advanced')}</span>
                      )}
                    </Btn>
                    {process.steps.map((step) => stepCard(stage, step))}
                  </div>
                ))}
                <div className="lifecycle-stage-actions">{addMenu(stage)}</div>
              </div>
            ))}
          </div>
        </div>
        )}
       </div>
       )}
      </div>

      {graph.nodes.length > 0 && (
      <aside className="bpmn-properties lifecycle-panel" aria-label={tr('cmmn.lifecycleProperties')}>
        {selected && (
          <>
            <div className="bpmn-properties-title lifecycle-panel-title">
              <span>{selected.type === 'stage' ? tr('cmmn.stage')
                : selected.type === 'planFragment' ? tr('cmmn.planFragment')
                : selected.type === 'userEventListener' ? tr('cmmn.userEvent')
                : selected.type === 'humanTask' ? tr('common.humanTask')
                  : tr('common.step')}</span>
              <Popconfirm title={tr('cmmn.deleteNodeConfirm', [selected.label])}
                placement="leftTop"
                classNames={{ root: 'lifecycle-delete-confirm' }}
                okText={tr('common.delete')} cancelText={tr('common.cancel')}
                okButtonProps={{ danger: true }}
                onConfirm={() => {
                  onChange(deleteLifecycleNode(graph, selected.id));
                  setSelectedId(null);
                  toastSuccess(tr('cmmn.deletedNode', [selected.label]));
                }}>
                <span>
                  <IconBtn label={tr('common.delete0514', [selected.label])}
                    danger onClick={() => undefined}>
                    <DeleteOutlined /></IconBtn>
                </span>
              </Popconfirm>
            </div>
            {textField(tr('common.name60f6'), tr('cmmn.displayNameOnTheChevronCardAnd'),
              selected.label,
              (v) => onChange(renameLifecycleNode(graph, selected.id, v)))}
            {selected.type === 'stage' && (
              <div className="field lifecycle-check">
                <label>
                  <CheckboxField label="" aria-label={tr('cmmn.alternateStage')}
                    checked={selected.props.lifecycleKind === 'alternate'}
                    onChange={(e) => patch({
                      lifecycleKind: e.target.checked ? 'alternate' : 'primary',
                    })}  /> {tr('cmmn.alternateStage')}
                </label>
              </div>
            )}
            {selected.type === 'stage' && (
              <div className="field">
                <label>{tr('cmmn.stageTransition')} <Hint text={tr('cmmn.autoPreviousStageCompleteUserWaitFor')} /></label>
                <SelectField size="sm" aria-label={tr('cmmn.stageTransition')}
                  value={selected.props.lifecycleTransition ?? 'auto'}
                  onChange={(e) => patch({
                    lifecycleTransition: e.target.value as 'auto' | 'user' | 'resolve',
                  })}>
                  <option value="auto">{tr('cmmn.auto')}</option>
                  <option value="user">{tr('cmmn.userEvent')}</option>
                  <option value="resolve">{tr('cmmn.resolveCase')}</option>
                </SelectField>
              </div>
            )}
            {(selected.type === 'stage'
              || selected.type === 'planFragment') && (<>
              {textField(tr('cmmn.fieldCompletion'),
                tr('cmmn.completionConditionEGApproved'),
                selected.props.completionCondition,
                (v) => patch({ completionCondition: v || undefined }),
                '${approved}', true)}
              <div className="field lifecycle-check">
                <label>
                  <CheckboxField label=""
                    aria-label={tr('cmmn.manualCompletion')}
                    checked={Boolean(selected.props.autoComplete)}
                    onChange={(e) => patch({
                      autoComplete: e.target.checked,
                    })}  />
                  {' '}{tr('cmmn.manualCompletion')}{' '}
                  <Hint text={tr(
                    'cmmn.stageAutoCompletesWhenRequiredItemsAre')} />
                </label>
              </div>
            </>)}
            {selected.type === 'stage' && (() => {
              const stage = [...projection.primary, ...projection.alternate]
                .find((item) => item.node.id === selected.id);
              if (!stage || stage.steps.length === 0) return null;
              // Clickable step list: the panel must not sit half
              // empty for a stage, and jumping to a step from here
              // saves scrolling the board column.
              return (
                <details className="field lifecycle-panel-steps-wrap">
                  <summary>{tr('cmmn.stageSteps')}: {stage.steps.length}</summary>
                  <div className="lifecycle-panel-steps">
                    {stage.steps.map((step) => (
                      <Btn variant="ghost" size="sm" key={step.node.id}
                        className="lifecycle-panel-step"
                        onClick={() => setSelectedId(step.node.id)}>
                        {STEP_ICON[step.node.type]}
                        <span className="lifecycle-group-name">
                          {step.node.label}</span>
                      </Btn>
                    ))}
                  </div>
                </details>
              );
            })()}
            {selected.type === 'stage'
              && selected.props.lifecycleKind === 'alternate' && (
              <>
                {textField(tr('cmmn.fieldEntryCriterion'),
                  tr('cmmn.stageEntryCriterionSentryBranching'),
                  selected.props.lifecycleEntryCondition,
                  (v) => patch({ lifecycleEntryCondition: v || undefined }),
                  '${missingDocuments}')}
                <div className="field">
                  <label>{tr('cmmn.returnStage')} <Hint text={tr('cmmn.primaryStageToReturnToAfterThe')} /></label>
                  <SelectField size="sm" aria-label={tr('cmmn.returnStage')}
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
                  </SelectField>
                </div>
                {textField(tr('cmmn.fieldReturnCondition'),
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
                      textField(tr('cmmn.fieldRoutingDecision'),
                        'DMN decision key; assignee = ${routingAssignee}.',
                        selected.props.routingDecisionKey,
                        (v) => patch({ routingDecisionKey: v || undefined }),
                        'routingDecision', true))}
                  </>
                ) : ['task','serviceTask','processTask','caseTask','decisionTask','auditTask'].includes(selected.type) ? (
                  <>
                    {textField(tr('cmmn.fieldAssignee'), tr('cmmn.planItemAssignee'),
                      selected.props.assignee,
                      (v) => patch({ assignee: v || undefined }), 'vd olivia')}
                    {textField(tr('cmmn.fieldCandidateGroups'),
                      tr('cmmn.flowableCandidateGroupsCommaSeparated'),
                      selected.props.candidates,
                      (v) => patch({ candidates: v || undefined }))}
                  </>
                ) : null}
                {selected.type === 'humanTask' && (
                <div className="field">
                  <label>{tr('cmmn.fieldCaseRoles')} <Hint text={tr('cmmn.caseRolesHint')} /></label>
                  {parseCaseRoles(graph.caseProps?.caseRoles).length > 0 && (
                    <div className="lifecycle-chips">
                      {parseCaseRoles(graph.caseProps?.caseRoles)
                        .map((role) => (
                          <span key={role.name} className="lifecycle-chip"
                            title={role.groups.join(', ')}>
                            {role.name}
                            {role.groups.length > 0
                              ? `: ${role.groups.join(', ')}` : ''}
                          </span>
                        ))}
                    </div>
                  )}
                  <CaseRolesEditor value={graph.caseProps?.caseRoles}
                    onChange={(caseRoles) => onChange({
                      ...graph,
                      caseProps: { ...graph.caseProps, caseRoles },
                    })} />
                </div>)}
                {(selected.type === 'humanTask'
                  || selected.type === 'userEventListener') && (
                <>
                <div className="field">
                  <label>{selected.type === 'humanTask'
                    ? tr('cmmn.fieldForm') : tr('cmmn.startForm')}{' '}
                    <Hint text={tr('cmmn.formKeyAttachedToTheStep')} /></label>
                  <FormDefinitionPicker identity={identity}
                    ariaLabel={selected.type === 'humanTask'
                      ? tr('cmmn.fieldForm') : tr('cmmn.startForm')}
                    value={selected.props.formKey}
                    onChange={(formKey) => patch({ formKey })} />
                </div>
                {selected.type === 'humanTask' && (
                <div className="field">
                  <label>SLA <Hint text={tr('cmmn.sLAAttachedToTheStepSlaReference')} /></label>
                  <SlaDefinitionPicker identity={identity}
                    value={selected.props.slaKey}
                    onChange={(slaKey) => patch({ slaKey })} />
                </div>)}
                </>)}
                {selected.type === 'humanTask'
                  && selected.props.lifecyclePreset !== 'approval' && (
                <div className="field lifecycle-check">
                  <label>
                    <CheckboxField label="" aria-label={tr('cmmn.approvalLink')}
                      checked={Boolean(selected.props.approvalLinkEnabled)}
                      onChange={(e) => patch({
                        approvalLinkEnabled: e.target.checked,
                      })}  />
                    {' '}{tr('cmmn.approvalLink')} <Hint text={tr('cmmn.approveViaEmailMobileLink')} />
                  </label>
                </div>)}
                {selected.props.lifecyclePreset === 'approval' && (
                  <>
                    <div className="field">
                      <label>{tr('cmmn.onApprove')} <Hint text={tr('cmmn.hintEntryApprove')} /></label>
                      <SelectField size="sm" aria-label={tr('cmmn.onApprove')}
                        value={selected.props.approvalApproveStageId ?? ''}
                        onChange={(e) => patch({ approvalApproveStageId: e.target.value || undefined })}>
                        <option value="">—</option>
                        {graph.nodes.filter((n) => n.type === 'stage').map((n) => (
                          <option key={n.id} value={n.id}>{n.label}</option>
                        ))}
                      </SelectField>
                    </div>
                    <div className="field">
                      <label>{tr('cmmn.onReject')} <Hint text={tr('cmmn.hintEntryReject')} /></label>
                      <SelectField size="sm" aria-label={tr('cmmn.onReject')}
                        value={selected.props.approvalRejectStageId ?? ''}
                        onChange={(e) => patch({ approvalRejectStageId: e.target.value || undefined })}>
                        <option value="">—</option>
                        {graph.nodes.filter((n) => n.type === 'stage').map((n) => (
                          <option key={n.id} value={n.id}>{n.label}</option>
                        ))}
                      </SelectField>
                    </div>
                    <div className="field lifecycle-check">
                      <label>
                        <CheckboxField label="" aria-label={tr('cmmn.approvalLink')}
                          checked={Boolean(selected.props.approvalLinkEnabled)}
                          onChange={(e) => patch({
                            approvalLinkEnabled: e.target.checked,
                          })}  />
                        {' '}{tr('cmmn.approvalLink')} <Hint text={tr('cmmn.approveViaEmailMobileLink')} />
                      </label>
                    </div>
                  </>
                )}
                {(selected.props.automationKind === 'email'
                  || selected.props.lifecyclePreset === 'email') && (
                  <>
                    {textField(tr('cmmn.fieldTo'), tr('cmmn.emailRecipient'), selected.props.emailTo,
                      (v) => patch({ emailTo: v || undefined }))}
                    <div className="field">
                      <label>{tr('common.subject')} <Hint text={tr('cmmn.emailSubject')} /></label>
                      <TextField size="sm" value={selected.props.emailSubject ?? ''}
                        aria-label={tr('common.subject')}
                        onFocus={() => setEmailFocus('subject')}
                        onChange={(e) => patch({
                          emailSubject: e.target.value || undefined,
                        })}  />
                    </div>
                    <div className="field">
                      <label>{tr('common.body')} <Hint text={tr('cmmn.emailContentUseVariable')} /></label>
                      <TextAreaField rows={3} value={selected.props.emailBody ?? ''}
                        aria-label={tr('common.body')}
                        onFocus={() => setEmailFocus('body')}
                        onChange={(e) => patch({
                          emailBody: e.target.value || undefined,
                        })}  />
                    </div>
                    <Dropdown trigger={['click']} destroyOnHidden menu={{
                      items: emailVariables(graph).map((name) => ({
                        key: name, label: `\${${name}}`,
                      })),
                      onClick: ({ key }) => patch(emailFocus === 'subject'
                        ? { emailSubject: insertEmailVariable(
                          selected.props.emailSubject, key) }
                        : { emailBody: insertEmailVariable(
                          selected.props.emailBody, key) }),
                    }}>
                      <Btn variant="secondary" size="sm"
                        aria-label={tr('cmmn.insertVariable')}>
                        {tr('cmmn.insertVariable')}
                      </Btn>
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
                      <SelectField size="sm" aria-label={tr('cmmn.automationKind')}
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
                      </SelectField>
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
                      && textField(tr('cmmn.fieldDuplicateKeys'),
                        tr('cmmn.duplicateCheckKeyFieldsCommaSeparated'),
                        selected.props.duplicateKeyFields,
                        (v) => patch({ duplicateKeyFields: v || undefined }),
                        'customerId, loanId', true)}
                    {selected.props.automationKind === 'updateVariables'
                      && textField(tr('cmmn.fieldUpdateVariables'),
                        tr('cmmn.nameValueABValueCanBe'),
                        selected.props.updateVariables,
                        (v) => patch({ updateVariables: v || undefined }),
                        'status=updated', true)}
                  </>
                )}
                {selected.type === 'caseTask' && (
                  <>
                    {textField(tr('cmmn.fieldCaseKey'), tr('cmmn.cMMNCaseKeyOfTheChildCase'),
                      selected.props.caseKey,
                      (v) => patch({ caseKey: v || undefined }), 'loanCase')}
                    <div className="field lifecycle-check">
                      <label>
                        <CheckboxField label="" aria-label={tr('cmmn.waitForChildCase')}
                          checked={selected.props.waitForChild
                            ?? selected.props.blocking !== false}
                          onChange={(e) => patch({
                            waitForChild: e.target.checked,
                          })}  />
                        {' '}{tr('cmmn.waitForChildCase')} <Hint text={tr('cmmn.blockingWaitForTheChildCaseTo')} />
                      </label>
                    </div>
                    {textField(tr('cmmn.fieldMappingIn'), tr('cmmn.sourceTargetABParentVariablesInto'),
                      selected.props.mappingIn,
                      (v) => patch({ mappingIn: v || undefined }))}
                    {textField(tr('cmmn.fieldMappingOut'), tr('cmmn.sourceTargetABChildCaseVariables'),
                      selected.props.mappingOut,
                      (v) => patch({ mappingOut: v || undefined }))}
                  </>
                )}
                {selected.type === 'humanTask' && identity && (
                  <div className="field">
                    <Btn variant="secondary" size="sm" disabled={formBusy}
                      aria-label={tr('cmmn.configureForm')}
                      onClick={() => void loadStepForm()}>
                      <FormOutlined aria-hidden /> {tr('cmmn.configureForm')}
                    </Btn>
                    {formSchema && (
                      <div className="lifecycle-form-config">
                        <div className="lifecycle-chips">
                          {formSchema.components.filter((c) => c.variable).map((c) => (
                            <span key={c.id} className="lifecycle-chip">
                              {resolveLabel(c.label, 'vi')} · {c.type}
                              {c.required ? ' *' : ''}
                              <Btn variant="ghost" size="sm" aria-label={tr('cmmn.deleteField', [c.variable])}
                                onClick={() => {
                                  const next = { ...formSchema, components: formSchema.components.filter((x) => x.id !== c.id) };
                                  setFormSchema(next); void deployStepForm(next);
                                }}>
                                  <CanonicalIcon action="close" />
                                </Btn>
                            </span>
                          ))}
                        </div>
                        <TextField size="sm" aria-label={tr('cmmn.fieldVariable')} placeholder="variable"
                          value={fieldDraft.variable}
                          onChange={(e) => setFieldDraft({ ...fieldDraft, variable: e.target.value })}  />
                        <TextField size="sm" aria-label={tr('cmmn.fieldLabel')} placeholder={tr('common.label')}
                          value={fieldDraft.label}
                          onChange={(e) => setFieldDraft({ ...fieldDraft, label: e.target.value })}  />
                        <SelectField size="sm" aria-label={tr('cmmn.fieldType')} value={fieldDraft.type}
                          onChange={(e) => setFieldDraft({ ...fieldDraft, type: e.target.value as ComponentType })}>
                          {(['text', 'number', 'date', 'select', 'checkbox', 'textarea', 'file'] as ComponentType[])
                            .map((type) => <option key={type} value={type}>{type}</option>)}
                        </SelectField>
                        <CheckboxField label={tr('common.required')} aria-label={tr('cmmn.fieldRequired')}
                          checked={fieldDraft.required}
                          onChange={(e) => setFieldDraft({ ...fieldDraft, required: e.target.checked })} />
                        <CheckboxField label={tr('cmmn.readOnly')} aria-label={tr('cmmn.fieldReadOnly')}
                          checked={fieldDraft.readOnly}
                          onChange={(e) => setFieldDraft({ ...fieldDraft, readOnly: e.target.checked })} />
                        <div className="row">
                          <Btn variant="secondary" size="sm" disabled={formBusy}
                            aria-label={tr('cmmn.addField')} onClick={addFormField}>
                            {tr('common.field')}
                          </Btn>
                          <Btn variant="secondary" size="sm" disabled={formBusy}
                            aria-label={tr('cmmn.saveForm')} onClick={() => void deployStepForm(formSchema)}>
                            {tr('cmmn.saveForm')}
                          </Btn>
                          {onOpenForm && (
                            <Btn variant="secondary" size="sm"
                              aria-label={tr('cmmn.openFormBuilder')}
                              onClick={() => onOpenForm(formSchema.key)}>
                              {tr('cmmn.formBuilder')}
                            </Btn>
                          )}
                        </div>
                      </div>
                    )}
                  </div>
                )}
                {textField(tr('cmmn.fieldEntryCriterion'),
                  tr('cmmn.sentryIfPartForThePlanItemTo'),
                  selected.props.lifecycleCondition,
                  (v) => patch({ lifecycleCondition: v || undefined }),
                  '${approved}', true)}
                {['humanTask','task','serviceTask','processTask','caseTask','decisionTask','auditTask'].includes(selected.type) && (
                <div className="field">
                  <label>{tr('cmmn.planFragment')} <Hint text={tr('cmmn.hintPlanFragment')} /></label>
                  <SelectField size="sm" aria-label={tr('cmmn.planFragment')}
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
                    <option value="">{tr('cmmn.noPlanFragment')}</option>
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
                  </SelectField>
                </div>)}
                <div className="field lifecycle-check">
                  <label>
                    <CheckboxField label="" aria-label={tr('common.discretionary')}
                      checked={Boolean(selected.props.discretionary)}
                      onChange={(e) => patch({ discretionary: e.target.checked })}  />
                    {' '}{tr('common.discretionary')} <Hint text={tr('cmmn.discretionaryItemInTheStagePlanningTable')} />
                  </label>
                </div>
                <div className="field lifecycle-check">
                  <label>
                    <CheckboxField label="" aria-label={tr('cmmn.repeatable')}
                      checked={Boolean(selected.props.repeatable)}
                      onChange={(e) => patch({ repeatable: e.target.checked })}  />
                    {' '}{tr('cmmn.repeatable')}
                  </label>
                </div>
                {selectedStep?.advanced && (
                  <p className="lifecycle-note">
                    <CheckCircleOutlined aria-hidden /> {tr('cmmn.advancedEditInDepthIn')}{' '}
                    <Btn variant="ghost" size="sm" className="lifecycle-link"
                      onClick={() => onOpenDiagram(selected.id)}>{tr('cmmn.diagram')}</Btn>.
                  </p>
                )}
              </>
            )}
            <details className="lifecycle-full-config">
              <summary>{tr('cmmn.advancedSettings')}</summary>
              {([
                [tr('cmmn.fieldService'), 'serviceKey'],
                [tr('cmmn.fieldOperation'), 'operationKey'], [tr('cmmn.fieldEvent'), 'eventKey'],
                [tr('cmmn.fieldData'), 'dataObjectKey'], [tr('cmmn.fieldProcess'), 'processKey'],
                [tr('cmmn.fieldCaseKey'), 'caseKey'], [tr('cmmn.fieldDecision'), 'decisionKey'],
                [tr('cmmn.fieldMappingIn'), 'mappingIn'], [tr('cmmn.fieldMappingOut'), 'mappingOut'],
                [tr('cmmn.fieldTimer'), 'timerDuration'], [tr('cmmn.fieldTimerCycle'), 'timerCycle'],
                [tr('cmmn.fieldSignal'), 'signalRef'], [tr('cmmn.fieldVariable'), 'variableName'],
                [tr('cmmn.fieldChannel'), 'channelKey'], [tr('cmmn.fieldCorrelation'), 'correlation'],
                [tr('cmmn.fieldDelegate'), 'delegateExpression'], [tr('cmmn.fieldClass'), 'className'],
                [tr('cmmn.fieldExpression'), 'expression'], [tr('cmmn.fieldScriptFormat'), 'scriptFormat'],
                [tr('common.script'), 'script'], [tr('cmmn.hTTPMethod'), 'httpMethod'],
                [tr('cmmn.fieldUrl'), 'httpUrl'], [tr('cmmn.fieldHeaders'), 'httpHeaders'],
                [tr('cmmn.fieldBody'), 'httpBody'],
                [tr('cmmn.fieldDefinitionType'), 'definitionType'],
                [tr('cmmn.multiplicity'), 'multiplicity'],
                [tr('cmmn.fieldApplicability'), 'applicabilityRule'],
                [tr('cmmn.fieldCompletionNeutral'), 'completionNeutralRule'],
                [tr('cmmn.fieldCompletion'), 'completionCondition'],
                [tr('cmmn.fieldSecurityPolicy'), 'securityPolicyKey'],
                [tr('cmmn.fieldSequence'), 'sequenceKey'],
                [tr('cmmn.fieldBusinessStatus'), 'businessStatus'],
                [tr('cmmn.fieldCaseViewPage'), 'caseViewPageKey'],
                [tr('cmmn.fieldCategory'), 'category'], [tr('cmmn.fieldDocumentation'), 'documentation'],
              ] as [string, keyof CmmnNodeProps][])
                .filter(([, key]) => advancedFieldApplies(selected.type, key))
                .map(([label, key]) => (
                <div key={key}>{textField(label, tr('cmmn.propertyOfTheCMMNNode', [key]),
                  selected.props[key] as string | undefined,
                  (v) => patch({ [key]: v || undefined } as Partial<CmmnNodeProps>))}</div>
              ))}
              {([
                [tr('common.required'), 'required'], [tr('cmmn.manualActivation'), 'manualActivation'],
                [tr('cmmn.autoComplete'), 'autoComplete'], [tr('cmmn.blocking'), 'blocking'],
              ] as [string, keyof CmmnNodeProps][])
                .filter(([, key]) => advancedFlagApplies(selected.type, key))
                .map(([label, key]) => (
                <div className="field lifecycle-check" key={key}>
                  <label>
                    <CheckboxField label="" aria-label={label}
                      checked={key === 'blocking'
                        ? selected.props.blocking !== false
                        : Boolean(selected.props[key])}
                      onChange={(e) => patch(
                        { [key]: e.target.checked } as Partial<CmmnNodeProps>)}  />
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
                      {edge.kind === 'entry' ? tr('cmmn.entry') : tr('cmmn.exit')}
                    </span>
                    <span className="muted">
                      {graph.nodes.find((n) => n.id === edge.source)?.label}
                      {' → '}
                      {graph.nodes.find((n) => n.id === edge.target)?.label}
                    </span>
                    <TextField size="sm" aria-label={tr('cmmn.fieldCondition')}
                      placeholder={tr('cmmn.condition')}
                      value={edge.condition ?? ''}
                      onChange={(e) => onChange(patchLifecycleSentry(
                        graph, edge.id, { condition: e.target.value || undefined }))}  />
                    <SelectField size="sm" aria-label={tr('cmmn.standardEvent')}
                      value={edge.standardEvent
                        ?? defaultStandardEvent(
                          graph.nodes.find((n) => n.id === edge.source)?.type
                            ?? 'humanTask')}
                      onChange={(e) => onChange(patchLifecycleSentry(
                        graph, edge.id, { standardEvent: e.target.value }))}>
                      {(() => {
                        const sourceType = graph.nodes
                          .find((n) => n.id === edge.source)?.type ?? 'humanTask';
                        const events = standardEventsFor(sourceType);
                        // Giá trị cũ không hợp lệ với nguồn vẫn hiện để
                        // người dùng thấy và sửa, không chọn mới được nữa
                        // ngoài danh sách này khi đổi đi.
                        return (edge.standardEvent
                          && !events.includes(edge.standardEvent)
                          ? [edge.standardEvent, ...events] : events)
                          .map((event) => (
                            <option key={event} value={event}>{event}</option>
                          ));
                      })()}
                    </SelectField>
                    <SelectField size="sm" aria-label={tr('cmmn.sentryKind')} value={edge.kind}
                      onChange={(e) => onChange(patchLifecycleSentry(
                        graph, edge.id,
                        { kind: e.target.value as 'entry' | 'exit' }))}>
                      <option value="entry">{tr('cmmn.entry')}</option>
                      <option value="exit">{tr('cmmn.exit')}</option>
                    </SelectField>
                    <IconBtn label={tr('cmmn.deleteSentry', [`${
                      graph.nodes.find((n) => n.id === edge.source)?.label
                        ?? ''} → ${
                      graph.nodes.find((n) => n.id === edge.target)?.label
                        ?? ''}`])} danger
                      onClick={() => onChange(deleteLifecycleSentry(graph, edge.id))}>
                      <DeleteOutlined /></IconBtn>
                  </div>
                ))}
                <div className="field">
                  <label>{tr('cmmn.addSentryFrom')}</label>
                  <SelectField size="sm" aria-label={tr('cmmn.addSentryFrom')} defaultValue=""
                    onChange={(e) => {
                      if (e.target.value) {
                        const duplicate = graph.edges.some((edge) =>
                          edge.kind === 'entry'
                          && edge.source === e.target.value
                          && edge.target === selected.id);
                        if (duplicate) {
                          toastError(tr('cmmn.duplicateSentry'));
                        } else {
                          onChange(addLifecycleSentry(
                            graph, e.target.value, selected.id));
                        }
                      }
                      e.target.value = '';
                    }}>
                    <option value="">{tr('cmmn.selectSource')}</option>
                    {graph.nodes.filter((n) => n.id !== selected.id).map((n) => (
                      <option key={n.id} value={n.id}>{n.label}</option>
                    ))}
                  </SelectField>
                </div>
              </div>
            </details>
          </>
        )}
      </aside>)}
    </div>
  );
}

export type { CmmnNode };
