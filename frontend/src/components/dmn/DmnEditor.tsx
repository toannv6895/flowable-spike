import { useEffect, useMemo, useRef, useState } from 'react';
import { Input, Popover, Select, Tooltip } from 'antd';
import {
  ApartmentOutlined, CheckCircleOutlined, CodeOutlined, CopyOutlined,
  DeleteOutlined, DownloadOutlined, PlayCircleOutlined, PlusOutlined,
  RocketOutlined, SaveOutlined, SettingOutlined, TableOutlined,
  UploadOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { DesignModel } from '../../api/design';
import {
  isNotFound, modelingApi, ModelingProblem, parseContent,
} from '../../api/modeling';
import { Hint, IconBtn, StatusDot, useToastNotice } from '../ui';
import { usePublishEditorVersion } from '../editorVersion';
import { registerSaveHandler } from '../saveAll';
import {
  ModelingLockButton, ProblemsList, XmlCodeEditor, describeError,
  downloadText, parseVariables, readFileText, useModelingLock,
} from '../modelingShared';
import { FormApiError } from '../../formspike/api';
import {
  AGGREGATIONS, Aggregation, DMN_TYPE_REFS, DecisionServiceEvaluation,
  DmnContent, DmnInput, DmnModelContent, DmnOutput, HIT_POLICIES, HitPolicy,
  addDecision, defaultDmnModel, dmnModelLocalProblems, dmnModelToStoredContent,
  dmnModelToXml, dmnXmlToModel, evaluateDecisionService, nextDmnId,
  normalizeDmnModel, primaryDecision, removeDecision,
} from './dmnLogic';
import { DrdCanvas } from './DrdCanvas';

type DmnView = 'table' | 'drd' | 'xml';

/**
 * DMN editor (model type dmn): nhiều decision table trong một model,
 * DRD canvas (decision/input data/knowledge source/requirement), XML
 * đầy đủ + DMNDI. Content cũ 1 bảng đọc tương thích ngược; khi lưu,
 * bảng decision chính (id = key) mirror ở top-level.
 * PARTIAL backend: deploy gửi nguyên XML nhiều decision, nhưng
 * /evaluate chỉ chạy decision chính theo key trên engine; decision
 * service evaluate ở frontend theo thứ tự dependency + input mapping.
 */
export function DmnEditor({ identity, model, onDirtyChange }: {
  identity: Identity;
  model: DesignModel;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const key = model.refKey;
  const [dmnModel, setDmnModel] = useState<DmnModelContent>(
    () => defaultDmnModel(key, model.name),
  );
  const [selectedId, setSelectedId] = useState(key);
  const [savedSnapshot, setSavedSnapshot] = useState<string | null>(null);
  const [version, setVersion] = useState<number | null>(null);
  // Version definition hiện một lần ở shell header.
  usePublishEditorVersion(`${model.type}/${model.key}`, version);
  const [deployedVersion, setDeployedVersion] = useState<number | null>(null);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [warning, setWarning] = useState<string | null>(null);
  const [showProblems, setShowProblems] = useState(false);
  useToastNotice(notice, error, 'success', warning);
  const [problems, setProblems] = useState<ModelingProblem[]>([]);
  const [showEvaluate, setShowEvaluate] = useState(false);
  const [view, setView] = useState<DmnView>('table');
  const [xmlText, setXmlText] = useState('');
  const [xmlBaseline, setXmlBaseline] = useState('');
  const viewRef = useRef<DmnView>('table');
  viewRef.current = view;
  const xmlTextRef = useRef('');
  xmlTextRef.current = xmlText;
  const [variablesText, setVariablesText] = useState(
    '{\n  "salary": 6000,\n  "riskTier": "low"\n}',
  );
  const [serviceResult, setServiceResult] = useState<DecisionServiceEvaluation | null>(null);
  const [engineResult, setEngineResult] = useState<string | null>(null);
  const fileRef = useRef<HTMLInputElement>(null);
  const identityRef = useRef(identity);
  identityRef.current = identity;
  const modelingLock = useModelingLock(identity, 'dmn', key);

  const content = dmnModel.decisions.find((d) => d.id === selectedId)
    ?? primaryDecision(dmnModel, key);
  const snapshot = useMemo(() => JSON.stringify(dmnModel), [dmnModel]);
  const xmlDirty = view === 'xml' && xmlText !== xmlBaseline;
  const dirty = savedSnapshot !== snapshot || xmlDirty;
  const localProblems = useMemo(
    () => dmnModelLocalProblems(dmnModel), [dmnModel],
  );

  useEffect(() => {
    onDirtyChange?.(dirty);
  }, [dirty, onDirtyChange]);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    modelingApi.getDefinition(identityRef.current, 'dmn', key)
      .then((definition) => {
        if (cancelled) return;
        const loaded = normalizeDmnModel(
          parseContent(definition.content), key, model.name,
        ) ?? (definition.xml
          ? dmnXmlToModel(definition.xml, key, model.name) : null)
          ?? defaultDmnModel(key, model.name);
        setDmnModel(loaded);
        setSelectedId(primaryDecision(loaded, key).id);
        setSavedSnapshot(JSON.stringify(loaded));
        setVersion(definition.version);
        setWarning(null);
        setDeployedVersion(null);
      })
      .catch((e: unknown) => {
        if (cancelled) return;
        if (isNotFound(e)) {
          const fallback = defaultDmnModel(key, model.name);
          setDmnModel(fallback);
          setSelectedId(primaryDecision(fallback, key).id);
          setSavedSnapshot(null);
          setVersion(null);
          setWarning(`Chưa có definition DMN '${key}' trên server (404)`
            + ' — đang hiển thị bảng mặc định chưa lưu.'
            + ' Bấm Save để tạo definition mới.');
        } else {
          setError(describeError(e));
        }
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => { cancelled = true; };
    // model.name chỉ dùng làm tên mặc định lúc load.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key, identity.tenant]);

  const updateModel = (next: DmnModelContent) => {
    setDmnModel(next);
    setNotice(null);
  };
  /** Sửa bảng của decision đang chọn. */
  const update = (next: DmnContent) => updateModel({
    ...dmnModel,
    decisions: dmnModel.decisions.map(
      (d) => (d.id === content.id ? { ...d, ...next } : d),
    ),
  });

  const modelRef = useRef(dmnModel);
  modelRef.current = dmnModel;
  const versionRef = useRef<number | null>(null);
  useEffect(() => { versionRef.current = version; }, [version]);
  /** Áp XML đang sửa vào model; lỗi parse ném ra, giữ nguyên mode XML. */
  const applyXml = (): DmnModelContent => {
    if (viewRef.current !== 'xml') return modelRef.current;
    const parsed = dmnXmlToModel(xmlTextRef.current, key, model.name);
    if (!parsed) {
      throw new Error('XML không chứa decision/decisionTable đọc được.');
    }
    modelRef.current = parsed;
    setDmnModel(parsed);
    setSelectedId(primaryDecision(parsed, key).id);
    setXmlBaseline(xmlTextRef.current);
    return parsed;
  };

  const switchView = (next: DmnView) => {
    if (next === view) return;
    if (next === 'xml') {
      const xml = dmnModelToXml(modelRef.current, key, model.name);
      setXmlText(xml);
      setXmlBaseline(xml);
      setView('xml');
    } else if (view === 'xml') {
      void run(async () => {
        applyXml();
        setView(next);
        setNotice('Đã áp XML vào model.');
      });
    } else {
      setView(next);
    }
  };

  const save = async (): Promise<number> => {
    const current = applyXml();
    const xml = dmnModelToXml(current, key, model.name);
    try {
      const saved = await modelingApi.saveDefinition(identity, {
        type: 'dmn', key, name: model.name,
        content: dmnModelToStoredContent(current, key), xml,
        expectedVersion: versionRef.current ?? 0,
      });
      setSavedSnapshot(JSON.stringify(current));
      setWarning(null);
      setVersion(saved.version);
      return saved.version;
    } catch (e) {
      if (e instanceof FormApiError && e.status === 409) {
        modelingLock.refresh();
        throw new Error(`Xung đột khi lưu (${e.errorCode}): ${e.message}`);
      }
      throw e;
    }
  };
  const saveRef = useRef(save);
  saveRef.current = save;
  const dirtyRef = useRef(dirty);
  dirtyRef.current = dirty;
  useEffect(() => registerSaveHandler(`${model.type}/${model.key}`, {
    label: model.name,
    isDirty: () => dirtyRef.current,
    save: async () => { await saveRef.current(); },
  }), [model.type, model.key, model.name]);

  const run = async (action: () => Promise<void>) => {
    setBusy(true);
    setError(null);
    try {
      await action();
    } catch (e) {
      setError(describeError(e));
    } finally {
      setBusy(false);
    }
  };

  const onSave = () => run(async () => {
    const savedVersion = await save();
    setNotice(`Đã lưu ${key} v${savedVersion}.`);
  });

  const onValidate = () => run(async () => {
    const current = applyXml();
    const xml = dmnModelToXml(current, key, model.name);
    const result = await modelingApi.validate(identity, 'dmn', key, {
      content: dmnModelToStoredContent(current, key), xml,
    });
    setProblems(result.problems ?? []);
    setShowProblems(true);
    setNotice(result.valid
      ? 'Validate OK.'
      : `Validate có ${result.problems?.length ?? 0} problem.`);
  });

  const deploy = async (): Promise<void> => {
    if (dirty || version == null) await save();
    const result = await modelingApi.deployDmn(identity, key);
    setDeployedVersion(result.version);
    const count = modelRef.current.decisions.length;
    setNotice(`Đã deploy ${result.key} v${result.version} (${result.deploymentId})`
      + (count > 1
        ? ` — XML gồm ${count} decision; engine evaluate theo key chỉ chạy `
          + 'decision chính, decision service chạy ở frontend.'
        : '.'));
  };

  /** Evaluate decision service ở frontend: dependency → mapping → gộp. */
  const onEvaluateService = () => run(async () => {
    const current = applyXml();
    const variables = parseVariables(variablesText);
    setServiceResult(evaluateDecisionService(current, variables));
    setEngineResult(null);
  });

  /** Evaluate decision chính trên engine qua backend (partial 1 decision). */
  const onEvaluateEngine = () => run(async () => {
    const variables = parseVariables(variablesText);
    if (dirty || deployedVersion == null) await deploy();
    const result = await modelingApi.evaluateDmn(identity, key, variables);
    setEngineResult(JSON.stringify(result, null, 2));
  });

  const onImport = async (file: File) => {
    const xml = await readFileText(file);
    const imported = dmnXmlToModel(xml, key, model.name);
    if (!imported) {
      setError('File không chứa decision/decisionTable đọc được.');
      return;
    }
    updateModel(imported);
    setSelectedId(primaryDecision(imported, key).id);
    setNotice(`Đã import ${file.name} (${imported.decisions.length} decision)`
      + ' — Save/Deploy.');
  };

  const onAddDecision = (openTable: boolean) => {
    const result = addDecision(
      dmnModel, `Decision ${dmnModel.decisions.length + 1}`,
    );
    updateModel(result.model);
    setSelectedId(result.decisionId);
    if (openTable) setView('table');
  };

  const onRemoveDecision = () => {
    const next = removeDecision(dmnModel, content.id);
    updateModel(next);
    setSelectedId(primaryDecision(next, key).id);
  };

  // --- sửa cấu trúc bảng đang chọn ---
  const patchInput = (id: string, patch: Partial<DmnInput>) => update({
    ...content,
    inputs: content.inputs.map((i) => (i.id === id ? { ...i, ...patch } : i)),
  });
  const patchOutput = (id: string, patch: Partial<DmnOutput>) => update({
    ...content,
    outputs: content.outputs.map((o) => (o.id === id ? { ...o, ...patch } : o)),
  });
  const addInput = () => update({
    ...content,
    inputs: [...content.inputs, {
      id: nextDmnId('input'), label: 'Input', expression: '', typeRef: 'string',
    }],
    rules: content.rules.map((r) => ({
      ...r, inputEntries: [...r.inputEntries, ''],
    })),
  });
  const addOutput = () => update({
    ...content,
    outputs: [...content.outputs, {
      id: nextDmnId('output'), label: 'Output', name: '', typeRef: 'string',
    }],
    rules: content.rules.map((r) => ({
      ...r, outputEntries: [...r.outputEntries, ''],
    })),
  });
  const removeInput = (id: string) => {
    const index = content.inputs.findIndex((i) => i.id === id);
    update({
      ...content,
      inputs: content.inputs.filter((i) => i.id !== id),
      rules: content.rules.map((r) => ({
        ...r,
        inputEntries: r.inputEntries.filter((_, i) => i !== index),
      })),
    });
  };
  const removeOutput = (id: string) => {
    const index = content.outputs.findIndex((o) => o.id === id);
    update({
      ...content,
      outputs: content.outputs.filter((o) => o.id !== id),
      rules: content.rules.map((r) => ({
        ...r,
        outputEntries: r.outputEntries.filter((_, i) => i !== index),
      })),
    });
  };
  const addRule = (copyFrom?: number) => {
    const rule = copyFrom == null
      ? {
        id: nextDmnId('rule'),
        inputEntries: content.inputs.map(() => ''),
        outputEntries: content.outputs.map(() => ''),
      }
      : {
        ...content.rules[copyFrom],
        id: nextDmnId('rule'),
        inputEntries: [...content.rules[copyFrom].inputEntries],
        outputEntries: [...content.rules[copyFrom].outputEntries],
      };
    const rules = [...content.rules];
    rules.splice(copyFrom == null ? rules.length : copyFrom + 1, 0, rule);
    update({ ...content, rules });
  };
  const patchCell = (
    ruleIndex: number, kind: 'inputEntries' | 'outputEntries',
    cellIndex: number, value: string,
  ) => update({
    ...content,
    rules: content.rules.map((rule, i) => (i === ruleIndex
      ? {
        ...rule,
        [kind]: rule[kind].map((entry, j) => (j === cellIndex ? value : entry)),
      }
      : rule)),
  });

  const columnSettings = (
    fields: { label: string; value: string; hint: string;
      onChange: (value: string) => void }[],
    typeRef: string,
    onTypeRef: (value: string) => void,
    onRemove: () => void,
  ) => (
    <div className="dmn-column-settings">
      {fields.map((field) => (
        <div className="field" key={field.label}>
          <label>{field.label} <Hint text={field.hint} /></label>
          <Input value={field.value} size="small"
            onChange={(e) => field.onChange(e.target.value)} />
        </div>
      ))}
      <div className="field">
        <label>Type</label>
        <Select value={typeRef} size="small" style={{ width: '100%' }}
          options={DMN_TYPE_REFS.map((t) => ({ value: t, label: t }))}
          onChange={onTypeRef} />
      </div>
      <IconBtn label="Xóa cột" danger onClick={onRemove}>
        <DeleteOutlined /></IconBtn>
    </div>
  );

  const viewToggle = (
    <span className="builder-mode-toggle" role="group" aria-label="Chế độ sửa">
      {([
        ['table', 'Bảng', <TableOutlined key="t" aria-hidden />],
        ['drd', 'DRD', <ApartmentOutlined key="d" aria-hidden />],
        ['xml', 'XML', <CodeOutlined key="x" aria-hidden />],
      ] as [DmnView, string, React.ReactNode][]).map(([value, label, icon]) => (
        <Tooltip key={value} title={label}>
          <button type="button" aria-label={label}
            aria-pressed={view === value}
            className={view === value ? 'active' : ''}
            onClick={() => switchView(value)}>
            {icon} {label}
          </button>
        </Tooltip>
      ))}
    </span>
  );

  return (
    <section className="card modeling-editor">
      <div className="modeling-toolbar">
        {viewToggle}
        <Select<string> disabled={view === 'xml'} value={content.id} size="small"
          aria-label="Decision" title="Decision" style={{ width: 170 }}
          options={dmnModel.decisions.map((d) => ({
            value: d.id, label: `${d.name} (${d.id})`,
          }))}
          onChange={(id) => { setSelectedId(id); setView('table'); }} />
        <IconBtn label="Thêm decision" disabled={view === 'xml'}
          onClick={() => onAddDecision(true)}><PlusOutlined /></IconBtn>
        <IconBtn label="Xóa decision đang chọn" danger
          disabled={view === 'xml' || dmnModel.decisions.length <= 1}
          onClick={onRemoveDecision}><DeleteOutlined /></IconBtn>
        {view === 'table' && (
          <>
            <Input value={content.name} size="small" style={{ width: 150 }}
              aria-label="Tên decision" title={`Decision id: ${content.id}`}
              onChange={(e) => updateModel({
                ...dmnModel,
                decisions: dmnModel.decisions.map((d) => (d.id === content.id
                  ? { ...d, name: e.target.value } : d)),
                drd: {
                  ...dmnModel.drd,
                  nodes: dmnModel.drd.nodes.map((n) => (
                    n.kind === 'decision'
                      && (n.decisionId ?? n.id) === content.id
                      ? { ...n, name: e.target.value } : n)),
                },
              })} />
            <Select<HitPolicy> value={content.hitPolicy} size="small"
              aria-label="Hit policy" title="Hit policy" style={{ width: 150 }}
              options={HIT_POLICIES.map((p) => ({ value: p, label: p }))}
              onChange={(hitPolicy) => update({
                ...content, hitPolicy,
                aggregation: hitPolicy === 'COLLECT'
                  ? content.aggregation ?? 'SUM' : content.aggregation,
              })} />
            {content.hitPolicy === 'COLLECT' && (
              <Select<Aggregation> value={content.aggregation ?? 'SUM'} size="small"
                aria-label="Aggregation" title="Aggregation" style={{ width: 110 }}
                options={AGGREGATIONS.map((a) => ({ value: a, label: a }))}
                onChange={(aggregation) => update({ ...content, aggregation })} />
            )}
            <Hint text="Hit policy: cách chọn rule khớp. Ô input rỗng = khớp mọi giá trị; chuỗi viết trong ngoặc kép." />
          </>
        )}
        <span className="modeling-toolbar-spacer" />
        <StatusDot dirty={dirty} deployedVersion={deployedVersion} />
        <ModelingLockButton lock={modelingLock.lock}
          me={identity.user || 'anonymous'} disabled={busy || loading}
          onToggle={() => void modelingLock.toggle()} />
        <IconBtn label="Lưu definition" disabled={busy || loading}
          onClick={() => void onSave()}><SaveOutlined /></IconBtn>
        <button type="button" className="btn secondary builder-mini"
          disabled={busy || loading} aria-label="Validate"
          onClick={() => void onValidate()}>
          <CheckCircleOutlined aria-hidden /> Validate
          {(problems.length + localProblems.length) > 0 && (
            <span className="problem-badge">
              {problems.length + localProblems.length}
            </span>
          )}</button>
        <button type="button" className="btn builder-mini"
          disabled={busy || loading} aria-label="Deploy"
          onClick={() => void run(deploy)}>
          <RocketOutlined aria-hidden /> Deploy</button>
        <IconBtn label="Evaluate decision service" active={showEvaluate}
          onClick={() => setShowEvaluate((v) => !v)}><PlayCircleOutlined /></IconBtn>
        <IconBtn label="Export DMN XML (đủ decision + DRD DI)"
          onClick={() => downloadText(
            `${key}.dmn`,
            view === 'xml' ? xmlText : dmnModelToXml(dmnModel, key, model.name),
          )}><DownloadOutlined /></IconBtn>
        <IconBtn label="Import DMN XML"
          onClick={() => fileRef.current?.click()}><UploadOutlined /></IconBtn>
        <input ref={fileRef} type="file" accept=".dmn,.xml" hidden
          aria-label="Import DMN XML"
          onChange={(e) => {
            const file = e.target.files?.[0];
            if (file) void onImport(file);
            e.target.value = '';
          }} />
      </div>

      {showProblems && <ProblemsList problems={problems} local={localProblems} />}

      {view === 'xml' && (
        <XmlCodeEditor value={xmlText} onChange={setXmlText}
          ariaLabel="DMN XML" />
      )}
      {view === 'drd' && (
        <DrdCanvas model={dmnModel} onChange={updateModel}
          onAddDecision={() => onAddDecision(false)}
          onOpenDecision={(decisionId) => {
            setSelectedId(decisionId);
            setView('table');
          }} />
      )}
      <div className="dmn-table-wrap"
        style={view !== 'table' ? { display: 'none' } : undefined}>
        <table className="dmn-table">
          <thead>
            <tr>
              <th aria-label="Rule" />
              {content.inputs.map((input) => (
                <th key={input.id} className="dmn-input-col">
                  <span className="dmn-col-head">
                    <Input value={input.label} size="small" variant="borderless"
                      aria-label={`Label input ${input.id}`}
                      onChange={(e) => patchInput(input.id, { label: e.target.value })} />
                    <Popover trigger="click" title="Input"
                      content={columnSettings(
                        [
                          {
                            label: 'Label', value: input.label,
                            hint: 'Tên hiển thị của cột.',
                            onChange: (label) => patchInput(input.id, { label }),
                          },
                          {
                            label: 'Expression', value: input.expression,
                            hint: 'Biến/biểu thức JUEL, vd salary. Trùng tên output của decision khác = dependency.',
                            onChange: (expression) => patchInput(input.id, { expression }),
                          },
                        ],
                        input.typeRef,
                        (typeRef) => patchInput(input.id, { typeRef }),
                        () => removeInput(input.id),
                      )}>
                      <span><IconBtn label={`Cài đặt input ${input.label || input.id}`}>
                        <SettingOutlined />
                      </IconBtn></span>
                    </Popover>
                  </span>
                  <code className="dmn-col-expr">{input.expression || '—'}</code>
                </th>
              ))}
              <th className="dmn-add-col">
                <IconBtn label="Thêm input" onClick={addInput}><PlusOutlined /></IconBtn>
              </th>
              {content.outputs.map((output) => (
                <th key={output.id} className="dmn-output-col">
                  <span className="dmn-col-head">
                    <Input value={output.label} size="small" variant="borderless"
                      aria-label={`Label output ${output.id}`}
                      onChange={(e) => patchOutput(output.id, { label: e.target.value })} />
                    <Popover trigger="click" title="Output"
                      content={columnSettings(
                        [
                          {
                            label: 'Label', value: output.label,
                            hint: 'Tên hiển thị của cột.',
                            onChange: (label) => patchOutput(output.id, { label }),
                          },
                          {
                            label: 'Name', value: output.name,
                            hint: 'Tên biến kết quả, vd approved. Decision sau dùng làm input được.',
                            onChange: (name) => patchOutput(output.id, { name }),
                          },
                        ],
                        output.typeRef,
                        (typeRef) => patchOutput(output.id, { typeRef }),
                        () => removeOutput(output.id),
                      )}>
                      <span><IconBtn label={`Cài đặt output ${output.label || output.id}`}>
                        <SettingOutlined />
                      </IconBtn></span>
                    </Popover>
                  </span>
                  <code className="dmn-col-expr">{output.name || '—'}</code>
                </th>
              ))}
              <th className="dmn-add-col">
                <IconBtn label="Thêm output" onClick={addOutput}><PlusOutlined /></IconBtn>
              </th>
              <th aria-label="Thao tác rule" />
            </tr>
          </thead>
          <tbody>
            {content.rules.map((rule, ruleIndex) => (
              <tr key={rule.id}>
                <td className="dmn-rule-index">{ruleIndex + 1}</td>
                {rule.inputEntries.map((entry, cellIndex) => (
                  <td key={`${rule.id}-in-${cellIndex}`}>
                    <Input value={entry} size="small" variant="borderless"
                      placeholder="—"
                      aria-label={`Rule ${ruleIndex + 1} input ${cellIndex + 1}`}
                      onChange={(e) => patchCell(
                        ruleIndex, 'inputEntries', cellIndex, e.target.value,
                      )} />
                  </td>
                ))}
                <td className="dmn-add-col" />
                {rule.outputEntries.map((entry, cellIndex) => (
                  <td key={`${rule.id}-out-${cellIndex}`} className="dmn-output-cell">
                    <Input value={entry} size="small" variant="borderless"
                      placeholder="—"
                      aria-label={`Rule ${ruleIndex + 1} output ${cellIndex + 1}`}
                      onChange={(e) => patchCell(
                        ruleIndex, 'outputEntries', cellIndex, e.target.value,
                      )} />
                  </td>
                ))}
                <td className="dmn-add-col" />
                <td>
                  <span className="row" style={{ flexWrap: 'nowrap', gap: 4 }}>
                    <IconBtn label={`Nhân bản rule ${ruleIndex + 1}`}
                      onClick={() => addRule(ruleIndex)}><CopyOutlined /></IconBtn>
                    <IconBtn label={`Xóa rule ${ruleIndex + 1}`} danger
                      onClick={() => update({
                        ...content,
                        rules: content.rules.filter((r) => r.id !== rule.id),
                      })}><DeleteOutlined /></IconBtn>
                  </span>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {view === 'table' && (
        <IconBtn label="Thêm rule" onClick={() => addRule()}>
          <PlusOutlined /></IconBtn>
      )}

      {showEvaluate && (
        <div className="modeling-run-panel">
          <div className="field">
            <label>
              Output decision{' '}
              <Hint text="Decision xuất output của service; dependency tự chạy trước theo DRD/input mapping. Rỗng = mọi decision." />
            </label>
            <Select<string[]> mode="multiple" size="small"
              style={{ width: '100%', maxWidth: 520 }}
              aria-label="Output decision"
              value={dmnModel.decisionService.outputDecisionIds}
              options={dmnModel.decisions.map((d) => ({
                value: d.id, label: `${d.name} (${d.id})`,
              }))}
              onChange={(outputDecisionIds) => updateModel({
                ...dmnModel,
                decisionService: {
                  ...dmnModel.decisionService, outputDecisionIds,
                },
              })} />
          </div>
          <div className="field">
            <label>
              Input mapping{' '}
              <Hint text="Gán biến nguồn trong pool (input hoặc output decision trước) vào biến đích trước khi evaluate decision đích." />
            </label>
            {dmnModel.decisionService.inputMappings.map((mapping) => (
              <div key={mapping.id} className="row"
                style={{ gap: 4, alignItems: 'center', marginBottom: 4 }}>
                <Select<string> size="small" style={{ width: 170 }}
                  aria-label="Decision đích mapping"
                  value={mapping.targetDecisionId}
                  options={dmnModel.decisions.map((d) => ({
                    value: d.id, label: d.name,
                  }))}
                  onChange={(targetDecisionId) => updateModel({
                    ...dmnModel,
                    decisionService: {
                      ...dmnModel.decisionService,
                      inputMappings: dmnModel.decisionService.inputMappings
                        .map((m) => (m.id === mapping.id
                          ? { ...m, targetDecisionId } : m)),
                    },
                  })} />
                <Input size="small" style={{ width: 140 }}
                  aria-label="Biến đích mapping" placeholder="biến đích"
                  value={mapping.targetVariable}
                  onChange={(e) => updateModel({
                    ...dmnModel,
                    decisionService: {
                      ...dmnModel.decisionService,
                      inputMappings: dmnModel.decisionService.inputMappings
                        .map((m) => (m.id === mapping.id
                          ? { ...m, targetVariable: e.target.value } : m)),
                    },
                  })} />
                <span aria-hidden>←</span>
                <Input size="small" style={{ width: 140 }}
                  aria-label="Biến nguồn mapping" placeholder="biến nguồn"
                  value={mapping.sourceVariable}
                  onChange={(e) => updateModel({
                    ...dmnModel,
                    decisionService: {
                      ...dmnModel.decisionService,
                      inputMappings: dmnModel.decisionService.inputMappings
                        .map((m) => (m.id === mapping.id
                          ? { ...m, sourceVariable: e.target.value } : m)),
                    },
                  })} />
                <IconBtn label="Xóa mapping" danger onClick={() => updateModel({
                  ...dmnModel,
                  decisionService: {
                    ...dmnModel.decisionService,
                    inputMappings: dmnModel.decisionService.inputMappings
                      .filter((m) => m.id !== mapping.id),
                  },
                })}><DeleteOutlined /></IconBtn>
              </div>
            ))}
            <IconBtn label="Thêm input mapping" onClick={() => updateModel({
              ...dmnModel,
              decisionService: {
                ...dmnModel.decisionService,
                inputMappings: [...dmnModel.decisionService.inputMappings, {
                  id: nextDmnId('map'),
                  targetDecisionId: content.id,
                  targetVariable: '', sourceVariable: '',
                }],
              },
            })}><PlusOutlined /></IconBtn>
          </div>
          <div className="field">
            <label htmlFor="dmn-variables">
              Variables{' '}
              <Hint text="Service evaluate ở frontend theo thứ tự dependency. Engine chỉ chạy decision chính (tự Save+Deploy trước nếu đang sửa dở)." />
            </label>
            <textarea id="dmn-variables" rows={5} value={variablesText}
              onChange={(e) => setVariablesText(e.target.value)} />
          </div>
          <div className="row" style={{ gap: 8 }}>
            <button type="button" className="btn" disabled={busy}
              onClick={() => void onEvaluateService()}>
              <PlayCircleOutlined aria-hidden /> Evaluate service
            </button>
            <button type="button" className="btn secondary" disabled={busy}
              title="Backend /evaluate theo key: chỉ decision chính trên engine"
              onClick={() => void onEvaluateEngine()}>
              Engine (chính)
            </button>
          </div>
          {serviceResult && (
            <div>
              {serviceResult.steps.map((step, i) => (
                <div key={step.decisionId} style={{ marginTop: 8 }}>
                  <strong>{i + 1}. {step.name}</strong>{' '}
                  <code>{step.decisionId}</code>{' '}
                  <span style={{ color: 'var(--muted)', fontSize: 12 }}>
                    rule khớp: {step.matchedRuleIds.join(', ') || '—'}
                  </span>
                  <pre>{JSON.stringify(step.outputs, null, 2)}</pre>
                </div>
              ))}
              <strong>Output gộp</strong>
              <pre>{JSON.stringify(serviceResult.outputs, null, 2)}</pre>
            </div>
          )}
          {engineResult && <pre>{engineResult}</pre>}
        </div>
      )}
    </section>
  );
}
