import { formatDateTime, t as tr } from '../i18n';
import { Suspense, lazy, useEffect, useState } from 'react';
import { Button, Drawer, Empty, Spin, Typography } from 'antd';
import type { Identity } from '../api/types';
import { recordBuilderApi } from '../api/recordBuilder';
import { FormComponent, Locale, resolveLabel } from '../formspike/schema';
import {
  effectiveRecordListConfig, isRecordBindingComplete, resolveRecordId,
  resolveRecordListFilter,
  selectedIdsFromValue,
} from '../formspike/recordBinding';
import { Btn } from '../ui';

// Runtime của field recordBinding (field-first A2 + field giàu lát
// A còn lại): element chỉ giữ tham chiếu model Design + cấu hình
// trình bày, mặt hiển thị dùng lại nguyên component bản ghi sẵn có
// (danh sách/chi tiết/hành động/Excel/báo cáo/in) và API thật cho
// số dư/lịch sử. Chọn dòng ghi id vào selectionVariable qua
// onSelectionChange để chi tiết/nút kề bên đọc cùng biến tự nạp;
// excelMode hiện nút Xuất/Nhập ngay trên bảng. Không mock, không
// raw UUID: chưa gắn/chưa chọn bản ghi hiện trạng thái trống
// trung tính (nút hành động chưa chọn hiện nút disabled).

const RecordListPanel = lazy(() =>
  import('./recordreports/records/RecordListPanel')
    .then((m) => ({ default: m.RecordListPanel })));
const RecordDetailPanel = lazy(() =>
  import('./recordreports/records/RecordDetailPanel')
    .then((m) => ({ default: m.RecordDetailPanel })));
const PrintRecordView = lazy(() =>
  import('./recordreports/PrintRecordView')
    .then((m) => ({ default: m.PrintRecordView })));
const ReportRunPanel = lazy(() =>
  import('./recordreports/ReportRunPanel')
    .then((m) => ({ default: m.ReportRunPanel })));
const RecordActionButtons = lazy(() =>
  import('./recordactions/RecordActionButtons')
    .then((m) => ({ default: m.RecordActionButtons })));
const ExcelExportPanel = lazy(() =>
  import('./recordexcel/ExcelExportPanel')
    .then((m) => ({ default: m.ExcelExportPanel })));
const RecordKanbanView = lazy(() =>
  import('./RecordBoardView')
    .then((m) => ({ default: m.RecordKanbanView })));
const RecordTimelineView = lazy(() =>
  import('./RecordBoardView')
    .then((m) => ({ default: m.RecordTimelineView })));
const ExcelImportPanel = lazy(() =>
  import('./recordexcel/ExcelImportPanel')
    .then((m) => ({ default: m.ExcelImportPanel })));

function Loading() {
  return (
    <div style={{ display: 'flex', justifyContent: 'center', padding: 24 }}>
      <Spin />
    </div>
  );
}

const HISTORY_OP_KEYS: Record<string, Parameters<typeof tr>[0]> = {
  CREATED: 'formBuilder.recordHistoryCreated',
  UPDATED: 'formBuilder.recordHistoryUpdated',
  DELETED: 'formBuilder.recordHistoryDeleted',
  RESTORED: 'formBuilder.recordHistoryRestored',
  TRANSITIONED: 'formBuilder.recordHistoryTransitioned',
};

function historyOpLabel(op: string): string {
  const key = HISTORY_OP_KEYS[op];
  return key ? tr(key) : op;
}

function NeutralEmpty({ text }: { text: string }) {
  return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={text} />;
}

/** Số dư/lịch sử: chưa có panel đứng riêng, đọc API thật và hiện
 *  nhãn trường theo định nghĩa loại bản ghi (thiếu nhãn mới dùng
 *  tên trường, không hiện id bản ghi). balances kèm field thì hiện
 *  đúng giá trị trường đó của bản ghi; history tôn trọng limit. */
function BalancesHistoryView({ identity, typeKey, recordId, view, locale,
  field, limit, reloadKey }: {
  identity: Identity;
  typeKey: string;
  recordId: string;
  view: 'balances' | 'history';
  locale: Locale;
  field?: string;
  limit?: number;
  reloadKey?: number;
}) {
  const [rows, setRows] = useState<Record<string, unknown>[] | null>(null);
  const [fieldLabels, setFieldLabels] = useState<Record<string, string>>({});
  const [fieldValue, setFieldValue] = useState<unknown>(undefined);
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    let cancelled = false;
    setRows(null);
    setFailed(false);
    if (view === 'balances' && field) {
      recordBuilderApi.getRecord(identity, typeKey, recordId)
        .then((record) => {
          if (!cancelled) {
            setFieldValue(record.data[field]);
            setRows([]);
          }
        })
        .catch(() => { if (!cancelled) setFailed(true); });
    } else {
      const load = view === 'balances'
        ? recordBuilderApi.recordBalances(identity, typeKey, recordId)
        : recordBuilderApi.recordHistory(identity, typeKey, recordId,
          limit ?? 100);
      load.then((data) => {
        if (!cancelled) {
          setRows(limit && view === 'history'
            ? data.slice(0, limit) : data);
        }
      }).catch(() => { if (!cancelled) setFailed(true); });
    }
    recordBuilderApi.getType(identity, typeKey)
      .then((definition) => {
        if (cancelled) return;
        setFieldLabels(Object.fromEntries(definition.fields.map((item) => [
          item.name,
          item.labels?.[locale] ?? item.labels?.vi ?? item.name,
        ])));
      })
      .catch(() => { /* nhãn trường là phụ trợ, lỗi thì dùng tên trường */ });
    return () => { cancelled = true; };
  }, [identity, typeKey, recordId, view, locale, field, limit, reloadKey]);
  if (failed) return <NeutralEmpty text={tr('formBuilder.recordLoadFailed')} />;
  if (rows === null) return <Loading />;
  if (view === 'balances' && field) {
    const text = fieldValue == null || fieldValue === ''
      ? '—' : String(fieldValue);
    const numeric = Number(text);
    return (
      <p style={{ margin: '4px 0', fontSize: 16, fontWeight: 600 }}>
        {fieldLabels[field] ?? field}:{' '}
        {Number.isFinite(numeric) && text !== '—'
          ? numeric.toLocaleString(locale === 'vi' ? 'vi-VN' : 'en-US')
          : text}
      </p>
    );
  }
  if (rows.length === 0) {
    return <NeutralEmpty text={tr('formBuilder.recordEmpty')} />;
  }
  return (
    <div>
      {rows.map((row, index) => (
        <p key={index} style={{ margin: '4px 0' }}>
          {view === 'balances'
            ? `${fieldLabels[String(row.field ?? '')]
              ?? String(row.field ?? '')}: ${String(row.balance ?? '')}`
            : [
              historyOpLabel(String(row.op ?? row.action ?? '')),
              formatDateTime(String(row.at ?? row.createdAt ?? '')),
              String(row.actorId ?? row.createdBy ?? row.actor ?? ''),
            ].filter(Boolean).join(' · ')}
        </p>
      ))}
    </div>
  );
}

export interface RecordBindingCallbacks {
  /** Bảng chọn dòng: ghi selectionVariable + chạy events.onRowSelect. */
  onSelectionChange?: (component: FormComponent, ids: string[]) => void;
  /** Hành động xong: chạy events.onActionDone + refreshOn actionDone. */
  onActionDone?: (component: FormComponent) => void;
  /** Chi tiết lưu xong: chạy events.onRecordSaved + refreshOn. */
  onRecordSaved?: (component: FormComponent, recordId: string) => void;
}

/** Nút/link mang recordBinding: bấm mở drawer chứa mặt bản ghi,
 *  giữ nguyên ngữ nghĩa nút/link hiện có khi không có binding. */
export function RecordBindingTrigger({ identity, component, values,
  locale, disabled, reloadKey, callbacks }: {
  identity: Identity;
  component: FormComponent;
  values: Record<string, unknown>;
  locale: Locale;
  disabled?: boolean;
  reloadKey?: number;
  callbacks?: RecordBindingCallbacks;
}) {
  const [open, setOpen] = useState(false);
  const label = resolveLabel(component.label, locale)
    || tr('design.records');
  return (
    <>
      {component.type === 'link' ? (
        <Typography.Link disabled={disabled}
          onClick={() => { if (!disabled) setOpen(true); }}>
          {label}
        </Typography.Link>
      ) : (
        <Button disabled={disabled} onClick={() => setOpen(true)}>
          {label}
        </Button>
      )}
      <Drawer open={open} onClose={() => setOpen(false)} title={label}
        width="min(960px, 100vw)" destroyOnHidden>
        {open && (
          <RecordBindingView identity={identity} component={component}
            values={values} locale={locale} reloadKey={reloadKey}
            callbacks={callbacks} />
        )}
      </Drawer>
    </>
  );
}

export function RecordBindingView({ identity, component, values, locale,
  reloadKey, callbacks, disabled }: {
  identity: Identity;
  component: FormComponent;
  values: Record<string, unknown>;
  locale: Locale;
  reloadKey?: number;
  callbacks?: RecordBindingCallbacks;
  disabled?: boolean;
}) {
  const binding = component.recordBinding;
  const [opened, setOpened] = useState<
    { typeKey: string; recordId: string } | null>(null);
  const [printing, setPrinting] = useState<
    { typeKey: string; recordId: string } | null>(null);
  const [excelOpen, setExcelOpen] = useState<
    'export' | 'import' | null>(null);
  const [excelReload, setExcelReload] = useState(0);
  if (!isRecordBindingComplete(binding) || !binding) {
    return <NeutralEmpty text={tr('formBuilder.recordNotConfigured')} />;
  }
  const recordId = resolveRecordId(binding, values);
  const needsId = ['action', 'print', 'balances', 'history', 'timeline']
    .includes(binding.view)
    || (binding.view === 'detail' && binding.mode !== 'create');
  const label = resolveLabel(component.label, locale);
  if (needsId && !recordId && !opened && !printing) {
    if (binding.view === 'action') {
      return (
        <Btn variant="secondary" disabled>
          {label || tr('common.action')}
        </Btn>
      );
    }
    return <NeutralEmpty text={tr('formBuilder.recordNotSelected')} />;
  }
  const typeKey = binding.typeKey ?? '';
  const listConfig = {
    ...effectiveRecordListConfig(component),
    fixedFilter: resolveRecordListFilter(binding, values),
  };
  let body: React.ReactNode;
  if (printing) {
    body = (
      <>
        <Btn variant="ghost" onClick={() => setPrinting(null)}>
          ← {tr('common.back')}
        </Btn>
        <PrintRecordView identity={identity} typeKey={printing.typeKey}
          recordId={printing.recordId}
          templateKey={binding.printTemplateKey || undefined} />
      </>
    );
  } else if (opened) {
    body = (
      <RecordDetailPanel identity={identity} typeKey={opened.typeKey}
        recordId={opened.recordId}
        onBack={() => setOpened(null)}
        onPrint={(printType, printId) =>
          setPrinting({ typeKey: printType, recordId: printId })}
        onSaved={(savedId) =>
          callbacks?.onRecordSaved?.(component, savedId)} />
    );
  } else {
    switch (binding.view) {
      case 'list':
        body = (
          <>
            {listConfig.excelMode && (
              <div style={{
                display: 'flex', gap: 8, justifyContent: 'flex-end',
                marginBottom: 8,
              }}>
                {(listConfig.excelMode === 'export'
                  || listConfig.excelMode === 'both') && (
                  <Btn variant="secondary"
                    onClick={() => setExcelOpen('export')}>
                    {tr('formBuilder.recordViewExcelExport')}
                  </Btn>
                )}
                {(listConfig.excelMode === 'import'
                  || listConfig.excelMode === 'both') && (
                  <Btn variant="secondary"
                    onClick={() => setExcelOpen('import')}>
                    {tr('formBuilder.recordViewExcelImport')}
                  </Btn>
                )}
              </div>
            )}
            <RecordListPanel identity={identity} initialTypeKey={typeKey}
              fixedType
              config={listConfig}
              selectedIds={listConfig.selectionVariable
                ? selectedIdsFromValue(values[listConfig.selectionVariable])
                : undefined}
              onSelectionChange={listConfig.selectionVariable
                ? (ids) => callbacks?.onSelectionChange?.(component, ids)
                : undefined}
              externalKeyword={listConfig.searchVariable
                ? String(values[listConfig.searchVariable] ?? '')
                : undefined}
              reloadKey={(reloadKey ?? 0) + excelReload}
              onChanged={() =>
                callbacks?.onRecordSaved?.(component, '')}
              onOpenRecord={(openType, openId) =>
                setOpened({ typeKey: openType, recordId: openId })} />
            <Drawer open={excelOpen !== null}
              onClose={() => setExcelOpen(null)}
              title={excelOpen === 'import'
                ? tr('formBuilder.recordViewExcelImport')
                : tr('formBuilder.recordViewExcelExport')}
              width="min(960px, 100vw)" destroyOnHidden>
              {excelOpen === 'export' && (
                <ExcelExportPanel identity={identity} typeKey={typeKey} />
              )}
              {excelOpen === 'import' && (
                <ExcelImportPanel identity={identity} typeKey={typeKey}
                  onImported={() => {
                    setExcelReload((value) => value + 1);
                    callbacks?.onRecordSaved?.(component, '');
                  }} />
              )}
            </Drawer>
          </>
        );
        break;
      case 'detail':
        body = (
          <RecordDetailPanel identity={identity} typeKey={typeKey}
            recordId={recordId}
            fields={binding.fields}
            mode={binding.mode}
            reloadKey={reloadKey}
            onSaved={(savedId) =>
              callbacks?.onRecordSaved?.(component, savedId)}
            onPrint={(printType, printId) =>
              setPrinting({ typeKey: printType, recordId: printId })} />
        );
        break;
      case 'action':
        body = (
          <RecordActionButtons identity={identity} targetTypeKey={typeKey}
            targetId={recordId}
            actionKey={binding.actionKey || undefined}
            inputs={binding.inputs}
            confirm={component.confirm}
            label={label || undefined}
            disabled={disabled}
            onDone={() => callbacks?.onActionDone?.(component)} />
        );
        break;
      case 'excelExport':
        body = <ExcelExportPanel identity={identity} typeKey={typeKey} />;
        break;
      case 'excelImport':
        body = (
          <ExcelImportPanel identity={identity} typeKey={typeKey}
            onImported={() =>
              callbacks?.onRecordSaved?.(component, '')} />
        );
        break;
      case 'report':
        body = (
          <ReportRunPanel identity={identity}
            initialKey={binding.reportKey} />
        );
        break;
      case 'kanban':
        body = (
          <RecordKanbanView identity={identity} binding={binding}
            locale={locale} reloadKey={reloadKey} disabled={disabled}
            onOpenRecord={(openType, openId) =>
              setOpened({ typeKey: openType, recordId: openId })}
            onMoved={() => callbacks?.onActionDone?.(component)} />
        );
        break;
      case 'timeline':
        body = (
          <RecordTimelineView identity={identity} binding={binding}
            recordId={recordId} locale={locale} reloadKey={reloadKey}
            onOpenRecord={(openType, openId) =>
              setOpened({ typeKey: openType, recordId: openId })} />
        );
        break;
      case 'print':
        body = (
          <PrintRecordView identity={identity} typeKey={typeKey}
            recordId={recordId}
            templateKey={binding.printTemplateKey || undefined} />
        );
        break;
      default:
        body = (
          <BalancesHistoryView identity={identity} typeKey={typeKey}
            recordId={recordId} view={binding.view} locale={locale}
            field={binding.field} limit={binding.limit}
            reloadKey={reloadKey} />
        );
    }
  }
  return (
    <section aria-label={label || tr('design.records')}>
      <Suspense fallback={<Loading />}>{body}</Suspense>
    </section>
  );
}
