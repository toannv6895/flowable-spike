import { t as tr } from '../../i18n';
import { Suspense, lazy, useState } from 'react';
import { Empty, Spin } from 'antd';
import type { Identity } from '../../api/types';
import type { FormComponent, Locale } from '../../formspike/schema';
import { kanbanBinding } from '../../formspike/kanbanCalendar';
import { Btn } from '../../ui';

// Runtime element kanban/calendar: adapter mỏng từ config canonical
// sang board bản ghi sẵn có (kanban) và CalendarElement lazy
// (FullCalendar chỉ tải khi element xuất hiện). Bấm thẻ/sự kiện mở
// chi tiết bản ghi cùng mặt với recordBinding; chuyển thẻ/đổi lịch
// báo onMoved để nối events/refresh của form.

const RecordKanbanView = lazy(() => import('../RecordBoardView')
  .then((module) => ({ default: module.RecordKanbanView })));
const CalendarElement = lazy(() => import('./CalendarElement'));
const RecordDetailPanel = lazy(() => import('../recordreports/records/RecordDetailPanel')
  .then((module) => ({ default: module.RecordDetailPanel })));

function Loading() {
  return (
    <div style={{ display: 'flex', justifyContent: 'center', padding: 24 }}>
      <Spin />
    </div>
  );
}

export default function KanbanCalendarElement({ identity, component,
  locale, reloadKey, disabled, onMoved }: {
  identity: Identity;
  component: FormComponent;
  locale: Locale;
  reloadKey?: number;
  disabled?: boolean;
  onMoved?: () => void;
}) {
  const [opened, setOpened] = useState<
    { typeKey: string; recordId: string } | null>(null);
  const [detailReload, setDetailReload] = useState(0);

  if (opened) {
    return (
      <div>
        <Btn variant="ghost" onClick={() => setOpened(null)}>
          ← {tr('common.back')}
        </Btn>
        <Suspense fallback={<Loading />}>
          <RecordDetailPanel identity={identity}
            typeKey={opened.typeKey} recordId={opened.recordId}
            reloadKey={detailReload}
            onBack={() => setOpened(null)}
            onSaved={() => {
              setDetailReload((value) => value + 1);
              onMoved?.();
            }} />
        </Suspense>
      </div>
    );
  }

  if (component.type === 'kanban') {
    const config = component.kanban;
    if (!config?.typeKey?.trim()) {
      return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
        description={tr('formBuilder.recordNotConfigured')} />;
    }
    return (
      <Suspense fallback={<Loading />}>
        <RecordKanbanView identity={identity}
          binding={kanbanBinding(config)} locale={locale}
          reloadKey={reloadKey} disabled={disabled}
          wipLimits={config.wipLimits}
          swimlaneField={config.swimlaneField}
          allowMove={config.allowMove !== false}
          searchable={config.search !== false}
          onOpenRecord={(typeKey, recordId) =>
            setOpened({ typeKey, recordId })}
          onMoved={onMoved} />
      </Suspense>
    );
  }

  const config = component.calendar;
  if (!config?.typeKey?.trim() || !config.startField?.trim()) {
    return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
      description={tr('formBuilder.recordNotConfigured')} />;
  }
  return (
    <Suspense fallback={<Loading />}>
      <CalendarElement identity={identity} config={config}
        locale={locale} reloadKey={reloadKey} disabled={disabled}
        height={component.height}
        onOpenRecord={(typeKey, recordId) =>
          setOpened({ typeKey, recordId })}
        onMoved={onMoved} />
    </Suspense>
  );
}
