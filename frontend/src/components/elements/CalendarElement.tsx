import { t as tr } from '../../i18n';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Empty, Spin } from 'antd';
import FullCalendar from '@fullcalendar/react';
import dayGridPlugin from '@fullcalendar/daygrid';
import timeGridPlugin from '@fullcalendar/timegrid';
import interactionPlugin from '@fullcalendar/interaction';
import listPlugin from '@fullcalendar/list';
import viLocale from '@fullcalendar/core/locales/vi';
import type { Identity } from '../../api/types';
import {
  recordBuilderApi, type RecordView,
} from '../../api/recordBuilder';
import type {
  CalendarConfig, CalendarView, Locale,
} from '../../formspike/schema';
import {
  calendarEvents, calendarInitialView, calendarViews, eventOnDay,
  resizeEvent, resourceLanes, shiftEvent, weekDays,
  type CalendarEventItem,
} from '../../formspike/kanbanCalendar';
import { CanonicalIcon } from '../../icons';
import { Btn, IconBtn } from '../../ui';

// Adapter lịch/lịch nguồn lực (P0 workflow desktop): schema
// CalendarConfig là nguồn sự thật, FullCalendar Standard (MIT,
// pin 6.1.22) chỉ render tháng/tuần/ngày/danh sách và cơ học
// kéo-thả; view resource (hàng nguồn lực × ngày) tự dựng vì
// resource timeline của FullCalendar là Premium, DayPilot Lite
// (Apache-2.0) bị loại do hệ thiết kế thứ hai + không phím tắt.
// File này lazy-load: bundle lịch không vào main bundle.
// Kéo/kéo giãn ghi start/end/resource qua API bản ghi với
// rowVersion; phân quyền + lịch sử thay đổi phía server quyết,
// lỗi thì hoàn tác hiển thị và báo trung tính.

const FC_VIEW: Record<Exclude<CalendarView, 'resource'>, string> = {
  month: 'dayGridMonth',
  week: 'timeGridWeek',
  day: 'timeGridDay',
  list: 'listWeek',
};

const VIEW_LABEL: Record<CalendarView, Parameters<typeof tr>[0]> = {
  month: 'formBuilder.calendarViewMonth',
  week: 'formBuilder.calendarViewWeek',
  day: 'formBuilder.calendarViewDay',
  list: 'formBuilder.calendarViewList',
  resource: 'formBuilder.calendarViewResource',
};

export default function CalendarElement({ identity, config, locale,
  reloadKey, disabled, height, onOpenRecord, onMoved }: {
  identity: Identity;
  config: CalendarConfig;
  locale: Locale;
  reloadKey?: number;
  disabled?: boolean;
  height?: number;
  onOpenRecord?: (typeKey: string, recordId: string) => void;
  onMoved?: () => void;
}) {
  const typeKey = config.typeKey ?? '';
  const views = useMemo(() => calendarViews(config), [config]);
  const [view, setView] = useState<CalendarView>(
    () => calendarInitialView(config));
  const [records, setRecords] = useState<RecordView[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [moveFailed, setMoveFailed] = useState(false);
  // anchor: tuần của view resource; titleDate: kỳ đang xem của
  // FullCalendar (datesSet trả đầu kỳ, không dùng làm anchor tuần).
  const [anchor, setAnchor] = useState(() => new Date());
  const [titleDate, setTitleDate] = useState(() => new Date());
  const [dragId, setDragId] = useState<string | null>(null);
  const calendarRef = useRef<FullCalendar | null>(null);
  const canMove = config.allowMove !== false && !disabled;
  const firstDay = config.firstDay ?? 1;

  const load = useCallback(async () => {
    const page = await recordBuilderApi.queryRecords(
      identity, typeKey, { limit: 200 });
    setRecords(page.items);
  }, [identity, typeKey]);

  useEffect(() => {
    let cancelled = false;
    setRecords(null);
    setFailed(false);
    load().catch(() => { if (!cancelled) setFailed(true); });
    return () => { cancelled = true; };
  }, [load, reloadKey]);

  const events = useMemo(
    () => calendarEvents(records ?? [], config),
    [records, config]);

  if (failed) {
    return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
      description={tr('formBuilder.recordLoadFailed')} />;
  }
  if (records === null) {
    return (
      <div style={{ display: 'flex', justifyContent: 'center', padding: 24 }}>
        <Spin />
      </div>
    );
  }

  const applyPatch = async (event: CalendarEventItem,
    patch: Record<string, string>): Promise<boolean> => {
    setMoveFailed(false);
    try {
      await recordBuilderApi.updateRecord(
        identity, typeKey, event.record.id, {
          rowVersion: event.record.rowVersion,
          data: { ...event.record.data, ...patch },
        });
      await load();
      onMoved?.();
      return true;
    } catch {
      setMoveFailed(true);
      await load().catch(() => { /* giữ lịch cũ, banner đã báo */ });
      return false;
    }
  };

  const step = (direction: -1 | 1) => {
    if (view === 'resource') {
      setAnchor((current) => {
        const next = new Date(current);
        next.setDate(current.getDate() + direction * 7);
        return next;
      });
      return;
    }
    const api = calendarRef.current?.getApi();
    if (!api) return;
    if (direction < 0) api.prev(); else api.next();
    setTitleDate(api.getDate());
    setAnchor(api.getDate());
  };

  const goToday = () => {
    setAnchor(new Date());
    setTitleDate(new Date());
    calendarRef.current?.getApi().today();
  };

  const changeView = (next: CalendarView) => {
    setView(next);
    if (next !== 'resource') {
      const api = calendarRef.current?.getApi();
      api?.changeView(FC_VIEW[next]);
      if (api) setTitleDate(api.getDate());
    }
  };

  const title = (view === 'resource' ? anchor : titleDate)
    .toLocaleDateString(
    locale === 'vi' ? 'vi-VN' : 'en-US',
    { month: 'long', year: 'numeric' });

  const renderResource = () => {
    const days = weekDays(anchor, firstDay);
    const lanes = resourceLanes(events);
    const dragEvent = events.find((event) => event.id === dragId);
    const dayLabel = (day: Date) => day.toLocaleDateString(
      locale === 'vi' ? 'vi-VN' : 'en-US',
      { weekday: 'short', day: '2-digit', month: '2-digit' });
    return (
      <div style={{ overflowX: 'auto' }} data-testid="calendar-resource">
        <table style={{
          borderCollapse: 'collapse', width: '100%', minWidth: 760,
          fontSize: 'var(--ds-font-sm)',
        }}>
          <thead>
            <tr>
              <th style={cellStyle(true)} aria-label={tr(
                'formBuilder.calendarViewResource')} />
              {days.map((day) => (
                <th key={day.toISOString()} style={cellStyle(true)}>
                  {dayLabel(day)}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {lanes.map((lane) => (
              <tr key={lane.resource || '__none'}>
                <th style={{
                  ...cellStyle(true), textAlign: 'left',
                  whiteSpace: 'nowrap',
                }}>
                  {lane.resource
                    || tr('formBuilder.calendarNoResource')}
                </th>
                {days.map((day) => {
                  const cellEvents = lane.events.filter(
                    (event) => eventOnDay(event, day));
                  return (
                    <td key={day.toISOString()} style={cellStyle(false)}
                      onDragOver={(e) => {
                        if (canMove && dragEvent) e.preventDefault();
                      }}
                      onDrop={(e) => {
                        e.preventDefault();
                        if (!canMove || !dragEvent) return;
                        const start = new Date(dragEvent.start);
                        const target = new Date(
                          day.getFullYear(), day.getMonth(),
                          day.getDate(), start.getHours(),
                          start.getMinutes());
                        const patch = shiftEvent(
                          dragEvent, target, config);
                        if (config.resourceField
                          && (dragEvent.resource ?? '') !== lane.resource) {
                          patch[config.resourceField] = lane.resource;
                        }
                        void applyPatch(dragEvent, patch);
                        setDragId(null);
                      }}>
                      {cellEvents.map((event) => (
                        <div key={event.id}
                          data-calendar-event={event.id}
                          draggable={canMove}
                          onDragStart={() => setDragId(event.id)}
                          onDragEnd={() => setDragId(null)}
                          style={{
                            background: 'var(--ds-primary-tint)',
                            color: 'var(--ds-primary)',
                            borderRadius: 'var(--ds-radius)',
                            padding: '3px 6px', marginBottom: 4,
                            cursor: canMove ? 'grab' : 'default',
                            overflowWrap: 'anywhere',
                          }}>
                          <button type="button"
                            onClick={() => onOpenRecord?.(
                              typeKey, event.id)}
                            style={{
                              all: 'unset', cursor: 'pointer',
                              fontWeight: 600,
                            }}>
                            {event.title}
                          </button>
                          {!event.allDay && (
                            <span> {event.start.slice(11, 16)}</span>
                          )}
                        </div>
                      ))}
                    </td>
                  );
                })}
              </tr>
            ))}
          </tbody>
        </table>
        {lanes.length === 0 && (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
            description={tr('formBuilder.calendarEmpty')} />
        )}
      </div>
    );
  };

  return (
    <div data-testid="calendar-element" className="flw-calendar"
      style={{
        // Biến theme của adapter lịch đặt inline từ token chung:
        // styles.css không định nghĩa biến ngoài --wa-* (gate F1).
        '--fc-border-color': 'var(--ds-border-subtle)',
        '--fc-page-bg-color': 'var(--ds-surface)',
        '--fc-neutral-bg-color': 'var(--ds-surface-2)',
        '--fc-today-bg-color': 'var(--ds-primary-tint)',
        '--fc-event-bg-color': 'var(--ds-primary)',
        '--fc-event-border-color': 'var(--ds-primary)',
        '--fc-event-text-color': '#fff',
        '--fc-list-event-hover-bg-color': 'var(--ds-surface-2)',
      } as React.CSSProperties}>
      {moveFailed && (
        <p role="alert" style={{
          margin: '0 0 8px', color: 'var(--ds-danger)',
          fontSize: 'var(--ds-font-sm)',
        }}>
          {tr('formBuilder.calendarMoveFailed')}
        </p>
      )}
      <div style={{
        display: 'flex', alignItems: 'center', gap: 8,
        flexWrap: 'wrap', marginBottom: 10,
      }}>
        <IconBtn size="sm" label={tr('formBuilder.calendarPrev')}
          dataIcon="chevronLeft"
          icon={<CanonicalIcon action="chevronLeft" />}
          onClick={() => step(-1)} />
        <Btn size="sm" variant="ghost" onClick={goToday}>
          {tr('formBuilder.calendarToday')}
        </Btn>
        <IconBtn size="sm" label={tr('formBuilder.calendarNext')}
          dataIcon="chevronRight"
          icon={<CanonicalIcon action="chevronRight" />}
          onClick={() => step(1)} />
        <strong style={{
          fontSize: 'var(--ds-font)',
        }}>
          {title}
        </strong>
        <div style={{
          marginLeft: 'auto', display: 'flex', gap: 4, flexWrap: 'wrap',
        }} role="group" aria-label={tr('formBuilder.calendarView')}>
          {views.map((item) => (
            <Btn key={item} size="sm"
              variant={view === item ? 'primary' : 'ghost'}
              dataPrimary={false}
              aria-pressed={view === item}
              onClick={() => changeView(item)}>
              {tr(VIEW_LABEL[item])}
            </Btn>
          ))}
        </div>
      </div>
      {view === 'resource' ? renderResource() : (
        <FullCalendar
          ref={calendarRef}
          plugins={[dayGridPlugin, timeGridPlugin, interactionPlugin,
            listPlugin]}
          initialView={FC_VIEW[view]}
          headerToolbar={false}
          locale={locale === 'vi' ? viLocale : 'en'}
          firstDay={firstDay}
          height={height ?? 560}
          slotDuration={`00:${config.slotMinutes ?? 30}:00`}
          editable={canMove}
          eventStartEditable={canMove}
          eventDurationEditable={canMove
            && config.allowResize !== false && Boolean(config.endField)}
          dayMaxEvents={3}
          nowIndicator
          events={events.map((event) => ({
            id: event.id,
            title: event.title,
            start: event.start,
            end: event.end,
            allDay: event.allDay,
          }))}
          eventClick={(info) => onOpenRecord?.(typeKey, info.event.id)}
          eventDrop={(info) => {
            const event = events.find(
              (item) => item.id === info.event.id);
            if (!event || !info.event.start) {
              info.revert();
              return;
            }
            void applyPatch(event,
              shiftEvent(event, info.event.start, config))
              .then((ok) => { if (!ok) info.revert(); });
          }}
          eventResize={(info) => {
            const event = events.find(
              (item) => item.id === info.event.id);
            const patch = event && info.event.end
              ? resizeEvent(event, info.event.end, config) : null;
            if (!event || !patch) {
              info.revert();
              return;
            }
            void applyPatch(event, patch)
              .then((ok) => { if (!ok) info.revert(); });
          }}
          datesSet={(info) => setTitleDate(info.view.currentStart)}
        />
      )}
      {events.length === 0 && view !== 'resource' && (
        <p style={{
          margin: '8px 0 0', color: 'var(--ds-text-muted)',
          fontSize: 'var(--ds-font-sm)', textAlign: 'center',
        }}>
          {tr('formBuilder.calendarEmpty')}
        </p>
      )}
    </div>
  );
}

function cellStyle(header: boolean): React.CSSProperties {
  return {
    border: '1px solid var(--ds-border-subtle)',
    padding: '6px 8px',
    verticalAlign: 'top',
    minWidth: 96,
    background: header ? 'var(--ds-surface-2)' : 'var(--ds-surface)',
    color: 'var(--ds-text)',
    fontWeight: header ? 600 : undefined,
  };
}
