import { useState } from 'react';
import {
  Avatar, Button, ColorPicker, DatePicker, Empty, Input, InputNumber,
  Progress, QRCode, Segmented, Select, Tag,
} from 'antd';
import { BarcodeOutlined } from '@ant-design/icons';
import dayjs from 'dayjs';
import { FormComponent, Locale, resolveLabel } from '../../formspike/schema';
import {
  barcodeBars, cardViews, formatJsonValue, formatVnPhone,
  mapPointFromRatio, mapRatioOfPoint, markdownToSafeHtml,
  normalizeMapValue, normalizeSmartInput, normalizeVnPhone,
  sanitizeMarkdown,
} from '../../formspike/p1bElements';
import { t as tr } from '../../i18n';

// Adapter antd cho element P1 cụm B layout/input — lazy-load từ
// AntdFormView để QRCode/ColorPicker/OTP không vào bundle chính khi
// form không dùng. Schema riêng là nguồn sự thật; file này chỉ chuyển
// schema + giá trị <-> control antd. Map không tile/CDN ngoài: lưới
// toạ độ svg tự vẽ. Mã vạch Code39 svg tự vẽ; QR qua antd QRCode svg.

export interface P1bElementFieldProps {
  component: FormComponent;
  locale: Locale;
  disabled?: boolean;
  placeholder?: string;
  value?: unknown;
  onChange?: (value: unknown) => void;
  options: { label: string; value: string }[];
}

const FRAME: React.CSSProperties = {
  border: '1px solid var(--ds-border-subtle)',
  borderRadius: 8,
  background: 'var(--ds-surface)',
  padding: 12,
};

function CardListField(props: P1bElementFieldProps) {
  const { component: c, locale } = props;
  const config = c.cardList;
  const cards = cardViews(config, locale, props.options);
  const layout = config?.layout ?? 'card';
  const columns = layout === 'section' ? 1 : (config?.columns ?? 3);
  const selectable = config?.selectable !== false;
  const selected = typeof props.value === 'string' ? props.value : '';
  if (cards.length === 0) {
    return (
      <div style={{ ...FRAME, minHeight: 120, display: 'flex',
        alignItems: 'center', justifyContent: 'center' }}
        data-testid="p1b-card-list">
        <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
          description={tr('form.p1bCardEmpty')} />
      </div>
    );
  }
  return (
    <div data-testid="p1b-card-list" role={selectable ? 'listbox' : undefined}
      aria-label={resolveLabel(c.label, locale)}
      style={{ display: 'grid', gap: 12,
        gridTemplateColumns: `repeat(${columns}, minmax(0, 1fr))` }}>
      {cards.map((card) => {
        const isSelected = selectable && selected === card.id;
        const body = (
          <>
            {layout === 'gallery' && card.imageSrc ? (
              <img src={card.imageSrc} alt={card.title}
                style={{ width: '100%', height: 120, objectFit: 'cover',
                  borderRadius: 6, display: 'block' }} />
            ) : null}
            <div style={{ display: 'flex', gap: 10, alignItems: 'center',
              minWidth: 0 }}>
              {layout !== 'gallery' || !card.imageSrc ? (
                <Avatar size={40} style={{
                  background: 'var(--ds-primary)', flex: 'none' }}>
                  {card.avatarText}
                </Avatar>
              ) : null}
              <div style={{ minWidth: 0, flex: 1 }}>
                <div style={{ fontWeight: 600, overflow: 'hidden',
                  textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                  {card.title}
                </div>
                {card.subtitle ? (
                  <div style={{ color: 'var(--ds-text-muted)',
                    fontSize: 12, overflow: 'hidden',
                    textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                    {card.subtitle}
                  </div>
                ) : null}
              </div>
              {card.badge ? (
                <Tag color={card.status === 'danger' ? 'red'
                  : card.status === 'warning' ? 'gold'
                    : card.status === 'success' ? 'green' : 'blue'}>
                  {card.badge}
                </Tag>
              ) : null}
            </div>
            {card.description ? (
              <div style={{ color: 'var(--ds-text-muted)', fontSize: 13,
                marginTop: 8 }}>
                {card.description}
              </div>
            ) : null}
            {card.progress !== undefined ? (
              <Progress percent={card.progress} size="small"
                style={{ marginTop: 8 }} />
            ) : null}
          </>
        );
        const style: React.CSSProperties = {
          ...FRAME, textAlign: 'left', width: '100%',
          borderColor: isSelected
            ? 'var(--ds-primary)' : 'var(--ds-border-subtle)',
          boxShadow: isSelected
            ? '0 0 0 1px var(--ds-primary)' : undefined,
          opacity: card.disabled ? 0.55 : 1,
          cursor: selectable && !card.disabled && !props.disabled
            ? 'pointer' : 'default',
        };
        return selectable ? (
          <button key={card.id} type="button" role="option"
            aria-selected={isSelected} style={style}
            disabled={card.disabled || props.disabled}
            onClick={() => props.onChange?.(
              isSelected ? undefined : card.id)}>
            {body}
          </button>
        ) : (
          <div key={card.id} style={style}>{body}</div>
        );
      })}
    </div>
  );
}

function SmartInputField(props: P1bElementFieldProps) {
  const { component: c, locale } = props;
  const config = c.smartInput;
  const kind = config?.kind ?? 'phone';
  const value = typeof props.value === 'string' ? props.value : '';
  const common = {
    disabled: props.disabled,
    placeholder: props.placeholder,
    tabIndex: c.tabIndex,
    style: { width: '100%' } as React.CSSProperties,
    'aria-label': resolveLabel(c.label, locale),
  };
  switch (kind) {
    case 'phone':
      return (
        <Input {...common} inputMode="tel" autoComplete="tel"
          value={normalizeVnPhone(value) ? formatVnPhone(value) : value}
          onChange={(event) => {
            const raw = event.target.value;
            props.onChange?.(raw.trim()
              ? (normalizeVnPhone(raw) ?? raw) : undefined);
          }}
          data-testid="p1b-smart-phone" />
      );
    case 'email':
      return (
        <Input {...common} type="email" autoComplete="email" value={value}
          onChange={(event) => props.onChange?.(
            event.target.value.trim().toLowerCase() || undefined)}
          data-testid="p1b-smart-email" />
      );
    case 'address':
      return (
        <Input.TextArea {...common} rows={2} autoComplete="street-address"
          value={value}
          onChange={(event) => props.onChange?.(
            event.target.value || undefined)}
          data-testid="p1b-smart-address" />
      );
    case 'otp': {
      const length = config?.otpLength && config.otpLength >= 4
        && config.otpLength <= 10 ? config.otpLength : 6;
      return (
        <Input.OTP length={length} disabled={props.disabled}
          aria-label={resolveLabel(c.label, locale)}
          value={value}
          onChange={(next) => props.onChange?.(next || undefined)}
          data-testid="p1b-smart-otp" />
      );
    }
    case 'segmented':
      if (!(config?.options?.length)) {
        return (
          <div style={{ ...FRAME, minHeight: 72, display: 'flex',
            alignItems: 'center', justifyContent: 'center' }}
            data-testid="p1b-smart-segmented">
            <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
              description={tr('form.p1bCardEmpty')} />
          </div>
        );
      }
      return (
        <Segmented block disabled={props.disabled}
          aria-label={resolveLabel(c.label, locale)}
          options={(config?.options ?? []).map((option) => ({
            label: resolveLabel(option.label, locale) || option.value,
            value: option.value,
          }))}
          value={value || undefined}
          onChange={(next) => props.onChange?.(String(next))}
          data-testid="p1b-smart-segmented" />
      );
    case 'color': {
      const swatches = (config?.swatches ?? []).filter(
        (s) => /^#[0-9a-fA-F]{6}$/.test(s));
      return (
        <div style={{ display: 'flex', gap: 8, alignItems: 'center',
          flexWrap: 'wrap' }} data-testid="p1b-smart-color">
          <ColorPicker disabled={props.disabled}
            aria-label={resolveLabel(c.label, locale)}
            value={value || undefined} showText
            presets={swatches.length ? [{
              label: tr('form.p1bSwatches'), colors: swatches,
            }] : undefined}
            onChange={(color) => props.onChange?.(
              color.toHexString().toLowerCase())} />
          <Input style={{ width: 120 }} disabled={props.disabled}
            aria-label={tr('form.p1bColorHex')} value={value}
            placeholder="#0e7490"
            onChange={(event) => props.onChange?.(
              normalizeSmartInput(event.target.value, config)
              || undefined)} />
        </div>
      );
    }
    default:
      return <Input {...common} value={value} />;
  }
}

function BarcodeField(props: P1bElementFieldProps) {
  const { component: c, locale } = props;
  const config = c.barcode;
  const format = config?.format ?? 'qr';
  const scanned = typeof props.value === 'string' ? props.value : '';
  const display = config?.displayValue?.trim() || scanned;
  const size = config?.size && config.size >= 80 && config.size <= 320
    ? config.size : 160;
  const bars = format === 'barcode' && display
    ? barcodeBars(display) : [];
  const total = bars.length ? bars[0].total : 1;
  return (
    <div data-testid="p1b-barcode">
      <div style={{ ...FRAME, height: size + 56, display: 'flex',
        flexDirection: 'column', alignItems: 'center',
        justifyContent: 'center', gap: 8 }}>
        {!display ? (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
            description={tr('form.p1bBarcodeEmpty')} />
        ) : format === 'qr' ? (
          <QRCode type="svg" value={display} size={size} bordered={false} />
        ) : (
          <svg role="img" aria-label={display} width="100%"
            height={size * 0.55} viewBox={`0 0 ${total} 40`}
            preserveAspectRatio="none"
            style={{ maxWidth: 420, display: 'block' }}>
            {bars.map((bar, index) => (
              <rect key={index} x={bar.x} y={0} width={bar.width}
                height={40} fill="var(--ds-text)" />
            ))}
          </svg>
        )}
        {display ? (
          <div style={{ fontFamily: 'ui-monospace, Menlo, monospace',
            fontSize: 13 }}>{display}</div>
        ) : null}
      </div>
      {config?.showScanInput !== false ? (
        <Input style={{ width: '100%', marginTop: 8 }}
          disabled={props.disabled} tabIndex={c.tabIndex}
          aria-label={resolveLabel(c.label, locale)}
          prefix={<BarcodeOutlined aria-hidden />}
          placeholder={props.placeholder ?? tr('form.p1bScanPlaceholder')}
          value={scanned}
          onChange={(event) => props.onChange?.(
            event.target.value.trim() || undefined)}
          data-testid="p1b-barcode-scan" />
      ) : null}
    </div>
  );
}

function MapPickerField(props: P1bElementFieldProps) {
  const { component: c, locale } = props;
  const config = c.mapPicker;
  const current = normalizeMapValue(props.value);
  const height = config?.height && config.height >= 160
    && config.height <= 640 ? config.height : 280;
  const ratio = current
    ? mapRatioOfPoint(current.lat, current.lng, config) : null;
  // Địa chỉ gõ trước khi chọn điểm giữ cục bộ, không bịa toạ độ tâm.
  const [draftAddress, setDraftAddress] = useState('');
  const emit = (lat: number, lng: number, address?: string) => {
    props.onChange?.({
      lat, lng,
      address: address ?? current?.address ?? draftAddress,
    });
  };
  const lines = [0.2, 0.4, 0.6, 0.8];
  return (
    <div data-testid="p1b-map-picker">
      <div role="button" tabIndex={props.disabled ? -1 : 0}
        aria-label={tr('form.p1bMapHint')}
        style={{ ...FRAME, padding: 0, overflow: 'hidden',
          height, position: 'relative',
          cursor: props.disabled ? 'default' : 'crosshair',
          background: 'var(--ds-surface-2)' }}
        onClick={(event) => {
          if (props.disabled) return;
          const rect = event.currentTarget.getBoundingClientRect();
          const point = mapPointFromRatio(
            (event.clientX - rect.left) / rect.width,
            (event.clientY - rect.top) / rect.height, config);
          emit(point.lat, point.lng);
        }}
        onKeyDown={(event) => {
          if (props.disabled) return;
          const step = 0.001;
          const base = current ?? mapPointFromRatio(0.5, 0.5, config);
          const moves: Record<string, [number, number]> = {
            ArrowUp: [step, 0], ArrowDown: [-step, 0],
            ArrowLeft: [0, -step], ArrowRight: [0, step],
          };
          const move = moves[event.key];
          if (!move) return;
          event.preventDefault();
          emit(Math.round((base.lat + move[0]) * 1e6) / 1e6,
            Math.round((base.lng + move[1]) * 1e6) / 1e6);
        }}>
        <svg width="100%" height="100%" aria-hidden
          viewBox="0 0 100 100" preserveAspectRatio="none"
          style={{ display: 'block' }}>
          {lines.map((at) => (
            <g key={at} stroke="var(--ds-border-subtle)" strokeWidth={0.25}>
              <line x1={at * 100} y1={0} x2={at * 100} y2={100} />
              <line x1={0} y1={at * 100} x2={100} y2={at * 100} />
            </g>
          ))}
          <path d="M0 68 C 28 58, 44 76, 70 62 S 92 44, 100 40"
            fill="none" stroke="var(--ds-border-mid)" strokeWidth={0.9} />
          <path d="M22 100 C 30 70, 26 42, 40 0"
            fill="none" stroke="var(--ds-border-mid)" strokeWidth={0.7} />
          <line x1={50} y1={0} x2={50} y2={100}
            stroke="var(--ds-border-mid)" strokeWidth={0.5}
            strokeDasharray="2 2" />
          <line x1={0} y1={50} x2={100} y2={50}
            stroke="var(--ds-border-mid)" strokeWidth={0.5}
            strokeDasharray="2 2" />
        </svg>
        {ratio ? (
          <span aria-hidden style={{
            position: 'absolute', left: `${ratio.x * 100}%`,
            top: `${ratio.y * 100}%`, transform: 'translate(-50%,-100%)',
            width: 18, height: 18, borderRadius: '50% 50% 50% 0',
            rotate: '-45deg', background: 'var(--ds-primary)',
            border: '2px solid var(--ds-surface)',
          }} />
        ) : (
          <span style={{ position: 'absolute', inset: 0, display: 'flex',
            alignItems: 'center', justifyContent: 'center',
            color: 'var(--ds-text-muted)', fontSize: 13 }}>
            {tr('form.p1bMapHint')}
          </span>
        )}
      </div>
      <div style={{ display: 'grid', gap: 8, marginTop: 8,
        gridTemplateColumns: '1fr 1fr 2fr' }}>
        <InputNumber style={{ width: '100%' }} disabled={props.disabled}
          aria-label={tr('form.p1bLat')} placeholder={tr('form.p1bLat')}
          value={current?.lat} step={0.0001}
          onChange={(lat) => {
            if (typeof lat === 'number') {
              emit(lat, current?.lng ?? (config?.centerLng ?? 106.7009));
            }
          }} />
        <InputNumber style={{ width: '100%' }} disabled={props.disabled}
          aria-label={tr('form.p1bLng')} placeholder={tr('form.p1bLng')}
          value={current?.lng} step={0.0001}
          onChange={(lng) => {
            if (typeof lng === 'number') {
              emit(current?.lat ?? (config?.centerLat ?? 10.7769), lng);
            }
          }} />
        <Input disabled={props.disabled}
          value={current?.address ?? draftAddress}
          aria-label={tr('form.p1bAddress')}
          placeholder={props.placeholder ?? tr('form.p1bAddress')}
          onChange={(event) => {
            if (current) {
              emit(current.lat, current.lng, event.target.value);
            } else {
              setDraftAddress(event.target.value);
            }
          }} />
      </div>
      <span className="sr-only">{resolveLabel(c.label, locale)}</span>
    </div>
  );
}

function UnitDurationField(props: P1bElementFieldProps) {
  const { component: c, locale } = props;
  const config = c.unitDuration;
  const mode = config?.mode ?? 'unit';
  const record = (props.value && typeof props.value === 'object'
    && !Array.isArray(props.value)
    ? props.value : {}) as Record<string, unknown>;
  const patch = (next: Record<string, unknown>) =>
    props.onChange?.({ ...record, ...next });
  if (mode === 'unit') {
    const units = (config?.units?.length ? config.units : [
      { label: { vi: 'Cái', en: 'Piece' }, value: 'piece' },
      { label: { vi: 'Kg', en: 'Kg' }, value: 'kg' },
      { label: { vi: 'Giờ', en: 'Hour' }, value: 'hour' },
    ]).map((unit) => ({
      label: resolveLabel(unit.label, locale) || unit.value,
      value: unit.value,
    }));
    return (
      <div data-testid="p1b-unit" style={{ display: 'flex', gap: 8 }}>
        <InputNumber style={{ flex: 1 }} disabled={props.disabled}
          aria-label={tr('form.p1bQuantity')}
          placeholder={props.placeholder ?? tr('form.p1bQuantity')}
          min={config?.min} max={config?.max} step={config?.step ?? 1}
          value={typeof record.quantity === 'number'
            ? record.quantity : undefined}
          onChange={(quantity) => patch({
            quantity: typeof quantity === 'number' ? quantity : undefined,
            unit: typeof record.unit === 'string'
              ? record.unit : units[0]?.value,
          })} />
        <Select style={{ width: 160 }} disabled={props.disabled}
          aria-label={tr('form.p1bUnit')} options={units}
          value={typeof record.unit === 'string'
            ? record.unit : units[0]?.value}
          onChange={(unit) => patch({ unit })} />
      </div>
    );
  }
  if (mode === 'duration') {
    return (
      <div data-testid="p1b-duration" style={{ display: 'flex', gap: 8 }}>
        <InputNumber style={{ flex: 1 }} disabled={props.disabled}
          aria-label={tr('form.p1bAmount')}
          placeholder={props.placeholder ?? tr('form.p1bAmount')}
          min={config?.min ?? 1} max={config?.max}
          step={config?.step ?? 1}
          value={typeof record.amount === 'number'
            ? record.amount : undefined}
          onChange={(amount) => patch({
            amount: typeof amount === 'number' ? amount : undefined,
            unit: typeof record.unit === 'string' ? record.unit : 'hour',
          })} />
        <Select style={{ width: 160 }} disabled={props.disabled}
          aria-label={tr('form.p1bUnit')}
          options={[
            { label: tr('form.p1bDurationMinute'), value: 'minute' },
            { label: tr('form.p1bDurationHour'), value: 'hour' },
            { label: tr('form.p1bDurationDay'), value: 'day' },
            { label: tr('form.p1bDurationWeek'), value: 'week' },
          ]}
          value={typeof record.unit === 'string' ? record.unit : 'hour'}
          onChange={(unit) => patch({ unit })} />
      </div>
    );
  }
  const weekdays = Array.isArray(record.weekdays)
    ? record.weekdays as number[] : [];
  const dayLabels = [
    tr('form.p1bWeekdayMon'), tr('form.p1bWeekdayTue'),
    tr('form.p1bWeekdayWed'), tr('form.p1bWeekdayThu'),
    tr('form.p1bWeekdayFri'), tr('form.p1bWeekdaySat'),
    tr('form.p1bWeekdaySun'),
  ];
  return (
    <div data-testid="p1b-recurring" style={{ display: 'grid', gap: 8 }}>
      <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
        <Segmented disabled={props.disabled}
          aria-label={tr('form.p1bFrequency')}
          options={[
            { label: tr('form.p1bFrequencyDaily'), value: 'daily' },
            { label: tr('form.p1bFrequencyWeekly'), value: 'weekly' },
            { label: tr('form.p1bFrequencyMonthly'), value: 'monthly' },
          ]}
          value={typeof record.frequency === 'string'
            ? record.frequency : 'weekly'}
          onChange={(frequency) => patch({
            frequency: String(frequency),
            interval: typeof record.interval === 'number'
              ? record.interval : 1,
            weekdays: frequency === 'weekly' && weekdays.length === 0
              ? [1] : weekdays,
          })} />
        <span style={{ display: 'inline-flex', gap: 6,
          alignItems: 'center', color: 'var(--ds-text-muted)',
          fontSize: 13 }}>
          {tr('form.p1bEvery')}
          <InputNumber style={{ width: 90 }} disabled={props.disabled}
            aria-label={tr('form.p1bInterval')} min={1} max={365}
          value={typeof record.interval === 'number'
            ? record.interval : 1}
          onChange={(interval) => patch({
            interval: typeof interval === 'number' ? interval : 1,
            frequency: typeof record.frequency === 'string'
              ? record.frequency : 'weekly',
            })} />
        </span>
        <Input style={{ width: 120 }} disabled={props.disabled}
          aria-label={tr('form.p1bTime')} placeholder="09:00"
          value={typeof record.time === 'string' ? record.time : ''}
          onChange={(event) => patch({
            time: event.target.value || undefined,
          })} />
        <DatePicker disabled={props.disabled} format="YYYY-MM-DD"
          aria-label={tr('form.p1bEndDate')}
          placeholder={tr('form.p1bEndDate')}
          value={typeof record.endDate === 'string' && record.endDate
            ? dayjs(record.endDate) : null}
          onChange={(date) => patch({
            endDate: date ? date.format('YYYY-MM-DD') : undefined,
          })} />
      </div>
      {record.frequency !== 'daily' && record.frequency !== 'monthly' ? (
        <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}
          role="group" aria-label={tr('form.p1bWeekdays')}>
          {dayLabels.map((dayLabel, index) => {
            const day = index + 1;
            const active = weekdays.includes(day);
            return (
              <Button key={dayLabel} size="small"
                type={active ? 'primary' : 'default'}
                aria-pressed={active} disabled={props.disabled}
                onClick={() => patch({
                  frequency: 'weekly',
                  interval: typeof record.interval === 'number'
                    ? record.interval : 1,
                  weekdays: active
                    ? weekdays.filter((d) => d !== day)
                    : [...weekdays, day].sort(),
                })}>
                {dayLabel}
              </Button>
            );
          })}
        </div>
      ) : null}
    </div>
  );
}

function CodeEditorField(props: P1bElementFieldProps) {
  const { component: c, locale } = props;
  const config = c.codeEditor;
  const kind = config?.kind ?? 'formula';
  const value = typeof props.value === 'string' ? props.value : '';
  const rows = config?.rows && config.rows >= 3 && config.rows <= 30
    ? config.rows : 8;
  return (
    <div data-testid="p1b-code-editor">
      <Input.TextArea disabled={props.disabled} tabIndex={c.tabIndex}
        aria-label={resolveLabel(c.label, locale)}
        placeholder={props.placeholder} rows={rows} value={value}
        style={{ fontFamily: 'ui-monospace, Menlo, monospace',
          fontSize: 13 }}
        onChange={(event) => props.onChange?.(
          event.target.value || undefined)}
        onBlur={(event) => {
          if (kind === 'markdown' && event.target.value) {
            props.onChange?.(
              sanitizeMarkdown(event.target.value) || undefined);
          }
        }} />
      {kind === 'formula' && (config?.refs?.length ?? 0) > 0 ? (
        <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap',
          marginTop: 8 }} aria-label={tr('form.p1bFormulaRefs')}>
          {(config?.refs ?? []).map((ref) => (
            <Tag key={ref}>{ref}</Tag>
          ))}
        </div>
      ) : null}
      {kind === 'json' ? (
        <Button size="small" style={{ marginTop: 8 }}
          disabled={props.disabled || !value}
          onClick={() => props.onChange?.(formatJsonValue(value))}>
          {tr('form.p1bFormatJson')}
        </Button>
      ) : null}
      {kind === 'markdown' && config?.showPreview !== false ? (
        <div style={{ ...FRAME, marginTop: 8, minHeight: 80 }}
          aria-label={tr('form.p1bPreview')}
          dangerouslySetInnerHTML={{
            __html: value ? markdownToSafeHtml(value)
              : `<p>${tr('form.p1bPreviewEmpty')}</p>`,
          }} />
      ) : null}
    </div>
  );
}

export default function P1bElementField(props: P1bElementFieldProps) {
  switch (props.component.type) {
    case 'cardList': return <CardListField {...props} />;
    case 'smartInput': return <SmartInputField {...props} />;
    case 'barcode': return <BarcodeField {...props} />;
    case 'mapPicker': return <MapPickerField {...props} />;
    case 'unitDuration': return <UnitDurationField {...props} />;
    case 'codeEditor': return <CodeEditorField {...props} />;
    default:
      return (
        <Input disabled={props.disabled}
          value={String(props.value ?? '')} />
      );
  }
}
