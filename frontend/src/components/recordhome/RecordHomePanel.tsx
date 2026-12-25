import { useEffect, useState } from 'react';
import { t as tr, useLocale } from '../../i18n';
import type { Identity } from '../../api/types';
import { recordBuilderApi } from '../../api/recordBuilder';
import { Btn, SelectField } from '../../ui';
import {
  DataAccessPolicyBuilderPanel, RecordActionBuilderPanel,
  RecordTypeBuilderPanel, RecordTypeListPanel,
} from '../recordbuilder';
import {
  PrintRecordView, PrintTemplateBuilderPanel, RecordDetailPanel,
  RecordListPanel, ReportBuilderPanel, ReportRunPanel,
} from '../recordreports';
import { ExcelExportPanel } from '../recordexcel/ExcelExportPanel';
import { ExcelImportPanel } from '../recordexcel/ExcelImportPanel';
import { TemplateGalleryPanel } from '../recordtemplates/TemplateGalleryPanel';
import { can, usePermissions } from '../../api/rbacPermissions';

/**
 * Màn tích hợp bản ghi GĐ6 (integrator gắn route): một cửa vào
 * Design cho builder (đội A), danh sách/chi tiết + báo cáo/in
 * (đội B), Excel (đội C) và mẫu sẵn (đội D). Chỉ điều hướng giữa
 * các panel của từng đội, không logic nghiệp vụ riêng.
 */

type Tab = 'types' | 'records' | 'reports' | 'print' | 'templates'
  | 'excel';
type DesignTab = 'types' | 'actions' | 'policy';

export function RecordHomePanel({ identity, initialTypeKey }: {
  identity: Identity;
  /** Lối mở nhanh từ element: mở thẳng định nghĩa loại bản ghi này. */
  initialTypeKey?: string;
}) {
  const locale = useLocale();
  const permissionState = usePermissions(identity);
  const canViewTemplates = can(
    permissionState.permissions, 'templateView');
  const [tab, setTab] = useState<Tab>('types');
  const [designTab, setDesignTab] = useState<DesignTab>('types');
  const [typeKey, setTypeKey] = useState<string | null>(
    initialTypeKey ?? null);
  const [record, setRecord] = useState<
    { typeKey: string; recordId: string } | null>(null);
  const [printing, setPrinting] = useState<
    { typeKey: string; recordId: string } | null>(null);
  const [reportMode, setReportMode] = useState<'run' | 'edit'>('run');
  const [excelTypes, setExcelTypes] = useState<
    { typeKey: string; label: string }[]>([]);
  const [excelType, setExcelType] = useState('');

  useEffect(() => {
    if (tab !== 'excel') return;
    let cancelled = false;
    void recordBuilderApi.listTypes(identity)
      .then((types) => {
        if (cancelled) return;
        const options = types
          .filter((type) => type.status === 'PUBLISHED')
          .map((type) => ({
            typeKey: type.typeKey,
            label: type.labels?.[locale] ?? type.labels?.vi
              ?? type.typeKey,
          }));
        setExcelTypes(options);
        setExcelType((current) => current || options[0]?.typeKey
          || '');
      })
      .catch(() => { if (!cancelled) setExcelTypes([]); });
    return () => { cancelled = true; };
  }, [tab, identity, locale]);

  // Không quyền xem mẫu thì tab Mẫu sẵn ẩn hẳn (no-view ⇒ tab ẩn),
  // kể cả lúc đang tải quyền để không flash tab cấm.
  const tabs: { key: Tab; label: string }[] = [
    { key: 'types', label: tr('design.recordTypes') },
    { key: 'records', label: tr('design.records') },
    { key: 'reports', label: tr('design.recordReports') },
    { key: 'print', label: tr('design.printTemplates') },
    ...(canViewTemplates
      ? [{ key: 'templates' as Tab,
        label: tr('design.recordTemplates') }]
      : []),
    { key: 'excel', label: tr('design.excel') },
  ];
  const activeTab = tab === 'templates' && !canViewTemplates
    ? 'types' : tab;

  return (
    <section aria-label={tr('design.records')}
      style={{ display: 'flex', flexDirection: 'column', gap: 12,
        padding: 16, boxSizing: 'border-box', minWidth: 0 }}>
      <div role="tablist" aria-label={tr('design.records')}
        style={{ display: 'flex', flexWrap: 'wrap', gap: 8 }}>
        {tabs.map((item) => (
          <Btn key={item.key} role="tab"
            variant={activeTab === item.key ? 'primary' : 'secondary'}
            aria-selected={activeTab === item.key}
            onClick={() => setTab(item.key)}>
            {item.label}
          </Btn>
        ))}
      </div>

      {activeTab === 'types' && (
        <>
          <div role="tablist" aria-label={tr('design.recordTypes')}
            style={{ display: 'flex', flexWrap: 'wrap', gap: 8 }}>
            {([
              ['types', tr('design.recordTypes')],
              ['actions', tr('design.recordActions')],
              ['policy', tr('design.dataAccess')],
            ] as [DesignTab, string][]).map(([key, label]) => (
              <Btn key={key} role="tab"
                variant={designTab === key ? 'primary' : 'ghost'}
                aria-selected={designTab === key}
                onClick={() => setDesignTab(key)}>
                {label}
              </Btn>
            ))}
          </div>
          {designTab === 'types' && (typeKey ? (
            <>
              <div>
                <Btn variant="ghost"
                  onClick={() => setTypeKey(null)}>
                  ← {tr('design.recordTypes')}
                </Btn>
              </div>
              <RecordTypeBuilderPanel identity={identity}
                typeKey={typeKey} />
            </>
          ) : (
            <RecordTypeListPanel identity={identity}
              onSelect={setTypeKey} />
          ))}
          {designTab === 'actions' && (
            <RecordActionBuilderPanel identity={identity} />
          )}
          {designTab === 'policy' && (
            <DataAccessPolicyBuilderPanel identity={identity} />
          )}
        </>
      )}

      {activeTab === 'records' && (printing ? (
        <PrintRecordView identity={identity}
          typeKey={printing.typeKey} recordId={printing.recordId}
          onBack={() => setPrinting(null)} />
      ) : record ? (
        <RecordDetailPanel identity={identity}
          typeKey={record.typeKey} recordId={record.recordId}
          onBack={() => setRecord(null)}
          onPrint={(printType, recordId) =>
            setPrinting({ typeKey: printType, recordId })} />
      ) : (
        <RecordListPanel identity={identity}
          onOpenRecord={(openType, recordId) =>
            setRecord({ typeKey: openType, recordId })} />
      ))}

      {activeTab === 'reports' && (
        <>
          <div role="tablist" aria-label={tr('design.recordReports')}
            style={{ display: 'flex', flexWrap: 'wrap', gap: 8 }}>
            <Btn role="tab"
              variant={reportMode === 'run' ? 'primary' : 'ghost'}
              aria-selected={reportMode === 'run'}
              onClick={() => setReportMode('run')}>
              {tr('design.viewReport')}
            </Btn>
            <Btn role="tab"
              variant={reportMode === 'edit' ? 'primary' : 'ghost'}
              aria-selected={reportMode === 'edit'}
              onClick={() => setReportMode('edit')}>
              {tr('design.editReport')}
            </Btn>
          </div>
          {reportMode === 'run'
            ? <ReportRunPanel identity={identity} />
            : <ReportBuilderPanel identity={identity} />}
        </>
      )}

      {activeTab === 'print' && (
        <PrintTemplateBuilderPanel identity={identity} />
      )}

      {activeTab === 'templates' && (
        <TemplateGalleryPanel identity={identity} />
      )}

      {activeTab === 'excel' && (
        <>
          <SelectField label={tr('design.recordTypes')}
            value={excelType}
            onChange={(event) => setExcelType(event.target.value)}
            options={excelTypes.map((type) => ({
              value: type.typeKey, label: type.label,
            }))} />
          {excelType && (
            <>
              <ExcelExportPanel identity={identity}
                typeKey={excelType} />
              <ExcelImportPanel identity={identity}
                typeKey={excelType} />
            </>
          )}
        </>
      )}
    </section>
  );
}
