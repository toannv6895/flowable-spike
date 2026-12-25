import { t as tr } from '../i18n';
import { useCallback, useEffect, useState } from 'react';
import { Alert, Empty, Input, Select, Spin, Table, Tabs, Tag } from 'antd';
import type { Identity } from '../api/types';
import {
  scheduleApi, ScheduleApiError,
  type Occurrence, type PreviewItem, type ScheduleCalendar,
  type ScheduleDef,
} from '../api/schedule';
import { Btn, IconBtn } from '../ui';
import { CanonicalIcon } from '../icons';

// Panel Lịch trình (Design > Lịch trình): lịch giờ làm việc +
// schedule RRULE + occurrence/DLQ, dùng API thật /api/schedules.
// Ít text, panel-fill, trạng thái loading/empty/error/no-permission
// tách rõ; mọi chuỗi qua i18n.
const ZONES = ['Asia/Ho_Chi_Minh', 'UTC', 'America/New_York',
  'Europe/London', 'Asia/Tokyo'];
const RRULE_PRESETS = [
  'FREQ=DAILY', 'FREQ=WEEKLY;BYDAY=MO,WE,FR',
  'FREQ=MONTHLY;BYMONTHDAY=-1', 'FREQ=HOURLY',
];
const fmtLocal = (v: string) => v.replace('T', ' ').slice(0, 16);
const STATUS_COLOR: Record<string, string> = {
  ACTIVE: 'green', PAUSED: 'gold', CANCELLED: 'default',
  PENDING: 'blue', CLAIMED: 'purple', RETRY: 'orange',
  DONE: 'green', DEAD: 'red',
};

export function SchedulePanel({ identity }: { identity: Identity }) {
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [forbidden, setForbidden] = useState(false);
  const [schedules, setSchedules] = useState<ScheduleDef[]>([]);
  const [calendars, setCalendars] = useState<ScheduleCalendar[]>([]);
  const [dlq, setDlq] = useState<Occurrence[]>([]);
  const [selected, setSelected] = useState<string | null>(null);
  const [occurrences, setOccurrences] = useState<Occurrence[]>([]);
  const [preview, setPreview] = useState<PreviewItem[]>([]);
  const [form, setForm] = useState({
    key: '', name: '', rrule: RRULE_PRESETS[0],
    dtstartLocal: '', zoneId: ZONES[0], calendarKey: '',
    misfirePolicy: 'FIRE_ONCE', actionKey: 'log',
  });
  const [calForm, setCalForm] = useState({
    key: '', name: '', zoneId: ZONES[0], holidays: '',
  });

  const refresh = useCallback(async () => {
    setLoading(true);
    try {
      const [s, c, d] = await Promise.all([
        scheduleApi.schedules(identity),
        scheduleApi.calendars(identity),
        scheduleApi.dlq(identity),
      ]);
      setSchedules(s); setCalendars(c); setDlq(d);
      setForbidden(false); setError(null);
      setSelected((prev) => prev ?? s[0]?.key ?? null);
    } catch (e) {
      if (e instanceof ScheduleApiError && e.status === 403) {
        setForbidden(true);
      } else {
        setError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      setLoading(false);
    }
  }, [identity]);

  useEffect(() => { void refresh(); }, [refresh]);

  useEffect(() => {
    if (!selected) { setOccurrences([]); return; }
    scheduleApi.occurrences(identity, selected)
      .then(setOccurrences).catch(() => setOccurrences([]));
  }, [identity, selected, schedules]);

  const act = async (fn: () => Promise<unknown>) => {
    try { await fn(); await refresh(); }
    catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  };

  if (loading) {
    return <div className="schedule-panel schedule-panel-center">
      <Spin /></div>;
  }
  if (forbidden) {
    return <div className="schedule-panel">
      <Alert type="warning" showIcon
        message={tr('schedule.noPermission')} /></div>;
  }

  const scheduleTab = (
    <div className="schedule-grid">
      <div className="schedule-col">
        <div className="schedule-toolbar">
          <span />
          <IconBtn label={tr('common.refresh')} icon={<CanonicalIcon action="refresh" />} dataIcon="refresh"
            onClick={() => void refresh()} />
        </div>
        {schedules.length === 0
          ? <Empty description={tr('schedule.empty')} />
          : <Table size="small" pagination={false} rowKey="key"
              dataSource={schedules}
              onRow={(r) => ({ onClick: () => setSelected(r.key) })}
              columns={[
                { title: tr('schedule.name'), dataIndex: 'name' },
                { title: tr('schedule.status'), dataIndex: 'status',
                  render: (v: string) =>
                    <Tag color={STATUS_COLOR[v]}>{tr(`schedule.status${v.charAt(0) + v.slice(1).toLowerCase()}` as never)}</Tag> },
                { title: tr('schedule.rrule'), dataIndex: 'rrule',
                  ellipsis: true },
                { title: '', key: 'ops', width: 230, render: (_: unknown,
                    r: ScheduleDef) => (
                  <span className="schedule-ops">
                    {r.status === 'ACTIVE'
                      ? <Btn size="sm" variant="ghost" onClick={() =>
                          void act(() =>
                            scheduleApi.pause(identity, r.key))}>
                          {tr('schedule.pause')}</Btn>
                      : <Btn size="sm" variant="ghost" onClick={() =>
                          void act(() =>
                            scheduleApi.resume(identity, r.key))}>
                          {tr('schedule.resume')}</Btn>}
                    <Btn size="sm" variant="ghost" onClick={() =>
                      void act(() =>
                        scheduleApi.materialize(identity, r.key))}>
                      {tr('schedule.materialize')}</Btn>
                    <Btn size="sm" variant="ghost" onClick={() =>
                      void act(() =>
                        scheduleApi.cancel(identity, r.key))}>
                      {tr('schedule.cancel')}</Btn>
                  </span>) },
              ]} />}
        <div className="schedule-form">
          <strong>{tr('schedule.create')}</strong>
          <Input placeholder={tr('schedule.key')} value={form.key}
            onChange={(e) => setForm({ ...form, key: e.target.value })} />
          <Input placeholder={tr('schedule.name')} value={form.name}
            onChange={(e) => setForm({ ...form, name: e.target.value })} />
          <Select value={form.rrule} style={{ width: '100%' }}
            onChange={(v) => setForm({ ...form, rrule: v })}
            options={RRULE_PRESETS.map((r) => ({ value: r, label: r }))} />
          <Input placeholder="2026-01-05T08:00" value={form.dtstartLocal}
            onChange={(e) =>
              setForm({ ...form, dtstartLocal: e.target.value })} />
          <Select value={form.zoneId} style={{ width: '100%' }}
            onChange={(v) => setForm({ ...form, zoneId: v })}
            options={ZONES.map((z) => ({ value: z, label: z }))} />
          <Select value={form.calendarKey || undefined}
            allowClear placeholder={tr('schedule.calendar')}
            style={{ width: '100%' }}
            onChange={(v) => setForm({ ...form, calendarKey: v ?? '' })}
            options={calendars.map((c) =>
              ({ value: c.key, label: c.name }))} />
          <Select value={form.misfirePolicy} style={{ width: '100%' }}
            onChange={(v) => setForm({ ...form, misfirePolicy: v })}
            options={['SKIP', 'FIRE_ONCE', 'FIRE_ALL_CAPPED']
              .map((m) => ({ value: m, label: m }))} />
          <span className="schedule-ops">
            <Btn size="sm" onClick={() => void act(async () => {
              setPreview(await scheduleApi.preview(identity, {
                rrule: form.rrule, dtstartLocal: form.dtstartLocal,
                zoneId: form.zoneId,
                calendarKey: form.calendarKey || undefined,
                count: 5,
              }));
            })}>{tr('schedule.preview')}</Btn>
            <Btn size="sm" variant="primary" onClick={() => void act(
              () => scheduleApi.create(identity, {
                ...form,
                calendarKey: form.calendarKey || undefined,
                adjustPolicy: form.calendarKey
                  ? 'NEXT_WORKING' : 'NONE',
              }))}>{tr('schedule.create')}</Btn>
          </span>
          {preview.length > 0 && (
            <ul className="schedule-preview">
              {preview.map((p) => (
                <li key={p.scheduledFor}>
                  {fmtLocal(p.localWall)} ({p.offset})</li>))}
            </ul>)}
        </div>
      </div>
      <div className="schedule-col">
        <strong>{tr('schedule.occurrences')}</strong>
        {occurrences.length === 0
          ? <Empty description={tr('schedule.empty')} />
          : <Table size="small" pagination={{ pageSize: 10 }}
              rowKey="id" dataSource={occurrences}
              columns={[
                { title: tr('schedule.localTime'),
                  dataIndex: 'localWall',
                  render: (v: string) => fmtLocal(v) },
                { title: tr('schedule.status'), dataIndex: 'status',
                  render: (v: string) =>
                    <Tag color={STATUS_COLOR[v]}>{tr(`schedule.status${v.charAt(0) + v.slice(1).toLowerCase()}` as never)}</Tag> },
                { title: tr('schedule.attempts'),
                  dataIndex: 'attempts' },
                { title: '', key: 'ops', render: (_: unknown,
                    r: Occurrence) => (
                  r.status === 'DEAD'
                    ? <Btn size="sm" variant="ghost" onClick={() =>
                        void act(() =>
                          scheduleApi.requeue(identity, r.id))}>
                        {tr('schedule.requeue')}</Btn>
                    : (r.status === 'PENDING' || r.status === 'RETRY')
                      ? <Btn size="sm" variant="ghost" onClick={() =>
                          void act(() =>
                            scheduleApi.cancelOccurrence(identity,
                              r.id))}>
                          {tr('schedule.cancel')}</Btn>
                      : null) },
              ]} />}
        <strong>{tr('schedule.dlq')}</strong>
        {dlq.length === 0
          ? <div className="schedule-empty">{tr('schedule.empty')}</div>
          : <Table size="small" pagination={false} rowKey="id"
              dataSource={dlq}
              columns={[
                { title: tr('schedule.name'),
                  dataIndex: 'scheduleKey' },
                { title: tr('schedule.localTime'),
                  dataIndex: 'localWall',
                  render: (v: string) => fmtLocal(v) },
                { title: tr('schedule.error'), dataIndex: 'lastError',
                  ellipsis: true },
                { title: '', key: 'ops', render: (_: unknown,
                    r: Occurrence) => (
                  <Btn size="sm" variant="ghost" onClick={() =>
                    void act(() =>
                      scheduleApi.requeue(identity, r.id))}>
                    {tr('schedule.requeue')}</Btn>) },
              ]} />}
      </div>
    </div>
  );

  const calendarTab = (
    <div className="schedule-grid">
      <div className="schedule-col">
        {calendars.length === 0
          ? <Empty description={tr('schedule.empty')} />
          : <Table size="small" pagination={false} rowKey="key"
              dataSource={calendars}
              columns={[
                { title: tr('schedule.name'), dataIndex: 'name' },
                { title: tr('schedule.zone'), dataIndex: 'zoneId' },
                { title: tr('schedule.holidays'),
                  render: (_: unknown, r: ScheduleCalendar) =>
                    r.holidays.length },
                { title: '', key: 'ops', render: (_: unknown,
                    r: ScheduleCalendar) => (
                  <Btn size="sm" variant="ghost" onClick={() =>
                    void act(() =>
                      scheduleApi.deleteCalendar(identity, r.key))}>
                    {tr('schedule.delete')}</Btn>) },
              ]} />}
      </div>
      <div className="schedule-col">
        <div className="schedule-form">
          <strong>{tr('schedule.createCalendar')}</strong>
          <Input placeholder={tr('schedule.key')} value={calForm.key}
            onChange={(e) =>
              setCalForm({ ...calForm, key: e.target.value })} />
          <Input placeholder={tr('schedule.name')} value={calForm.name}
            onChange={(e) =>
              setCalForm({ ...calForm, name: e.target.value })} />
          <Select value={calForm.zoneId} style={{ width: '100%' }}
            onChange={(v) => setCalForm({ ...calForm, zoneId: v })}
            options={ZONES.map((z) => ({ value: z, label: z }))} />
          <Input.TextArea rows={3}
            placeholder={tr('schedule.holidaysHint')}
            value={calForm.holidays}
            onChange={(e) =>
              setCalForm({ ...calForm, holidays: e.target.value })} />
          <Btn size="sm" variant="primary" onClick={() => void act(
            () => scheduleApi.createCalendar(identity, {
              key: calForm.key, name: calForm.name,
              zoneId: calForm.zoneId,
              weekly: {
                MONDAY: [['08:00', '17:00']],
                TUESDAY: [['08:00', '17:00']],
                WEDNESDAY: [['08:00', '17:00']],
                THURSDAY: [['08:00', '17:00']],
                FRIDAY: [['08:00', '17:00']],
              },
              holidays: calForm.holidays.split(/[\s,]+/)
                .map((h) => h.trim()).filter(Boolean),
              exceptions: {},
            }))}>{tr('schedule.create')}</Btn>
        </div>
      </div>
    </div>
  );

  return (
    <div className="schedule-panel">
      {error && <Alert type="error" showIcon closable
        message={error} onClose={() => setError(null)} />}
      <Tabs items={[
        { key: 'schedules', label: tr('schedule.schedules'),
          children: scheduleTab },
        { key: 'calendars', label: tr('schedule.calendars'),
          children: calendarTab },
      ]} />
    </div>
  );
}
