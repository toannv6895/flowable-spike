import { t as tr } from '../../i18n';
import { useRef, useState } from 'react';
import { Input, Select } from 'antd';
import {
  ApartmentOutlined, BookOutlined, DeleteOutlined, ImportOutlined,
  LinkOutlined, PlusOutlined, TableOutlined,
} from '@ant-design/icons';
import { Hint, IconBtn } from '../ui';
import {
  DMN_TYPE_REFS, DRD_NODE_SIZE, DmnModelContent, DrdNode, DrdNodeKind,
  REQUIREMENT_KINDS, RequirementKind, addDrdNode, addRequirement,
  removeDrdNode,
} from './dmnLogic';

const KIND_ICON: Record<DrdNodeKind, React.ReactNode> = {
  decision: <TableOutlined aria-hidden />,
  inputData: <ImportOutlined aria-hidden />,
  knowledgeSource: <BookOutlined aria-hidden />,
};
// Decision is a standard DMN term (kept); the other kinds follow
// the UI locale like the counts line below the canvas.
const KIND_LABEL: Record<DrdNodeKind, () => string> = {
  decision: () => 'Decision',
  inputData: () => tr('dmn.inputData'),
  knowledgeSource: () => tr('dmn.knowledgeSource'),
};
const EDGE_STYLE: Record<RequirementKind, React.CSSProperties> = {
  information: { stroke: 'var(--accent)', strokeWidth: 2 },
  knowledge: { stroke: 'var(--muted)', strokeWidth: 2, strokeDasharray: '6 4' },
  authority: { stroke: 'var(--muted)', strokeWidth: 2, strokeDasharray: '2 4' },
};

/**
 * DRD canvas: decision/input data/knowledge source + requirement edge
 * (information liền, knowledge đứt, authority chấm). Kéo node để xếp,
 * double-click decision mở bảng, chế độ nối: chọn loại rồi click nguồn→đích.
 */
export function DrdCanvas({ model, onChange, onOpenDecision, onAddDecision }: {
  model: DmnModelContent;
  onChange: (model: DmnModelContent) => void;
  onOpenDecision: (decisionId: string) => void;
  onAddDecision: () => void;
}) {
  const [selectedId, setSelectedId] = useState<string | null>(
    () => model.drd.nodes[0]?.id ?? null,
  );
  const [selectedReqId, setSelectedReqId] = useState<string | null>(null);
  const [connectKind, setConnectKind] = useState<RequirementKind | null>(null);
  const [connectFrom, setConnectFrom] = useState<string | null>(null);
  const dragRef = useRef<{
    nodeId: string; startX: number; startY: number;
    nodeX: number; nodeY: number; moved: boolean;
  } | null>(null);

  const nodeById = new Map(model.drd.nodes.map((n) => [n.id, n]));
  const selected = selectedId ? nodeById.get(selectedId) : undefined;
  const selectedReq = model.drd.requirements.find((r) => r.id === selectedReqId);
  // Fit-to-content: the node bounding box is centred in the canvas
  // instead of hugging the top-left of a fixed 760x460 stage.
  const pad = 32;
  const minX = Math.min(...model.drd.nodes.map((n) => n.x));
  const minY = Math.min(...model.drd.nodes.map((n) => n.y));
  const maxX = Math.max(
    ...model.drd.nodes.map((n) => n.x + DRD_NODE_SIZE[n.kind].width),
  );
  const maxY = Math.max(
    ...model.drd.nodes.map((n) => n.y + DRD_NODE_SIZE[n.kind].height),
  );
  const width = Math.max(320, maxX - minX + pad * 2);
  const height = Math.max(240, maxY - minY + pad * 2);
  const offsetX = pad - minX;
  const offsetY = pad - minY;

  const patchNode = (nodeId: string, patch: Partial<DrdNode>) => {
    const nodes = model.drd.nodes.map(
      (n) => (n.id === nodeId ? { ...n, ...patch } : n),
    );
    const node = nodes.find((n) => n.id === nodeId);
    // Đổi tên node decision = đổi tên decision.
    const decisions = node?.kind === 'decision' && patch.name !== undefined
      ? model.decisions.map((d) => (d.id === (node.decisionId ?? node.id)
        ? { ...d, name: patch.name as string } : d))
      : model.decisions;
    onChange({ ...model, decisions, drd: { ...model.drd, nodes } });
  };

  const onNodeClick = (node: DrdNode) => {
    if (connectKind) {
      if (!connectFrom) {
        setConnectFrom(node.id);
        setSelectedId(node.id);
        return;
      }
      onChange(addRequirement(model, connectKind, connectFrom, node.id));
      setConnectFrom(null);
      setSelectedId(node.id);
      return;
    }
    setSelectedId(node.id);
    setSelectedReqId(null);
  };

  const addNode = (kind: 'inputData' | 'knowledgeSource') => {
    const result = addDrdNode(model, kind);
    onChange(result.model);
    setSelectedId(result.nodeId);
  };

  return (
    <div>
      <div className="row" style={{ gap: 4, alignItems: 'center', marginBottom: 8 }}>
        <button type="button" className="btn secondary builder-mini"
          onClick={onAddDecision}>
          <PlusOutlined aria-hidden /> Decision
        </button>
        <button type="button" className="btn secondary builder-mini"
          onClick={() => addNode('inputData')}>
          <PlusOutlined aria-hidden /> {tr('dmn.inputData')}
        </button>
        <button type="button" className="btn secondary builder-mini"
          onClick={() => addNode('knowledgeSource')}>
          <PlusOutlined aria-hidden /> {tr('dmn.knowledgeSource')}
        </button>
        <span style={{ width: 8 }} />
        <IconBtn label={tr('dmn.connectRequirementClickSourceTarget')}
          active={connectKind !== null}
          onClick={() => {
            setConnectKind(connectKind ? null : 'information');
            setConnectFrom(null);
          }}><LinkOutlined /></IconBtn>
        {connectKind && (
          <Select<RequirementKind> value={connectKind} size="small"
            aria-label={tr('dmn.requirementType')} style={{ width: 140 }}
            options={REQUIREMENT_KINDS.map((k) => ({ value: k, label: k }))}
            onChange={(kind) => { setConnectKind(kind); setConnectFrom(null); }} />
        )}
        <Hint text={tr('dmn.informationInputDecisionDecisionSolid')
          + tr('dmn.knowledgeKnowledgeSourceDecisionDashed')
          + tr('dmn.authorityAnySourceDotDoubleClickA')} />
        <span className="modeling-toolbar-spacer" />
        <ApartmentOutlined aria-hidden style={{ color: 'var(--muted)' }} />
      </div>
      <div style={{ display: 'flex', gap: 10, alignItems: 'flex-start' }}>
        <div
          role="application" aria-label={tr('dmn.dRDCanvas')}
          className="dmn-drd-canvas"
          style={{
            position: 'relative', flex: 1, overflow: 'auto', maxHeight: 560,
            minHeight: 300,
            border: '1px solid var(--border)', borderRadius: 8,
            background: 'var(--surface-2)',
          }}
          onClick={() => { setSelectedId(null); setSelectedReqId(null); }}
        >
          <span className="dmn-drd-counts">
            {tr('dmn.counts', [
              model.decisions.length,
              model.drd.nodes.filter((n) => n.kind === 'inputData').length,
              model.drd.nodes
                .filter((n) => n.kind === 'knowledgeSource').length,
              model.drd.requirements.length,
            ])}
          </span>
          <div style={{
            position: 'relative', width, height, margin: '0 auto',
          }}>
            <svg width={width} height={height}
              style={{ position: 'absolute', inset: 0 }}>
              <defs>
                {REQUIREMENT_KINDS.map((kind) => (
                  <marker key={kind} id={`drd-arrow-${kind}`} markerWidth="9"
                    markerHeight="9" refX="8" refY="4.5" orient="auto">
                    <path d="M0,0 L9,4.5 L0,9 z"
                      fill={kind === 'information' ? 'var(--accent)' : 'var(--muted)'} />
                  </marker>
                ))}
              </defs>
              {model.drd.requirements.map((req) => {
                const source = nodeById.get(req.sourceId);
                const target = nodeById.get(req.targetId);
                if (!source || !target) return null;
                const s = DRD_NODE_SIZE[source.kind];
                const t = DRD_NODE_SIZE[target.kind];
                const active = req.id === selectedReqId;
                return (
                  <g key={req.id}>
                    <line
                      x1={source.x + offsetX + s.width / 2} y1={source.y + offsetY + s.height / 2}
                      x2={target.x + offsetX + t.width / 2} y2={target.y + offsetY + t.height / 2}
                      stroke="transparent" strokeWidth={14}
                      style={{ cursor: 'pointer' }}
                      onClick={(e) => {
                        e.stopPropagation();
                        setSelectedReqId(req.id);
                        setSelectedId(null);
                      }}
                    >
                      <title>{`${req.kind}: ${source.name} → ${target.name}`}</title>
                    </line>
                    <line
                      x1={source.x + offsetX + s.width / 2} y1={source.y + offsetY + s.height / 2}
                      x2={target.x + offsetX + t.width / 2} y2={target.y + offsetY + t.height / 2}
                      style={{
                        ...EDGE_STYLE[req.kind],
                        strokeWidth: active ? 3.5 : EDGE_STYLE[req.kind].strokeWidth,
                        pointerEvents: 'none',
                      }}
                      markerEnd={`url(#drd-arrow-${req.kind})`}
                    />
                  </g>
                );
              })}
            </svg>
            {model.drd.nodes.map((node) => {
              const size = DRD_NODE_SIZE[node.kind];
              const active = node.id === selectedId || node.id === connectFrom;
              return (
                <div
                  key={node.id}
                  role="button" tabIndex={0}
                  aria-label={`${KIND_LABEL[node.kind]()} ${node.name}`}
                  title={node.kind === 'decision'
                    ? tr('dmn.doubleClickToOpenTheTable', [node.name]) : node.name}
                  style={{
                    position: 'absolute', left: node.x + offsetX, top: node.y + offsetY,
                    width: size.width, height: size.height,
                    display: 'flex', flexDirection: 'column',
                    alignItems: 'center', justifyContent: 'center', gap: 2,
                    padding: '4px 10px', textAlign: 'center',
                    background: 'var(--surface)', color: 'var(--text)',
                    border: `${active ? 2.5 : 1.5}px solid ${
                      active ? 'var(--accent)' : 'var(--border)'}`,
                    borderRadius: node.kind === 'inputData' ? 999
                      : node.kind === 'knowledgeSource' ? '6px 6px 18px 18px' : 6,
                    cursor: connectKind ? 'crosshair' : 'grab',
                    userSelect: 'none', fontSize: 13, fontWeight: 600,
                    boxShadow: '0 1px 4px rgba(0,0,0,.12)',
                  }}
                  onClick={(e) => {
                    e.stopPropagation();
                    if (!dragRef.current?.moved) onNodeClick(node);
                  }}
                  onDoubleClick={() => {
                    if (node.kind === 'decision') {
                      onOpenDecision(node.decisionId ?? node.id);
                    }
                  }}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter' && node.kind === 'decision') {
                      onOpenDecision(node.decisionId ?? node.id);
                    }
                  }}
                  onPointerDown={(e) => {
                    if (connectKind) return;
                    dragRef.current = {
                      nodeId: node.id, moved: false,
                      startX: e.clientX, startY: e.clientY,
                      nodeX: node.x, nodeY: node.y,
                    };
                    (e.target as HTMLElement).setPointerCapture(e.pointerId);
                  }}
                  onPointerMove={(e) => {
                    const drag = dragRef.current;
                    if (!drag || drag.nodeId !== node.id) return;
                    const x = drag.nodeX + e.clientX - drag.startX;
                    const y = drag.nodeY + e.clientY - drag.startY;
                    if (Math.abs(x - node.x) + Math.abs(y - node.y) > 2) {
                      drag.moved = true;
                      patchNode(node.id, { x, y });
                    }
                  }}
                  onPointerUp={() => {
                    // Giữ moved tới click kế tiếp để không select nhầm.
                    setTimeout(() => { dragRef.current = null; }, 0);
                  }}
                >
                  <span style={{ color: 'var(--accent)' }}>{KIND_ICON[node.kind]}</span>
                  <span style={{
                    overflow: 'hidden', textOverflow: 'ellipsis',
                    whiteSpace: 'nowrap', maxWidth: '100%',
                  }}>{node.name || node.id}</span>
                </div>
              );
            })}
          </div>
        </div>
        <div className="dmn-drd-panel" style={{ width: 230, flexShrink: 0 }}>
          {selected && (
            <div>
              <div className="field">
                <label>{KIND_LABEL[selected.kind]()}</label>
                <Input value={selected.name} size="small" aria-label={tr('dmn.nodeName')}
                  onChange={(e) => patchNode(selected.id, { name: e.target.value })} />
              </div>
              {selected.kind === 'inputData' && (
                <div className="field">
                  <label>{tr('common.type')}</label>
                  <Select value={selected.typeRef ?? 'string'} size="small"
                    style={{ width: '100%' }} aria-label={tr('dmn.typeInputData')}
                    options={DMN_TYPE_REFS.map((t) => ({ value: t, label: t }))}
                    onChange={(typeRef) => patchNode(selected.id, { typeRef })} />
                </div>
              )}
              <div className="row" style={{ gap: 4 }}>
                {selected.kind === 'decision' && (
                  <IconBtn label={tr('dmn.openDecisionTable')}
                    onClick={() => onOpenDecision(
                      selected.decisionId ?? selected.id,
                    )}><TableOutlined /></IconBtn>
                )}
                <IconBtn label={tr('common.delete0514', [KIND_LABEL[selected.kind]()])} danger
                  disabled={selected.kind === 'decision'
                    && model.decisions.length <= 1}
                  onClick={() => {
                    onChange(removeDrdNode(model, selected.id));
                    setSelectedId(null);
                  }}><DeleteOutlined /></IconBtn>
              </div>
              {model.drd.requirements
                .filter((r) => r.sourceId === selected.id
                  || r.targetId === selected.id)
                .map((req) => (
                  <div key={req.id} className="row"
                    style={{ gap: 4, alignItems: 'center', marginTop: 6 }}>
                    <Select<RequirementKind> value={req.kind} size="small"
                      aria-label={tr('dmn.requirementTyped1d6', [req.id])}
                      style={{ width: 118 }}
                      options={REQUIREMENT_KINDS.map(
                        (k) => ({ value: k, label: k }),
                      )}
                      onChange={(kind) => onChange({
                        ...model,
                        drd: {
                          ...model.drd,
                          requirements: model.drd.requirements.map(
                            (r) => (r.id === req.id ? { ...r, kind } : r),
                          ),
                        },
                      })} />
                    <span style={{ fontSize: 12, color: 'var(--muted)' }}>
                      {nodeById.get(req.sourceId)?.name} →{' '}
                      {nodeById.get(req.targetId)?.name}
                    </span>
                    <IconBtn label={tr('dmn.deleteRequirement')} danger onClick={() => onChange({
                      ...model,
                      drd: {
                        ...model.drd,
                        requirements: model.drd.requirements
                          .filter((r) => r.id !== req.id),
                      },
                    })}><DeleteOutlined /></IconBtn>
                  </div>
                ))}
            </div>
          )}
          {selectedReq && !selected && (
            <div>
              <div className="field">
                <label>{tr('dmn.requirement')}</label>
                <Select<RequirementKind> value={selectedReq.kind} size="small"
                  style={{ width: '100%' }} aria-label={tr('dmn.requirementType')}
                  options={REQUIREMENT_KINDS.map((k) => ({ value: k, label: k }))}
                  onChange={(kind) => onChange({
                    ...model,
                    drd: {
                      ...model.drd,
                      requirements: model.drd.requirements.map(
                        (r) => (r.id === selectedReq.id ? { ...r, kind } : r),
                      ),
                    },
                  })} />
              </div>
              <p style={{ fontSize: 12, color: 'var(--muted)' }}>
                {nodeById.get(selectedReq.sourceId)?.name} →{' '}
                {nodeById.get(selectedReq.targetId)?.name}
              </p>
              <IconBtn label={tr('dmn.deleteRequirement')} danger onClick={() => {
                onChange({
                  ...model,
                  drd: {
                    ...model.drd,
                    requirements: model.drd.requirements
                      .filter((r) => r.id !== selectedReq.id),
                  },
                });
                setSelectedReqId(null);
              }}><DeleteOutlined /></IconBtn>
            </div>
          )}
          {!selected && !selectedReq && (
            <p style={{ fontSize: 12, color: 'var(--muted)', margin: 0 }}>
              {tr('dmn.selectNodeToEdit')}
            </p>
          )}
        </div>
      </div>
    </div>
  );
}
