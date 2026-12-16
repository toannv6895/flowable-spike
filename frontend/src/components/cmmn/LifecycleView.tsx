import { useMemo, useState } from 'react';
import {
  ApartmentOutlined, CheckCircleOutlined, ClockCircleOutlined,
  DeleteOutlined, FlagOutlined, FormOutlined, PlusOutlined,
  ProfileOutlined, SwapOutlined, ThunderboltOutlined, UserOutlined,
} from '@ant-design/icons';
import { Hint, IconBtn } from '../ui';
import { CmmnGraph, CmmnNode, CmmnNodeProps, CmmnNodeType } from './model';
import {
  LifecycleProcess, LifecycleStage, LifecycleStep, addLifecycleProcess,
  addLifecycleSentry, addLifecycleStage, addLifecycleStep,
  deleteLifecycleNode, deleteLifecycleProcess, deleteLifecycleSentry,
  moveLifecycleProcess, moveLifecycleStage, moveLifecycleStep,
  moveLifecycleStepToProcess, patchLifecycleNode, patchLifecycleSentry,
  projectLifecycle, renameLifecycleNode,
} from './lifecycle';

const STEP_ICON: Partial<Record<CmmnNodeType, React.ReactNode>> = {
  humanTask: <UserOutlined aria-hidden />,
  milestone: <FlagOutlined aria-hidden />,
  userEventListener: <ThunderboltOutlined aria-hidden />,
  timerEvent: <ClockCircleOutlined aria-hidden />,
  decisionTask: <SwapOutlined aria-hidden />,
  processTask: <ApartmentOutlined aria-hidden />,
};

export function LifecycleView({ graph, onChange, onOpenDiagram, stageStatus }: {
  graph: CmmnGraph;
  stageStatus?: Record<string, string>;
  onChange: (graph: CmmnGraph) => void;
  onOpenDiagram: (nodeId?: string) => void;
}) {
  const projection = useMemo(() => projectLifecycle(graph), [graph]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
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
    const processDragId = event.dataTransfer.getData('application/x-lifecycle-process');
    if (stepId) onChange(moveLifecycleStep(graph, stepId, stageId, beforeId));
    else if (stageDragId) onChange(moveLifecycleStage(graph, stageDragId, stageId));
    else if (processDragId) onChange(moveLifecycleProcess(graph, processDragId));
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

  const processBlock = (stage: LifecycleStage, process: LifecycleProcess) => (
    <div key={process.id} className="lifecycle-process-block"
      onDragOver={(e) => e.preventDefault()}
      onDrop={(e) => {
        e.preventDefault(); e.stopPropagation();
        const stepId = e.dataTransfer.getData('application/x-lifecycle-step');
        const processDragId = e.dataTransfer.getData('application/x-lifecycle-process');
        if (stepId && process.fragment) {
          onChange(moveLifecycleStepToProcess(graph, stepId, process.id));
        } else if (stepId) {
          onChange(moveLifecycleStep(graph, stepId, stage.node.id));
        } else if (processDragId && process.fragment) {
          onChange(moveLifecycleProcess(graph, processDragId, process.id));
        }
      }}>
      <div className="lifecycle-process"
        draggable={Boolean(process.fragment)}
        onDragStart={(e) => process.fragment && e.dataTransfer.setData(
          'application/x-lifecycle-process', process.id)}>
        <button type="button" className="lifecycle-process-name"
          aria-label={`Plan fragment ${process.label}`}
          onClick={() => process.fragment && setSelectedId(process.id)}>
          {process.label}
        </button>
        <span className="lifecycle-col-actions">
          <IconBtn label={`Thêm step vào plan fragment ${process.label}`}
            onClick={() => {
              const added = addLifecycleStep(
                graph, process.fragment ? process.id : stage.node.id);
              onChange(added.graph); setSelectedId(added.id);
            }}><PlusOutlined /></IconBtn>
          {process.fragment && (
            <IconBtn label={`Xóa plan fragment ${process.label}`} danger
              onClick={() => onChange(deleteLifecycleProcess(graph, process.id))}>
              <DeleteOutlined /></IconBtn>
          )}
        </span>
      </div>
      {process.steps.map((step) => stepCard(stage, step))}
    </div>
  );

  const stageColumn = (stage: LifecycleStage) => (
    <div key={stage.node.id} className="lifecycle-col"
      onDragOver={(e) => e.preventDefault()}
      onDrop={dropStep(stage.node.id)}>
      {stage.processes.map((process) => processBlock(stage, process))}
      <div className="lifecycle-stage-actions">
        <button type="button" className="lifecycle-add"
          aria-label={`Thêm step ${stage.node.label}`}
          onClick={() => {
            const added = addLifecycleStep(graph, stage.node.id);
            onChange(added.graph); setSelectedId(added.id);
          }}>
          <PlusOutlined aria-hidden /> Step
        </button>
        <button type="button" className="lifecycle-add"
          aria-label={`Thêm plan fragment ${stage.node.label}`}
          onClick={() => {
            const added = addLifecycleProcess(graph, stage.node.id);
            onChange(added.graph); setSelectedId(added.id);
          }}>
          <PlusOutlined aria-hidden /> Plan fragment
        </button>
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

  return (
    <div className="lifecycle-layout">
      <div className="lifecycle-board" aria-label="Lifecycle">
        <div className="lifecycle-chevrons" role="list" aria-label="Stage">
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
          style={{ gridTemplateColumns: `repeat(${Math.max(projection.primary.length, 1)}, minmax(190px, 1fr))` }}>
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
                {stage.processes.map((process) => processBlock(stage, process))}
                <div className="lifecycle-stage-actions">
                  <button type="button" className="lifecycle-add"
                    aria-label={`Thêm step ${stage.node.label}`}
                    onClick={() => {
                      const added = addLifecycleStep(graph, stage.node.id);
                      onChange(added.graph); setSelectedId(added.id);
                    }}>
                    <PlusOutlined aria-hidden /> Step
                  </button>
                  <button type="button" className="lifecycle-add"
                    aria-label={`Thêm plan fragment ${stage.node.label}`}
                    onClick={() => {
                      const added = addLifecycleProcess(graph, stage.node.id);
                      onChange(added.graph); setSelectedId(added.id);
                    }}>
                    <PlusOutlined aria-hidden /> Plan fragment
                  </button>
                </div>
              </div>
            ))}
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
              <span>{selected.type === 'stage' ? 'Stage' : 'Step'}</span>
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
                {textField('Assignee', 'CMMN humanTask assignee.',
                  selected.props.assignee,
                  (v) => patch({ assignee: v || undefined }), 'vd olivia')}
                {textField('Candidate groups', 'flowable:candidateGroups, cách nhau dấu phẩy.',
                  selected.props.candidates,
                  (v) => patch({ candidates: v || undefined }))}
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
                {textField('Entry criterion (sentry)',
                  'Sentry ifPart ${...} để plan item bắt đầu.',
                  selected.props.lifecycleCondition,
                  (v) => patch({ lifecycleCondition: v || undefined }),
                  '${approved}')}
                {textField('Plan fragment', 'CMMN planFragment/stage grouping.',
                  selected.props.lifecycleProcess,
                  (v) => patch({ lifecycleProcess: v || undefined }), 'Steps')}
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
              ] as [string, keyof CmmnNodeProps][]).map(([label, key]) => (
                <div key={key}>{textField(label, `Thuộc tính ${key} của CMMN node.`,
                  selected.props[key] as string | undefined,
                  (v) => patch({ [key]: v || undefined } as Partial<CmmnNodeProps>))}</div>
              ))}
              {([
                ['Required', 'required'], ['Manual activation', 'manualActivation'],
                ['Auto complete', 'autoComplete'], ['Blocking', 'blocking'],
              ] as [string, keyof CmmnNodeProps][]).map(([label, key]) => (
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
