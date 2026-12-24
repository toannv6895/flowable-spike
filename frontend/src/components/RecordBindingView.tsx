import { t as tr } from '../i18n';
import { Suspense, lazy, useEffect, useState } from 'react';
import { Button, Drawer, Empty, Spin, Typography } from 'antd';
import type { Identity } from '../api/types';
import { recordBuilderApi } from '../api/recordBuilder';
import { FormComponent, Locale, resolveLabel } from '../formspike/schema';
import {
  isRecordBindingComplete, resolveRecordId,
} from '../formspike/recordBinding';
import { Btn } from '../ui';

// Runtime của field recordBinding (field-first A2): element chỉ giữ
// tham chiếu model Design, mặt hiển thị dùng lại nguyên component
// bản ghi sẵn có (danh sách/chi tiết/hành động/Excel/báo cáo/in)
// và API thật cho số dư/lịch sử. Không mock, không raw UUID: chưa
// gắn/chưa chọn bản ghi hiện trạng thái trống trung tính.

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

function NeutralEmpty({ text }: { text: string }) {
  return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={text} />;
}

/** Số dư/lịch sử: chưa có panel đứng riêng, đọc API thật và hiện
 *  nhãn trường theo định nghĩa loại bản ghi (thiếu nhãn mới dùng
 *  tên trường, không hiện id bản ghi). */
function BalancesHistoryView({ identity, typeKey, recordId, view, locale }: {
  identity: Identity;
  typeKey: string;
  recordId: string;
  view: 'balances' | 'history';
  locale: Locale;
}) {
  const [rows, setRows] = useState<Record<string, unknown>[] | null>(null);
  const [fieldLabels, setFieldLabels] = useState<Record<string, string>>({});
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    let cancelled = false;
    setRows(null);
    setFailed(false);
    const load = view === 'balances'
      ? recordBuilderApi.recordBalances(identity, typeKey, recordId)
      : recordBuilderApi.recordHistory(identity, typeKey, recordId);
    load.then((data) => { if (!cancelled) setRows(data); })
      .catch(() => { if (!cancelled) setFailed(true); });
    recordBuilderApi.getType(identity, typeKey)
      .then((definition) => {
        if (cancelled) return;
        setFieldLabels(Object.fromEntries(definition.fields.map((field) => [
          field.name,
          field.labels?.[locale] ?? field.labels?.vi ?? field.name,
        ])));
      })
      .catch(() => { /* nhãn trường là phụ trợ, lỗi thì dùng tên trường */ });
    return () => { cancelled = true; };
  }, [identity, typeKey, recordId, view, locale]);
  if (failed) return <NeutralEmpty text={tr('formBuilder.recordLoadFailed')} />;
  if (rows === null) return <Loading />;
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
              String(row.action ?? row.kind ?? ''),
              String(row.createdAt ?? row.at ?? ''),
              String(row.createdBy ?? row.actor ?? ''),
            ].filter(Boolean).join(' · ')}
        </p>
      ))}
    </div>
  );
}

/** Nút/link mang recordBinding: bấm mở drawer chứa mặt bản ghi,
 *  giữ nguyên ngữ nghĩa nút/link hiện có khi không có binding. */
export function RecordBindingTrigger({ identity, component, values,
  locale, disabled }: {
  identity: Identity;
  component: FormComponent;
  values: Record<string, unknown>;
  locale: Locale;
  disabled?: boolean;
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
            values={values} locale={locale} />
        )}
      </Drawer>
    </>
  );
}

export function RecordBindingView({ identity, component, values, locale }: {
  identity: Identity;
  component: FormComponent;
  values: Record<string, unknown>;
  locale: Locale;
}) {
  const binding = component.recordBinding;
  const [opened, setOpened] = useState<
    { typeKey: string; recordId: string } | null>(null);
  const [printing, setPrinting] = useState<
    { typeKey: string; recordId: string } | null>(null);
  if (!isRecordBindingComplete(binding) || !binding) {
    return <NeutralEmpty text={tr('formBuilder.recordNotConfigured')} />;
  }
  const recordId = resolveRecordId(binding, values);
  const needsId = ['detail', 'action', 'print', 'balances', 'history']
    .includes(binding.view);
  if (needsId && !recordId && !opened && !printing) {
    return <NeutralEmpty text={tr('formBuilder.recordNotSelected')} />;
  }
  const typeKey = binding.typeKey ?? '';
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
          setPrinting({ typeKey: printType, recordId: printId })} />
    );
  } else {
    switch (binding.view) {
      case 'list':
        body = (
          <RecordListPanel identity={identity} initialTypeKey={typeKey}
            onOpenRecord={(openType, openId) =>
              setOpened({ typeKey: openType, recordId: openId })} />
        );
        break;
      case 'detail':
        body = (
          <RecordDetailPanel identity={identity} typeKey={typeKey}
            recordId={recordId}
            onPrint={(printType, printId) =>
              setPrinting({ typeKey: printType, recordId: printId })} />
        );
        break;
      case 'action':
        body = (
          <RecordActionButtons identity={identity} targetTypeKey={typeKey}
            targetId={recordId}
            actionKey={binding.actionKey || undefined} />
        );
        break;
      case 'excelExport':
        body = <ExcelExportPanel identity={identity} typeKey={typeKey} />;
        break;
      case 'excelImport':
        body = <ExcelImportPanel identity={identity} typeKey={typeKey} />;
        break;
      case 'report':
        body = (
          <ReportRunPanel identity={identity}
            initialKey={binding.reportKey} />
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
            recordId={recordId} view={binding.view} locale={locale} />
        );
    }
  }
  const label = resolveLabel(component.label, locale);
  return (
    <section aria-label={label || tr('design.records')}>
      <Suspense fallback={<Loading />}>{body}</Suspense>
    </section>
  );
}
