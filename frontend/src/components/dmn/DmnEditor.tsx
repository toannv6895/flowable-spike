import { t as tr } from '../../i18n';
import { Btn } from '../../ui';
import { useEffect, useMemo, useRef, useState } from 'react';
import { Input, Popconfirm, Popover, Select, Tooltip } from 'antd';
import {
  ApartmentOutlined, CodeOutlined, CopyOutlined,
  DeleteOutlined, DownloadOutlined, PlusOutlined,
  SaveOutlined, SettingOutlined, TableOutlined,
  UploadOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { DesignModel } from '../../api/design';
import {
  isNotFound, modelingApi, ModelingProblem, parseContent,
} from '../../api/modeling';
import { Hint, IconBtn, StatusDot, toastWarning, useToastNotice } from '../ui';
import { CanonicalIcon } from '../../icons';
import { usePublishEditorVersion } from '../editorVersion';
import { registerSaveHandler } from '../saveAll';
import {
  ModelingLockButton, ToolbarOverflowMenu, ToolbarSeparator,
  XmlCodeEditor, describeError, downloadText, readFileText,
  useModelingLock,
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
  // No pre-filled sample values: an unexplained default that already
  // approves teaches nothing and can hide a case mismatch (LOW/low).
  const [inputValues, setInputValues] = useState<Record<string, string>>({});
  const [evalFieldErrors, setEvalFieldErrors] = useState<
    Record<string, string>>({});
  const [evalResult, setEvalResult] = useState<{
    outputs: Record<string, unknown>;
    warnings: string[];
    steps: { name: string; matched: string }[];
  } | null>(null);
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
  // Server problems arrive as English messages with error codes and
  // internal ids; the UI shows one short localized line per distinct
  // problem, pointing at the rule number when it can.
  const displayProblems = useMemo(() => {
    const lines = problems.map((problem) => {
      const ruleId = /rule '([^']+)'/.exec(problem.message ?? '')?.[1];
      for (const decision of dmnModel.decisions) {
        const index = decision.rules.findIndex((r) => r.id === ruleId);
        if (index >= 0) return tr('dmn.problemRuleEntry', [index + 1]);
      }
      return tr('dmn.problemGeneric');
    });
    return [...new Set([...localProblems, ...lines])];
  }, [problems, localProblems, dmnModel]);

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
          setWarning(tr('dmn.noDMNDefinitionOnTheServer404', [key])
            + tr('dmn.showingTheUnsavedDefaultTable')
            + tr('dmn.clickSaveToCreateANewDefinition'));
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
    setEvalResult(null);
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
      throw new Error(tr('dmn.xMLContainsNoReadableDecisionDecisionTable'));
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
      const changed = xmlText !== xmlBaseline;
      void run(async () => {
        applyXml();
        setView(next);
        if (changed) setNotice(tr('dmn.xMLAppliedToTheModel'));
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
        throw new Error(tr('dmn.saveConflictSimple'));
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
    setNotice(tr('dmn.savedVersion', [savedVersion]));
  });

  const onValidate = () => run(async () => {
    const current = applyXml();
    const xml = dmnModelToXml(current, key, model.name);
    const result = await modelingApi.validate(identity, 'dmn', key, {
      content: dmnModelToStoredContent(current, key), xml,
    });
    const unique = [...new Map((result.problems ?? []).map(
      (problem) => [`${problem.id}|${problem.message}`, problem],
    )).values()];
    setProblems(unique);
    setShowProblems(true);
    if (result.valid) {
      setNotice(tr('dmn.validateOk'));
    } else {
      setNotice(null);
      toastWarning(tr('common.validateFoundProblems', [unique.length]));
    }
  });

  const deploy = async (): Promise<void> => {
    // Save is its own action: deploy never silently persists edits.
    if (dirty || version == null) {
      toastWarning(tr('dmn.saveBeforeDeploy'));
      return;
    }
    try {
      const result = await modelingApi.deployDmn(identity, key);
      setDeployedVersion(result.version);
      setNotice(tr('dmn.deployedVersion', [result.version]));
    } catch {
      throw new Error(tr('dmn.deployFailed'));
    }
  };

  /** Biến đầu vào cần nhập: expression không phải output decision khác. */
  const evalInputs = useMemo(() => {
    const produced = new Set(
      dmnModel.decisions.flatMap((d) => d.outputs.map((o) => o.name)),
    );
    const seen = new Map<string, { variable: string; label: string;
      typeRef: string; example: string }>();
    for (const decision of dmnModel.decisions) {
      for (const input of decision.inputs) {
        const variable = input.expression.trim()
          .replace(/^\$\{([\s\S]*)\}$/, '$1').trim();
        if (/^[A-Za-z_$][\w$]*$/.test(variable)
          && !produced.has(variable) && !seen.has(variable)) {
          const columnIndex = decision.inputs.indexOf(input);
          const literal = decision.rules
            .map((rule) => rule.inputEntries[columnIndex]?.trim() ?? '')
            .map((entry) => /^"?([A-Za-z][\w-]*)"?$/.exec(entry)?.[1]
              ?? /^(?:>=?|<=?|=)\s*(\d+(?:\.\d+)?)$/.exec(entry)?.[1])
            .find(Boolean);
          seen.set(variable, {
            variable, label: input.label || variable,
            typeRef: input.typeRef, example: literal ?? '',
          });
        }
      }
    }
    return [...seen.values()];
  }, [dmnModel]);

  const buildVariables = (): Record<string, unknown> => {
    const variables: Record<string, unknown> = {};
    for (const field of evalInputs) {
      const raw = (inputValues[field.variable] ?? '').trim();
      if (!raw) continue;
      variables[field.variable] = field.typeRef === 'number'
        && /^-?\d+(\.\d+)?$/.test(raw) ? Number(raw)
        : field.typeRef === 'boolean' && (raw === 'true' || raw === 'false')
          ? raw === 'true' : raw;
    }
    return variables;
  };

  const warningText = (warning: string): string => {
    const [kind, detail] = warning.split(/:(.+)/).filter(Boolean);
    const label = evalInputs.find((f) => f.variable === detail)?.label
      ?? detail ?? '';
    switch (kind) {
      case 'missingInput': return tr('dmn.missingInputWarning', [label]);
      case 'invalidInput': return tr('dmn.invalidInputWarning', [label]);
      case 'hitPolicyViolation':
        return tr('dmn.hitPolicyViolationWarning', [detail]);
      case 'outputValuesMissing':
        return tr('dmn.outputValuesMissingWarning', [detail]);
      case 'aggregationTypeMismatch':
        return tr('dmn.aggregationMismatchWarning', [detail]);
      default: return tr('dmn.noResultWarning');
    }
  };

  /**
   * Một nút Đánh giá: nhiều decision thì chạy theo thứ tự phụ thuộc
   * trên nội dung đang sửa; một decision thì lưu + triển khai +
   * đánh giá thật trên máy chủ. Kết quả cũ xoá ngay khi sửa/nhập lại.
   */
  const onEvaluate = () => run(async () => {
    // Wrong-typed values are reported at the field itself, not as a
    // generic toast, and the previous result stays until a valid
    // evaluate replaces it (dmn-qa-ui-fresh-2, NN/g form errors).
    const fieldErrors: Record<string, string> = {};
    for (const field of evalInputs) {
      const raw = (inputValues[field.variable] ?? '').trim();
      if (!raw) continue;
      if (field.typeRef === 'number'
        && !/^-?\d+(\.\d+)?$/.test(raw)) {
        fieldErrors[field.variable] = tr('dmn.numberValueRequired');
      } else if (field.typeRef === 'boolean'
        && raw !== 'true' && raw !== 'false') {
        fieldErrors[field.variable] = tr('dmn.booleanValueRequired');
      }
    }
    setEvalFieldErrors(fieldErrors);
    if (Object.keys(fieldErrors).length > 0) return;
    const current = applyXml();
    const variables = buildVariables();
    const multi = current.decisions.length > 1;
    if (multi || dirty) {
      // Unsaved edits evaluate locally on what is on screen; nothing
      // is saved or deployed behind the user's back.
      const result: DecisionServiceEvaluation =
        evaluateDecisionService(current, variables);
      setEvalResult({
        outputs: result.outputs,
        warnings: result.warnings,
        steps: result.steps.map((step) => ({
          name: step.name,
          matched: step.matchedRuleIds.map((ruleId) => {
            const decision = current.decisions
              .find((d) => d.id === step.decisionId);
            const index = decision?.rules
              .findIndex((r) => r.id === ruleId) ?? -1;
            return index >= 0 ? String(index + 1) : ruleId;
          }).join(', '),
        })),
      });
      return;
    }
    try {
      const result = await modelingApi.evaluateDmn(identity, key, variables);
      const row = (result.result && typeof result.result === 'object'
        ? result.result : {}) as Record<string, unknown>;
      setEvalResult({
        outputs: row,
        warnings: result.warnings ?? [],
        steps: [],
      });
    } catch {
      throw new Error(tr('dmn.evaluateFailed'));
    }
  });

  const onImport = async (file: File) => {
    const xml = await readFileText(file);
    const imported = dmnXmlToModel(xml, key, model.name);
    if (!imported) {
      setError(tr('dmn.theFileContainsNoReadableDecisionDecisionTable'));
      return;
    }
    updateModel(imported);
    setSelectedId(primaryDecision(imported, key).id);
    setNotice(tr('dmn.imported', [imported.decisions.length]));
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
      id: nextDmnId('input'), label: tr('common.input'), expression: '', typeRef: 'string',
    }],
    rules: content.rules.map((r) => ({
      ...r, inputEntries: [...r.inputEntries, '-'],
    })),
  });
  const addOutput = () => update({
    ...content,
    outputs: [...content.outputs, {
      id: nextDmnId('output'), label: tr('common.output'), name: '', typeRef: 'string',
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
        inputEntries: content.inputs.map(() => '-'),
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
        <label>{tr('common.type')}</label>
        <Select value={typeRef} size="small" style={{ width: '100%' }}
          options={DMN_TYPE_REFS.map((t) => ({ value: t, label: t }))}
          onChange={onTypeRef} />
      </div>
      <IconBtn label={tr('dmn.deleteColumn')} danger onClick={onRemove}>
        <DeleteOutlined /></IconBtn>
    </div>
  );

  const viewToggle = (
    <span className="builder-mode-toggle" role="group" aria-label={tr('common.editMode')}>
      {([
        ['table', tr('common.table'), <TableOutlined key="t" aria-hidden />],
        ['drd', 'DRD', <ApartmentOutlined key="d" aria-hidden />],
        ['xml', 'XML', <CodeOutlined key="x" aria-hidden />],
      ] as [DmnView, string, React.ReactNode][]).map(([value, label, icon]) => (
        <Tooltip key={value} title={label}>
          <Btn variant="ghost" size="sm" aria-label={label}
            aria-pressed={view === value}
            className={view === value ? 'active' : ''}
            onClick={() => switchView(value)}>
            {icon} {label}
          </Btn>
        </Tooltip>
      ))}
    </span>
  );

  return (
    <section className="card modeling-editor dmn-editor">
      <div className="modeling-toolbar" data-region="dmn.toolbar" data-row>
        {viewToggle}
        {dmnModel.decisions.length > 1 && (
          <Select<string> disabled={view === 'xml'} value={content.id}
            size="small" aria-label={tr('common.decision')}
            title={content.name}
            style={{ minWidth: 170, maxWidth: 260 }}
            options={dmnModel.decisions.map((d) => ({
              value: d.id, label: d.name,
            }))}
            onChange={(id) => { setSelectedId(id); setView('table'); }} />
        )}
        <Btn variant="secondary" size="sm" className="builder-mini"
          disabled={view === 'xml'} aria-label={tr('dmn.addDecision')}
          onClick={() => onAddDecision(true)}>
          {tr('common.decision')}</Btn>
        <ToolbarSeparator />
        {view === 'table' && (
          <>
            {content.id !== key && (
            <Input value={content.name} size="small" style={{ width: 170 }}
              aria-label={tr('dmn.decisionName')} title={`Decision id: ${content.id}`}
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
            )}
            <label className="dmn-hit-policy-label"
              htmlFor="dmn-hit-policy">{tr('dmn.hitPolicy')}</label>
            <Select<HitPolicy> id="dmn-hit-policy"
              value={content.hitPolicy} size="small"
              aria-label={tr('dmn.hitPolicy')} title={tr('dmn.hitPolicy')} style={{ width: 150 }}
              options={HIT_POLICIES.map((p) => ({ value: p, label: p }))}
              onChange={(hitPolicy) => update({
                ...content, hitPolicy,
                aggregation: hitPolicy === 'COLLECT'
                  ? content.aggregation ?? 'SUM' : content.aggregation,
                outputs: (hitPolicy === 'PRIORITY'
                  || hitPolicy === 'OUTPUT ORDER')
                  && content.outputs.length > 0
                  && !content.outputs[0].outputValues?.length
                  ? content.outputs.map((output, i) => (i === 0 ? {
                    ...output,
                    outputValues: [...new Set(content.rules
                      .map((r) => r.outputEntries[0]?.trim())
                      .filter(Boolean))],
                  } : output))
                  : content.outputs,
              })} />
            {content.hitPolicy === 'COLLECT' && (
              <Select<Aggregation> value={content.aggregation ?? 'SUM'} size="small"
                aria-label={tr('dmn.aggregation')} title={tr('dmn.aggregation')} style={{ width: 110 }}
                options={AGGREGATIONS.map((a) => ({ value: a, label: a }))}
                onChange={(aggregation) => update({ ...content, aggregation })} />
            )}
            <Hint text={tr('dmn.hitPolicyHowMatchingRulesArePicked')} />
          </>
        )}
        <span className="modeling-toolbar-spacer" />
        <StatusDot dirty={dirty} deployedVersion={deployedVersion} />
        <ModelingLockButton lock={modelingLock.lock}
          me={identity.user || 'anonymous'} disabled={busy || loading}
          onToggle={() => void modelingLock.toggle()} />
        <Btn variant="primary" size="sm" className="builder-mini editor-save-btn"
          icon={<SaveOutlined aria-hidden />} dataIcon="save"
          aria-label={tr('common.saveDefinition')} disabled={busy || loading}
          onClick={() => void onSave()}>{tr('common.save')}</Btn>
        <input ref={fileRef} type="file" accept=".dmn,.xml" hidden
          aria-label={tr('dmn.importDMNXML')}
          onChange={(e) => {
            const file = e.target.files?.[0];
            if (file) void onImport(file);
            e.target.value = '';
          }} />
        <Btn variant="secondary" size="sm" className="builder-mini"
          disabled={busy || loading} aria-label={tr('common.validate')}
          onClick={() => void onValidate()}>
          {tr('common.validate')}
          {displayProblems.length > 0 && (
            <span className="problem-badge">{displayProblems.length}</span>
          )}</Btn>
        <Btn variant="secondary" size="sm" className="builder-mini"
          disabled={busy || loading} aria-label={tr('common.deploy')}
          onClick={() => void run(deploy)}>
          {tr('common.deploy')}</Btn>
        <Btn variant="secondary" size="sm"
          className={`builder-mini toolbar-run-btn dmn-evaluate-btn${showEvaluate ? ' active' : ''}`}
          aria-label={tr('dmn.evaluateDecisionService')}
          aria-pressed={showEvaluate}
          onClick={() => setShowEvaluate((v) => !v)}>
          {tr('dmn.evaluateService')}
        </Btn>
        <ToolbarOverflowMenu label={tr('work.moreActions')} items={[
          { key: 'export', label: tr('dmn.exportDMNXMLAllDecisionsDRDDI'),
            icon: <DownloadOutlined aria-hidden />,
            onClick: () => downloadText(
              `${key}.dmn`,
              view === 'xml' ? xmlText
                : dmnModelToXml(dmnModel, key, model.name),
            ) },
          { key: 'import', label: tr('dmn.importDMNXML'),
            icon: <UploadOutlined aria-hidden />,
            onClick: () => fileRef.current?.click() },
          { key: 'deleteDecision', label: tr('dmn.deleteSelectedDecision'),
            danger: true,
            disabled: view === 'xml' || dmnModel.decisions.length <= 1,
            icon: <DeleteOutlined aria-hidden />,
            onClick: onRemoveDecision },
        ]} />
      </div>

      {showProblems && displayProblems.length > 0 && (
        <ul className="modeling-problems" aria-label={tr('common.problems')}>
          {displayProblems.map((line) => (
            <li key={line} className="error">{line}</li>
          ))}
        </ul>
      )}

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
      <div className="dmn-table-wrap" data-region="dmn.table"
        style={view !== 'table' ? { display: 'none' } : undefined}>
        <table className="dmn-table">
          <thead>
            <tr>
              <th aria-label={tr('common.rule')} />
              {content.inputs.map((input) => (
                <th key={input.id} className="dmn-input-col">
                  <span className="dmn-col-head">
                    <Input value={input.label} size="small" variant="borderless"
                      aria-label={tr('dmn.inputColumnLabel', [input.label || input.id])}
                      onChange={(e) => patchInput(input.id, { label: e.target.value })} />
                    <Popover trigger="click" title={tr('common.input')}
                      content={columnSettings(
                        [
                          {
                            label: tr('common.label'), value: input.label,
                            hint: tr('dmn.columnDisplayName'),
                            onChange: (label) => patchInput(input.id, { label }),
                          },
                          {
                            label: tr('common.expression'), value: input.expression,
                            hint: tr('dmn.jUELVariableExpressionEGSalaryMatching'),
                            onChange: (expression) => patchInput(input.id, { expression }),
                          },
                          {
                            label: tr('dmn.recordType'),
                            value: input.recordType ?? '',
                            hint: tr('dmn.recordBindingHint'),
                            onChange: (recordType) => patchInput(
                              input.id,
                              { recordType: recordType || undefined }),
                          },
                          {
                            label: tr('dmn.recordIdVariable'),
                            value: input.recordIdVariable ?? '',
                            hint: tr('dmn.recordIdVariableHint'),
                            onChange: (recordIdVariable) => patchInput(
                              input.id, {
                                recordIdVariable:
                                  recordIdVariable || undefined,
                              }),
                          },
                          {
                            label: tr('dmn.recordField'),
                            value: input.recordField ?? '',
                            hint: tr('dmn.recordFieldHint'),
                            onChange: (recordField) => patchInput(
                              input.id,
                              { recordField: recordField || undefined }),
                          },
                        ],
                        input.typeRef,
                        (typeRef) => patchInput(input.id, { typeRef }),
                        () => removeInput(input.id),
                      )}>
                      <span><IconBtn label={tr('dmn.configureInput', [input.label || input.id])}>
                        <SettingOutlined />
                      </IconBtn></span>
                    </Popover>
                  </span>
                  <code className="dmn-col-expr">{input.expression || '—'}</code>
                </th>
              ))}
              <th className="dmn-add-col">
                <Btn variant="secondary" size="sm" className="builder-mini"
                  style={{ minWidth: 'max-content' }}
                  aria-label={tr('dmn.addInput')} onClick={addInput}>
                  {tr('common.input')}</Btn>
              </th>
              {content.outputs.map((output, outputIndex) => (
                <th key={output.id} className="dmn-output-col">
                  <span className="dmn-col-head">
                    <Input value={output.label} size="small" variant="borderless"
                      aria-label={tr('dmn.outputColumnLabel', [output.label || output.id])}
                      onChange={(e) => patchOutput(output.id, { label: e.target.value })} />
                    <Popover trigger="click" title={tr('common.output')}
                      content={columnSettings(
                        [
                          {
                            label: tr('common.label'), value: output.label,
                            hint: tr('dmn.columnDisplayName'),
                            onChange: (label) => patchOutput(output.id, { label }),
                          },
                          {
                            label: tr('common.name60f6'), value: output.name,
                            hint: tr('dmn.resultVariableNameEGApprovedLater'),
                            onChange: (name) => patchOutput(output.id, { name }),
                          },
                        ],
                        output.typeRef,
                        (typeRef) => patchOutput(output.id, { typeRef }),
                        () => removeOutput(output.id),
                      )}>
                      <span><IconBtn label={tr('dmn.configureOutput', [output.label || output.id])}>
                        <SettingOutlined />
                      </IconBtn></span>
                    </Popover>
                  </span>
                  <code className="dmn-col-expr">{output.name || '—'}</code>
                  {outputIndex === 0
                    && (content.hitPolicy === 'PRIORITY'
                      || content.hitPolicy === 'OUTPUT ORDER') && (
                    <span className="dmn-output-values">
                      <label>{tr('dmn.outputValues')}{' '}
                        <Hint text={tr('dmn.outputValuesHint')} /></label>
                      <Input size="small"
                        aria-label={tr('dmn.outputValues')}
                        value={(output.outputValues ?? []).join(', ')}
                        onChange={(e) => patchOutput(output.id, {
                          outputValues: e.target.value.split(',')
                            .map((v) => v.trim()).filter(Boolean),
                        })} />
                    </span>
                  )}
                </th>
              ))}
              <th className="dmn-add-col">
                <Btn variant="secondary" size="sm" className="builder-mini"
                  style={{ minWidth: 'max-content' }}
                  aria-label={tr('dmn.addOutput')} onClick={addOutput}>
                  {tr('common.output')}</Btn>
              </th>
              <th aria-label={tr('dmn.ruleActions')} />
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
                      aria-label={tr('dmn.ruleInputEntry', [ruleIndex + 1, cellIndex + 1])}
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
                      aria-label={tr('dmn.ruleOutputEntry', [ruleIndex + 1, cellIndex + 1])}
                      onChange={(e) => patchCell(
                        ruleIndex, 'outputEntries', cellIndex, e.target.value,
                      )} />
                  </td>
                ))}
                <td className="dmn-add-col" />
                <td>
                  <span className="row" style={{ flexWrap: 'nowrap', gap: 4 }}>
                    <IconBtn label={tr('dmn.duplicateRule', [ruleIndex + 1])}
                      onClick={() => addRule(ruleIndex)}><CopyOutlined /></IconBtn>
                    <Popconfirm
                      title={tr('dmn.deleteRuleConfirm', [ruleIndex + 1])}
                      okButtonProps={{ danger: true }}
                      onConfirm={() => update({
                        ...content,
                        rules: content.rules.filter((r) => r.id !== rule.id),
                      })}>
                      <span><IconBtn
                        label={tr('dmn.deleteRule', [ruleIndex + 1])} danger>
                        <DeleteOutlined /></IconBtn></span>
                    </Popconfirm>
                  </span>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {view === 'table' && (
        <Btn variant="secondary" size="sm" className="builder-mini"
          onClick={() => addRule()}>
          {tr('common.addRule')}
        </Btn>
      )}

      {showEvaluate && (
        <div className="modeling-run-panel">
          {/* Decision-service wiring only matters with several
              decisions; one decision evaluates directly
              (dmn-qa-ui-fresh-4, progressive disclosure). */}
          {dmnModel.decisions.length > 1 && (<>
          <div className="field">
            <label>
              {tr('dmn.outputDecision')}{' '}
              <Hint text={tr('dmn.decisionExportingTheServiceOutputDependenciesRun')} />
            </label>
            <Select<string[]> mode="multiple" size="small"
              style={{ width: '100%', maxWidth: 520 }}
              aria-label={tr('dmn.outputDecision')}
              value={dmnModel.decisionService.outputDecisionIds}
              options={dmnModel.decisions.map((d) => ({
                value: d.id, label: d.name,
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
              {tr('common.inputMapping')}{' '}
              <Hint text={tr('dmn.assignASourceVariableInThePool')} />
            </label>
            {dmnModel.decisionService.inputMappings.map((mapping) => (
              <div key={mapping.id} className="row"
                style={{ gap: 4, alignItems: 'center', marginBottom: 4 }}>
                <Select<string> size="small" style={{ width: 170 }}
                  aria-label={tr('dmn.mappingTargetDecision')}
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
                  aria-label={tr('dmn.mappingTargetVariable')} placeholder={tr('dmn.targetVariable')}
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
                <CanonicalIcon action="arrowLeft" context="inline" />
                <Input size="small" style={{ width: 140 }}
                  aria-label={tr('dmn.mappingSourceVariable')} placeholder={tr('dmn.sourceVariable')}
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
                <IconBtn label={tr('dmn.deleteMapping')} danger onClick={() => updateModel({
                  ...dmnModel,
                  decisionService: {
                    ...dmnModel.decisionService,
                    inputMappings: dmnModel.decisionService.inputMappings
                      .filter((m) => m.id !== mapping.id),
                  },
                })}><DeleteOutlined /></IconBtn>
              </div>
            ))}
            <IconBtn label={tr('dmn.addInputMapping')} onClick={() => updateModel({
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
          </>)}
          <div className="dmn-eval-inputs">
            {evalInputs.map((field) => (
              <div className="field" key={field.variable}>
                <label htmlFor={`dmn-input-${field.variable}`}>
                  {field.label}
                </label>
                <Input id={`dmn-input-${field.variable}`} size="small"
                  placeholder={field.example
                    ? tr('dmn.exampleValue', [field.example]) : undefined}
                  inputMode={field.typeRef === 'number'
                    ? 'decimal' : undefined}
                  status={evalFieldErrors[field.variable]
                    ? 'error' : undefined}
                  aria-invalid={evalFieldErrors[field.variable]
                    ? true : undefined}
                  aria-describedby={evalFieldErrors[field.variable]
                    ? `dmn-input-${field.variable}-error` : undefined}
                  value={inputValues[field.variable] ?? ''}
                  onChange={(e) => {
                    setInputValues({
                      ...inputValues, [field.variable]: e.target.value,
                    });
                    setEvalFieldErrors((errors) => {
                      const next = { ...errors };
                      delete next[field.variable];
                      return next;
                    });
                  }} />
                {evalFieldErrors[field.variable] && (
                  <p className="dmn-field-error" role="alert"
                    id={`dmn-input-${field.variable}-error`}>
                    {evalFieldErrors[field.variable]}
                  </p>
                )}
              </div>
            ))}
          </div>
          <div className="row" style={{ gap: 8, marginTop: 8 }}>
            <Btn variant="primary" size="sm" disabled={busy}
              onClick={() => void onEvaluate()}>
              {tr('dmn.evaluateService')}
            </Btn>
          </div>
          {evalResult && (
            <div className="dmn-eval-result" aria-live="polite">
              {evalResult.warnings.map((warning) => (
                <p key={warning} className="dmn-eval-warning">
                  {warningText(warning)}
                </p>
              ))}
              {Object.keys(evalResult.outputs).length > 0 && (
                <table className="dmn-result-table">
                  <tbody>
                    {Object.entries(evalResult.outputs).map(
                      ([name, value]) => {
                        const column = dmnModel.decisions
                          .flatMap((d) => d.outputs)
                          .find((o) => o.name === name);
                        return (
                          <tr key={name}>
                            <th>{column?.label || name}</th>
                            <td>{Array.isArray(value)
                              ? value.map((item) => (item
                                  && typeof item === 'object'
                                ? Object.values(item).join(' · ')
                                : String(item))).join(', ')
                              : typeof value === 'boolean'
                                ? (value
                                  ? <CanonicalIcon action="check"
                                      context="status" />
                                  : '—')
                                : String(value ?? '—')}</td>
                          </tr>
                        );
                      },
                    )}
                  </tbody>
                </table>
              )}
              {evalResult.steps.length > 1 && (
                <p className="dmn-eval-steps">
                  {evalResult.steps.map((step) => `${step.name}`
                    + (step.matched
                      ? ` (${tr('dmn.matchingRules')} ${step.matched})`
                      : '')).join(' → ')}
                </p>
              )}
            </div>
          )}
        </div>
      )}
    </section>
  );
}
