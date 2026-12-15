import React, { DragEvent, useCallback, useEffect, useRef, useState } from 'react';
import { GridOverlay } from './GridOverlay';
import {
  CheckCircleOutlined, ColumnWidthOutlined, CopyOutlined, DeleteOutlined,
  DesktopOutlined, DownloadOutlined, EyeInvisibleOutlined, EyeOutlined,
  MobileOutlined, RedoOutlined, RocketOutlined, SettingOutlined,
  StarFilled, StarOutlined, TabletOutlined, UndoOutlined,
  UploadOutlined,
} from '@ant-design/icons';
import { Drawer } from 'antd';
import { PaletteBlockIcon } from './PaletteIcons';
import {
  BuilderCanvasControls, BuilderModeToggle, BuilderPanelRail, CanvasZoom,
  Hint, IconBtn, StatusDot,
} from './ui';
import { Identity } from '../api/types';
import {
  localizedValue, singleTextValue, withLocalizedValue, withSingleText,
} from '../formspike/builder';
import { describeError, FormApiError, workApi } from '../formspike/api';
import {
  extractProblems,
  FormDefinitionSummary,
  FormProblem,
  normalizePageDefinition,
} from '../formspike/normalize';
import {
  BLOCK_PALETTE,
  BlockPaletteItem,
  createBlock,
  duplicateBlock,
  effectiveBlocks,
  exportPageConfig,
  insertBlock,
  moveBlockTo,
  removeBlock,
  updateBlock,
  blankPage,
  COLUMN_PALETTE,
  ColumnPaletteItem,
  createColumn,
  duplicateColumn,
  insertColumn,
  localPageProblems,
  moveColumnTo,
  parseJsonObject,
  parseStaticItems,
  removeColumn,
  updateColumn,
  withDatasourceType,
} from '../formspike/pageBuilder';
import {
  Locale,
  PageBlock,
  PageDatasourceType,
  PageSchema,
  resolveLabel,
} from '../formspike/schema';
import { AntdPageView } from './AntdFormView';
import { FormProblems } from './FormProblems';

// Page builder kéo-thả: palette cột + kéo sắp xếp cột, sửa name/label
// vi/en/sortable, filter field, datasource (masterData/serviceRegistry/
// slaDefinitions/static), preview datatable ProTable trực tiếp, validate +
// deploy version mới qua /api/pages, mở page definition có sẵn.
// Data preview lấy từ GET /api/pages/{key}/data (bản đã deploy); cột/
// filter/label sửa là thấy ngay, đổi datasource cần deploy mới đổi data.

type ColumnDrag =
  | { kind: 'palette'; palette: ColumnPaletteItem }
  | { kind: 'move'; from: number };

export interface PageBuilderProps {
  identity: Identity;
  locale: Locale;
  page: PageSchema;
  onPageChange: (page: PageSchema, options?: { dirty?: boolean }) => void;
  onDeployed?: (page: PageSchema, version: unknown) => void;
}

export function PageBuilder({
  identity, locale, page, onPageChange, onDeployed,
}: PageBuilderProps) {
  const [selected, setSelected] = useState<number | null>(null);
  const [selectedBlock, setSelectedBlock] = useState<number | null>(null);
  const [blockDrop, setBlockDrop] = useState<number | null>(null);
  const blockDragRef = useRef<{ kind: 'palette'; item: BlockPaletteItem }
    | { kind: 'move'; from: number } | null>(null);
  const blocks = effectiveBlocks(page);
  const applyBlocks = (next: PageBlock[]) => apply({ ...page, blocks: next });
  const [definitions, setDefinitions] = useState<FormDefinitionSummary[]>([]);
  const [openKey, setOpenKey] = useState('');
  const [newKey, setNewKey] = useState('');
  const [newName, setNewName] = useState('');
  const [problems, setProblems] = useState<FormProblem[] | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [dropIndex, setDropIndex] = useState<number | null>(null);
  const [showGrid, setShowGrid] = useState(true);
  const [leftCollapsed, setLeftCollapsed] = useState(false);
  const [rightCollapsed, setRightCollapsed] = useState(false);
  const [canvasZoom, setCanvasZoom] = useState<CanvasZoom>('fit');
  const [mode, setMode] = useState<'drag' | 'json'>('drag');
  const [editorText, setEditorText] = useState('');
  const [jsonError, setJsonError] = useState<string | null>(null);
  const switchMode = (next: 'drag' | 'json') => {
    if (next === 'json') {
      setEditorText(JSON.stringify(page, null, 2));
      setJsonError(null);
    }
    setMode(next);
  };
  const dragRef = useRef<ColumnDrag | null>(null);
  const [paletteQuery, setPaletteQuery] = useState('');
  const [previewDevice, setPreviewDevice] = useState<'desktop' | 'tablet' | 'mobile'>('desktop');
  const previewLocale: Locale = 'vi'; // tạm bỏ chọn ngôn ngữ, chờ UI Dictionary
  const [settingsOpen, setSettingsOpen] = useState(false);
  const [previewMode, setPreviewMode] = useState(false);
  const [dirty, setDirty] = useState(false);
  const [deployedVersion, setDeployedVersion] = useState<unknown>(null);
  const undoStack = useRef<PageSchema[]>([]);
  const redoStack = useRef<PageSchema[]>([]);
  const lastHistoryPush = useRef(0);
  const [historyCounts, setHistoryCounts] = useState({ undo: 0, redo: 0 });
  const syncHistoryCounts = () => setHistoryCounts({
    undo: undoStack.current.length, redo: redoStack.current.length,
  });

  // Preview debounce + remount theo nội dung để antd CRUD nhận cột mới;
  // gõ label không refetch data liên tục.
  const [previewPage, setPreviewPage] = useState(page);
  useEffect(() => {
    const timer = setTimeout(() => setPreviewPage(page), 400);
    return () => clearTimeout(timer);
  }, [page]);

  const refreshDefinitions = useCallback(async () => {
    try {
      const list = await workApi.listPageDefinitions(identity);
      setDefinitions(list);
      setOpenKey((current) => current || list[0]?.key || '');
    } catch (error) {
      setMessage(`Tải danh sách page (GET /api/pages) thất bại: ${describeError(error)}`);
    }
  }, [identity]);

  useEffect(() => {
    void refreshDefinitions();
  }, [refreshDefinitions]);

  const apply = (next: PageSchema) => {
    const now = Date.now();
    if (now - lastHistoryPush.current >= 700) {
      undoStack.current = [...undoStack.current.slice(-49), page];
      redoStack.current = [];
      syncHistoryCounts();
    }
    lastHistoryPush.current = now;
    setDirty(true);
    onPageChange(next, { dirty: true });
  };
  const undo = useCallback(() => {
    const previous = undoStack.current[undoStack.current.length - 1];
    if (!previous) return;
    undoStack.current = undoStack.current.slice(0, -1);
    redoStack.current = [...redoStack.current, page];
    lastHistoryPush.current = 0;
    syncHistoryCounts();
    setDirty(true);
    onPageChange(previous, { dirty: true });
  }, [page, onPageChange]);
  const redo = useCallback(() => {
    const next = redoStack.current[redoStack.current.length - 1];
    if (!next) return;
    redoStack.current = redoStack.current.slice(0, -1);
    undoStack.current = [...undoStack.current, page];
    lastHistoryPush.current = 0;
    syncHistoryCounts();
    setDirty(true);
    onPageChange(next, { dirty: true });
  }, [page, onPageChange]);
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      const target = event.target as HTMLElement | null;
      if (target?.closest('input, textarea, select, [contenteditable="true"]')) return;
      const mod = event.ctrlKey || event.metaKey;
      if (mod && event.key.toLowerCase() === 'z' && !event.shiftKey) {
        event.preventDefault(); undo();
      } else if (mod && (event.key.toLowerCase() === 'y'
        || (event.key.toLowerCase() === 'z' && event.shiftKey))) {
        event.preventDefault(); redo();
      } else if (mod && event.key.toLowerCase() === 'd' && selected !== null) {
        event.preventDefault();
        const result = duplicateColumn(page.columns, selected);
        applyColumns(result.columns); setSelected(result.index);
      } else if ((event.key === 'Delete' || event.key === 'Backspace')
        && selected !== null) {
        event.preventDefault();
        applyColumns(removeColumn(page.columns, selected)); setSelected(null);
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
    // applyColumns suy ra từ page hiện tại.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [undo, redo, selected, page]);
  const applyColumns = (columns: PageSchema['columns']) => apply({ ...page, columns });

  const addColumn = (palette: ColumnPaletteItem, index = page.columns.length) => {
    const column = createColumn(page.columns, palette);
    applyColumns(insertColumn(page.columns, column, index));
    setSelected(Math.min(index, page.columns.length));
  };

  const onDropAt = (index: number) => {
    const drag = dragRef.current;
    dragRef.current = null;
    setDropIndex(null);
    if (!drag) return;
    if (drag.kind === 'palette') {
      addColumn(drag.palette, index);
    } else {
      applyColumns(moveColumnTo(page.columns, drag.from, index));
    }
  };

  const startDrag = (event: DragEvent, payload: ColumnDrag) => {
    dragRef.current = payload;
    event.dataTransfer.effectAllowed = payload.kind === 'palette' ? 'copy' : 'move';
    event.dataTransfer.setData('text/plain', JSON.stringify(payload));
  };

  const openDefinition = async () => {
    if (!openKey) return;
    setBusy(true);
    setMessage(null);
    try {
      const payload = await workApi.getPageDefinition(identity, openKey);
      const definition = normalizePageDefinition(payload, openKey);
      if (!definition) {
        setMessage(`Page ${openKey}: backend trả payload không có columns[].`);
        return;
      }
      setDirty(false);
      setDeployedVersion((payload as { version?: unknown })?.version ?? null);
      onPageChange(definition, { dirty: false });
      setSelected(null);
      setProblems(null);
      const version = (payload as { version?: unknown })?.version;
      setMessage(`Đã mở page ${openKey} v${version ?? '?'} từ backend để sửa.`);
    } catch (error) {
      setMessage(`Mở page ${openKey} thất bại: ${describeError(error)}`);
    } finally {
      setBusy(false);
    }
  };

  const createNew = () => {
    const key = newKey.trim();
    if (!key) {
      setMessage('Nhập key cho page mới trước khi tạo.');
      return;
    }
    apply(blankPage(key, newName.trim() || key));
    setSelected(0);
    setProblems(null);
    setMessage(`Đã tạo page mới "${key}" ở local. Deploy để lưu version đầu tiên `
      + '(preview data chỉ có sau khi deploy, vì data lấy từ /api/pages/{key}/data).');
  };

  const validate = async () => {
    const local = localPageProblems(page);
    if (local.length > 0) {
      setProblems(local.map((description) => ({ description })));
      setMessage('Kiểm tra local không đạt.');
      return;
    }
    setBusy(true);
    setMessage(null);
    try {
      const body = await workApi.validatePageDefinition(identity, page);
      const found = extractProblems(body);
      setProblems(found);
      setMessage(found.length === 0 ? 'Page definition hợp lệ.' : null);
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
    const local = localPageProblems(page);
    if (local.length > 0) {
      setProblems(local.map((description) => ({ description })));
      setMessage('Kiểm tra local không đạt, chưa deploy.');
      return;
    }
    setBusy(true);
    setMessage(null);
    try {
      const body = await workApi.deployPageDefinition(identity, page);
      const deployed = normalizePageDefinition(body, page.key) ?? page;
      const version = (body as { version?: unknown })?.version;
      setDirty(false);
      setDeployedVersion(version ?? null);
      onPageChange(deployed, { dirty: false });
      setProblems([]);
      setMessage(`Đã deploy page ${deployed.key} version ${version ?? 'mới'}.`);
      onDeployed?.(deployed, version);
      void refreshDefinitions();
    } catch (error) {
      if (error instanceof FormApiError && error.problems.length > 0) {
        setProblems(error.problems);
      }
      setMessage(`Deploy page thất bại: ${describeError(error)}`);
    } finally {
      setBusy(false);
    }
  };

  const selectedColumn = selected !== null ? page.columns[selected] : undefined;
  const datasource = page.datasource;

  return (
    <div>
      <div className="builder-topbar">
        <div className="builder-topbar-title">
          <strong>{resolveLabel(page.name, locale) || page.key}</strong>
          <code className="muted">{page.key}</code>
          <StatusDot dirty={dirty} deployedVersion={deployedVersion} />
        </div>
        <div className="builder-topbar-tools">
          <BuilderModeToggle mode={mode} onMode={switchMode} />
          <span className="builder-topbar-sep" aria-hidden />
          <IconBtn label="Hoàn tác (Ctrl+Z)" disabled={historyCounts.undo === 0} onClick={undo}>
            <UndoOutlined /></IconBtn>
          <IconBtn label="Làm lại (Ctrl+Y)" disabled={historyCounts.redo === 0} onClick={redo}>
            <RedoOutlined /></IconBtn>
          <span className="builder-topbar-sep" aria-hidden />
          {([['desktop', 'Desktop', <DesktopOutlined key="d" />],
             ['tablet', 'Tablet', <TabletOutlined key="t" />],
             ['mobile', 'Mobile', <MobileOutlined key="m" />]] as const)
            .map(([id, label, icon]) => (
              <IconBtn key={id} label={label} active={previewDevice === id}
                onClick={() => setPreviewDevice(id)}>{icon}</IconBtn>
            ))}
          <IconBtn label={previewMode ? 'Quay lại sửa' : 'Preview (con mắt)'}
            active={previewMode} onClick={() => setPreviewMode((v) => !v)}>
            {previewMode ? <EyeInvisibleOutlined /> : <EyeOutlined />}</IconBtn>
          <IconBtn label="Page Settings" active={settingsOpen}
            onClick={() => setSettingsOpen(true)}><SettingOutlined /></IconBtn>
          <span className="builder-topbar-sep" aria-hidden />
          <IconBtn label="Validate" disabled={busy}
            onClick={() => void validate()}><CheckCircleOutlined /></IconBtn>
          <button type="button" className="btn builder-deploy" disabled={busy}
            onClick={() => void deploy()}><RocketOutlined aria-hidden /> Deploy</button>
        </div>
      </div>
      <Drawer title="Page Settings" placement="right" width={420}
        open={settingsOpen} onClose={() => setSettingsOpen(false)}>
      <div className="row" style={{ marginBottom: 10 }}>
        <select aria-label="Page definition có sẵn" style={{ width: 240 }}
          value={openKey} onChange={(event) => setOpenKey(event.target.value)}>
          <option value="">— page definition có sẵn —</option>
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
        <input aria-label="Key page mới" placeholder="key page mới (vd: customersPage)"
          style={{ width: 240 }} value={newKey}
          onChange={(event) => setNewKey(event.target.value)} />
        <input aria-label="Tên page mới" placeholder="Tên page mới"
          style={{ width: 240 }} value={newName}
          onChange={(event) => setNewName(event.target.value)} />
        <button type="button" className="btn secondary" onClick={createNew}>
          Tạo page mới
        </button>
      </div>
      <div className="grid-3" style={{ marginBottom: 10 }}>
        <div className="field">
          <label htmlFor="page-key">Key</label>
          <input id="page-key" value={page.key}
            onChange={(event) => apply({ ...page, key: event.target.value })} />
        </div>
        <div className="field">
          <label htmlFor="page-name">Tên</label>
          <input id="page-name" value={singleTextValue(page.name)}
            onChange={(event) => apply({
              ...page, name: withSingleText(event.target.value),
            })} />
        </div>
      </div>


        <div className="field"><label>Scope</label>
        <select aria-label="Scope page" value={page.scopeType ?? 'none'}
          onChange={(event) => apply({
            ...page,
            scopeType: event.target.value as PageSchema['scopeType'],
          })}>
          <option value="none">Không scope</option>
          <option value="case">Case page</option>
          <option value="process">Process page</option>
        </select>
        {page.scopeType && page.scopeType !== 'none' && (
          <input aria-label="Scope form key" placeholder="scope form key"
            style={{ width: 180 }} value={page.scopeFormKey ?? ''}
            onChange={(event) => apply({
              ...page, scopeFormKey: event.target.value || undefined,
            })} />
        )}
        </div>
        <div className="row">
          <button type="button" className="btn secondary builder-mini"
            aria-pressed={Boolean(page.favorite)}
            onClick={() => apply({ ...page, favorite: page.favorite ? undefined : true })}>
            {page.favorite ? <StarFilled aria-hidden /> : <StarOutlined aria-hidden />}
          </button>
          <button type="button" className="btn secondary builder-mini"
            onClick={() => {
              const blob = new Blob([exportPageConfig(page)],
                { type: 'application/json' });
              const url = URL.createObjectURL(blob);
              const anchor = document.createElement('a');
              anchor.href = url;
              anchor.download = `${page.key || 'page'}-config.json`;
              anchor.click();
              URL.revokeObjectURL(url);
            }}><DownloadOutlined aria-hidden /> JSON</button>
          <label className="btn secondary builder-mini" style={{ cursor: 'pointer' }} title="Nhập cấu hình JSON">
            <UploadOutlined aria-hidden /> JSON
            <input type="file" accept="application/json" hidden
              onChange={(event) => {
                const file = event.target.files?.[0];
                if (!file) return;
                void file.text().then((text) => {
                  try {
                    const parsed: unknown = JSON.parse(text);
                    const imported = normalizePageDefinition(parsed, page.key);
                    if (imported) {
                      apply(imported);
                      setMessage('Đã nhập cấu hình page từ file.');
                    } else {
                      setMessage('File cấu hình không hợp lệ.');
                    }
                  } catch {
                    setMessage('File cấu hình không phải JSON hợp lệ.');
                  }
                });
              }} />
          </label>
        </div>
      </Drawer>
      {previewMode ? null : mode === 'json' ? (
        <div>
          <textarea value={editorText} spellCheck={false} rows={24}
            aria-label="Page JSON"
            style={{ width: '100%', fontFamily: 'monospace', fontSize: 12 }}
            onChange={(event) => {
              setEditorText(event.target.value);
              try {
                const parsed: unknown = JSON.parse(event.target.value);
                const imported = normalizePageDefinition(parsed, page.key);
                if (imported) { setJsonError(null); apply(imported); }
                else setJsonError('JSON page không hợp lệ.');
              } catch {
                setJsonError('JSON chưa hợp lệ.');
              }
            }} />
          {jsonError && (
            <div className="alert error" style={{ marginTop: 10 }}>
              {jsonError} Preview giữ bản hợp lệ gần nhất.
            </div>
          )}
        </div>
      ) : (<>
      <div className="row" style={{ marginBottom: 10, flexWrap: 'wrap', alignItems: 'flex-start' }}>
        <Hint text="Kéo hoặc bấm để thêm block." />
        <div className="builder-block-palette-grid">
        {BLOCK_PALETTE.map((item) => (
          <button key={item.type} type="button" className="builder-palette-tile"
            draggable
            aria-label={resolveLabel(item.label, locale)}
            title={`${resolveLabel(item.label, locale)} — kéo hoặc bấm để thêm`}
            onDragStart={(event) => {
              blockDragRef.current = { kind: 'palette', item };
              event.dataTransfer.setData('text/plain', item.type);
            }}
            onDragEnd={() => { blockDragRef.current = null; setBlockDrop(null); }}
            onClick={() => {
              const block = createBlock(blocks, item, page);
              applyBlocks(insertBlock(blocks, block, blocks.length));
              setSelectedBlock(blocks.length);
            }}>
            <span className="builder-palette-tile-icon" aria-hidden>
              <PaletteBlockIcon type={item.type} />
            </span>
            <span className="builder-palette-tile-label">
              {resolveLabel(item.label, locale).split('/')[0].trim()}
            </span>
          </button>
        ))}
        </div>
      </div>
      <div className="builder-canvas-head">
        <h3 style={{ margin: 0 }}>Block ({blocks.length})</h3>
        <BuilderCanvasControls
          leftCollapsed={leftCollapsed}
          rightCollapsed={rightCollapsed}
          onToggleLeft={() => setLeftCollapsed((v) => !v)}
          onToggleRight={() => setRightCollapsed((v) => !v)}
          zoom={canvasZoom} onZoom={setCanvasZoom} />
      </div>
      <div className="builder-canvas-stage" style={{ marginBottom: 14 }}>
      <div className={`builder-paper device-${previewDevice}`}
        style={{ zoom: canvasZoom === 'fit' ? 1 : canvasZoom } as React.CSSProperties}>
      <div className={`builder-canvas${showGrid ? ' grid-on' : ''}`}
        style={{ display: 'flex', flexWrap: 'wrap', gap: 8 }}
        onDragOver={(event) => {
          event.preventDefault();
          if (event.target === event.currentTarget) setBlockDrop(blocks.length);
        }}
        onDrop={(event) => {
          event.preventDefault();
          const drag = blockDragRef.current;
          blockDragRef.current = null;
          const at = blockDrop ?? blocks.length;
          setBlockDrop(null);
          if (!drag) return;
          if (drag.kind === 'palette') {
            applyBlocks(insertBlock(blocks, createBlock(blocks, drag.item, page), at));
            setSelectedBlock(at);
          } else {
            applyBlocks(moveBlockTo(blocks, drag.from, at));
          }
        }}>
        {showGrid && <GridOverlay />}
        {blocks.map((block, index) => (
          <div key={block.id}
            className={`builder-item${index === selectedBlock ? ' selected' : ''}`
              + `${blockDrop === index ? ' drop-before' : ''}`}
            style={{ flex: `0 0 calc(${(block.span ?? 12) / 12 * 100}% - 8px)`,
              marginLeft: block.offset ? `${block.offset / 12 * 100}%` : undefined }}
            draggable
            onDragStart={(event) => {
              event.stopPropagation();
              blockDragRef.current = { kind: 'move', from: index };
              event.dataTransfer.setData('text/plain', block.id);
            }}
            onDragEnd={() => { blockDragRef.current = null; setBlockDrop(null); }}
            onDragOver={(event) => {
              event.preventDefault();
              event.stopPropagation();
              const rect = event.currentTarget.getBoundingClientRect();
              setBlockDrop(event.clientX < rect.left + rect.width / 2 ? index : index + 1);
            }}
            onDrop={(event) => {
              event.preventDefault();
              event.stopPropagation();
              const drag = blockDragRef.current;
              blockDragRef.current = null;
              const rect = event.currentTarget.getBoundingClientRect();
              const at = event.clientX < rect.left + rect.width / 2 ? index : index + 1;
              setBlockDrop(null);
              if (!drag) return;
              if (drag.kind === 'palette') {
                applyBlocks(insertBlock(blocks, createBlock(blocks, drag.item, page), at));
                setSelectedBlock(at);
              } else {
                applyBlocks(moveBlockTo(blocks, drag.from, at));
              }
            }}
            title={`${resolveLabel(block.label, locale)} · ${block.type} · ${block.span ?? 12}/12`}
            onClick={() => setSelectedBlock(index)}>
            <span className="builder-item-label">
              {resolveLabel(block.label, locale)}
            </span>
            <span className="builder-floating-toolbar" role="toolbar"
              aria-label="Thao tác block">
              {[12, 6, 4, 3].map((span) => (
                <button key={span} type="button"
                  className={(block.span ?? 12) === span ? 'active' : ''}
                  title={`Span ${span}/12`} aria-label={`Span ${span}`}
                  onClick={(event) => {
                    event.stopPropagation();
                    applyBlocks(updateBlock(blocks, index, { span }));
                  }}>{span}</button>
              ))}
              <button type="button" title="Nhân bản" aria-label="Nhân bản block"
                onClick={(event) => {
                  event.stopPropagation();
                  const result = duplicateBlock(blocks, index);
                  applyBlocks(result.blocks);
                  setSelectedBlock(result.index);
                }}><CopyOutlined /></button>
              <button type="button" className="danger" title="Xoá" aria-label="Xoá block"
                onClick={(event) => {
                  event.stopPropagation();
                  applyBlocks(removeBlock(blocks, index));
                  setSelectedBlock(null);
                }}><DeleteOutlined /></button>
            </span>
          </div>
        ))}
      </div>
      </div>
      </div>
      {selectedBlock !== null && blocks[selectedBlock] && (
        <div className="grid-3" style={{ marginBottom: 14 }}>
          <div className="field">
            <label>Block label (VI)</label>
            <input value={localizedValue(blocks[selectedBlock].label, 'vi')}
              onChange={(event) => applyBlocks(updateBlock(blocks, selectedBlock, {
                label: withLocalizedValue(
                  blocks[selectedBlock].label, 'vi', event.target.value),
              }))} />
          </div>
          <div className="field">
            <label>Span / Offset</label>
            <span className="row">
              <input type="number" min={1} max={12} aria-label="Span block"
                value={blocks[selectedBlock].span ?? 12}
                onChange={(event) => applyBlocks(updateBlock(blocks, selectedBlock, {
                  span: Number(event.target.value),
                }))} />
              <input type="number" min={0} max={11} aria-label="Offset block"
                value={blocks[selectedBlock].offset ?? 0}
                onChange={(event) => applyBlocks(updateBlock(blocks, selectedBlock, {
                  offset: Number(event.target.value) || undefined,
                }))} />
            </span>
          </div>
          <div className="field">
            <label>Polling block (giây)</label>
            <input type="number" min={1} aria-label="Polling block"
              value={blocks[selectedBlock].pollingSeconds ?? ''}
              onChange={(event) => applyBlocks(updateBlock(blocks, selectedBlock, {
                pollingSeconds: event.target.value
                  ? Number(event.target.value) : undefined,
              }))} />
          </div>
          {blocks[selectedBlock].type === 'chart' && (
            <>
              <div className="field">
                <label>Chart type</label>
                <select value={blocks[selectedBlock].chartType ?? 'bar'}
                  onChange={(event) => applyBlocks(updateBlock(blocks, selectedBlock, {
                    chartType: event.target.value as PageBlock['chartType'],
                  }))}>
                  <option value="bar">Bar</option>
                  <option value="line">Line</option>
                  <option value="pie">Pie</option>
                </select>
              </div>
              <div className="field">
                <label>Label / Value field</label>
                <span className="row">
                  <input aria-label="Label field" value={blocks[selectedBlock].labelField ?? ''}
                    onChange={(event) => applyBlocks(updateBlock(blocks, selectedBlock, {
                      labelField: event.target.value,
                    }))} />
                  <input aria-label="Value field" value={blocks[selectedBlock].valueField ?? ''}
                    onChange={(event) => applyBlocks(updateBlock(blocks, selectedBlock, {
                      valueField: event.target.value,
                    }))} />
                </span>
              </div>
            </>
          )}
          {blocks[selectedBlock].type === 'kpi' && (
            <div className="field">
              <label>Aggregate / Value field</label>
              <span className="row">
                <select value={blocks[selectedBlock].aggregate ?? 'count'}
                  onChange={(event) => applyBlocks(updateBlock(blocks, selectedBlock, {
                    aggregate: event.target.value as PageBlock['aggregate'],
                  }))}>
                  <option value="count">Count</option>
                  <option value="sum">Sum</option>
                  <option value="avg">Avg</option>
                </select>
                <input aria-label="KPI value field"
                  value={blocks[selectedBlock].valueField ?? ''}
                  onChange={(event) => applyBlocks(updateBlock(blocks, selectedBlock, {
                    valueField: event.target.value || undefined,
                  }))} />
              </span>
            </div>
          )}
          {blocks[selectedBlock].datasource && (
            <div className="field">
              <label>Datasource block</label>
              <select value={blocks[selectedBlock].datasource?.type}
                onChange={(event) => applyBlocks(updateBlock(blocks, selectedBlock, {
                  datasource: withDatasourceType(
                    blocks[selectedBlock].datasource!,
                    event.target.value as PageDatasourceType),
                }))}>
                <option value="slaDefinitions">SLA definitions</option>
                <option value="masterData">Master data</option>
                <option value="serviceRegistry">Service registry</option>
                <option value="dataObject">Data object</option>
                <option value="query">Query</option>
                <option value="tasks">Tasks</option>
                <option value="cases">Cases</option>
                <option value="processes">Processes</option>
                <option value="static">Static</option>
              </select>
            </div>
          )}
        </div>
      )}

      <div className={`builder-layout${leftCollapsed ? ' left-collapsed' : ''}`
        + `${rightCollapsed ? ' right-collapsed' : ''}`}>
        {leftCollapsed ? (
          <BuilderPanelRail label="Mở palette cột"
            onExpand={() => setLeftCollapsed(false)} />
        ) : (
        <div className="builder-palette">
          <h3 style={{ marginTop: 0 }}>Cột</h3>
          <input aria-label="Tìm cột" className="builder-palette-search"
            placeholder="Tìm cột…"
            value={paletteQuery}
            onChange={(event) => setPaletteQuery(event.target.value)} />
          <Hint text="Kéo hoặc bấm để thêm cột. Ctrl+Z/Y, Ctrl+D nhân bản, Delete xoá." />
          <div className="builder-palette-grid">
          {COLUMN_PALETTE.filter((item) => {
            const q = paletteQuery.trim().toLowerCase();
            return !q || `${item.label.vi} ${item.label.en} ${item.name}`
              .toLowerCase().includes(q);
          }).map((item) => (
            <button key={item.name} type="button" className="builder-palette-tile"
              draggable
              aria-label={resolveLabel(item.label, locale)}
              title={`${resolveLabel(item.label, locale)} (${item.name}) — kéo hoặc bấm để thêm`}
              onDragStart={(event) => startDrag(event, { kind: 'palette', palette: item })}
              onDragEnd={() => { dragRef.current = null; setDropIndex(null); }}
              onClick={() => addColumn(item)}>
              <span className="builder-palette-tile-icon" aria-hidden>
                <ColumnWidthOutlined />
              </span>
              <span className="builder-palette-tile-label">
                {resolveLabel(item.label, locale)}
              </span>
            </button>
          ))}
          </div>
          <label className="builder-check" style={{ marginTop: 12 }}>
            <input type="checkbox" checked={Boolean(page.exportCsv)}
              onChange={(event) => apply({
                ...page, exportCsv: event.target.checked || undefined,
              })} />
            Xuất CSV
          </label>
          <div className="field" style={{ marginTop: 12 }}>
            <label htmlFor="page-polling">Polling (giây, trống = tắt)</label>
            <input id="page-polling" type="number" min={1}
              value={page.pollingSeconds ?? ''}
              onChange={(event) => apply({
                ...page,
                pollingSeconds: event.target.value
                  ? Number(event.target.value) : undefined,
              })} />
          </div>
          <div className="field" style={{ marginTop: 12 }}>
            <label>Cột sort phụ (multi-sort)</label>
            {(page.sorts ?? []).map((sort, index) => (
              <div key={index} className="builder-option" style={{ marginTop: 6 }}>
                <select aria-label="Cột sort phụ" value={sort.field}
                  onChange={(event) => apply({
                    ...page,
                    sorts: (page.sorts ?? []).map((item, i) => i === index
                      ? { ...item, field: event.target.value } : item),
                  })}>
                  {page.columns.map((column) => (
                    <option key={column.name} value={column.name}>
                      {column.name}
                    </option>
                  ))}
                </select>
                <select aria-label="Chiều sort phụ" value={sort.direction}
                  onChange={(event) => apply({
                    ...page,
                    sorts: (page.sorts ?? []).map((item, i) => i === index
                      ? {
                          ...item,
                          direction: event.target.value as 'asc' | 'desc',
                        }
                      : item),
                  })}>
                  <option value="asc">asc</option>
                  <option value="desc">desc</option>
                </select>
                <button type="button" className="btn secondary builder-mini"
                  disabled={index === 0}
                  onClick={() => {
                    const sorts = [...(page.sorts ?? [])];
                    [sorts[index - 1], sorts[index]] =
                      [sorts[index], sorts[index - 1]];
                    apply({ ...page, sorts });
                  }}>↑</button>
                <button type="button" className="btn danger builder-mini"
                  onClick={() => apply({
                    ...page,
                    sorts: (page.sorts ?? []).filter((_, i) => i !== index),
                  })}>Xoá</button>
              </div>
            ))}
            <button type="button" className="btn secondary builder-mini"
              style={{ marginTop: 6 }}
              disabled={page.columns.length === 0}
              onClick={() => apply({
                ...page,
                sorts: [...(page.sorts ?? []),
                  { field: page.columns[0].name, direction: 'asc' as const }],
              })}>
              Thêm cột sort phụ
            </button>
            <Hint text="Gửi kèm data/export dạng sorts=field:asc,field2:desc; cột sort chính vẫn là cột bấm tiêu đề trong bảng." />
          </div>
          <div className="field" style={{ marginTop: 12 }}>
            <label htmlFor="page-filter">Filter field</label>
            <input id="page-filter" value={page.filterField ?? 'keyword'}
              placeholder="keyword"
              onChange={(event) => apply({
                ...page, filterField: event.target.value || undefined,
              })} />
          </div>
        </div>
        )}

        <div className="builder-center">
          <div className="builder-canvas-head">
            <h3 style={{ margin: 0 }}>Cột ({page.columns.length})</h3>
            <span className="builder-history">
              <button type="button"
                className={`btn secondary builder-mini${showGrid ? ' builder-tool-active' : ''}`}
                aria-pressed={showGrid}
                title="Bật/tắt lưới nét đứt 12 cột để canh column/row"
                onClick={() => setShowGrid((value) => !value)}>
                ▦ Lưới
              </button>
              <button type="button" className="btn secondary builder-mini"
                disabled={historyCounts.undo === 0} onClick={undo}
                title="Hoàn tác (Ctrl+Z)">↶ Hoàn tác</button>
              <button type="button" className="btn secondary builder-mini"
                disabled={historyCounts.redo === 0} onClick={redo}
                title="Làm lại (Ctrl+Y)">↷ Làm lại</button>
            </span>
          </div>
          <div className={`builder-canvas${showGrid ? ' grid-on' : ''}`}
            style={{ zoom: canvasZoom === 'fit' ? 1 : canvasZoom } as React.CSSProperties}
            onDragOver={(event) => {
              event.preventDefault();
              if (event.target === event.currentTarget) {
                setDropIndex(page.columns.length);
              }
            }}
            onDrop={(event) => {
              event.preventDefault();
              onDropAt(dropIndex ?? page.columns.length);
            }}
            onDragLeave={(event) => {
              if (event.target === event.currentTarget) setDropIndex(null);
            }}>
            {showGrid && <GridOverlay />}
            {page.columns.length === 0 && (
              <div className="builder-empty">
                <div className="builder-empty-icon" aria-hidden>▦</div>
                <strong>Bảng chưa có cột nào</strong>
                <span>Kéo cột đầu tiên từ palette vào đây, hoặc bấm vào một cột trong palette.</span>
              </div>
            )}
            {page.columns.map((column, index) => (
              <div key={`${column.name}-${index}`}
                className={`builder-item${index === selected ? ' selected' : ''}`
                  + `${dropIndex === index ? ' drop-before' : ''}`
                  + `${dropIndex === index + 1 && index === page.columns.length - 1
                    ? ' drop-after' : ''}`}
                draggable
                onDragStart={(event) => {
                  event.stopPropagation();
                  startDrag(event, { kind: 'move', from: index });
                }}
                onDragEnd={() => { dragRef.current = null; setDropIndex(null); }}
                onDragOver={(event) => {
                  event.preventDefault();
                  event.stopPropagation();
                  const rect = event.currentTarget.getBoundingClientRect();
                  setDropIndex(event.clientY < rect.top + rect.height / 2 ? index : index + 1);
                }}
                onDrop={(event) => {
                  event.preventDefault();
                  event.stopPropagation();
                  const rect = event.currentTarget.getBoundingClientRect();
                  onDropAt(event.clientY < rect.top + rect.height / 2 ? index : index + 1);
                }}
                title={`${resolveLabel(column.label, locale)} · ${column.name}`}
                onClick={() => setSelected(index)}>
                <span className="builder-item-label">
                  {resolveLabel(column.label, locale) || '(không nhãn)'}
                </span>
                <span className="builder-floating-toolbar" role="toolbar"
                  aria-label="Thao tác cột">
                  <button type="button" title="Nhân bản" aria-label="Nhân bản cột"
                    onClick={(event) => {
                      event.stopPropagation();
                      const result = duplicateColumn(page.columns, index);
                      applyColumns(result.columns);
                      setSelected(result.index);
                    }}><CopyOutlined /></button>
                  <button type="button" className="danger" title="Xoá" aria-label="Xoá cột"
                    onClick={(event) => {
                      event.stopPropagation();
                      applyColumns(removeColumn(page.columns, index));
                      setSelected(null);
                    }}><DeleteOutlined /></button>
                </span>
              </div>
            ))}
          </div>

          <h3>Datasource</h3>
          <div className="field">
            <label htmlFor="page-ds-type">Loại datasource</label>
            <select id="page-ds-type" value={datasource.type}
              onChange={(event) => apply({
                ...page,
                datasource: withDatasourceType(
                  datasource, event.target.value as PageDatasourceType),
              })}>
              <option value="slaDefinitions">SLA definitions</option>
              <option value="masterData">Master data</option>
              <option value="serviceRegistry">Service registry</option>
              <option value="static">Static items</option>
              <option value="dataObject">Data object</option>
              <option value="query">Query</option>
              <option value="tasks">Tasks</option>
              <option value="cases">Cases</option>
              <option value="processes">Processes</option>
            </select>
          </div>
          {datasource.type === 'masterData' && (
            <div className="field">
              <label htmlFor="page-ds-collection">Collection key</label>
              <input id="page-ds-collection" value={datasource.collectionKey}
                placeholder="businessTypes"
                onChange={(event) => apply({
                  ...page,
                  datasource: { ...datasource, collectionKey: event.target.value },
                })} />
            </div>
          )}
          {datasource.type === 'serviceRegistry' && (
            <>
              <div className="grid-2">
                <div className="field">
                  <label htmlFor="page-ds-service">Service key</label>
                  <input id="page-ds-service" value={datasource.serviceKey}
                    onChange={(event) => apply({
                      ...page,
                      datasource: { ...datasource, serviceKey: event.target.value },
                    })} />
                </div>
                <div className="field">
                  <label htmlFor="page-ds-operation">Operation key</label>
                  <input id="page-ds-operation" value={datasource.operationKey}
                    onChange={(event) => apply({
                      ...page,
                      datasource: { ...datasource, operationKey: event.target.value },
                    })} />
                </div>
              </div>
              <JsonField
                label="Parameters (JSON object)"
                value={datasource.parameters ?? {}}
                parse={(text) => parseJsonObject(text)}
                onValid={(parameters) => apply({
                  ...page,
                  datasource: {
                    ...datasource,
                    parameters: Object.keys(parameters).length > 0 ? parameters : undefined,
                  },
                })}
              />
            </>
          )}
          {datasource.type === 'dataObject' && (
            <div className="field">
              <label htmlFor="page-ds-definition">Definition key</label>
              <input id="page-ds-definition" value={datasource.definitionKey}
                placeholder="customer"
                onChange={(event) => apply({
                  ...page,
                  datasource: { ...datasource, definitionKey: event.target.value },
                })} />
            </div>
          )}
          {datasource.type === 'query' && (
            <div className="grid-2">
              <div className="field">
                <label htmlFor="page-ds-query-source">Query source</label>
                <select id="page-ds-query-source" value={datasource.query.source}
                  onChange={(event) => apply({
                    ...page,
                    datasource: {
                      ...datasource,
                      query: {
                        ...datasource.query,
                        source: event.target.value as 'dataObject' | 'processVariables',
                      },
                    },
                  })}>
                  <option value="dataObject">Data object</option>
                  <option value="processVariables">Process variables</option>
                </select>
              </div>
              <div className="field">
                <label htmlFor="page-ds-query-key">Definition key</label>
                <input id="page-ds-query-key"
                  value={datasource.query.definitionKey ?? ''}
                  onChange={(event) => apply({
                    ...page,
                    datasource: {
                      ...datasource,
                      query: { ...datasource.query, definitionKey: event.target.value },
                    },
                  })} />
              </div>
            </div>
          )}
          {datasource.type === 'static' && (
            <JsonField
              label="Static items (JSON array các object)"
              value={datasource.items}
              parse={(text) => parseStaticItems(text)}
              onValid={(items) => apply({
                ...page,
                datasource: { ...datasource, items },
              })}
            />
          )}
          <p className="muted" style={{ fontSize: 12 }}>
            Data do backend resolve tại GET /api/pages/{page.key || '{key}'}/data
            theo datasource đã deploy; đổi datasource cần deploy version mới
            thì preview data mới đổi theo.
          </p>
        </div>

        {rightCollapsed ? (
          <BuilderPanelRail label="Mở thuộc tính cột"
            onExpand={() => setRightCollapsed(false)} />
        ) : (
        <div className="builder-properties">
          <h3 style={{ marginTop: 0 }}>Thuộc tính cột</h3>
          {selectedColumn && selected !== null ? (
            <div>
              <div className="field">
                <label htmlFor="col-name">Name (field)</label>
                <input id="col-name" value={selectedColumn.name}
                  onChange={(event) => applyColumns(updateColumn(
                    page.columns, selected, { name: event.target.value }))} />
              </div>
              <div className="field">
                <label htmlFor="col-label">Label</label>
                <input id="col-label" value={singleTextValue(selectedColumn.label)}
                  onChange={(event) => applyColumns(updateColumn(
                    page.columns, selected, {
                      label: withSingleText(event.target.value),
                    }))} />
              </div>
              <label className="builder-check">
                <input type="checkbox" checked={Boolean(selectedColumn.sortable)}
                  onChange={(event) => applyColumns(updateColumn(page.columns, selected, {
                    sortable: event.target.checked || undefined,
                  }))} />
                Sortable
              </label>
              <div className="field" style={{ marginTop: 12 }}>
                <label htmlFor="col-celltype">Kiểu ô (cellType)</label>
                <select id="col-celltype" value={selectedColumn.cellType ?? ''}
                  onChange={(event) => applyColumns(updateColumn(
                    page.columns, selected, {
                      cellType: (event.target.value || undefined) as
                        typeof selectedColumn.cellType,
                    }))}>
                  <option value="">(text thường)</option>
                  <option value="badge">Badge</option>
                  <option value="link">Link</option>
                </select>
              </div>
              {selectedColumn.cellType === 'link' && (
                <div className="field">
                  <label htmlFor="col-link">Link template</label>
                  <input id="col-link" value={selectedColumn.linkTemplate ?? ''}
                    placeholder="/items/{key}"
                    onChange={(event) => applyColumns(updateColumn(
                      page.columns, selected, {
                        linkTemplate: event.target.value || undefined,
                      }))} />
                  <p className="muted" style={{ fontSize: 12, margin: 0 }}>
                    {'{field}'} hoặc {'${field}'} lấy giá trị từ dòng.
                  </p>
                </div>
              )}
            </div>
          ) : (
            <p className="muted">Chọn cột</p>
          )}
        </div>
        )}
      </div>

      </>)}
      {message && <div className="alert info" style={{ marginTop: 10 }}>{message}</div>}
      {problems !== null && problems.length > 0 && (
        <div className="alert error" style={{ marginTop: 10 }}>
          Problems:
          <FormProblems problems={problems} />
        </div>
      )}

      {previewMode && (
      <div className={"builder-preview-frame device-" + previewDevice}>
      <AntdPageView
        key={"page-preview-" + previewLocale + "-" + identity.tenant + "-" + identity.user
          + "-" + identity.groups + "-" + JSON.stringify(previewPage)}
        identity={identity}
        page={previewPage}
        locale={previewLocale}
      />
      </div>
      )}
    </div>
  );
}

function JsonField<T>({ label, value, parse, onValid }: {
  label: string;
  value: T;
  parse: (text: string) => { value: T | null; error: string | null };
  onValid: (value: T) => void;
}) {
  const [text, setText] = useState(() => JSON.stringify(value, null, 2));
  const [error, setError] = useState<string | null>(null);
  const serialized = JSON.stringify(value);
  useEffect(() => {
    // Đồng bộ khi mở definition khác; không ghi đè lúc đang gõ hợp lệ
    // vì serialized khi đó khớp text đã parse.
    setText((current) => {
      try {
        return JSON.stringify(JSON.parse(current)) === serialized
          ? current
          : JSON.stringify(value, null, 2);
      } catch {
        return current;
      }
    });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [serialized]);
  return (
    <div className="field">
      <label>{label}</label>
      <textarea value={text} spellCheck={false} rows={6}
        style={{ width: '100%', fontFamily: 'monospace', fontSize: 12 }}
        onChange={(event) => {
          setText(event.target.value);
          const parsed = parse(event.target.value);
          setError(parsed.error);
          if (parsed.value !== null) {
            onValid(parsed.value);
          }
        }} />
      {error && <div className="alert error" style={{ marginTop: 6 }}>{error}</div>}
    </div>
  );
}
