import { t as tr } from '../../i18n';
import { useEffect, useState } from 'react';
import type { Identity } from '../../api/types';
import {
  recordBuilderApi, type RecordTypeDefinition,
} from '../../api/recordBuilder';
import {
  CALENDAR_VIEWS, type CalendarConfig, type CalendarView,
  type FormComponent, type KanbanConfig, type Locale,
} from '../../formspike/schema';
import { CheckboxField, SelectField, TextField } from '../../ui';

// Panel thuộc tính builder cho element kanban/calendar: chỉ sửa
// config canonical (loại bản ghi + trường), danh sách loại bản ghi
// lấy từ API thật, gõ tay key vẫn được khi API chưa có dữ liệu.

type Patch = (patch: Partial<FormComponent>) => void;

function useRecordTypes(identity: Identity): RecordTypeDefinition[] {
  const [types, setTypes] = useState<RecordTypeDefinition[]>([]);
  useEffect(() => {
    let cancelled = false;
    recordBuilderApi.listTypes(identity)
      .then((list) => { if (!cancelled) setTypes(list); })
      .catch(() => { if (!cancelled) setTypes([]); });
    return () => { cancelled = true; };
  }, [identity]);
  return types;
}

function TypeField({ identity, locale, value, listId, onChange }: {
  identity: Identity;
  locale: Locale;
  value: string;
  listId: string;
  onChange: (typeKey: string) => void;
}) {
  const types = useRecordTypes(identity);
  return (
    <div className="field">
      <label>{tr('design.recordTypes')}</label>
      <TextField aria-label={tr('design.recordTypes')} list={listId}
        value={value}
        onChange={(event) => onChange(event.target.value)} />
      <datalist id={listId}>
        {types.map((type) => (
          <option key={type.typeKey} value={type.typeKey}>
            {type.labels?.[locale] ?? type.labels?.vi ?? type.typeKey}
          </option>
        ))}
      </datalist>
    </div>
  );
}

function TextProp({ label, value, placeholder, onChange }: {
  label: string;
  value?: string;
  placeholder?: string;
  onChange: (value: string | undefined) => void;
}) {
  return (
    <div className="field">
      <label>{label}</label>
      <TextField aria-label={label} placeholder={placeholder}
        value={value ?? ''}
        onChange={(event) =>
          onChange(event.target.value.trim() || undefined)} />
    </div>
  );
}

/** Ô text thô parse khi rời ô: gõ dở "DOING:" không bị format
 *  lại xoá mất chữ đang gõ. */
function RawTextProp({ label, initial, placeholder, onCommit }: {
  label: string;
  initial: string;
  placeholder?: string;
  onCommit: (text: string) => void;
}) {
  const [text, setText] = useState(initial);
  return (
    <div className="field">
      <label>{label}</label>
      <TextField aria-label={label} placeholder={placeholder}
        value={text}
        onChange={(event) => setText(event.target.value)}
        onBlur={() => onCommit(text)} />
    </div>
  );
}

function parseWip(text: string): Record<string, number> | undefined {
  const entries = text.split(',').map((part) => part.trim())
    .filter(Boolean).flatMap((part) => {
      const [status, raw] = part.split(':').map((item) => item?.trim());
      const limit = Number(raw);
      return status && Number.isInteger(limit) && limit > 0
        ? [[status, limit] as const] : [];
    });
  return entries.length ? Object.fromEntries(entries) : undefined;
}

function KanbanEditor({ identity, locale, component, onPatch }: {
  identity: Identity;
  locale: Locale;
  component: FormComponent;
  onPatch: Patch;
}) {
  const config: KanbanConfig = component.kanban ?? { typeKey: '' };
  const patch = (next: Partial<KanbanConfig>) =>
    onPatch({ kanban: { ...config, ...next } });
  return (
    <div>
      <TypeField identity={identity} locale={locale}
        value={config.typeKey} listId={`kanban-types-${component.id}`}
        onChange={(typeKey) => patch({ typeKey })} />
      <TextProp label={tr('formBuilder.recordKanbanTitleField')}
        placeholder="name" value={config.titleField}
        onChange={(titleField) => patch({ titleField })} />
      <RawTextProp key={`card-${component.id}`}
        label={tr('formBuilder.recordKanbanCardFields')}
        placeholder="amount, owner"
        initial={(config.cardFields ?? []).join(', ')}
        onCommit={(text) => patch({
          cardFields: text.split(',')
            .map((field) => field.trim()).filter(Boolean),
        })} />
      <TextProp label={tr('formBuilder.recordKanbanSumField')}
        placeholder="amount" value={config.sumField}
        onChange={(sumField) => patch({ sumField })} />
      <TextProp label={tr('formBuilder.kanbanSwimlaneField')}
        placeholder="owner" value={config.swimlaneField}
        onChange={(swimlaneField) => patch({ swimlaneField })} />
      <RawTextProp key={`wip-${component.id}`}
        label={tr('formBuilder.kanbanWipLimits')}
        placeholder="DOING:5, REVIEW:3"
        initial={Object.entries(config.wipLimits ?? {})
          .map(([status, limit]) => `${status}:${limit}`).join(', ')}
        onCommit={(text) => patch({ wipLimits: parseWip(text) })} />
      <CheckboxField className="builder-check builder-check-mb8"
        label={tr('formBuilder.kanbanAllowMove')}
        checked={config.allowMove !== false}
        onChange={(event) => patch({
          allowMove: event.target.checked ? undefined : false,
        })} />
      <CheckboxField className="builder-check builder-check-mb8"
        label={tr('formBuilder.kanbanSearch')}
        checked={config.search !== false}
        onChange={(event) => patch({
          search: event.target.checked ? undefined : false,
        })} />
    </div>
  );
}

const VIEW_LABEL: Record<CalendarView, Parameters<typeof tr>[0]> = {
  month: 'formBuilder.calendarViewMonth',
  week: 'formBuilder.calendarViewWeek',
  day: 'formBuilder.calendarViewDay',
  list: 'formBuilder.calendarViewList',
  resource: 'formBuilder.calendarViewResource',
};

function CalendarEditor({ identity, locale, component, onPatch }: {
  identity: Identity;
  locale: Locale;
  component: FormComponent;
  onPatch: Patch;
}) {
  const config: CalendarConfig = component.calendar
    ?? { typeKey: '', startField: 'startsAt' };
  const patch = (next: Partial<CalendarConfig>) =>
    onPatch({ calendar: { ...config, ...next } });
  return (
    <div>
      <TypeField identity={identity} locale={locale}
        value={config.typeKey} listId={`calendar-types-${component.id}`}
        onChange={(typeKey) => patch({ typeKey })} />
      <TextProp label={tr('formBuilder.recordKanbanTitleField')}
        placeholder="name" value={config.titleField}
        onChange={(titleField) => patch({ titleField })} />
      <div className="grid-2">
        <TextProp label={tr('formBuilder.calendarStartField')}
          placeholder="startsAt" value={config.startField}
          onChange={(startField) =>
            patch({ startField: startField ?? '' })} />
        <TextProp label={tr('formBuilder.calendarEndField')}
          placeholder="endsAt" value={config.endField}
          onChange={(endField) => patch({ endField })} />
      </div>
      <TextProp label={tr('formBuilder.calendarResourceField')}
        placeholder="room" value={config.resourceField}
        onChange={(resourceField) => patch({ resourceField })} />
      <div className="grid-2">
        <div className="field">
          <label>{tr('formBuilder.calendarView')}</label>
          <SelectField aria-label={tr('formBuilder.calendarView')}
            value={config.view ?? 'month'}
            onChange={(event) => patch({
              view: event.target.value as CalendarView,
            })}>
            {CALENDAR_VIEWS.map((view) => (
              <option key={view} value={view}>
                {tr(VIEW_LABEL[view])}
              </option>
            ))}
          </SelectField>
        </div>
        <div className="field">
          <label>{tr('formBuilder.calendarFirstDay')}</label>
          <SelectField aria-label={tr('formBuilder.calendarFirstDay')}
            value={String(config.firstDay ?? 1)}
            onChange={(event) => patch({
              firstDay: Number(event.target.value) as 0 | 1,
            })}>
            <option value="1">{tr('formBuilder.calendarMonday')}</option>
            <option value="0">{tr('formBuilder.calendarSunday')}</option>
          </SelectField>
        </div>
      </div>
      <div className="field">
        <label>{tr('formBuilder.calendarSlot')}</label>
        <SelectField aria-label={tr('formBuilder.calendarSlot')}
          value={String(config.slotMinutes ?? 30)}
          onChange={(event) => patch({
            slotMinutes: Number(event.target.value) as 15 | 30 | 60,
          })}>
          {[15, 30, 60].map((minutes) => (
            <option key={minutes} value={minutes}>{minutes}</option>
          ))}
        </SelectField>
      </div>
      <CheckboxField className="builder-check builder-check-mb8"
        label={tr('formBuilder.calendarAllowMove')}
        checked={config.allowMove !== false}
        onChange={(event) => patch({
          allowMove: event.target.checked ? undefined : false,
        })} />
      <CheckboxField className="builder-check builder-check-mb8"
        label={tr('formBuilder.calendarAllowResize')}
        checked={config.allowResize !== false}
        onChange={(event) => patch({
          allowResize: event.target.checked ? undefined : false,
        })} />
    </div>
  );
}

export function KanbanCalendarEditor(props: {
  identity: Identity;
  locale: Locale;
  component: FormComponent;
  onPatch: Patch;
}) {
  return props.component.type === 'kanban'
    ? <KanbanEditor {...props} />
    : <CalendarEditor {...props} />;
}
