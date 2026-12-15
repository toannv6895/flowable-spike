import {
  DragEvent,
  useCallback,
  useDeferredValue,
  useEffect,
  useRef,
  useState,
} from 'react';
import { Identity } from '../api/types';
import { normalizeDatasource, parseFormDefinition } from '../formspike/adapter';
import { describeError, FormApiError, workApi } from '../formspike/api';
import {
  buildSimpleCondition,
  collectVariables,
  createComponent,
  createOutcome,
  duplicateComponent,
  findComponent,
  insertComponent,
  isComplexCondition,
  localizedValue,
  moveComponent,
  PALETTE,
  parseSimpleCondition,
  removeComponent,
  removeOutcome,
  SIMPLE_CONDITION_OPS,
  SimpleConditionOp,
  uniqueId,
  updateComponent,
  updateOutcome,
  withLocalizedValue,
} from '../formspike/builder';
import { AmisEnvHandlers } from '../formspike/env';
import {
  extractProblems,
  FormDefinitionSummary,
  FormProblem,
  normalizeFormDefinition,
} from '../formspike/normalize';
import {
  ComponentType,
  Condition,
  Datasource,
  FormComponent,
  FormSchema,
  isDisplayComponent,
  Locale,
  PickerKind,
  resolveLabel,
} from '../formspike/schema';
import { AmisFormView } from './AmisFormView';
import { FormProblems } from './FormProblems';

// Builder kéo-thả tự xây trên schema riêng (KHÔNG amis-editor: editor đó sửa
// amis schema, còn nguồn sự thật ở đây là schema của mình). HTML5 drag-drop
// thuần, không thêm dependency.
// WYSIWYG: danh sách canvas kéo-thả nằm cạnh/trên preview amis thật
// (AmisFormView qua adapter) cập nhật trực tiếp — không overlay lên DOM của
// amis vì DOM đó do renderer sinh ra, overlay theo tọa độ sẽ vỡ khi amis
// đổi layout/theme. Canvas là nơi chọn/sắp xếp, preview là bản render thật.

type DragPayload =
  | { kind: 'palette'; type: ComponentType }
  | { kind: 'move'; id: string; from: number };

export interface FormBuilderProps {
  identity: Identity;
  locale: Locale;
  /** Schema đang sửa do panel cha giữ (controlled) để chuyển tab
   *  Chạy/Builder không mất bản sửa dở khi component unmount. */
  schema: FormSchema;
  onSchemaChange: (schema: FormSchema, options?: { dirty?: boolean }) => void;
  handlers?: AmisEnvHandlers;
  onDeployed?: (schema: FormSchema, version: unknown) => void;
}

export function FormBuilder({
  identity, locale, schema, onSchemaChange, handlers, onDeployed,
}: FormBuilderProps) {
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [mode, setMode] = useState<'drag' | 'json'>('drag');
  const [editorText, setEditorText] = useState('');
  const [jsonError, setJsonError] = useState<string | null>(null);
  const [definitions, setDefinitions] = useState<FormDefinitionSummary[]>([]);
  const [openKey, setOpenKey] = useState('');
  const [newKey, setNewKey] = useState('');
  const [newName, setNewName] = useState('');
  const [problems, setProblems] = useState<FormProblem[] | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [dropIndex, setDropIndex] = useState<number | null>(null);
  const dragRef = useRef<DragPayload | null>(null);

  const previewSchema = useDeferredValue(schema);
  const selected = findComponent(schema.components, selectedId);
  const variables = collectVariables(schema.components);

  const refreshDefinitions = useCallback(async () => {
    try {
      const list = await workApi.listFormDefinitions(identity);
      setDefinitions(list);
      setOpenKey((current) => current || list[0]?.key || '');
    } catch (error) {
      setMessage(`Tải danh sách definition (GET /api/forms) thất bại: ${describeError(error)}`);
    }
  }, [identity]);

  useEffect(() => {
    void refreshDefinitions();
  }, [refreshDefinitions]);

  const applySchema = (next: FormSchema) => onSchemaChange(next, { dirty: true });
  const applyComponents = (components: FormComponent[]) =>
    applySchema({ ...schema, components });
  const patchSelected = (patch: Partial<FormComponent>) => {
    if (selected) {
      applyComponents(updateComponent(schema.components, selected.id, patch));
    }
  };

  const addFromPalette = (type: ComponentType, index = schema.components.length) => {
    const component = createComponent(type, schema.components);
    applyComponents(insertComponent(schema.components, component, index));
    setSelectedId(component.id);
  };

  const onDropAt = (index: number) => {
    const drag = dragRef.current;
    dragRef.current = null;
    setDropIndex(null);
    if (!drag) {
      return;
    }
    if (drag.kind === 'palette') {
      addFromPalette(drag.type, index);
    } else {
      // index là điểm chèn trong mảng gốc; moveComponent nhận vị trí cuối.
      const target = drag.from < index ? index - 1 : index;
      applyComponents(moveComponent(schema.components, drag.from, target));
      setSelectedId(drag.id);
    }
  };

  const startDrag = (event: DragEvent, payload: DragPayload) => {
    dragRef.current = payload;
    event.dataTransfer.effectAllowed = payload.kind === 'palette' ? 'copy' : 'move';
    // Firefox cần setData mới bắt đầu kéo.
    event.dataTransfer.setData('text/plain', JSON.stringify(payload));
  };

  const openDefinition = async () => {
    if (!openKey) return;
    setBusy(true);
    setMessage(null);
    try {
      const payload = await workApi.getFormDefinition(identity, openKey);
      const definition = normalizeFormDefinition(payload, openKey);
      if (!definition) {
        setMessage(`Definition ${openKey}: backend trả payload không có components[].`);
        return;
      }
      onSchemaChange(definition, { dirty: false });
      setSelectedId(null);
      setProblems(null);
      const version = (payload as { version?: unknown })?.version;
      setMessage(`Đã mở ${openKey} v${version ?? '?'} từ backend để sửa.`);
    } catch (error) {
      setMessage(`Mở definition ${openKey} thất bại: ${describeError(error)}`);
    } finally {
      setBusy(false);
    }
  };

  const createNew = () => {
    const key = newKey.trim();
    if (!key) {
      setMessage('Nhập key cho form mới trước khi tạo.');
      return;
    }
    const name = newName.trim() || key;
    const blank: FormSchema = {
      key,
      name: { vi: name, en: name },
      components: [createComponent('text', [])],
      outcomes: [{ value: 'submit', label: { vi: 'Gửi', en: 'Submit' }, primary: true }],
    };
    applySchema(blank);
    setSelectedId(blank.components[0].id);
    setProblems(null);
    setMessage(`Đã tạo form mới "${key}" ở local. Deploy để lưu version đầu tiên `
      + '(nếu key đã tồn tại, deploy sẽ tạo version mới của key đó).');
  };

  const validate = async () => {
    setBusy(true);
    setMessage(null);
    try {
      const body = await workApi.validateFormDefinition(identity, schema);
      const found = extractProblems(body);
      setProblems(found);
      setMessage(found.length === 0 ? 'Definition hợp lệ.' : null);
    } catch (error) {
      if (error instanceof FormApiError && error.problems.length > 0) {
        setProblems(error.problems);
        setMessage(`Validate không đạt (HTTP ${error.status}).`);
      } else {
        setProblems(null);
        setMessage(`Validate thất bại: ${describeError(error)}`);
      }
    } finally {
      setBusy(false);
    }
  };

  const deploy = async () => {
    setBusy(true);
    setMessage(null);
    try {
      const body = await workApi.deployFormDefinition(identity, schema);
      const deployed = normalizeFormDefinition(body, schema.key) ?? schema;
      const version = (body as { version?: unknown })?.version;
      onSchemaChange(deployed, { dirty: false });
      setProblems([]);
      setMessage(`Đã deploy ${deployed.key} version ${version ?? 'mới'}.`);
      onDeployed?.(deployed, version);
      void refreshDefinitions();
    } catch (error) {
      if (error instanceof FormApiError && error.problems.length > 0) {
        setProblems(error.problems);
      }
      setMessage(`Deploy thất bại: ${describeError(error)}`);
    } finally {
      setBusy(false);
    }
  };

  const switchMode = (next: 'drag' | 'json') => {
    if (next === 'json') {
      setEditorText(JSON.stringify(schema, null, 2));
      setJsonError(null);
    }
    setMode(next);
  };

  return (
    <div>
      <div className="row" style={{ marginBottom: 10 }}>
        <div className="tabs" style={{ marginBottom: 0 }}>
          <button type="button" className={`tab${mode === 'drag' ? ' active' : ''}`}
            onClick={() => switchMode('drag')}>Kéo-thả</button>
          <button type="button" className={`tab${mode === 'json' ? ' active' : ''}`}
            onClick={() => switchMode('json')}>JSON (nâng cao)</button>
        </div>
        <select aria-label="Definition có sẵn" style={{ width: 240 }}
          value={openKey} onChange={(event) => setOpenKey(event.target.value)}>
          <option value="">— definition có sẵn —</option>
          {definitions.map((definition) => (
            <option key={definition.key} value={definition.key}>
              {definition.key}
              {definition.version !== undefined ? ` v${definition.version}` : ''}
              {` · ${resolveLabel(definition.name, locale)}`}
            </option>
          ))}
        </select>
        <button type="button" className="btn secondary" disabled={busy || !openKey}
          onClick={() => void openDefinition()}>Mở để sửa</button>
        <button type="button" className="btn secondary" disabled={busy}
          onClick={() => void refreshDefinitions()}>Tải lại danh sách</button>
      </div>
      <div className="row" style={{ marginBottom: 10 }}>
        <input aria-label="Key form mới" placeholder="key form mới (vd: leaveRequest)"
          style={{ width: 240 }} value={newKey}
          onChange={(event) => setNewKey(event.target.value)} />
        <input aria-label="Tên form mới" placeholder="Tên form mới"
          style={{ width: 240 }} value={newName}
          onChange={(event) => setNewName(event.target.value)} />
        <button type="button" className="btn secondary" onClick={createNew}>
          Tạo form mới
        </button>
      </div>
      <div className="grid-3" style={{ marginBottom: 10 }}>
        <div className="field">
          <label htmlFor="builder-key">Key</label>
          <input id="builder-key" value={schema.key}
            onChange={(event) => applySchema({ ...schema, key: event.target.value })} />
        </div>
        <div className="field">
          <label htmlFor="builder-name-vi">Tên (VI)</label>
          <input id="builder-name-vi" value={localizedValue(schema.name, 'vi')}
            onChange={(event) => applySchema({
              ...schema, name: withLocalizedValue(schema.name, 'vi', event.target.value),
            })} />
        </div>
        <div className="field">
          <label htmlFor="builder-name-en">Tên (EN)</label>
          <input id="builder-name-en" value={localizedValue(schema.name, 'en')}
            onChange={(event) => applySchema({
              ...schema, name: withLocalizedValue(schema.name, 'en', event.target.value),
            })} />
        </div>
      </div>

      {mode === 'json' ? (
        <div>
          <textarea value={editorText} spellCheck={false} rows={24}
            style={{ width: '100%', fontFamily: 'monospace', fontSize: 12 }}
            onChange={(event) => {
              setEditorText(event.target.value);
              const parsed = parseFormDefinition(event.target.value);
              setJsonError(parsed.error);
              if (parsed.schema) {
                applySchema(parsed.schema);
              }
            }} />
          {jsonError && (
            <div className="alert error" style={{ marginTop: 10 }}>
              {jsonError} Preview giữ bản hợp lệ gần nhất.
            </div>
          )}
        </div>
      ) : (
        <div className="builder-layout">
          <div className="builder-palette">
            <h3 style={{ marginTop: 0 }}>Palette</h3>
            <p className="muted" style={{ fontSize: 12 }}>
              Kéo vào canvas, hoặc bấm để thêm cuối form.
            </p>
            {PALETTE.map((item) => (
              <button key={item.type} type="button" className="builder-palette-item"
                draggable
                onDragStart={(event) => startDrag(event, { kind: 'palette', type: item.type })}
                onDragEnd={() => { dragRef.current = null; setDropIndex(null); }}
                onClick={() => addFromPalette(item.type)}>
                {resolveLabel(item.label, locale)}
                <code className="muted"> {item.type}</code>
              </button>
            ))}
          </div>

          <div>
            <h3 style={{ marginTop: 0 }}>Canvas ({schema.components.length} component)</h3>
            <div className="builder-canvas"
              onDragOver={(event) => {
                event.preventDefault();
                if (event.target === event.currentTarget) {
                  setDropIndex(schema.components.length);
                }
              }}
              onDrop={(event) => {
                event.preventDefault();
                onDropAt(dropIndex ?? schema.components.length);
              }}
              onDragLeave={(event) => {
                if (event.target === event.currentTarget) setDropIndex(null);
              }}>
              {schema.components.length === 0 && (
                <p className="muted">Canvas trống — kéo component từ palette vào đây.</p>
              )}
              {schema.components.map((component, index) => (
                <div key={component.id}
                  className={`builder-item${component.id === selectedId ? ' selected' : ''}`
                    + `${dropIndex === index ? ' drop-before' : ''}`
                    + `${dropIndex === index + 1 && index === schema.components.length - 1
                      ? ' drop-after' : ''}`}
                  draggable
                  onDragStart={(event) => {
                    event.stopPropagation();
                    startDrag(event, { kind: 'move', id: component.id, from: index });
                  }}
                  onDragEnd={() => { dragRef.current = null; setDropIndex(null); }}
                  onDragOver={(event) => {
                    event.preventDefault();
                    event.stopPropagation();
                    const rect = event.currentTarget.getBoundingClientRect();
                    setDropIndex(
                      event.clientY < rect.top + rect.height / 2 ? index : index + 1);
                  }}
                  onDrop={(event) => {
                    event.preventDefault();
                    event.stopPropagation();
                    const rect = event.currentTarget.getBoundingClientRect();
                    onDropAt(event.clientY < rect.top + rect.height / 2 ? index : index + 1);
                  }}
                  onClick={() => setSelectedId(component.id)}>
                  <span className="builder-grip" aria-hidden>⋮⋮</span>
                  <span className="badge">{component.type}</span>
                  <span className="builder-item-label">
                    {resolveLabel(component.label, locale) || '(không nhãn)'}
                    {component.required ? ' *' : ''}
                  </span>
                  {component.variable
                    ? <code className="muted">{component.variable}</code>
                    : <span className="muted">(display)</span>}
                  {(component.visibleWhen || component.requiredWhen) && (
                    <span className="badge">điều kiện</span>
                  )}
                  <span className="builder-item-actions">
                    <button type="button" className="btn secondary builder-mini"
                      title="Nhân bản"
                      onClick={(event) => {
                        event.stopPropagation();
                        const result = duplicateComponent(schema.components, component.id);
                        applyComponents(result.components);
                        setSelectedId(result.duplicateId);
                      }}>Nhân bản</button>
                    <button type="button" className="btn danger builder-mini"
                      title="Xoá"
                      onClick={(event) => {
                        event.stopPropagation();
                        applyComponents(removeComponent(schema.components, component.id));
                        if (selectedId === component.id) setSelectedId(null);
                      }}>Xoá</button>
                  </span>
                  {component.type === 'subform' && (
                    <div className="muted" style={{ flexBasis: '100%', fontSize: 12 }}>
                      {(component.components ?? [])
                        .map((child) => `${child.type}:${child.variable ?? ''}`)
                        .join(' · ') || '(chưa có component con)'}
                      {component.repeat ? ' · repeat' : ''}
                    </div>
                  )}
                </div>
              ))}
            </div>

            <h3>Outcome</h3>
            {schema.outcomes.map((outcome, index) => (
              <div key={index} className="builder-outcome">
                <input aria-label="Outcome value" value={outcome.value}
                  onChange={(event) => applySchema({
                    ...schema,
                    outcomes: updateOutcome(schema.outcomes, index,
                      { value: event.target.value }),
                  })} />
                <input aria-label="Outcome label VI"
                  value={localizedValue(outcome.label, 'vi')} placeholder="Label VI"
                  onChange={(event) => applySchema({
                    ...schema,
                    outcomes: updateOutcome(schema.outcomes, index,
                      { label: withLocalizedValue(outcome.label, 'vi', event.target.value) }),
                  })} />
                <input aria-label="Outcome label EN"
                  value={localizedValue(outcome.label, 'en')} placeholder="Label EN"
                  onChange={(event) => applySchema({
                    ...schema,
                    outcomes: updateOutcome(schema.outcomes, index,
                      { label: withLocalizedValue(outcome.label, 'en', event.target.value) }),
                  })} />
                <label className="builder-check">
                  <input type="checkbox" checked={Boolean(outcome.primary)}
                    onChange={(event) => applySchema({
                      ...schema,
                      outcomes: updateOutcome(schema.outcomes, index,
                        { primary: event.target.checked || undefined }),
                    })} /> primary
                </label>
                <label className="builder-check">
                  <input type="checkbox" checked={Boolean(outcome.ignoreValidation)}
                    onChange={(event) => applySchema({
                      ...schema,
                      outcomes: updateOutcome(schema.outcomes, index,
                        { ignoreValidation: event.target.checked || undefined }),
                    })} /> bỏ qua validation
                </label>
                <button type="button" className="btn danger builder-mini"
                  onClick={() => applySchema({
                    ...schema, outcomes: removeOutcome(schema.outcomes, index),
                  })}>Xoá</button>
              </div>
            ))}
            <button type="button" className="btn secondary"
              onClick={() => applySchema({
                ...schema, outcomes: [...schema.outcomes, createOutcome(schema.outcomes)],
              })}>
              Thêm outcome
            </button>
          </div>

          <div className="builder-properties">
            <h3 style={{ marginTop: 0 }}>Thuộc tính</h3>
            {selected ? (
              <PropertyPanel
                component={selected}
                allComponents={schema.components}
                variables={variables.filter((v) => v !== selected.variable)}
                onPatch={patchSelected}
              />
            ) : (
              <p className="muted">Bấm một component trên canvas để sửa thuộc tính.</p>
            )}
          </div>
        </div>
      )}

      <div className="row" style={{ marginTop: 14 }}>
        <button type="button" className="btn secondary" disabled={busy}
          onClick={() => void validate()}>Validate</button>
        <button type="button" className="btn" disabled={busy}
          onClick={() => void deploy()}>Deploy version mới</button>
        <span className="muted" style={{ fontSize: 12 }}>
          Validate POST /api/forms/{'{key}'}/validate · Deploy PUT /api/forms/{'{key}'}
        </span>
      </div>
      {message && <div className="alert info" style={{ marginTop: 10 }}>{message}</div>}
      {problems !== null && problems.length > 0 && (
        <div className="alert error" style={{ marginTop: 10 }}>
          Problems:
          <FormProblems problems={problems} />
        </div>
      )}

      <h3>Preview (amis, cập nhật trực tiếp)</h3>
      <AmisFormView
        key={`builder-preview-${locale}-${identity.tenant}-${identity.user}-${identity.groups}`}
        identity={identity}
        schema={previewSchema}
        locale={locale}
        handlers={handlers}
      />
    </div>
  );
}

function PropertyPanel({ component, allComponents, variables, onPatch }: {
  component: FormComponent;
  allComponents: FormComponent[];
  variables: string[];
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const display = isDisplayComponent(component.type);
  const hasPlaceholder = ['text', 'textarea', 'number', 'date', 'select']
    .includes(component.type);
  return (
    <div>
      <p className="muted" style={{ marginTop: 0 }}>
        <span className="badge">{component.type}</span> <code>{component.id}</code>
        {display ? ' · display, không bind variable' : ''}
      </p>
      {!display && (
        <div className="field">
          <label htmlFor="prop-variable">Variable</label>
          <input id="prop-variable" value={component.variable ?? ''}
            onChange={(event) => onPatch({ variable: event.target.value })} />
        </div>
      )}
      <div className="grid-2">
        <div className="field">
          <label htmlFor="prop-label-vi">Label (VI)</label>
          <input id="prop-label-vi" value={localizedValue(component.label, 'vi')}
            onChange={(event) => onPatch({
              label: withLocalizedValue(component.label, 'vi', event.target.value),
            })} />
        </div>
        <div className="field">
          <label htmlFor="prop-label-en">Label (EN)</label>
          <input id="prop-label-en" value={localizedValue(component.label, 'en')}
            onChange={(event) => onPatch({
              label: withLocalizedValue(component.label, 'en', event.target.value),
            })} />
        </div>
      </div>
      {hasPlaceholder && (
        <div className="grid-2">
          <div className="field">
            <label htmlFor="prop-ph-vi">Placeholder (VI)</label>
            <input id="prop-ph-vi" value={localizedValue(component.placeholder, 'vi')}
              onChange={(event) => onPatch({
                placeholder: withLocalizedValue(component.placeholder, 'vi', event.target.value),
              })} />
          </div>
          <div className="field">
            <label htmlFor="prop-ph-en">Placeholder (EN)</label>
            <input id="prop-ph-en" value={localizedValue(component.placeholder, 'en')}
              onChange={(event) => onPatch({
                placeholder: withLocalizedValue(component.placeholder, 'en', event.target.value),
              })} />
          </div>
        </div>
      )}
      {!display && component.type !== 'hidden' && (
        <label className="builder-check" style={{ marginBottom: 12 }}>
          <input type="checkbox" checked={Boolean(component.required)}
            onChange={(event) => onPatch({ required: event.target.checked || undefined })} />
          Bắt buộc (required)
        </label>
      )}
      {component.type === 'userPicker' && (
        <div className="field">
          <label htmlFor="prop-picker">Loại picker</label>
          <select id="prop-picker" value={component.pickerKind ?? 'userGroup'}
            onChange={(event) => onPatch({ pickerKind: event.target.value as PickerKind })}>
            <option value="user">User</option>
            <option value="group">Group</option>
            <option value="userGroup">User + Group</option>
          </select>
        </div>
      )}
      {component.type === 'file' && (
        <div className="grid-2">
          <div className="field">
            <label htmlFor="prop-accept">Accept</label>
            <input id="prop-accept" value={component.accept ?? ''}
              placeholder=".pdf,.png"
              onChange={(event) => onPatch({ accept: event.target.value || undefined })} />
          </div>
          <div className="field">
            <label htmlFor="prop-maxsize">Max size (byte)</label>
            <input id="prop-maxsize" type="number" value={component.maxSize ?? ''}
              onChange={(event) => onPatch({
                maxSize: event.target.value ? Number(event.target.value) : undefined,
              })} />
          </div>
        </div>
      )}
      {(component.type === 'select' || component.type === 'radio') && (
        <DatasourceEditor component={component} onPatch={onPatch} />
      )}
      {component.type === 'subform' && (
        <SubformChildrenEditor
          component={component} allComponents={allComponents} onPatch={onPatch} />
      )}
      <ConditionEditor title="Hiện khi (visibleWhen)" condition={component.visibleWhen}
        variables={variables}
        onChange={(condition) => onPatch({ visibleWhen: condition })} />
      {!display && (
        <ConditionEditor title="Bắt buộc khi (requiredWhen)"
          condition={component.requiredWhen} variables={variables}
          onChange={(condition) => onPatch({ requiredWhen: condition })} />
      )}
    </div>
  );
}

function DatasourceEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const datasource = normalizeDatasource(component.datasource);
  const kind = datasource?.type ?? '';
  const setDatasource = (next: Datasource | undefined) => onPatch({ datasource: next });
  return (
    <div className="field">
      <label htmlFor="prop-ds-kind">Datasource</label>
      <select id="prop-ds-kind" value={kind}
        onChange={(event) => {
          const next = event.target.value;
          if (next === '') setDatasource(undefined);
          else if (next === 'static') {
            setDatasource(datasource?.type === 'static' ? datasource : {
              type: 'static',
              options: [{ label: { vi: 'Lựa chọn 1', en: 'Option 1' }, value: 'option1' }],
            });
          } else if (next === 'masterData') {
            setDatasource({ type: 'masterData', collectionKey: '' });
          } else {
            setDatasource({ type: 'serviceRegistry', serviceKey: '', operationKey: '' });
          }
        }}>
        <option value="">(không có)</option>
        <option value="static">Static options</option>
        <option value="masterData">Master data</option>
        <option value="serviceRegistry">Service registry</option>
      </select>
      {datasource?.type === 'static' && (
        <div style={{ marginTop: 8 }}>
          {datasource.options.map((option, index) => (
            <div key={index} className="builder-option">
              <input aria-label="Option label VI" placeholder="Label VI"
                value={localizedValue(option.label, 'vi')}
                onChange={(event) => setDatasource({
                  type: 'static',
                  options: datasource.options.map((o, i) => i === index
                    ? { ...o, label: withLocalizedValue(o.label, 'vi', event.target.value) }
                    : o),
                })} />
              <input aria-label="Option label EN" placeholder="Label EN"
                value={localizedValue(option.label, 'en')}
                onChange={(event) => setDatasource({
                  type: 'static',
                  options: datasource.options.map((o, i) => i === index
                    ? { ...o, label: withLocalizedValue(o.label, 'en', event.target.value) }
                    : o),
                })} />
              <input aria-label="Option value" placeholder="value" value={option.value}
                onChange={(event) => setDatasource({
                  type: 'static',
                  options: datasource.options.map((o, i) => i === index
                    ? { ...o, value: event.target.value } : o),
                })} />
              <button type="button" className="btn danger builder-mini"
                onClick={() => setDatasource({
                  type: 'static',
                  options: datasource.options.filter((_, i) => i !== index),
                })}>Xoá</button>
            </div>
          ))}
          <button type="button" className="btn secondary builder-mini"
            onClick={() => setDatasource({
              type: 'static',
              options: [...datasource.options, {
                label: { vi: 'Lựa chọn mới', en: 'New option' },
                value: `option${datasource.options.length + 1}`,
              }],
            })}>Thêm option</button>
        </div>
      )}
      {datasource?.type === 'masterData' && (
        <div style={{ marginTop: 8 }}>
          <div className="field">
            <label htmlFor="prop-ds-collection">Collection key</label>
            <input id="prop-ds-collection" value={datasource.collectionKey}
              placeholder="businessTypes"
              onChange={(event) => setDatasource({
                ...datasource, collectionKey: event.target.value,
              })} />
          </div>
          <DatasourceFieldMapping datasource={datasource} setDatasource={setDatasource} />
        </div>
      )}
      {datasource?.type === 'serviceRegistry' && (
        <div style={{ marginTop: 8 }}>
          <div className="field">
            <label htmlFor="prop-ds-service">Service key</label>
            <input id="prop-ds-service" value={datasource.serviceKey}
              onChange={(event) => setDatasource({
                ...datasource, serviceKey: event.target.value,
              })} />
          </div>
          <div className="field">
            <label htmlFor="prop-ds-operation">Operation key</label>
            <input id="prop-ds-operation" value={datasource.operationKey}
              onChange={(event) => setDatasource({
                ...datasource, operationKey: event.target.value,
              })} />
          </div>
          <DatasourceFieldMapping datasource={datasource} setDatasource={setDatasource} />
          <p className="muted" style={{ fontSize: 12 }}>
            Parameters cố định (nếu có) sửa qua chế độ JSON nâng cao.
          </p>
        </div>
      )}
    </div>
  );
}

function DatasourceFieldMapping({ datasource, setDatasource }: {
  datasource: Extract<Datasource, { type: 'masterData' | 'serviceRegistry' }>;
  setDatasource: (next: Datasource) => void;
}) {
  return (
    <div className="grid-2">
      <div className="field">
        <label>Label field</label>
        <input value={datasource.labelField ?? ''} placeholder="(mặc định)"
          onChange={(event) => setDatasource({
            ...datasource, labelField: event.target.value || undefined,
          })} />
      </div>
      <div className="field">
        <label>Value field</label>
        <input value={datasource.valueField ?? ''} placeholder="(mặc định)"
          onChange={(event) => setDatasource({
            ...datasource, valueField: event.target.value || undefined,
          })} />
      </div>
    </div>
  );
}

const SUBFORM_CHILD_TYPES: ComponentType[] = [
  'text', 'textarea', 'number', 'date', 'select', 'checkbox', 'switch',
];

function SubformChildrenEditor({ component, allComponents, onPatch }: {
  component: FormComponent;
  allComponents: FormComponent[];
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const children = component.components ?? [];
  const setChildren = (next: FormComponent[]) => onPatch({ components: next });
  return (
    <div className="field">
      <label className="builder-check" style={{ marginBottom: 8 }}>
        <input type="checkbox" checked={Boolean(component.repeat)}
          onChange={(event) => onPatch({ repeat: event.target.checked || undefined })} />
        Lặp nhiều dòng (repeat)
      </label>
      <label>Component con</label>
      {children.map((child, index) => (
        <div key={child.id} className="builder-option">
          <select aria-label="Loại component con" value={child.type}
            onChange={(event) => setChildren(children.map((c, i) => i === index
              ? { ...c, type: event.target.value as ComponentType } : c))}>
            {SUBFORM_CHILD_TYPES.map((type) => (
              <option key={type} value={type}>{type}</option>
            ))}
          </select>
          <input aria-label="Label con (VI)" placeholder="Label VI"
            value={localizedValue(child.label, 'vi')}
            onChange={(event) => setChildren(children.map((c, i) => i === index
              ? { ...c, label: withLocalizedValue(c.label, 'vi', event.target.value) } : c))} />
          <input aria-label="Variable con" placeholder="variable"
            value={child.variable ?? ''}
            onChange={(event) => setChildren(children.map((c, i) => i === index
              ? { ...c, variable: event.target.value } : c))} />
          <button type="button" className="btn danger builder-mini"
            onClick={() => setChildren(children.filter((_, i) => i !== index))}>
            Xoá
          </button>
        </div>
      ))}
      <button type="button" className="btn secondary builder-mini"
        onClick={() => {
          const taken = new Set(children.map((c) => c.variable));
          let n = children.length + 1;
          while (taken.has(`field${n}`)) n += 1;
          setChildren([...children, {
            id: uniqueId([...allComponents, ...children]),
            type: 'text',
            label: { vi: `Trường ${n}`, en: `Field ${n}` },
            variable: `field${n}`,
          }]);
        }}>
        Thêm component con
      </button>
    </div>
  );
}

function ConditionEditor({ title, condition, variables, onChange }: {
  title: string;
  condition: Condition | undefined;
  variables: string[];
  onChange: (condition: Condition | undefined) => void;
}) {
  const simple = parseSimpleCondition(condition);
  const complex = isComplexCondition(condition);
  const listId = `builder-vars-${title.replace(/[^A-Za-z]/g, '')}`;
  if (complex) {
    return (
      <div className="field">
        <label>{title}</label>
        <p className="muted" style={{ fontSize: 12, margin: '4px 0' }}>
          Điều kiện phức tạp hiện tại được giữ nguyên nếu không sửa tại đây
          (sửa chi tiết qua JSON nâng cao).
        </p>
        <pre style={{ maxHeight: 120 }}>
          {typeof condition === 'string' ? condition : JSON.stringify(condition, null, 2)}
        </pre>
        <div className="row">
          <button type="button" className="btn secondary builder-mini"
            onClick={() => onChange(undefined)}>Xoá điều kiện</button>
          <button type="button" className="btn secondary builder-mini"
            onClick={() => onChange(buildSimpleCondition({
              variable: variables[0] ?? '', op: 'eq', value: '',
            }))}>
            Thay bằng điều kiện đơn giản
          </button>
        </div>
      </div>
    );
  }
  return (
    <div className="field">
      <label className="builder-check">
        <input type="checkbox" checked={Boolean(simple)}
          onChange={(event) => onChange(event.target.checked
            ? buildSimpleCondition({ variable: variables[0] ?? '', op: 'eq', value: '' })
            : undefined)} />
        {title}
      </label>
      {simple && (
        <div className="builder-option" style={{ marginTop: 6 }}>
          <input aria-label="Variable điều kiện" list={listId} value={simple.variable}
            placeholder="variable"
            onChange={(event) => onChange(buildSimpleCondition({
              ...simple, variable: event.target.value,
            }))} />
          <datalist id={listId}>
            {variables.map((variable) => <option key={variable} value={variable} />)}
          </datalist>
          <select aria-label="Toán tử điều kiện" value={simple.op}
            onChange={(event) => onChange(buildSimpleCondition({
              ...simple, op: event.target.value as SimpleConditionOp,
            }))}>
            {SIMPLE_CONDITION_OPS.map(({ op, label }) => (
              <option key={op} value={op}>{label}</option>
            ))}
          </select>
          {simple.op !== 'empty' && simple.op !== 'notEmpty' && (
            <input aria-label="Giá trị điều kiện" value={simple.value}
              placeholder="giá trị (true/false/số/chuỗi)"
              onChange={(event) => onChange(buildSimpleCondition({
                ...simple, value: event.target.value,
              }))} />
          )}
        </div>
      )}
    </div>
  );
}
