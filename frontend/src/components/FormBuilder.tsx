import React, {
  DragEvent,
  useCallback,
  useDeferredValue,
  useEffect,
  useMemo,
  useRef,
  useState,
} from 'react';
import { Identity } from '../api/types';
import { normalizeDatasource, parseFormDefinition } from '../formspike/antdAdapter';
import { describeError, FormApiError, workApi } from '../formspike/api';
import {
  buildSimpleCondition,
  canInsertInto,
  componentBreadcrumb,
  collectVariables,
  createComponent,
  createOutcome,
  duplicateComponent,
  findComponent,
  findParentList,
  insertComponentAt,
  isComplexCondition,
  localizedValue,
  moveComponentTo,
  moveSibling,
  PALETTE,
  PALETTE_GROUPS,
  paletteGroupOf,
  paletteIcon,
  parseSimpleCondition,
  previewDataFromValues,
  reconcilePreviewData,
  removeComponent,
  removeOutcome,
  searchPalette,
  SIMPLE_CONDITION_OPS,
  SimpleConditionOp,
  updateComponent,
  updateOutcome,
  withLocalizedValue,
} from '../formspike/builder';
import { FormHandlers } from '../formspike/env';
import {
  extractProblems,
  FormDefinitionSummary,
  FormProblem,
  normalizeFormDefinition,
} from '../formspike/normalize';
import {
  BadgeLevel,
  ComponentType,
  Condition,
  Datasource,
  FormComponent,
  FormSchema,
  isContainerComponent,
  isDisplayComponent,
  layoutOffset,
  layoutSpan,
  Locale,
  PickerKind,
  resolveLabel,
} from '../formspike/schema';
import { AntdFormView } from './AntdFormView';
import { GridOverlay, GridHighlight } from './GridOverlay';
import { FormProblems } from './FormProblems';

// Builder kéo-thả tự xây trên schema riêng (KHÔNG editor ngoài: editor đó sửa
// antd schema, còn nguồn sự thật ở đây là schema của mình). HTML5 drag-drop
// thuần, không thêm dependency.
// WYSIWYG: danh sách canvas kéo-thả nằm cạnh/trên preview antd thật
// (AntdFormView qua adapter) cập nhật trực tiếp — không overlay lên DOM của
// antd vì DOM đó do renderer sinh ra, overlay theo tọa độ sẽ vỡ khi antd
// đổi layout/theme. Canvas là nơi chọn/sắp xếp, preview là bản render thật.

type DragPayload =
  | { kind: 'palette'; type: ComponentType }
  | { kind: 'move'; id: string; type: ComponentType };

/** Danh sách mục có nhãn của tabs/wizard/accordion (rỗng nếu không phải). */
function sectionListOf(component: FormComponent) {
  if (component.type === 'tabs') return component.tabs ?? [];
  if (component.type === 'wizard') return component.steps ?? [];
  if (component.type === 'accordion') return component.sections ?? [];
  return [];
}

function sectionNoun(type: ComponentType): string {
  if (type === 'wizard') return 'Bước';
  if (type === 'accordion') return 'Mục';
  return 'Tab';
}

/** Điểm thả: danh sách gốc (parentId null) hoặc trong container/tab. */
interface DropTarget {
  parentId: string | null;
  tabIndex?: number;
  listKey?: 'components' | 'detailComponents';
  index: number;
}

const dropKey = (target: DropTarget): string =>
  `${target.parentId ?? 'root'}:${target.tabIndex ?? ''}`
  + `:${target.listKey ?? ''}:${target.index}`;

export interface FormBuilderProps {
  identity: Identity;
  locale: Locale;
  /** Schema đang sửa do panel cha giữ (controlled) để chuyển tab
   *  Chạy/Builder không mất bản sửa dở khi component unmount. */
  schema: FormSchema;
  onSchemaChange: (schema: FormSchema, options?: { dirty?: boolean }) => void;
  handlers?: FormHandlers;
  onDeployed?: (schema: FormSchema, version: unknown) => void;
  /** Đóng editor (top bar ✕): panel cha chuyển về tab Chạy form. */
  onClose?: () => void;
}

export function FormBuilder({
  identity, locale, schema, onSchemaChange, handlers, onDeployed, onClose,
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
  const [dropTarget, setDropTarget] = useState<DropTarget | null>(null);
  const [dragPayload, setDragPayload] = useState<DragPayload | null>(null);
  const dragRef = useRef<DragPayload | null>(null);
  const [paletteQuery, setPaletteQuery] = useState('');
  // Lưới nét đứt canh cột/hàng: mặc định bật khi sửa, preview không có lưới.
  const [showGrid, setShowGrid] = useState(true);
  const [gridHighlight, setGridHighlight] = useState<GridHighlight | null>(null);
  const [previewDevice, setPreviewDevice] = useState<'desktop' | 'tablet' | 'mobile'>('desktop');
  const [previewLocale, setPreviewLocale] = useState<Locale>(locale);
  // 4 điểm UX từ ảnh mẫu: tree panel, top bar, Field/Form settings, giấy.
  const [leftTab, setLeftTab] = useState<'palette' | 'tree'>('palette');
  const [settingsTab, setSettingsTab] = useState<'field' | 'form'>('form');
  const [treeQuery, setTreeQuery] = useState('');
  const [collapsed, setCollapsed] = useState<Set<string>>(new Set());
  const [treeDropId, setTreeDropId] = useState<string | null>(null);
  const [dirty, setDirty] = useState(false);
  const [deployedVersion, setDeployedVersion] = useState<unknown>(null);
  // Chọn component (canvas/cây/palette) tự chuyển sang Field Settings.
  useEffect(() => { if (selectedId) setSettingsTab('field'); }, [selectedId]);
  // Undo/redo: stack schema trước mỗi thay đổi; gõ liên tục (<700ms) gộp một bước.
  const undoStack = useRef<FormSchema[]>([]);
  const redoStack = useRef<FormSchema[]>([]);
  const lastHistoryPush = useRef(0);
  const [historyCounts, setHistoryCounts] = useState({ undo: 0, redo: 0 });
  const syncHistoryCounts = () => setHistoryCounts({
    undo: undoStack.current.length, redo: redoStack.current.length,
  });

  const previewSchema = useDeferredValue(schema);
  const selected = findComponent(schema.components, selectedId);
  const selectedParent = selectedId
    ? findParentList(schema.components, selectedId)
    : null;
  // Biến cho điều kiện: phẳng cấp form + biến anh em nếu đang trong subform.
  const variables = [
    ...collectVariables(schema.components),
    ...(selectedParent?.parent?.type === 'subform'
      ? selectedParent.list.map((c) => c.variable).filter(Boolean) as string[]
      : []),
  ].filter((variable, index, all) => all.indexOf(variable) === index);

  // Dữ liệu nhập thử của preview: antd báo qua onDataChange vào ref (không
  // rerender khi gõ); mỗi lần schema preview đổi, reconcile giữ giá trị của
  // component còn nguyên id+variable+type, bỏ phần đổi variable/xoá/mở
  // definition khác. initialData mới seed lại vào antd form.
  const previewDataRef = useRef<Record<string, unknown>>({});
  const previewSchemaRef = useRef<FormSchema | null>(null);
  const [previewNonce, setPreviewNonce] = useState(0);
  const previewInitialData = useMemo(
    () => reconcilePreviewData(
      previewDataRef.current, previewSchemaRef.current, previewSchema),
    // Chỉ tính lại khi schema preview đổi; dữ liệu nhập nằm trong ref.
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [previewSchema, previewNonce],
  );
  useEffect(() => {
    previewSchemaRef.current = previewSchema;
    previewDataRef.current = previewInitialData;
    // previewInitialData suy ra từ previewSchema; chỉ chạy khi schema đổi.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [previewSchema]);
  const resetPreviewData = () => {
    previewDataRef.current = {};
    previewSchemaRef.current = null;
    setPreviewNonce((nonce) => nonce + 1);
  };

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

  const applySchema = (next: FormSchema) => {
    const now = Date.now();
    if (now - lastHistoryPush.current >= 700) {
      undoStack.current = [...undoStack.current.slice(-49), schema];
      redoStack.current = [];
      syncHistoryCounts();
    }
    lastHistoryPush.current = now;
    setDirty(true);
    onSchemaChange(next, { dirty: true });
  };
  const undo = useCallback(() => {
    const previous = undoStack.current[undoStack.current.length - 1];
    if (!previous) return;
    undoStack.current = undoStack.current.slice(0, -1);
    redoStack.current = [...redoStack.current, schema];
    lastHistoryPush.current = 0;
    syncHistoryCounts();
    setDirty(true);
    onSchemaChange(previous, { dirty: true });
    setSelectedId((current) => (current
      && findComponent(previous.components, current) ? current : null));
  }, [schema, onSchemaChange]);
  const redo = useCallback(() => {
    const next = redoStack.current[redoStack.current.length - 1];
    if (!next) return;
    redoStack.current = redoStack.current.slice(0, -1);
    undoStack.current = [...undoStack.current, schema];
    lastHistoryPush.current = 0;
    syncHistoryCounts();
    setDirty(true);
    onSchemaChange(next, { dirty: true });
  }, [schema, onSchemaChange]);
  const duplicateSelected = useCallback(() => {
    if (!selectedId) return;
    const result = duplicateComponent(schema.components, selectedId);
    if (result.duplicateId) {
      applySchema({ ...schema, components: result.components });
      setSelectedId(result.duplicateId);
    }
    // applySchema ổn định theo schema hiện tại của lần render này.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [schema, selectedId]);
  const removeSelected = useCallback(() => {
    if (!selectedId) return;
    applySchema({ ...schema, components: removeComponent(schema.components, selectedId) });
    setSelectedId(null);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [schema, selectedId]);
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      const target = event.target as HTMLElement | null;
      const editing = Boolean(target?.closest(
        'input, textarea, select, [contenteditable="true"]'));
      const mod = event.ctrlKey || event.metaKey;
      if (mod && event.key.toLowerCase() === 'z' && !event.shiftKey) {
        if (!editing) { event.preventDefault(); undo(); }
      } else if (mod && (event.key.toLowerCase() === 'y'
        || (event.key.toLowerCase() === 'z' && event.shiftKey))) {
        if (!editing) { event.preventDefault(); redo(); }
      } else if (mod && event.key.toLowerCase() === 'd') {
        if (!editing && selectedId) { event.preventDefault(); duplicateSelected(); }
      } else if ((event.key === 'Delete' || event.key === 'Backspace')
        && !editing && selectedId) {
        event.preventDefault(); removeSelected();
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [undo, redo, duplicateSelected, removeSelected, selectedId]);
  const applyComponents = (components: FormComponent[]) =>
    applySchema({ ...schema, components });
  const patchSelected = (patch: Partial<FormComponent>) => {
    if (selected) {
      applyComponents(updateComponent(schema.components, selected.id, patch));
    }
  };

  const addFromPalette = (
    type: ComponentType,
    target?: DropTarget,
  ) => {
    // Bấm palette (không kéo): thêm vào container đang chọn nếu hợp lệ,
    // ngược lại thêm cuối form.
    const fallback: DropTarget = selected && isContainerComponent(selected.type)
      && canInsertInto(selected.type, type)
      ? {
          parentId: selected.id,
          tabIndex: ['tabs', 'wizard', 'accordion'].includes(selected.type) ? 0 : undefined,
          listKey: selected.type === 'masterDetail'
            ? 'detailComponents' as const : undefined,
          index: Number.MAX_SAFE_INTEGER,
        }
      : { parentId: null, index: schema.components.length };
    const drop = target ?? fallback;
    const parent = drop.parentId
      ? findComponent(schema.components, drop.parentId)
      : null;
    if (!canInsertInto(parent?.type ?? null, type)) {
      setMessage(`Không thể đặt ${type} vào trong ${parent?.type ?? 'form'} `
        + '(không lồng container trong subform).');
      return;
    }
    const component = createComponent(type, schema.components);
    applyComponents(insertComponentAt(
      schema.components, component, drop.parentId, drop.index, drop.tabIndex,
      drop.listKey));
    setSelectedId(component.id);
  };

  const onDropAt = (target: DropTarget) => {
    const drag = dragRef.current;
    dragRef.current = null;
    setDragPayload(null);
    setDropTarget(null);
    setGridHighlight(null);
    if (!drag) {
      return;
    }
    if (drag.kind === 'palette') {
      addFromPalette(drag.type, target);
      return;
    }
    const parent = target.parentId
      ? findComponent(schema.components, target.parentId)
      : null;
    if (!canInsertInto(parent?.type ?? null, drag.type)) {
      setMessage(`Không thể đặt ${drag.type} vào trong ${parent?.type ?? 'form'} `
        + '(không lồng container trong subform).');
      return;
    }
    const next = moveComponentTo(
      schema.components, drag.id, target.parentId, target.index,
      target.tabIndex, target.listKey);
    if (next === schema.components) {
      setMessage('Không thả được vào vị trí này (container không thể chứa chính nó).');
      return;
    }
    applyComponents(next);
    setSelectedId(drag.id);
  };

  const startDrag = (event: DragEvent, payload: DragPayload) => {
    dragRef.current = payload;
    setDragPayload(payload);
    event.dataTransfer.effectAllowed = payload.kind === 'palette' ? 'copy' : 'move';
    // Firefox cần setData mới bắt đầu kéo.
    event.dataTransfer.setData('text/plain', JSON.stringify(payload));
    // Ghost kéo rõ ràng: nhãn component thay ảnh chụp mặc định mờ.
    try {
      const item = PALETTE.find((entry) => entry.type === payload.type);
      const ghost = document.createElement('div');
      ghost.className = 'builder-drag-ghost';
      ghost.textContent = `${paletteIcon(payload.type)} `
        + `${item ? resolveLabel(item.label, locale) : payload.type}`;
      document.body.appendChild(ghost);
      event.dataTransfer.setDragImage(ghost, 12, 12);
      window.setTimeout(() => ghost.remove(), 0);
    } catch { /* trình duyệt không hỗ trợ setDragImage: giữ ghost mặc định */ }
  };

  const endDrag = () => {
    dragRef.current = null;
    setDragPayload(null);
    setDropTarget(null);
    setGridHighlight(null);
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
      undoStack.current = []; redoStack.current = []; syncHistoryCounts();
      setDirty(false);
      setDeployedVersion((payload as { version?: unknown })?.version ?? null);
      onSchemaChange(definition, { dirty: false });
      resetPreviewData();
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
    setDeployedVersion(null);
    applySchema(blank);
    resetPreviewData();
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
      undoStack.current = []; redoStack.current = []; syncHistoryCounts();
      setDirty(false); setDeployedVersion(version ?? null);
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


  // Tree panel: cây cấu trúc component, click chọn đồng bộ canvas,
  // expand/collapse container, tìm kiếm không dấu (giữ tổ tiên của kết quả),
  // kéo node thả lên node khác = chèn trước, thả lên container = đưa vào trong.
  const fold = (v: string) => v.toLowerCase().normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '').replace(/đ/g, 'd');
  const treeMatches = (component: FormComponent): boolean => {
    const q = fold(treeQuery.trim());
    if (!q) return true;
    const self = fold(`${resolveLabel(component.label, 'vi')} `
      + `${resolveLabel(component.label, 'en')} ${component.type} `
      + `${component.variable ?? ''}`).includes(q);
    if (self) return true;
    const lists = [component.components ?? [], component.detailComponents ?? [],
      ...sectionListOf(component).map((sec) => sec.components)];
    return lists.some((list) => list.some(treeMatches));
  };
  const toggleCollapsed = (id: string) => setCollapsed((current) => {
    const next = new Set(current);
    if (next.has(id)) next.delete(id); else next.add(id);
    return next;
  });
  const renderTreeList = (
    components: FormComponent[],
    parentId: string | null,
    tabIndex: number | undefined,
    listKey: 'components' | 'detailComponents' | undefined,
    depth: number,
  ): React.ReactNode[] => components.filter(treeMatches).map((component) => {
    const index = components.indexOf(component);
    const sections = sectionListOf(component);
    const hasChildren = Boolean(component.components?.length
      || component.detailComponents?.length || sections.length);
    const isCollapsed = collapsed.has(component.id) && !treeQuery.trim();
    const dropHere = () => {
      // Thả lên container: đưa vào trong; node thường: chèn trước node này.
      if (isContainerComponent(component.type) && dragRef.current
        && dragRef.current.kind === 'move'
        && dragRef.current.id !== component.id) {
        onDropAt({
          parentId: component.id,
          tabIndex: sections.length ? 0 : undefined,
          listKey: component.type === 'masterDetail'
            ? 'detailComponents' : undefined,
          index: Number.MAX_SAFE_INTEGER,
        });
      } else {
        onDropAt({ parentId, tabIndex, listKey, index });
      }
      setTreeDropId(null);
    };
    return (
      <div key={component.id} className="builder-tree-node"
        style={{ marginLeft: depth * 14 }}>
        <div
          className={`builder-tree-row${selectedId === component.id ? ' selected' : ''}`
            + `${treeDropId === component.id ? ' drop' : ''}`}
          draggable
          onDragStart={(event) => startDrag(event, {
            kind: 'move', id: component.id, type: component.type,
          })}
          onDragEnd={() => { endDrag(); setTreeDropId(null); }}
          onDragOver={(event) => {
            event.preventDefault(); event.stopPropagation();
            setTreeDropId(component.id);
          }}
          onDragLeave={() => setTreeDropId(null)}
          onDrop={(event) => {
            event.preventDefault(); event.stopPropagation(); dropHere();
          }}
        >
          {hasChildren ? (
            <button type="button" className="builder-tree-toggle"
              aria-label={isCollapsed ? 'Mở rộng' : 'Thu gọn'}
              onClick={() => toggleCollapsed(component.id)}>
              {isCollapsed ? '▸' : '▾'}
            </button>
          ) : <span className="builder-tree-toggle" aria-hidden>·</span>}
          <button type="button" className="builder-tree-label"
            title={`${component.type}${component.variable ? ` · ${component.variable}` : ''}`}
            onClick={() => setSelectedId(component.id)}>
            <span aria-hidden>{paletteIcon(component.type)}</span>
            <span>{resolveLabel(component.label, locale) || component.type}</span>
            {component.variable && <code className="muted">{component.variable}</code>}
          </button>
        </div>
        {!isCollapsed && sections.map((section, sectionIndex) => (
          <div key={sectionIndex} style={{ marginLeft: 14 }}>
            <div className="builder-tree-section">
              {sectionNoun(component.type)} {sectionIndex + 1}:{' '}
              {resolveLabel(section.label, locale)}
            </div>
            {renderTreeList(section.components, component.id,
              sectionIndex, undefined, depth + 1)}
          </div>
        ))}
        {!isCollapsed && component.components && renderTreeList(
          component.components, component.id, undefined, undefined, depth + 1)}
        {!isCollapsed && component.detailComponents && (
          <>
            <div className="builder-tree-section" style={{ marginLeft: 14 }}>
              Chi tiết (detail)
            </div>
            {renderTreeList(component.detailComponents, component.id,
              undefined, 'detailComponents', depth + 1)}
          </>
        )}
      </div>
    );
  });

  return (
    <div>
      {/* Top bar editor: tên/version/trạng thái, undo/redo, thiết bị/locale,
          Validate, Deploy nổi bật, đóng editor. */}
      <div className="builder-topbar">
        <div className="builder-topbar-title">
          <strong>{resolveLabel(schema.name, locale) || schema.key}</strong>
          <code className="muted">{schema.key}</code>
          <span className="badge">
            {deployedVersion !== null ? `v${deployedVersion}` : 'chưa deploy'}
          </span>
          <span className={`builder-dirty${dirty ? ' is-dirty' : ''}`}>
            {dirty ? '● Chưa lưu' : '○ Đã lưu'}
          </span>
        </div>
        <div className="builder-topbar-tools">
          <button type="button" className="btn secondary builder-mini"
            disabled={historyCounts.undo === 0} onClick={undo}
            title="Hoàn tác (Ctrl+Z)">↶</button>
          <button type="button" className="btn secondary builder-mini"
            disabled={historyCounts.redo === 0} onClick={redo}
            title="Làm lại (Ctrl+Y)">↷</button>
          <span className="builder-topbar-sep" aria-hidden />
          {([['desktop', 'Desktop'], ['tablet', 'Tablet'], ['mobile', 'Mobile']] as const)
            .map(([id, label]) => (
              <button key={id} type="button"
                className={`btn secondary builder-mini${previewDevice === id ? ' builder-tool-active' : ''}`}
                aria-pressed={previewDevice === id}
                onClick={() => setPreviewDevice(id)}>{label}</button>
            ))}
          <span className="builder-topbar-sep" aria-hidden />
          {(['vi', 'en'] as const).map((loc) => (
            <button key={loc} type="button"
              className={`btn secondary builder-mini${previewLocale === loc ? ' builder-tool-active' : ''}`}
              aria-pressed={previewLocale === loc}
              onClick={() => setPreviewLocale(loc)}>{loc.toUpperCase()}</button>
          ))}
          <span className="builder-topbar-sep" aria-hidden />
          <button type="button" className="btn secondary builder-mini" disabled={busy}
            onClick={() => void validate()}>Validate</button>
          <button type="button" className="btn builder-deploy" disabled={busy}
            onClick={() => void deploy()}>Deploy / Publish</button>
          {onClose && (
            <button type="button" className="btn secondary builder-mini"
              title="Đóng editor, về Chạy form" onClick={onClose}>✕ Đóng</button>
          )}
        </div>
      </div>
      <div className="tabs" style={{ marginBottom: 10 }}>
        <button type="button" className={`tab${mode === 'drag' ? ' active' : ''}`}
          onClick={() => switchMode('drag')}>Kéo-thả</button>
        <button type="button" className={`tab${mode === 'json' ? ' active' : ''}`}
          onClick={() => switchMode('json')}>JSON (nâng cao)</button>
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
            <div className="builder-left-tabs" role="tablist" aria-label="Palette hoặc cây cấu trúc">
              <button type="button" role="tab" aria-selected={leftTab === 'palette'}
                className={`builder-left-tab${leftTab === 'palette' ? ' active' : ''}`}
                onClick={() => setLeftTab('palette')}>Palette</button>
              <button type="button" role="tab" aria-selected={leftTab === 'tree'}
                className={`builder-left-tab${leftTab === 'tree' ? ' active' : ''}`}
                onClick={() => setLeftTab('tree')}>Cây cấu trúc</button>
            </div>
            {leftTab === 'tree' ? (
              <div className="builder-tree">
                <input aria-label="Tìm trong cây" className="builder-palette-search"
                  placeholder="Tìm component trong cây…"
                  value={treeQuery}
                  onChange={(event) => setTreeQuery(event.target.value)} />
                <p className="muted" style={{ fontSize: 12 }}>
                  Bấm để chọn (đồng bộ canvas). Kéo node thả lên node khác để
                  chèn trước, thả lên container để đưa vào trong.
                </p>
                <button type="button"
                  className={`builder-tree-label builder-tree-root${selectedId === null ? ' selected' : ''}`}
                  onClick={() => { setSelectedId(null); setSettingsTab('form'); }}>
                  ▦ {resolveLabel(schema.name, locale) || schema.key} (form)
                </button>
                {renderTreeList(schema.components, null, undefined, undefined, 0)}
                {schema.components.filter(treeMatches).length === 0 && (
                  <p className="muted" style={{ fontSize: 12 }}>
                    Không có component khớp “{treeQuery}”.
                  </p>
                )}
              </div>
            ) : (<>
            <input aria-label="Tìm component" className="builder-palette-search"
              placeholder={locale === 'vi' ? 'Tìm component… (vd: bảng, chọn, chữ ký)' : 'Search components…'}
              value={paletteQuery}
              onChange={(event) => setPaletteQuery(event.target.value)} />
            <p className="muted" style={{ fontSize: 12 }}>
              Kéo vào canvas/container, hoặc bấm để thêm. Phím tắt: Ctrl+Z/Y
              hoàn tác/làm lại, Ctrl+D nhân bản, Delete xoá component đang chọn.
            </p>
            {PALETTE_GROUPS.map((group) => {
              const items = searchPalette(paletteQuery)
                .filter((item) => paletteGroupOf(item.type) === group.id);
              if (items.length === 0) return null;
              return (
                <div key={group.id} className="builder-palette-group">
                  <div className="builder-palette-group-title">
                    {resolveLabel(group.label, locale)}
                    <span className="muted"> ({items.length})</span>
                  </div>
                  {items.map((item) => (
                    <button key={item.type} type="button" className="builder-palette-item"
                      draggable
                      title={`${resolveLabel(item.label, locale)} (${item.type}) — kéo hoặc bấm để thêm`}
                      onDragStart={(event) => startDrag(event, { kind: 'palette', type: item.type })}
                      onDragEnd={endDrag}
                      onClick={() => addFromPalette(item.type)}>
                      <span className="builder-palette-icon" aria-hidden>{paletteIcon(item.type)}</span>
                      <span>{resolveLabel(item.label, locale)}</span>
                      <code className="muted">{item.type}</code>
                    </button>
                  ))}
                </div>
              );
            })}
            {searchPalette(paletteQuery).length === 0 && (
              <p className="muted" style={{ fontSize: 12 }}>
                Không có component khớp “{paletteQuery}”.
              </p>
            )}
            </>)}
          </div>

          <div>
            <div className="builder-canvas-head">
              <h3 style={{ margin: 0 }}>Canvas ({schema.components.length} component)</h3>
              <span className="builder-history">
                <button type="button"
                  className={`btn secondary builder-mini${showGrid ? ' builder-tool-active' : ''}`}
                  aria-pressed={showGrid}
                  title="Bật/tắt lưới nét đứt 12 cột để canh column/row"
                  onClick={() => setShowGrid((value) => !value)}>
                  ▦ Lưới
                </button>
              </span>
            </div>
            {selected && (
              <nav className="builder-breadcrumb" aria-label="Đường dẫn component">
                <button type="button" onClick={() => setSelectedId(null)}>Form</button>
                {componentBreadcrumb(schema.components, selected.id).map((crumb) => (
                  <span key={crumb.id}>
                    <span aria-hidden> › </span>
                    <button type="button"
                      className={crumb.id === selected.id ? 'active' : ''}
                      onClick={() => setSelectedId(crumb.id)}>
                      {paletteIcon(crumb.type)} {resolveLabel(crumb.label, locale) || crumb.type}
                    </button>
                  </span>
                ))}
              </nav>
            )}
            <div className="builder-canvas-stage">
            <div className={`builder-paper device-${previewDevice}`}>
            <BuilderList
              components={schema.components}
              parentId={null}
              depth={0}
              locale={locale}
              selectedId={selectedId}
              dropTarget={dropTarget}
              dragType={dragPayload?.type ?? null}
              onSelect={setSelectedId}
              onDuplicate={(id) => {
                const result = duplicateComponent(schema.components, id);
                applyComponents(result.components);
                setSelectedId(result.duplicateId);
              }}
              onRemove={(id) => {
                applyComponents(removeComponent(schema.components, id));
                if (selectedId === id) setSelectedId(null);
              }}
              onDragStartItem={(event, component) => startDrag(event, {
                kind: 'move', id: component.id, type: component.type,
              })}
              onDragEnd={endDrag}
              onDragOverTarget={setDropTarget}
              onDropTarget={onDropAt}
              showGrid={showGrid}
              gridHighlight={gridHighlight}
              onGridHighlight={setGridHighlight}
              onResize={(id, span) => applyComponents(updateComponent(
                schema.components, id,
                { span: span >= 12 ? undefined : span }))}
              onResizeLeft={(id, span, offset) => applyComponents(
                updateComponent(schema.components, id, {
                  span: span >= 12 ? undefined : span,
                  offset: offset === 0 ? undefined : offset,
                }))}
              onMoveSibling={(id, direction) => applyComponents(
                moveSibling(schema.components, id, direction))}
              onRename={(id, label) => {
                const target = findComponent(schema.components, id);
                if (target) {
                  applyComponents(updateComponent(schema.components, id, {
                    label: withLocalizedValue(target.label, locale, label),
                  }));
                }
              }}
            />
            </div>
            </div>

          </div>

          <div className="builder-properties">
            <div className="builder-settings-tabs" role="tablist" aria-label="Field hoặc Form settings">
              <button type="button" role="tab" aria-selected={settingsTab === 'field'}
                className={`builder-settings-tab${settingsTab === 'field' ? ' active' : ''}`}
                onClick={() => setSettingsTab('field')}>Field Settings</button>
              <button type="button" role="tab" aria-selected={settingsTab === 'form'}
                className={`builder-settings-tab${settingsTab === 'form' ? ' active' : ''}`}
                onClick={() => setSettingsTab('form')}>Form Settings</button>
            </div>
            {settingsTab === 'field' ? (
              selected ? (
                <PropertyPanel
                  component={selected}
                  variables={variables.filter((v) => v !== selected.variable)}
                  onPatch={patchSelected}
                />
              ) : (
                <p className="muted">Bấm một component trên canvas hoặc trong
                  cây cấu trúc để sửa thuộc tính. Cài đặt chung của form ở
                  tab Form Settings.</p>
              )
            ) : (
              <div>
                <div className="field">
                  <label htmlFor="builder-key">Key</label>
                  <input id="builder-key" value={schema.key}
                    onChange={(event) => applySchema({ ...schema, key: event.target.value })} />
                </div>
                <div className="field">
                  <label htmlFor="builder-name-vi">Tên form (VI)</label>
                  <input id="builder-name-vi" value={localizedValue(schema.name, 'vi')}
                    onChange={(event) => applySchema({
                      ...schema, name: withLocalizedValue(schema.name, 'vi', event.target.value),
                    })} />
                </div>
                <div className="field">
                  <label htmlFor="builder-name-en">Tên form (EN)</label>
                  <input id="builder-name-en" value={localizedValue(schema.name, 'en')}
                    onChange={(event) => applySchema({
                      ...schema, name: withLocalizedValue(schema.name, 'en', event.target.value),
                    })} />
                </div>
                <div className="field">
                  <label htmlFor="builder-default-locale">Ngôn ngữ mặc định (preview)</label>
                  <select id="builder-default-locale" value={previewLocale}
                    onChange={(event) => setPreviewLocale(event.target.value as Locale)}>
                    <option value="vi">Tiếng Việt</option>
                    <option value="en">English</option>
                  </select>
                  <p className="muted" style={{ fontSize: 12, margin: '4px 0 0' }}>
                    Schema chưa có defaultLocale/dialog size riêng; locale này
                    chỉ áp cho preview trong editor, end user theo locale tài khoản.
                  </p>
                </div>
                <h3>Outcomes</h3>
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
                <h3>Definition</h3>
                <div className="field">
                  <label htmlFor="builder-open">Mở definition có sẵn</label>
                  <select id="builder-open" value={openKey}
                    onChange={(event) => setOpenKey(event.target.value)}>
                    <option value="">— definition có sẵn —</option>
                    {definitions.map((definition) => (
                      <option key={definition.key} value={definition.key}>
                        {definition.key}
                        {definition.version !== undefined ? ` v${definition.version}` : ''}
                        {` · ${resolveLabel(definition.name, locale)}`}
                      </option>
                    ))}
                  </select>
                </div>
                <div className="row" style={{ marginBottom: 12 }}>
                  <button type="button" className="btn secondary" disabled={busy || !openKey}
                    onClick={() => void openDefinition()}>Mở để sửa</button>
                  <button type="button" className="btn secondary" disabled={busy}
                    onClick={() => void refreshDefinitions()}>Tải lại danh sách</button>
                </div>
                <div className="field">
                  <label htmlFor="builder-new-key">Tạo form mới (key)</label>
                  <input id="builder-new-key" placeholder="vd: leaveRequest"
                    value={newKey}
                    onChange={(event) => setNewKey(event.target.value)} />
                </div>
                <div className="field">
                  <label htmlFor="builder-new-name">Tên form mới</label>
                  <input id="builder-new-name" placeholder="Tên form mới"
                    value={newName}
                    onChange={(event) => setNewName(event.target.value)} />
                </div>
                <button type="button" className="btn secondary" onClick={createNew}>
                  Tạo form mới
                </button>
              </div>
            )}
          </div>
        </div>
      )}

      <p className="muted" style={{ fontSize: 12, marginTop: 14 }}>
        Validate/Deploy ở top bar · Validate POST /api/forms/{'{key}'}/validate
        · Deploy PUT /api/forms/{'{key}'}
      </p>
      {message && <div className="alert info" style={{ marginTop: 10 }}>{message}</div>}
      {problems !== null && problems.length > 0 && (
        <div className="alert error" style={{ marginTop: 10 }}>
          Problems:
          <FormProblems problems={problems} />
        </div>
      )}

      <div className="row" style={{ justifyContent: 'space-between' }}>
        <h3>Preview (antd, cập nhật trực tiếp)</h3>
        <span className="builder-preview-tools">
          <span className="muted" style={{ fontSize: 12 }}>
            Thiết bị/ngôn ngữ chọn ở top bar
          </span>
          <button type="button" className="btn secondary builder-mini"
            onClick={resetPreviewData}>
            Xoá dữ liệu nhập thử
          </button>
        </span>
      </div>
      <p className="muted" style={{ fontSize: 12 }}>
        Dữ liệu nhập thử được giữ khi sửa label/required/điều kiện; đổi
        variable, xoá component hoặc mở definition khác thì phần liên quan reset.
      </p>
      <div className={`builder-preview-frame device-${previewDevice}`}>
      <AntdFormView
        key={`builder-preview-${previewNonce}-${previewLocale}-${identity.tenant}-${identity.user}-${identity.groups}`}
        identity={identity}
        schema={previewSchema}
        locale={previewLocale}
        handlers={handlers}
        initialData={previewInitialData}
        onDataChange={(values) => {
          previewDataRef.current = previewDataFromValues(
            values, previewSchemaRef.current ?? previewSchema);
        }}
      />
      </div>
    </div>
  );
}

function PropertyPanel({ component, variables, onPatch }: {
  component: FormComponent;
  variables: string[];
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const display = isDisplayComponent(component.type);
  const hasPlaceholder = ['text', 'textarea', 'number', 'date', 'select',
    'richText', 'password', 'multiSelect', 'person', 'dataObjectSelect',
    'serviceModelSelect'].includes(component.type);
  const [propTab, setPropTab] = useState<'basic' | 'advanced' | 'condition' | 'datasource'>('basic');
  const hasDatasource = ['select', 'radio', 'checkboxGroup', 'multiSelect',
    'masterDetail', 'dataObjectSelect', 'serviceModelSelect', 'serviceButton',
    'serviceModelTable', 'list'].includes(component.type);
  return (
    <div>
      <p className="muted" style={{ marginTop: 0 }}>
        <span className="badge">{component.type}</span> <code>{component.id}</code>
        {display ? ' · display, không bind variable' : ''}
      </p>
      <div className="builder-prop-tabs" role="tablist" aria-label="Nhóm thuộc tính">
        {([['basic', 'Cơ bản'], ['datasource', 'Datasource'],
          ['condition', 'Điều kiện'], ['advanced', 'Nâng cao']] as const).map(([id, label]) => (
          <button key={id} type="button" role="tab"
            aria-selected={propTab === id}
            className={`builder-prop-tab${propTab === id ? ' active' : ''}`}
            onClick={() => setPropTab(id)}>{label}</button>
        ))}
      </div>
      {propTab === 'basic' && (<>
      {(!display || component.type === 'progress'
        || component.type === 'documentGallery'
        || component.type === 'pdfViewer'
        || component.type === 'textDisplay'
        || component.type === 'list'
        || component.type === 'attachmentList'
        || component.type === 'imageGallery') && (
        <div className="field">
          <label htmlFor="prop-variable">
            Variable{component.type === 'progress'
              ? ' (đọc 0-100, để trống dùng value tĩnh)'
              : display
                ? ' (đọc giá trị hiển thị, không vào payload)'
                : ''}
          </label>
          <input id="prop-variable" value={component.variable ?? ''}
            onChange={(event) => onPatch({
              variable: event.target.value || undefined,
            })} />
        </div>
      )}
      {(component.type === 'image' || component.type === 'iframe'
        || component.type === 'pdfViewer') && (
        <div className="field">
          <label htmlFor="prop-src">
            {component.type === 'image'
              ? 'Src ảnh (URL/data URL) — label là alt text'
              : component.type === 'iframe'
                ? 'Src iframe (http/https, sandbox allow-scripts)'
                : 'Src PDF (URL; để trống nếu dùng file/variable)'}
          </label>
          <input id="prop-src" value={component.src ?? ''}
            placeholder="https://… hoặc data:image/…"
            onChange={(event) => onPatch({ src: event.target.value })} />
        </div>
      )}
      {(component.type === 'badge' || component.type === 'alert'
        || component.type === 'textDisplay') && (
        <>
          <div className="grid-2">
            <div className="field">
              <label htmlFor="prop-badge-vi">Text {component.type} (VI)</label>
              <input id="prop-badge-vi" value={localizedValue(component.text, 'vi')}
                onChange={(event) => onPatch({
                  text: withLocalizedValue(component.text, 'vi', event.target.value),
                })} />
            </div>
            <div className="field">
              <label htmlFor="prop-badge-en">Text {component.type} (EN)</label>
              <input id="prop-badge-en" value={localizedValue(component.text, 'en')}
                onChange={(event) => onPatch({
                  text: withLocalizedValue(component.text, 'en', event.target.value),
                })} />
            </div>
          </div>
          {component.type !== 'textDisplay' && (
          <div className="field">
            <label htmlFor="prop-badge-level">Level</label>
            <select id="prop-badge-level" value={component.level ?? 'info'}
              onChange={(event) => onPatch({ level: event.target.value as BadgeLevel })}>
              <option value="info">info</option>
              <option value="success">success</option>
              <option value="warning">warning</option>
              <option value="danger">danger</option>
            </select>
          </div>
          )}
        </>
      )}
      {component.type === 'progress' && (
        <div className="field">
          <label htmlFor="prop-progress-value">Value tĩnh (0-100)</label>
          <input id="prop-progress-value" type="number" min={0} max={100}
            value={component.value ?? ''}
            onChange={(event) => onPatch({
              value: event.target.value ? Number(event.target.value) : undefined,
            })} />
        </div>
      )}
      {component.type === 'panel' && (
        <p className="muted" style={{ fontSize: 12 }}>
          Label là tiêu đề panel. Kéo component vào panel trên canvas;
          biến của component con nằm phẳng cấp form.
        </p>
      )}
      {(component.type === 'tabs' || component.type === 'wizard'
        || component.type === 'accordion') && (
        <SectionsEditor component={component} onPatch={onPatch} />
      )}
      {component.type === 'modal' && (
        <div className="grid-2">
          <div className="field">
            <label htmlFor="prop-trigger-vi">Nhãn nút mở dialog (VI)</label>
            <input id="prop-trigger-vi"
              value={localizedValue(component.triggerLabel, 'vi')}
              onChange={(event) => onPatch({
                triggerLabel: withLocalizedValue(
                  component.triggerLabel, 'vi', event.target.value),
              })} />
          </div>
          <div className="field">
            <label htmlFor="prop-trigger-en">Nhãn nút mở dialog (EN)</label>
            <input id="prop-trigger-en"
              value={localizedValue(component.triggerLabel, 'en')}
              onChange={(event) => onPatch({
                triggerLabel: withLocalizedValue(
                  component.triggerLabel, 'en', event.target.value),
              })} />
          </div>
        </div>
      )}
      {component.type === 'slider' && (
        <div className="grid-3">
          {(['min', 'max', 'step'] as const).map((field) => (
            <div key={field} className="field">
              <label htmlFor={`prop-slider-${field}`}>{field}</label>
              <input id={`prop-slider-${field}`} type="number"
                value={component[field] ?? ''}
                onChange={(event) => onPatch({
                  [field]: event.target.value
                    ? Number(event.target.value) : undefined,
                })} />
            </div>
          ))}
        </div>
      )}
      {(component.type === 'actionButton' || component.type === 'button') && (
        <ActionEditor component={component} onPatch={onPatch} />
      )}
      {component.type === 'chart' && (
        <ChartEditor component={component} onPatch={onPatch} />
      )}
      <ParityPropertyEditor component={component} onPatch={onPatch} />
      {component.type === 'validationPanel' && (
        <p className="muted" style={{ fontSize: 12 }}>
          Hiển thị lỗi validation hiện tại của form (đọc từ form antd);
          label là tiêu đề panel.
        </p>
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
      </>)}
      {propTab === 'datasource' && (hasDatasource ? (
        <DatasourceEditor component={component} onPatch={onPatch} />
      ) : (
        <p className="muted" style={{ fontSize: 12 }}>
          Component {component.type} không dùng datasource. Datasource có ở
          select/radio/checkboxGroup/multiSelect, data object/service model
          select/table, list và master-detail.
        </p>
      ))}
      {propTab === 'basic' && (<>
      {component.type === 'subform' && (
        <div className="field">
          <label className="builder-check" style={{ marginBottom: 8 }}>
            <input type="checkbox" checked={Boolean(component.repeat)}
              onChange={(event) => onPatch({ repeat: event.target.checked || undefined })} />
            Lặp nhiều dòng (repeat)
          </label>
          <p className="muted" style={{ fontSize: 12, margin: 0 }}>
            Component con sửa trực tiếp trên canvas: kéo từ palette vào subform,
            kéo sắp xếp, bấm để sửa thuộc tính. Không lồng subform/panel/tabs
            trong subform.
          </p>
        </div>
      )}
      <div className="field">
        <label>Layout lưới 12 cột (span / offset)</label>
        <div className="grid-2">
          <select aria-label="Span (số cột)" value={layoutSpan(component)}
            onChange={(event) => {
              const span = Number(event.target.value);
              onPatch({ span: span >= 12 ? undefined : span });
            }}>
            {[12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2, 1].map((span) => (
              <option key={span} value={span}>
                {span}/12{span === 12 ? ' (cả hàng)' : span === 6 ? ' (1/2)' : span === 4 ? ' (1/3)' : span === 3 ? ' (1/4)' : ''}
              </option>
            ))}
          </select>
          <select aria-label="Offset (cột trống phía trước)"
            value={layoutOffset(component)}
            onChange={(event) => {
              const offset = Number(event.target.value);
              onPatch({ offset: offset === 0 ? undefined : offset });
            }}>
            {[0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11].map((offset) => (
              <option key={offset} value={offset}>offset {offset}</option>
            ))}
          </select>
        </div>
        <div className="builder-layout-quick">
          {[{ label: 'Cả hàng', span: 12 }, { label: '1/2', span: 6 },
            { label: '1/3', span: 4 }, { label: '1/4', span: 3 }].map((quick) => (
            <button key={quick.span} type="button"
              className="btn secondary builder-mini"
              onClick={() => onPatch({
                span: quick.span >= 12 ? undefined : quick.span,
              })}>
              {quick.label}
            </button>
          ))}
        </div>
        <p className="muted" style={{ fontSize: 12, margin: 0 }}>
          Hoặc kéo cạnh phải của component trên canvas để resize.
          span + offset không vượt quá 12.
        </p>
      </div>
      </>)}
      {propTab === 'advanced' && (<>
      <div className="grid-2">
        <div className="field">
          <label htmlFor="prop-tooltip-vi">Tooltip (VI)</label>
          <input id="prop-tooltip-vi" value={localizedValue(component.tooltip, 'vi')}
            onChange={(event) => onPatch({
              tooltip: event.target.value
                ? withLocalizedValue(component.tooltip, 'vi', event.target.value)
                : undefined,
            })} />
        </div>
        <div className="field">
          <label htmlFor="prop-tooltip-en">Tooltip (EN)</label>
          <input id="prop-tooltip-en" value={localizedValue(component.tooltip, 'en')}
            onChange={(event) => onPatch({
              tooltip: event.target.value
                ? withLocalizedValue(component.tooltip, 'en', event.target.value)
                : undefined,
            })} />
        </div>
        <div className="field">
          <label htmlFor="prop-desc-vi">Mô tả (VI)</label>
          <input id="prop-desc-vi" value={localizedValue(component.description, 'vi')}
            onChange={(event) => onPatch({
              description: event.target.value
                ? withLocalizedValue(component.description, 'vi', event.target.value)
                : undefined,
            })} />
        </div>
        <div className="field">
          <label htmlFor="prop-desc-en">Mô tả (EN)</label>
          <input id="prop-desc-en" value={localizedValue(component.description, 'en')}
            onChange={(event) => onPatch({
              description: event.target.value
                ? withLocalizedValue(component.description, 'en', event.target.value)
                : undefined,
            })} />
        </div>
        <div className="field">
          <label htmlFor="prop-label-pos">Vị trí label</label>
          <select id="prop-label-pos" value={component.labelPosition ?? ''}
            onChange={(event) => onPatch({
              labelPosition: (event.target.value || undefined) as
                FormComponent['labelPosition'],
            })}>
            <option value="">(mặc định)</option>
            <option value="top">Trên (top)</option>
            <option value="left">Trái (left)</option>
          </select>
        </div>
        <div className="field">
          <label htmlFor="prop-tabindex">tabIndex</label>
          <input id="prop-tabindex" type="number" value={component.tabIndex ?? ''}
            onChange={(event) => onPatch({
              tabIndex: event.target.value
                ? Number(event.target.value) : undefined,
            })} />
        </div>
      </div>
      <div className="row" style={{ marginBottom: 12 }}>
        <label className="builder-check">
          <input type="checkbox" checked={Boolean(component.disabled)}
            onChange={(event) => onPatch({
              disabled: event.target.checked || undefined,
            })} />
          Disabled
        </label>
        {!display && (
          <label className="builder-check">
            <input type="checkbox" checked={Boolean(component.ignored)}
              onChange={(event) => onPatch({
                ignored: event.target.checked || undefined,
              })} />
            Ignored (không vào payload submit)
          </label>
        )}
      </div>
      </>)}
      {propTab === 'condition' && (<>
      <ConditionEditor title="Hiện khi (visibleWhen)" condition={component.visibleWhen}
        variables={variables}
        onChange={(condition) => onPatch({ visibleWhen: condition })} />
      <ConditionEditor title="Bật khi (enabledWhen)"
        condition={component.enabledWhen} variables={variables}
        onChange={(condition) => onPatch({ enabledWhen: condition })} />
      {!display && (
        <ConditionEditor title="Bắt buộc khi (requiredWhen)"
          condition={component.requiredWhen} variables={variables}
          onChange={(condition) => onPatch({ requiredWhen: condition })} />
      )}
      </>)}
    </div>
  );
}


/** Editor cột bảng dùng chung cho list/queryTable/masterDetail. */
function ColumnsEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const columns = component.columns ?? [];
  const setColumns = (next: FormComponent['columns']) =>
    onPatch({ columns: next });
  return (
    <div className="field">
      <label>Cột bảng (name = field trong dòng dữ liệu)</label>
      {columns.map((column, index) => (
        <div key={index} className="builder-option" style={{ marginTop: 6 }}>
          <input aria-label="Tên cột (field)" placeholder="field"
            value={column.name}
            onChange={(event) => setColumns(columns.map((c, i) => i === index
              ? { ...c, name: event.target.value } : c))} />
          <input aria-label="Label cột VI" placeholder="Label VI"
            value={localizedValue(column.label, 'vi')}
            onChange={(event) => setColumns(columns.map((c, i) => i === index
              ? { ...c, label: withLocalizedValue(c.label, 'vi', event.target.value) }
              : c))} />
          <input aria-label="Label cột EN" placeholder="Label EN"
            value={localizedValue(column.label, 'en')}
            onChange={(event) => setColumns(columns.map((c, i) => i === index
              ? { ...c, label: withLocalizedValue(c.label, 'en', event.target.value) }
              : c))} />
          <select aria-label="Kiểu ô cột" value={column.cellType ?? ''}
            onChange={(event) => setColumns(columns.map((c, i) => i === index
              ? {
                  ...c,
                  cellType: (event.target.value || undefined) as
                    typeof column.cellType,
                }
              : c))}>
            <option value="">text</option>
            <option value="badge">badge</option>
            <option value="link">link</option>
          </select>
          {column.cellType === 'link' && (
            <input aria-label="Link template cột" placeholder="/items/{id}"
              value={column.linkTemplate ?? ''}
              onChange={(event) => setColumns(columns.map((c, i) => i === index
                ? { ...c, linkTemplate: event.target.value || undefined }
                : c))} />
          )}
          <button type="button" className="btn danger builder-mini"
            onClick={() => setColumns(columns.filter((_, i) => i !== index))}>
            Xoá
          </button>
        </div>
      ))}
      <button type="button" className="btn secondary builder-mini"
        style={{ marginTop: 6 }}
        onClick={() => setColumns([...columns, {
          name: `column${columns.length + 1}`,
          label: { vi: 'Cột mới', en: 'New column' },
        }])}>
        Thêm cột
      </button>
    </div>
  );
}

function coerceFilterValue(value: string): unknown {
  const trimmed = value.trim();
  if (trimmed === 'true') return true;
  if (trimmed === 'false') return false;
  if (trimmed !== '' && !Number.isNaN(Number(trimmed))) return Number(trimmed);
  return value;
}

/** Thuộc tính tối thiểu cho 12 component parity mới. */
function ParityPropertyEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const type = component.type;
  const isList = type === 'taskList' || type === 'processList'
    || type === 'caseList' || type === 'queryTable' || type === 'masterDetail'
    || type === 'dataObjectTable' || type === 'serviceModelTable';
  if (!isList && type !== 'documentGallery' && type !== 'pdfViewer'
    && type !== 'blankSpace' && type !== 'textList' && type !== 'iframe'
    && type !== 'groupOfPeople' && type !== 'link'
    && type !== 'createInstanceButton' && type !== 'userEventListenerButton'
    && type !== 'expressionButton' && type !== 'serviceButton'
    && type !== 'attachmentList' && type !== 'imageGallery'
    && type !== 'list' && type !== 'person'
    && type !== 'dataObjectSelect' && type !== 'serviceModelSelect') {
    return null;
  }
  const query = component.query
    ?? { source: 'dataObject' as const, definitionKey: '', filters: [] };
  return (
    <div>
      {type === 'taskList' && (
        <label className="builder-check" style={{ marginBottom: 12 }}>
          <input type="checkbox" checked={Boolean(component.mineOnly)}
            onChange={(event) => onPatch({
              mineOnly: event.target.checked || undefined,
            })} />
          Chỉ task của tôi (mineOnly, ?mine=true)
        </label>
      )}
      {isList && (
        <div className="field">
          <label htmlFor="prop-maxrows">
            Số dòng tối đa (maxRows{type === 'queryTable' || type === 'dataObjectTable' ? ' = perPage' : ''})
          </label>
          <input id="prop-maxrows" type="number" min={1}
            value={component.maxRows ?? ''}
            onChange={(event) => onPatch({
              maxRows: event.target.value
                ? Number(event.target.value) : undefined,
            })} />
        </div>
      )}
      {type === 'queryTable' && (
        <div className="field">
          <label htmlFor="prop-query-source">Nguồn truy vấn (query.source)</label>
          <select id="prop-query-source" value={query.source}
            onChange={(event) => onPatch({
              query: {
                ...query,
                source: event.target.value as typeof query.source,
              },
            })}>
            <option value="dataObject">Data object</option>
            <option value="processVariables">Process variables</option>
          </select>
          <div className="field" style={{ marginTop: 8 }}>
            <label htmlFor="prop-query-key">Definition key</label>
            <input id="prop-query-key" value={query.definitionKey ?? ''}
              placeholder="definitionKey"
              onChange={(event) => onPatch({
                query: { ...query, definitionKey: event.target.value },
              })} />
          </div>
          <label>Bộ lọc (field / operator / value)</label>
          {query.filters.map((filter, index) => (
            <div key={index} className="builder-option" style={{ marginTop: 6 }}>
              <input aria-label="Filter field" placeholder="field"
                value={filter.field}
                onChange={(event) => onPatch({
                  query: {
                    ...query,
                    filters: query.filters.map((f, i) => i === index
                      ? { ...f, field: event.target.value } : f),
                  },
                })} />
              <input aria-label="Filter operator" placeholder="eq"
                value={filter.operator}
                onChange={(event) => onPatch({
                  query: {
                    ...query,
                    filters: query.filters.map((f, i) => i === index
                      ? { ...f, operator: event.target.value } : f),
                  },
                })} />
              <input aria-label="Filter value" placeholder="value"
                value={String(filter.value ?? '')}
                onChange={(event) => onPatch({
                  query: {
                    ...query,
                    filters: query.filters.map((f, i) => i === index
                      ? { ...f, value: coerceFilterValue(event.target.value) }
                      : f),
                  },
                })} />
              <button type="button" className="btn danger builder-mini"
                onClick={() => onPatch({
                  query: {
                    ...query,
                    filters: query.filters.filter((_, i) => i !== index),
                  },
                })}>Xoá</button>
            </div>
          ))}
          <button type="button" className="btn secondary builder-mini"
            style={{ marginTop: 6 }}
            onClick={() => onPatch({
              query: {
                ...query,
                filters: [...query.filters,
                  { field: '', operator: 'eq', value: '' }],
              },
            })}>
            Thêm filter
          </button>
          <p className="muted" style={{ fontSize: 12 }}>
            POST /api/forms/query-table {'{source, definitionKey, filters, page, perPage}'}.
          </p>
        </div>
      )}
      {(type === 'documentGallery' || type === 'pdfViewer'
        || type === 'attachmentList' || type === 'imageGallery') && (
        <div className="field">
          <label htmlFor="prop-fileids">
            File IDs{type === 'pdfViewer'
              ? ' (lấy phần tử đầu)' : ' (mỗi dòng/mục một id)'}
          </label>
          <textarea id="prop-fileids" rows={3}
            style={{ width: '100%', fontFamily: 'monospace', fontSize: 12 }}
            value={(component.fileIds ?? []).join('\n')}
            placeholder={'fileId1\nfileId2'}
            onChange={(event) => onPatch({
              fileIds: event.target.value
                .split(/[\n,]/).map((id) => id.trim()).filter(Boolean),
            })} />
          <p className="muted" style={{ fontSize: 12, margin: 0 }}>
            Hoặc để trống và bind Variable file ở trên.
          </p>
        </div>
      )}
      {(type === 'blankSpace' || type === 'iframe' || type === 'pdfViewer'
        || type === 'documentGallery' || type === 'imageGallery') && (
        <div className="field">
          <label htmlFor="prop-height">
            Chiều cao px (height{type === 'documentGallery'
              || type === 'imageGallery' ? ', kích thước thumbnail' : ''})
          </label>
          <input id="prop-height" type="number" min={0}
            value={component.height ?? ''}
            onChange={(event) => onPatch({
              height: event.target.value
                ? Number(event.target.value) : undefined,
            })} />
        </div>
      )}
      {(type === 'textList' || type === 'list') && (
        <div className="field">
          <label>Dòng text (items)</label>
          {(component.items ?? []).map((item, index) => (
            <div key={index} className="builder-option" style={{ marginTop: 6 }}>
              <input aria-label="Dòng text VI" placeholder="VI"
                value={localizedValue(item, 'vi')}
                onChange={(event) => onPatch({
                  items: (component.items ?? []).map((it, i) => i === index
                    ? withLocalizedValue(it, 'vi', event.target.value) : it),
                })} />
              <input aria-label="Dòng text EN" placeholder="EN"
                value={localizedValue(item, 'en')}
                onChange={(event) => onPatch({
                  items: (component.items ?? []).map((it, i) => i === index
                    ? withLocalizedValue(it, 'en', event.target.value) : it),
                })} />
              <button type="button" className="btn danger builder-mini"
                onClick={() => onPatch({
                  items: (component.items ?? []).filter((_, i) => i !== index),
                })}>Xoá</button>
            </div>
          ))}
          <button type="button" className="btn secondary builder-mini"
            style={{ marginTop: 6 }}
            onClick={() => onPatch({
              items: [...(component.items ?? []),
                { vi: 'Dòng mới', en: 'New item' }],
            })}>
            Thêm dòng
          </button>
        </div>
      )}
      {type === 'link' && (
        <div className="field">
          <label htmlFor="prop-href">Href (URL đích)</label>
          <input id="prop-href" value={component.href ?? ''}
            placeholder="https://… hoặc /duong-dan/{variable}"
            onChange={(event) => onPatch({
              href: event.target.value || undefined,
            })} />
          <p className="muted" style={{ fontSize: 12, margin: 0 }}>
            Chỉ http/https/mailto/tel hoặc đường dẫn tương đối;
            {'{variable}'} thay bằng giá trị form. Href nguy hiểm
            (javascript:/data:) hiển thị disabled.
          </p>
        </div>
      )}
      {type === 'createInstanceButton' && (
        <>
          <div className="field">
            <label htmlFor="prop-instance-kind">Loại instance (instanceKind)</label>
            <select id="prop-instance-kind"
              value={component.instanceKind ?? 'process'}
              onChange={(event) => onPatch({
                instanceKind: event.target.value as
                  FormComponent['instanceKind'],
              })}>
              <option value="process">Process</option>
              <option value="case">Case</option>
            </select>
          </div>
          <div className="field">
            <label htmlFor="prop-definition-key">
              Definition key (process/case cần tạo)
            </label>
            <input id="prop-definition-key"
              value={component.definitionKey ?? ''}
              placeholder="definitionKey"
              onChange={(event) => onPatch({
                definitionKey: event.target.value,
              })} />
            <p className="muted" style={{ fontSize: 12, margin: 0 }}>
              POST /api/forms/actions/create-instance
              {' {kind, key, variables}'} — variables lọc từ giá trị form.
            </p>
          </div>
        </>
      )}
      {type === 'userEventListenerButton' && (
        <>
          <div className="field">
            <label htmlFor="prop-plan-item">Plan item definition ID</label>
            <input id="prop-plan-item"
              value={component.planItemDefinitionId ?? ''}
              placeholder="planItemDefinitionId"
              onChange={(event) => onPatch({
                planItemDefinitionId: event.target.value,
              })} />
          </div>
          <div className="field">
            <label htmlFor="prop-case-var">
              Biến chứa caseInstanceId (caseInstanceIdVariable)
            </label>
            <input id="prop-case-var"
              value={component.caseInstanceIdVariable ?? ''}
              placeholder="caseInstanceId"
              onChange={(event) => onPatch({
                caseInstanceIdVariable: event.target.value || undefined,
              })} />
            <p className="muted" style={{ fontSize: 12, margin: 0 }}>
              POST /api/forms/actions/user-event
              {' {caseInstanceId, planItemDefinitionId}'}.
            </p>
          </div>
        </>
      )}
      {type === 'expressionButton' && (
        <div className="field">
          <label htmlFor="prop-expression">Expression (gán literal)</label>
          <textarea id="prop-expression" rows={3}
            style={{ width: '100%', fontFamily: 'monospace', fontSize: 12 }}
            value={component.expression ?? ''}
            placeholder={"status = 'done'; amount = 100"}
            onChange={(event) => onPatch({
              expression: event.target.value,
            })} />
          <p className="muted" style={{ fontSize: 12, margin: 0 }}>
            Chỉ gán literal dạng biến = giá trị như actionButton,
            không eval biểu thức tùy tiện.
          </p>
        </div>
      )}
      {type === 'dataObjectTable' && (
        <div className="field">
          <label htmlFor="prop-do-table-key">
            Definition key (data object)
          </label>
          <input id="prop-do-table-key"
            value={component.definitionKey ?? query.definitionKey ?? ''}
            placeholder="definitionKey"
            onChange={(event) => onPatch({
              definitionKey: event.target.value,
              query: {
                source: 'dataObject',
                definitionKey: event.target.value,
                filters: query.filters,
              },
            })} />
          <p className="muted" style={{ fontSize: 12, margin: 0 }}>
            POST /api/forms/query-table source dataObject;
            filter chi tiết sửa qua JSON nâng cao.
          </p>
        </div>
      )}
      {type === 'serviceButton' && (
        <p className="muted" style={{ fontSize: 12 }}>
          Gọi service registry qua datasource bên dưới (serviceRegistry:
          serviceKey/operationKey/parameters qua JSON), hoặc khai
          action {'{kind: "service", …}'} qua JSON nâng cao.
        </p>
      )}
      {type === 'serviceModelTable' && (
        <p className="muted" style={{ fontSize: 12 }}>
          Bảng từ items của datasource service registry bên dưới;
          để trống cột thì suy cột từ dòng dữ liệu đầu tiên.
        </p>
      )}
      {type === 'list' && (
        <p className="muted" style={{ fontSize: 12 }}>
          Ưu tiên mảng trong Variable, rồi datasource bên dưới,
          cuối cùng items tĩnh ở trên.
        </p>
      )}
      {type === 'person' && (
        <p className="muted" style={{ fontSize: 12 }}>
          Chọn một user từ /api/identity/users; variable giữ user id (chuỗi).
        </p>
      )}
      {type === 'dataObjectSelect' && (
        <p className="muted" style={{ fontSize: 12 }}>
          Chọn một bản ghi data object qua datasource bên dưới;
          variable giữ giá trị đã chọn (chuỗi).
        </p>
      )}
      {type === 'serviceModelSelect' && (
        <p className="muted" style={{ fontSize: 12 }}>
          Chọn một mục từ service registry qua datasource bên dưới;
          variable giữ giá trị đã chọn (chuỗi).
        </p>
      )}
      {type === 'attachmentList' && (
        <p className="muted" style={{ fontSize: 12 }}>
          Danh sách file tải xuống từ File IDs ở trên hoặc Variable file.
        </p>
      )}
      {type === 'imageGallery' && (
        <p className="muted" style={{ fontSize: 12 }}>
          Ảnh từ File IDs/Variable file, hoặc URL tĩnh trong items/src
          (JSON nâng cao); bấm ảnh để xem lớn (preview group).
        </p>
      )}
      {type === 'groupOfPeople' && (
        <p className="muted" style={{ fontSize: 12 }}>
          Chọn nhiều group từ /api/identity/groups; variable giữ mảng group id.
        </p>
      )}
      {type === 'masterDetail' && (
        <p className="muted" style={{ fontSize: 12 }}>
          Master list lấy từ datasource bên dưới (static/masterData/dataObject);
          detail fields kéo-thả trên canvas trong masterDetail, variable của
          detail field là tên field trong dòng master.
        </p>
      )}
      {isList && <ColumnsEditor component={component} onPatch={onPatch} />}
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
          } else if (next === 'dataObject') {
            setDatasource({ type: 'dataObject', definitionKey: '' });
          } else {
            setDatasource({ type: 'serviceRegistry', serviceKey: '', operationKey: '' });
          }
        }}>
        <option value="">(không có)</option>
        <option value="static">Static options</option>
        <option value="masterData">Master data</option>
        <option value="dataObject">Data object</option>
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
      {datasource?.type === 'dataObject' && (
        <div style={{ marginTop: 8 }}>
          <div className="field">
            <label htmlFor="prop-ds-definition">Definition key</label>
            <input id="prop-ds-definition" value={datasource.definitionKey}
              onChange={(event) => setDatasource({
                ...datasource, definitionKey: event.target.value,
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
  datasource: Extract<Datasource,
    { type: 'masterData' | 'serviceRegistry' | 'dataObject' }>;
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

function SectionsEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const noun = sectionNoun(component.type);
  const sections = sectionListOf(component);
  const setSections = (next: typeof sections) => {
    if (component.type === 'wizard') onPatch({ steps: next });
    else if (component.type === 'accordion') onPatch({ sections: next });
    else onPatch({ tabs: next });
  };
  return (
    <div className="field">
      <label>{noun} (kéo component vào từng {noun.toLowerCase()} trên canvas)</label>
      {sections.map((section, index) => (
        <div key={index} className="builder-option">
          <input aria-label={`Label ${noun} VI`} placeholder="Label VI"
            value={localizedValue(section.label, 'vi')}
            onChange={(event) => setSections(sections.map((t, i) => i === index
              ? { ...t, label: withLocalizedValue(t.label, 'vi', event.target.value) }
              : t))} />
          <input aria-label={`Label ${noun} EN`} placeholder="Label EN"
            value={localizedValue(section.label, 'en')}
            onChange={(event) => setSections(sections.map((t, i) => i === index
              ? { ...t, label: withLocalizedValue(t.label, 'en', event.target.value) }
              : t))} />
          <span className="muted" style={{ fontSize: 12 }}>
            {section.components.length} component
          </span>
          <button type="button" className="btn danger builder-mini"
            onClick={() => setSections(sections.filter((_, i) => i !== index))}>
            Xoá {noun.toLowerCase()}
          </button>
        </div>
      ))}
      <button type="button" className="btn secondary builder-mini"
        onClick={() => setSections([...sections, {
          label: {
            vi: `${noun} ${sections.length + 1}`,
            en: `${noun} ${sections.length + 1}`,
          },
          components: [],
        }])}>
        Thêm {noun.toLowerCase()}
      </button>
    </div>
  );
}

function ActionEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const action = component.action ?? { kind: 'script' as const };
  const setAction = (next: FormComponent['action']) => onPatch({ action: next });
  return (
    <div className="field">
      <label htmlFor="prop-action-kind">Hành động khi bấm</label>
      <select id="prop-action-kind"
        value={component.type === 'button' && !component.action
          ? '' : action.kind}
        onChange={(event) => setAction(event.target.value === ''
          ? undefined
          : event.target.value === 'service'
            ? { kind: 'service', serviceKey: '', operationKey: '' }
            : event.target.value === 'event'
              ? { kind: 'event', channelKey: '', eventKey: '' }
              : { kind: 'script', script: "status = 'done'" })}>
        {component.type === 'button' && (
          <option value="">Không hành động (nút thường)</option>
        )}
        <option value="script">Script (gán literal)</option>
        <option value="service">Service registry</option>
        <option value="event">Publish event (channel nội bộ)</option>
      </select>
      {component.type === 'button' && !component.action ? null
        : action.kind === 'event' ? (
        <div className="grid-2">
          <div className="field">
            <label htmlFor="prop-action-channel">Channel key</label>
            <input id="prop-action-channel" value={action.channelKey ?? ''}
              placeholder="loanInternalInbound"
              onChange={(event) => setAction({
                ...action, channelKey: event.target.value,
              })} />
          </div>
          <div className="field">
            <label htmlFor="prop-action-event">Event key</label>
            <input id="prop-action-event" value={action.eventKey ?? ''}
              placeholder="loanApproved"
              onChange={(event) => setAction({
                ...action, eventKey: event.target.value,
              })} />
          </div>
          <p className="muted" style={{ fontSize: 12, margin: 0 }}>
            Bấm nút sẽ publish event với payload là giá trị form hiện tại
            vào channel nội bộ (cần quyền access-events).
          </p>
        </div>
      ) : action.kind === 'script' ? (
        <>
          <textarea aria-label="Script gán literal" rows={3}
            style={{ width: '100%', fontFamily: 'monospace', fontSize: 12 }}
            value={action.script ?? ''}
            placeholder={"status = 'done'; amount = 100"}
            onChange={(event) => setAction({
              kind: 'script', script: event.target.value,
            })} />
          <p className="muted" style={{ fontSize: 12, margin: 0 }}>
            Chỉ hỗ trợ gán literal dạng biến = giá trị (chuỗi/số/true/false/
            null), cách nhau bởi ; — không eval biểu thức tùy tiện. Script
            ngoài dạng này nút sẽ disabled kèm tooltip.
          </p>
        </>
      ) : (
        <div className="grid-2">
          <div className="field">
            <label htmlFor="prop-action-service">Service key</label>
            <input id="prop-action-service" value={action.serviceKey ?? ''}
              onChange={(event) => setAction({
                ...action, serviceKey: event.target.value,
              })} />
          </div>
          <div className="field">
            <label htmlFor="prop-action-operation">Operation key</label>
            <input id="prop-action-operation" value={action.operationKey ?? ''}
              onChange={(event) => setAction({
                ...action, operationKey: event.target.value,
              })} />
          </div>
          <div className="field">
            <label htmlFor="prop-action-parameters">Parameters (JSON)</label>
            <textarea id="prop-action-parameters" rows={2}
              style={{ width: '100%', fontFamily: 'monospace', fontSize: 12 }}
              defaultValue={JSON.stringify(action.parameters ?? {})}
              key={component.id}
              placeholder='{"customerId": "C1"}'
              onBlur={(event) => {
                try {
                  const parsed = JSON.parse(event.target.value || '{}') as unknown;
                  if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
                    setAction({
                      ...action,
                      parameters: parsed as Record<string, unknown>,
                    });
                  }
                } catch { /* JSON sai: giữ parameters cũ */ }
              }} />
          </div>
        </div>
      )}
    </div>
  );
}

function ChartEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const data = component.data ?? [];
  const setData = (next: FormComponent['data']) => onPatch({ data: next });
  return (
    <div className="field">
      <label htmlFor="prop-chart-type">Loại biểu đồ</label>
      <select id="prop-chart-type" value={component.chartType ?? 'bar'}
        onChange={(event) => onPatch({
          chartType: event.target.value as FormComponent['chartType'],
        })}>
        <option value="bar">Cột (bar)</option>
        <option value="line">Đường (line)</option>
      </select>
      {data.map((point, index) => (
        <div key={index} className="builder-option" style={{ marginTop: 6 }}>
          <input aria-label="Label điểm dữ liệu VI" placeholder="Label VI"
            value={localizedValue(point.label, 'vi')}
            onChange={(event) => setData(data.map((d, i) => i === index
              ? { ...d, label: withLocalizedValue(d.label, 'vi', event.target.value) }
              : d))} />
          <input aria-label="Label điểm dữ liệu EN" placeholder="Label EN"
            value={localizedValue(point.label, 'en')}
            onChange={(event) => setData(data.map((d, i) => i === index
              ? { ...d, label: withLocalizedValue(d.label, 'en', event.target.value) }
              : d))} />
          <input aria-label="Giá trị điểm dữ liệu" type="number" value={point.value}
            onChange={(event) => setData(data.map((d, i) => i === index
              ? { ...d, value: Number(event.target.value) || 0 } : d))} />
          <button type="button" className="btn danger builder-mini"
            onClick={() => setData(data.filter((_, i) => i !== index))}>
            Xoá
          </button>
        </div>
      ))}
      <button type="button" className="btn secondary builder-mini"
        style={{ marginTop: 6 }}
        onClick={() => setData([...data, {
          label: { vi: 'Mục mới', en: 'New' }, value: 0,
        }])}>
        Thêm điểm dữ liệu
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

// --- Canvas đệ quy: danh sách gốc và danh sách con của subform/panel/tabs ---

interface BuilderListProps {
  components: FormComponent[];
  parentId: string | null;
  parentType?: ComponentType;
  tabIndex?: number;
  listKey?: 'components' | 'detailComponents';
  depth: number;
  locale: Locale;
  selectedId: string | null;
  dropTarget: DropTarget | null;
  dragType: ComponentType | null;
  onSelect: (id: string) => void;
  onDuplicate: (id: string) => void;
  onRemove: (id: string) => void;
  onDragStartItem: (event: DragEvent, component: FormComponent) => void;
  onDragEnd: () => void;
  onDragOverTarget: (target: DropTarget | null) => void;
  onDropTarget: (target: DropTarget) => void;
  showGrid?: boolean;
  gridHighlight?: GridHighlight | null;
  onGridHighlight?: (highlight: GridHighlight | null) => void;
  onResize: (id: string, span: number) => void;
  onResizeLeft?: (id: string, span: number, offset: number) => void;
  onMoveSibling: (id: string, direction: -1 | 1) => void;
  onRename: (id: string, label: string) => void;
}

function BuilderList(props: BuilderListProps) {
  const {
    components, parentId, parentType, tabIndex, listKey, depth,
    dropTarget, dragType,
  } = props;
  const blocked = dragType !== null && !canInsertInto(parentType ?? null, dragType);
  const endTarget: DropTarget = {
    parentId, tabIndex, listKey, index: components.length,
  };
  return (
    <div
      className={(depth === 0 ? 'builder-canvas' : 'builder-nested')
        + (props.showGrid ? ' grid-on' : '')}
      style={blocked ? { outline: '2px dashed var(--danger, #dc2626)' } : undefined}
      onDragOver={(event) => {
        event.preventDefault();
        event.stopPropagation();
        if (event.target === event.currentTarget) {
          props.onDragOverTarget(endTarget);
        }
      }}
      onDrop={(event) => {
        event.preventDefault();
        event.stopPropagation();
        props.onDropTarget(dropTarget
          && dropTarget.parentId === parentId
          && dropTarget.tabIndex === tabIndex
          && dropTarget.listKey === listKey
          ? dropTarget
          : endTarget);
      }}
      onDragLeave={(event) => {
        if (event.target === event.currentTarget) props.onDragOverTarget(null);
      }}
    >
      {props.showGrid && (
        <GridOverlay labels={depth === 0}
          highlight={depth === 0 ? props.gridHighlight : null} />
      )}
      {components.length === 0 && (depth === 0 ? (
        <div className="builder-empty">
          <div className="builder-empty-icon" aria-hidden>⊞</div>
          <strong>{blocked
            ? 'Không thể thả loại component này vào đây.'
            : 'Form chưa có component nào'}</strong>
          <span>Kéo component đầu tiên từ palette bên trái vào đây,
            hoặc bấm vào một component trong palette để thêm.</span>
        </div>
      ) : (
        <p className="muted" style={{ margin: '4px 0', fontSize: 12 }}>
          {blocked
            ? 'Không thể thả loại component này vào đây.'
            : 'Trống — kéo component từ palette vào đây.'}
        </p>
      ))}
      {components.map((component, index) => (
        <BuilderItem
          key={component.id}
          {...props}
          component={component}
          index={index}
          listLength={components.length}
        />
      ))}
    </div>
  );
}

function BuilderItem(props: BuilderListProps & {
  component: FormComponent;
  index: number;
  listLength: number;
}) {
  const {
    component, index, parentId, tabIndex, listKey, locale, selectedId,
    dropTarget,
  } = props;
  const before: DropTarget = { parentId, tabIndex, listKey, index };
  const after: DropTarget = { parentId, tabIndex, listKey, index: index + 1 };
  const isDropBefore = dropTarget !== null && dropKey(dropTarget) === dropKey(before);
  const isDropAfter = dropTarget !== null
    && dropKey(dropTarget) === dropKey(after)
    && index === props.listLength - 1;
  const targetAt = (event: DragEvent): DropTarget => {
    // Item nằm cạnh nhau theo hàng lưới: chia chéo để quyết định
    // thả trước/sau đúng cả khi xếp ngang lẫn xếp dọc.
    const rect = event.currentTarget.getBoundingClientRect();
    const ratio = (event.clientX - rect.left) / Math.max(1, rect.width)
      + (event.clientY - rect.top) / Math.max(1, rect.height);
    return ratio < 1 ? before : after;
  };
  const span = layoutSpan(component);
  const offset = layoutOffset(component);
  const [resizingSpan, setResizingSpan] = useState<number | null>(null);
  const [editingLabel, setEditingLabel] = useState<string | null>(null);
  const isSelected = component.id === selectedId;
  const commitLabel = () => {
    if (editingLabel !== null) props.onRename(component.id, editingLabel);
    setEditingLabel(null);
  };
  const highlightAt = (element: HTMLElement, nextSpan: number,
    nextOffset: number) => {
    const canvas = element.closest('.builder-canvas');
    if (!canvas || !props.onGridHighlight) return;
    const canvasRect = canvas.getBoundingClientRect();
    const itemRect = element.getBoundingClientRect();
    const columnWidth = canvasRect.width / 12;
    const start = Math.max(0, Math.min(11,
      Math.round((itemRect.left - canvasRect.left) / columnWidth)));
    props.onGridHighlight({
      start, span: nextSpan,
      label: `cột ${start + 1}–${start + nextSpan} · span ${nextSpan}/12`
        + (nextOffset > 0 ? ` · offset ${nextOffset}` : ''),
    });
  };
  const startResize = (event: React.PointerEvent) => {
    event.preventDefault();
    event.stopPropagation();
    const item = (event.currentTarget as HTMLElement).parentElement;
    const list = item?.parentElement;
    if (!item || !list) return;
    const columnWidth = list.getBoundingClientRect().width / 12;
    const startX = event.clientX;
    const startSpan = span;
    const maxSpan = 12 - offset;
    setResizingSpan(startSpan);
    highlightAt(item, startSpan, offset);
    const onMove = (move: PointerEvent) => {
      const next = Math.max(1, Math.min(maxSpan,
        Math.round(startSpan + (move.clientX - startX) / columnWidth)));
      setResizingSpan(next);
      props.onResize(component.id, next);
      highlightAt(item, next, offset);
    };
    const onUp = () => {
      setResizingSpan(null);
      props.onGridHighlight?.(null);
      window.removeEventListener('pointermove', onMove);
      window.removeEventListener('pointerup', onUp);
    };
    window.addEventListener('pointermove', onMove);
    window.addEventListener('pointerup', onUp);
  };
  const startResizeLeft = (event: React.PointerEvent) => {
    event.preventDefault();
    event.stopPropagation();
    const item = (event.currentTarget as HTMLElement).parentElement;
    const list = item?.parentElement;
    if (!item || !list || !props.onResizeLeft) return;
    const columnWidth = list.getBoundingClientRect().width / 12;
    const startX = event.clientX;
    const startSpan = span;
    const startOffset = offset;
    setResizingSpan(startSpan);
    highlightAt(item, startSpan, startOffset);
    const onMove = (move: PointerEvent) => {
      const delta = Math.round((move.clientX - startX) / columnWidth);
      const nextOffset = Math.max(0,
        Math.min(startOffset + startSpan - 1, startOffset + delta));
      const nextSpan = startSpan - (nextOffset - startOffset);
      setResizingSpan(nextSpan);
      props.onResizeLeft?.(component.id, nextSpan, nextOffset);
      highlightAt(item, nextSpan, nextOffset);
    };
    const onUp = () => {
      setResizingSpan(null);
      props.onGridHighlight?.(null);
      window.removeEventListener('pointermove', onMove);
      window.removeEventListener('pointerup', onUp);
    };
    window.addEventListener('pointermove', onMove);
    window.addEventListener('pointerup', onUp);
  };
  return (
    <div
      className={`builder-item${component.id === selectedId ? ' selected' : ''}`
        + `${isDropBefore ? ' drop-before' : ''}${isDropAfter ? ' drop-after' : ''}`
        + `${resizingSpan !== null ? ' resizing' : ''}`}
      style={{
        flex: `0 0 calc(${(span / 12) * 100}% - ${8 * (1 - span / 12)}px)`,
        marginLeft: offset > 0 ? `${(offset / 12) * 100}%` : undefined,
      }}
      draggable={resizingSpan === null}
      onDragStart={(event) => {
        event.stopPropagation();
        props.onDragStartItem(event, component);
      }}
      onDragEnd={props.onDragEnd}
      onDragOver={(event) => {
        event.preventDefault();
        event.stopPropagation();
        props.onDragOverTarget(targetAt(event));
        highlightAt(event.currentTarget as HTMLElement, span, offset);
      }}
      onDrop={(event) => {
        event.preventDefault();
        event.stopPropagation();
        props.onDropTarget(targetAt(event));
      }}
      onClick={(event) => {
        event.stopPropagation();
        props.onSelect(component.id);
      }}
    >
      {resizingSpan !== null ? (
        <span className="builder-span-badge">
          {offset > 0 ? `offset ${offset} · ` : ''}{resizingSpan}/12 cột
        </span>
      ) : isSelected && props.showGrid ? (
        <span className="builder-span-badge">
          {offset > 0 ? `offset ${offset} · ` : ''}span {span}/12
        </span>
      ) : null}
      <span className="builder-grip" aria-hidden>⋮⋮</span>
      <span className="badge">{paletteIcon(component.type)} {component.type}</span>
      {editingLabel !== null ? (
        <input className="builder-inline-label" autoFocus
          aria-label="Sửa label inline"
          value={editingLabel}
          onClick={(event) => event.stopPropagation()}
          onChange={(event) => setEditingLabel(event.target.value)}
          onBlur={commitLabel}
          onKeyDown={(event) => {
            if (event.key === 'Enter') commitLabel();
            if (event.key === 'Escape') setEditingLabel(null);
            event.stopPropagation();
          }} />
      ) : (
        <span className="builder-item-label"
          title="Nhấp đúp để sửa label"
          onDoubleClick={(event) => {
            event.stopPropagation();
            setEditingLabel(resolveLabel(component.label, locale));
          }}>
          {resolveLabel(component.label, locale) || '(không nhãn)'}
          {component.required ? ' *' : ''}
        </span>
      )}
      <CanvasMock component={component} locale={locale} />
      {component.variable
        ? <code className="muted">{component.variable}</code>
        : <span className="muted">(display)</span>}
      {(component.visibleWhen || component.requiredWhen) && (
        <span className="badge">điều kiện</span>
      )}
      {component.type === 'subform' && component.repeat && (
        <span className="badge">repeat</span>
      )}
      {(span < 12 || offset > 0) && (
        <span className="badge" title="Layout lưới 12 cột">
          {offset > 0 ? `+${offset} · ` : ''}{span}/12
        </span>
      )}
      {isSelected && (
        <span className="builder-floating-toolbar" role="toolbar"
          aria-label="Thao tác component">
          <button type="button" title="Di chuyển lên" aria-label="Di chuyển lên"
            disabled={index === 0}
            onClick={(event) => { event.stopPropagation(); props.onMoveSibling(component.id, -1); }}>↑</button>
          <button type="button" title="Di chuyển xuống" aria-label="Di chuyển xuống"
            disabled={index === props.listLength - 1}
            onClick={(event) => { event.stopPropagation(); props.onMoveSibling(component.id, 1); }}>↓</button>
          {[12, 6, 4, 3].map((quickSpan) => (
            <button key={quickSpan} type="button"
              className={span === quickSpan ? 'active' : ''}
              title={`Bề rộng ${quickSpan}/12`}
              onClick={(event) => { event.stopPropagation(); props.onResize(component.id, quickSpan); }}>
              {quickSpan === 12 ? 'Cả hàng' : `1/${12 / quickSpan}`}
            </button>
          ))}
          <button type="button" title="Nhân bản (Ctrl+D)" aria-label="Nhân bản"
            onClick={(event) => { event.stopPropagation(); props.onDuplicate(component.id); }}>⧉</button>
          <button type="button" title="Xoá (Delete)" aria-label="Xoá"
            className="danger"
            onClick={(event) => { event.stopPropagation(); props.onRemove(component.id); }}>🗑</button>
        </span>
      )}
      {(component.type === 'subform' || component.type === 'panel'
        || component.type === 'modal') && (
        <div style={{ flexBasis: '100%' }}>
          <BuilderList
            {...props}
            components={component.components ?? []}
            parentId={component.id}
            parentType={component.type}
            tabIndex={undefined}
            listKey={undefined}
            depth={props.depth + 1}
          />
        </div>
      )}
      {component.type === 'masterDetail' && (
        <div style={{ flexBasis: '100%' }}>
          <div className="muted" style={{ fontSize: 12, marginBottom: 4 }}>
            Detail fields (variable = tên field trong dòng master):
          </div>
          <BuilderList
            {...props}
            components={component.detailComponents ?? []}
            parentId={component.id}
            parentType={component.type}
            tabIndex={undefined}
            listKey="detailComponents"
            depth={props.depth + 1}
          />
        </div>
      )}
      {(component.type === 'tabs' || component.type === 'wizard'
        || component.type === 'accordion') && (
        <div style={{ flexBasis: '100%' }}>
          {sectionListOf(component).map((section, sectionIdx) => (
            <div key={sectionIdx} style={{ marginBottom: 8 }}>
              <div className="muted" style={{ fontSize: 12, marginBottom: 4 }}>
                {sectionNoun(component.type)}:{' '}
                {resolveLabel(section.label, locale)
                  || `(${sectionNoun(component.type).toLowerCase()} ${sectionIdx + 1})`}
              </div>
              <BuilderList
                {...props}
                components={section.components}
                parentId={component.id}
                parentType={component.type}
                tabIndex={sectionIdx}
                listKey={undefined}
                depth={props.depth + 1}
              />
            </div>
          ))}
          {sectionListOf(component).length === 0 && (
            <p className="muted" style={{ fontSize: 12 }}>
              Chưa có {sectionNoun(component.type).toLowerCase()} — thêm trong
              panel thuộc tính.
            </p>
          )}
        </div>
      )}
      {isSelected && (
        <span className="builder-resize-handle-left" role="separator"
          aria-label={`Kéo cạnh trái để đổi offset/span ${resolveLabel(component.label, locale)}`}
          title="Kéo cạnh trái để đổi offset + span (bám lưới 12 cột)"
          onPointerDown={startResizeLeft}
          onClick={(event) => event.stopPropagation()} />
      )}
      <span className="builder-resize-handle" role="separator"
        aria-label={`Kéo để resize ${resolveLabel(component.label, locale)}`}
        title="Kéo cạnh phải để đổi bề rộng (span/12)"
        onPointerDown={startResize}
        onClick={(event) => event.stopPropagation()} />
    </div>
  );
}

/** Mock WYSIWYG gọn trên canvas: gợi hình control thật, không thay preview antd. */
function CanvasMock({ component, locale }: { component: FormComponent; locale: Locale }) {
  const label = resolveLabel(component.label, locale);
  const placeholder = resolveLabel(component.placeholder, locale) || label;
  switch (component.type) {
    case 'heading': return <span className="builder-mock mock-heading">{label}</span>;
    case 'label': case 'textDisplay': return <span className="builder-mock">{label}</span>;
    case 'divider': return <span className="builder-mock mock-divider" aria-hidden />;
    case 'blankSpace': return <span className="builder-mock muted">(khoảng trống)</span>;
    case 'checkbox': case 'switch':
      return <span className="builder-mock">{component.type === 'checkbox' ? '☑' : '⏻'} {label}</span>;
    case 'radio': case 'checkboxGroup':
      return <span className="builder-mock">{component.type === 'radio' ? '◉ ○ ○' : '☑ ☐ ☐'}</span>;
    case 'select': case 'multiSelect': case 'userPicker': case 'person':
    case 'groupOfPeople': case 'dataObjectSelect': case 'serviceModelSelect':
      return <span className="builder-mock mock-input">{placeholder} ▾</span>;
    case 'textarea': case 'richText':
      return <span className="builder-mock mock-textarea">{placeholder}</span>;
    case 'date': return <span className="builder-mock mock-input">{placeholder} ▦</span>;
    case 'number': case 'slider':
      return <span className="builder-mock mock-input">{component.type === 'slider' ? '●──────' : placeholder}</span>;
    case 'password': return <span className="builder-mock mock-input">••••••••</span>;
    case 'file': case 'signature':
      return <span className="builder-mock mock-dashed">{component.type === 'file' ? '⇪ Tải tệp lên' : '✎ Ký tại đây'}</span>;
    case 'button': case 'actionButton': case 'createInstanceButton':
    case 'userEventListenerButton': case 'expressionButton': case 'serviceButton':
      return <span className="builder-mock mock-button">{label}</span>;
    case 'link': return <span className="builder-mock mock-link">{label} ↗</span>;
    case 'badge': return <span className="badge info">{resolveLabel(component.text, locale) || label}</span>;
    case 'alert': return <span className="builder-mock mock-alert">! {resolveLabel(component.text, locale) || label}</span>;
    case 'progress': return <span className="builder-mock mock-progress"><i style={{ width: `${component.value ?? 40}%` }} /></span>;
    case 'image': case 'imageGallery': case 'documentGallery':
      return <span className="builder-mock mock-dashed">▣ {label}</span>;
    case 'chart': return <span className="builder-mock">▂▄▆ {label}</span>;
    case 'taskList': case 'processList': case 'caseList': case 'queryTable':
    case 'dataObjectTable': case 'serviceModelTable': case 'list':
    case 'textList': case 'attachmentList':
      return <span className="builder-mock mock-table" aria-hidden><i /><i /><i /></span>;
    default:
      return isDisplayComponent(component.type)
        ? <span className="builder-mock">{label}</span>
        : <span className="builder-mock mock-input">{placeholder}</span>;
  }
}
