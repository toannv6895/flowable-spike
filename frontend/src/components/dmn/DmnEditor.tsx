import { useEffect, useMemo, useRef, useState } from 'react';
import { Input, Popover, Select } from 'antd';
import {
  CheckCircleOutlined, CopyOutlined, DeleteOutlined, DownloadOutlined,
  PlayCircleOutlined, PlusOutlined, RocketOutlined, SaveOutlined,
  SettingOutlined, UploadOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { DesignModel } from '../../api/design';
import {
  isNotFound, modelingApi, ModelingProblem, parseContent,
} from '../../api/modeling';
import { Hint, IconBtn, StatusDot, useToastNotice } from '../ui';
import { registerSaveHandler } from '../saveAll';
import {
  CanvasXmlToggle, ModelingEditMode, ModelingLockButton, ProblemsList,
  XmlCodeEditor, describeError, downloadText, parseVariables, readFileText,
  useModelingLock,
} from '../modelingShared';
import { FormApiError } from '../../formspike/api';
import {
  AGGREGATIONS, Aggregation, DMN_TYPE_REFS, DmnContent, DmnInput, DmnOutput,
  HIT_POLICIES, HitPolicy, defaultDmnContent, dmnContentToXml,
  dmnLocalProblems, dmnXmlToContent, nextDmnId, normalizeDmnContent,
} from './dmnLogic';

/**
 * Decision table editor (model type dmn) trong Design shell: sửa inline
 * inputs/outputs/rules, hit policy, validate/deploy/evaluate qua
 * /api/modeling, export/import DMN XML. Chưa có definition (404) thì
 * bắt đầu từ bảng duyệt vay mặc định, chưa lưu cho tới khi bấm Save/Deploy.
 */
export function DmnEditor({ identity, model, onDirtyChange }: {
  identity: Identity;
  model: DesignModel;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const key = model.refKey;
  const [content, setContent] = useState<DmnContent>(() => defaultDmnContent());
  const [savedSnapshot, setSavedSnapshot] = useState<string | null>(null);
  const [version, setVersion] = useState<number | null>(null);
  const [deployedVersion, setDeployedVersion] = useState<number | null>(null);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [showProblems, setShowProblems] = useState(false);
  useToastNotice(notice, error);
  const [problems, setProblems] = useState<ModelingProblem[]>([]);
  const [showEvaluate, setShowEvaluate] = useState(false);
  const [editMode, setEditMode] = useState<ModelingEditMode>('canvas');
  const [xmlText, setXmlText] = useState('');
  const [xmlBaseline, setXmlBaseline] = useState('');
  const editModeRef = useRef<ModelingEditMode>('canvas');
  editModeRef.current = editMode;
  const xmlTextRef = useRef('');
  xmlTextRef.current = xmlText;
  const [variablesText, setVariablesText] = useState(
    '{\n  "salary": 6000,\n  "riskTier": "low"\n}',
  );
  const [evalResult, setEvalResult] = useState<string | null>(null);
  const fileRef = useRef<HTMLInputElement>(null);
  const identityRef = useRef(identity);
  identityRef.current = identity;
  // Lock model như BPMN/CMMN (modeling lock API dùng chung).
  const modelingLock = useModelingLock(identity, 'dmn', key);

  const snapshot = useMemo(() => JSON.stringify(content), [content]);
  const xmlDirty = editMode === 'xml' && xmlText !== xmlBaseline;
  const dirty = savedSnapshot !== snapshot || xmlDirty;
  const localProblems = useMemo(() => dmnLocalProblems(content), [content]);

  useEffect(() => {
    onDirtyChange?.(dirty);
  }, [dirty, onDirtyChange]);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    modelingApi.getDefinition(identityRef.current, 'dmn', key)
      .then((definition) => {
        if (cancelled) return;
        const loaded = normalizeDmnContent(parseContent(definition.content))
          ?? (definition.xml ? dmnXmlToContent(definition.xml) : null)
          ?? defaultDmnContent();
        setContent(loaded);
        setSavedSnapshot(JSON.stringify(loaded));
        setVersion(definition.version);
        setDeployedVersion(null);
      })
      .catch((e: unknown) => {
        if (cancelled) return;
        if (isNotFound(e)) {
          const fallback = defaultDmnContent();
          setContent(fallback);
          setSavedSnapshot(null);
          setVersion(null);
          setNotice('Chưa có definition — Save/Deploy để tạo.');
        } else {
          setError(describeError(e));
        }
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => { cancelled = true; };
  }, [key, identity.tenant]);

  const update = (next: DmnContent) => {
    setContent(next);
    setNotice(null);
  };

  const contentRef = useRef(content);
  contentRef.current = content;
  const versionRef = useRef<number | null>(null);
  useEffect(() => { versionRef.current = version; }, [version]);
  /** Áp XML đang sửa vào bảng; lỗi parse ném ra, giữ nguyên mode XML. */
  const applyXml = (): DmnContent => {
    if (editModeRef.current !== 'xml') return contentRef.current;
    const parsed = dmnXmlToContent(xmlTextRef.current);
    if (!parsed) {
      throw new Error('XML không chứa decisionTable đọc được.');
    }
    contentRef.current = parsed;
    setContent(parsed);
    setXmlBaseline(xmlTextRef.current);
    return parsed;
  };

  const switchMode = (next: ModelingEditMode) => {
    if (next === editMode) return;
    if (next === 'xml') {
      const xml = dmnContentToXml(contentRef.current, key, model.name);
      setXmlText(xml);
      setXmlBaseline(xml);
      setEditMode('xml');
    } else {
      void run(async () => {
        applyXml();
        setEditMode('canvas');
        setNotice('Đã áp XML vào bảng.');
      });
    }
  };

  const save = async (): Promise<number> => {
    const current = applyXml();
    const xml = dmnContentToXml(current, key, model.name);
    try {
      const saved = await modelingApi.saveDefinition(identity, {
        type: 'dmn', key, name: model.name, content: current, xml,
        expectedVersion: versionRef.current ?? 0,
      });
      setSavedSnapshot(JSON.stringify(current));
      setVersion(saved.version);
      return saved.version;
    } catch (e) {
      if (e instanceof FormApiError && e.status === 409) {
        modelingLock.refresh();
        throw new Error(
          `Xung đột khi lưu (${e.errorCode}): ${e.message}`);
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
    const xml = dmnContentToXml(current, key, model.name);
    const result = await modelingApi.validate(identity, 'dmn', key, { content: current, xml });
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
    setNotice(`Đã deploy ${result.key} v${result.version} (${result.deploymentId}).`);
  };

  const onEvaluate = () => run(async () => {
    const variables = parseVariables(variablesText);
    if (dirty || deployedVersion == null) await deploy();
    const result = await modelingApi.evaluateDmn(identity, key, variables);
    setEvalResult(JSON.stringify(result, null, 2));
  });

  const onImport = async (file: File) => {
    const xml = await readFileText(file);
    const imported = dmnXmlToContent(xml);
    if (!imported) {
      setError('File không chứa decisionTable đọc được.');
      return;
    }
    update(imported);
    setNotice(`Đã import ${file.name} — Save/Deploy.`);
  };

  // --- sửa cấu trúc bảng ---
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

  return (
    <section className="card modeling-editor">
      <div className="modeling-toolbar">
        <CanvasXmlToggle mode={editMode} onMode={switchMode} canvasLabel="Bảng" />
        <Select<HitPolicy> disabled={editMode === 'xml'} value={content.hitPolicy} size="small"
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
        <span className="modeling-toolbar-spacer" />
        <StatusDot dirty={dirty} deployedVersion={deployedVersion} />
        {version != null && <span className="badge">v{version}</span>}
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
        <IconBtn label="Evaluate thử" active={showEvaluate}
          onClick={() => setShowEvaluate((v) => !v)}><PlayCircleOutlined /></IconBtn>
        <IconBtn label="Export DMN XML"
          onClick={() => downloadText(
            `${key}.dmn`,
            editMode === 'xml' ? xmlText : dmnContentToXml(content, key, model.name),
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

      {editMode === 'xml' && (
        <XmlCodeEditor value={xmlText} onChange={setXmlText}
          ariaLabel="DMN XML" />
      )}
      <div className="dmn-table-wrap"
        style={editMode === 'xml' ? { display: 'none' } : undefined}>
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
                            hint: 'Biến/biểu thức JUEL, vd salary.',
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
                            hint: 'Tên biến kết quả, vd approved.',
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
      {editMode === 'canvas' && (
        <IconBtn label="Thêm rule" onClick={() => addRule()}>
          <PlusOutlined /></IconBtn>
      )}

      {showEvaluate && (
        <div className="modeling-run-panel">
          <div className="field">
            <label htmlFor="dmn-variables">
              Variables <Hint text="Evaluate tự Save+Deploy trước nếu bảng đang sửa dở." />
            </label>
            <textarea id="dmn-variables" rows={5} value={variablesText}
              onChange={(e) => setVariablesText(e.target.value)} />
          </div>
          <button type="button" className="btn" disabled={busy}
            onClick={() => void onEvaluate()}>
            <PlayCircleOutlined aria-hidden /> Evaluate
          </button>
          {evalResult && <pre>{evalResult}</pre>}
        </div>
      )}
    </section>
  );
}
