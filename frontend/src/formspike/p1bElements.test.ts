import { describe, expect, it } from 'vitest';
import { parseFormDefinition } from './antdAdapter';
import { createComponent, PALETTE, paletteFor } from './builder';
import {
  barcodeBars, cardViews, durationMinutes, formatVnPhone, formulaRefs,
  isP1bElementType, mapPointFromRatio, mapRatioOfPoint,
  dangerousBarcodePattern, markdownToSafeHtml, normalizeVnPhone,
  sanitizeMarkdown, validateBarcodeValue,
  validateCardSelection, validateCodeValue, validateMapValue,
  validateP1bValue, validateSmartInput, validateUnitDuration,
} from './p1bElements';
import { FormComponent } from './schema';
import { validateValue } from './validation';

describe('p1b: palette + create defaults', () => {
  it('6 type cụm B có mặt palette form/page, mặc định hợp lệ', () => {
    for (const type of ['cardList', 'smartInput', 'barcode',
      'mapPicker', 'unitDuration', 'codeEditor'] as const) {
      expect(isP1bElementType(type)).toBe(true);
      expect(PALETTE.some((item) => item.type === type)).toBe(true);
      expect(paletteFor('form').some((i) => i.type === type)).toBe(true);
      expect(paletteFor('page').some((i) => i.type === type)).toBe(true);
      const created = createComponent(type, []);
      expect(created.variable).toBeTruthy();
      expect(created[type]).toBeTruthy();
    }
    // Không thẻ mẫu giả khi mới tạo.
    expect(createComponent('cardList', []).cardList?.items).toEqual([]);
    expect(createComponent('importWizard', []).cardList).toBeUndefined();
    expect(createComponent('smartInput', []).smartInput?.kind).toBe('phone');
  });

  it('normalize round-trip: config cụm B qua JSON không mất field', () => {
    const components = (['cardList', 'smartInput', 'barcode',
      'mapPicker', 'unitDuration', 'codeEditor'] as const)
      .map((type) => createComponent(type, []));
    const parsed = parseFormDefinition(JSON.stringify({
      key: 'p1b', components,
    }));
    expect(parsed.error).toBeNull();
    expect(parsed.schema?.components).toEqual(components);
  });
});

describe('p1b: cardList', () => {
  const config = {
    layout: 'card' as const, selectable: true,
    items: [
      { id: 'a', title: { vi: 'Thẻ A', en: 'Card A' }, progress: 150 },
      { id: 'b', title: 'Thẻ B', disabled: true },
    ],
  };
  it('cardViews kẹp progress, avatar chữ tắt, datasource fallback', () => {
    const views = cardViews(config, 'vi');
    expect(views[0]).toMatchObject({ id: 'a', progress: 100, avatarText: 'TA' });
    expect(cardViews(undefined, 'vi', [{ label: 'Mục 1', value: 'x' }])[0])
      .toMatchObject({ id: 'x', title: 'Mục 1' });
    expect(cardViews(undefined, 'vi')).toEqual([]);
  });
  it('chọn thẻ: id lạ/thẻ disabled/tắt selectable bị từ chối', () => {
    expect(validateCardSelection('a', config)).toBe(true);
    expect(validateCardSelection('b', config)).toBe(false);
    expect(validateCardSelection('zz', config)).toBe(false);
    expect(validateCardSelection('a', { ...config, selectable: false }))
      .toBe(false);
    expect(validateCardSelection('', config)).toBe(true);
  });
});

describe('p1b: smartInput', () => {
  it('phone VN chuẩn hoá +84/0084/khoảng trắng, đầu số lạ từ chối', () => {
    expect(normalizeVnPhone('+84 912 345 678')).toBe('0912345678');
    expect(normalizeVnPhone('0084-912-345-678')).toBe('0912345678');
    expect(normalizeVnPhone('0912.345.678')).toBe('0912345678');
    expect(normalizeVnPhone('0212345678')).toBeNull();
    expect(normalizeVnPhone('091234567')).toBeNull();
    expect(formatVnPhone('+84912345678')).toBe('0912 345 678');
  });
  it('email/address/otp/segmented/color theo kind', () => {
    expect(validateSmartInput('a@b.co', { kind: 'email' })).toBe(true);
    expect(validateSmartInput('a@b', { kind: 'email' })).toBe(false);
    expect(validateSmartInput('12 Lê Lợi', { kind: 'address' })).toBe(true);
    expect(validateSmartInput('abc', { kind: 'address' })).toBe(false);
    expect(validateSmartInput('123456', { kind: 'otp' })).toBe(true);
    expect(validateSmartInput('12345', { kind: 'otp' })).toBe(false);
    expect(validateSmartInput('1234', { kind: 'otp', otpLength: 4 }))
      .toBe(true);
    const segmented = {
      kind: 'segmented' as const,
      options: [{ label: 'Một', value: 'one' }],
    };
    expect(validateSmartInput('one', segmented)).toBe(true);
    expect(validateSmartInput('two', segmented)).toBe(false);
    expect(validateSmartInput('#0E7490', { kind: 'color' })).toBe(true);
    expect(validateSmartInput('red', { kind: 'color' })).toBe(false);
    expect(validateSmartInput(123, { kind: 'phone' })).toBe(false);
  });
});

describe('p1b: barcode', () => {
  it('mã quét: pattern full-match, ký tự điều khiển từ chối', () => {
    expect(validateBarcodeValue('ABC-123', { pattern: '[A-Z0-9-]{6,}' }))
      .toBe(true);
    expect(validateBarcodeValue('abc', { pattern: '[A-Z0-9-]{6,}' }))
      .toBe(false);
    expect(validateBarcodeValue('a\u0001b', undefined)).toBe(false);
    expect(validateBarcodeValue('', undefined)).toBe(true);
  });
  it('Code39 bars bao bởi *, tổng bề rộng nhất quán', () => {
    const bars = barcodeBars('A1');
    expect(bars.length).toBeGreaterThan(10);
    expect(bars.every((bar) => bar.total === bars[0].total)).toBe(true);
    expect(bars[0].x).toBe(0);
  });
});

describe('p1b: mapPicker', () => {
  const config = { centerLat: 10, centerLng: 106, spanDegrees: 0.1 };
  it('bấm lưới <-> toạ độ khứ hồi, ngoài khung null', () => {
    const point = mapPointFromRatio(0.75, 0.25, config);
    expect(point).toEqual({ lat: 10.025, lng: 106.025 });
    expect(mapRatioOfPoint(point.lat, point.lng, config))
      .toEqual({ x: 0.75, y: 0.25 });
    expect(mapRatioOfPoint(20, 106, config)).toBeNull();
  });
  it('validate lat/lng/address', () => {
    expect(validateMapValue(
      { lat: 10.7, lng: 106.7, address: 'Quận 1' }, config)).toBe(true);
    expect(validateMapValue({ lat: 91, lng: 0, address: '' }, config))
      .toBe(false);
    expect(validateMapValue(
      { lat: 10, lng: 106, address: '' },
      { ...config, requireAddress: true })).toBe(false);
    expect(validateMapValue('10,106', config)).toBe(false);
  });
});

describe('p1b: unitDuration', () => {
  it('unit/duration/recurring theo mode', () => {
    const unit = {
      mode: 'unit' as const, min: 0, max: 100,
      units: [{ label: 'Kg', value: 'kg' }],
    };
    expect(validateUnitDuration({ quantity: 2, unit: 'kg' }, unit))
      .toBe(true);
    expect(validateUnitDuration({ quantity: 2, unit: 'l' }, unit))
      .toBe(false);
    expect(validateUnitDuration({ quantity: 101, unit: 'kg' }, unit))
      .toBe(false);
    const duration = { mode: 'duration' as const };
    expect(validateUnitDuration({ amount: 2, unit: 'hour' }, duration))
      .toBe(true);
    expect(validateUnitDuration({ amount: 0, unit: 'hour' }, duration))
      .toBe(false);
    expect(durationMinutes({ amount: 2, unit: 'day' })).toBe(2880);
    const recurring = { mode: 'recurring' as const };
    expect(validateUnitDuration({
      frequency: 'weekly', interval: 2, weekdays: [1, 3],
      time: '09:00', endDate: '2027-01-31',
    }, recurring)).toBe(true);
    expect(validateUnitDuration(
      { frequency: 'weekly', interval: 1, weekdays: [] }, recurring))
      .toBe(false);
    expect(validateUnitDuration(
      { frequency: 'daily', interval: 0 }, recurring)).toBe(false);
    expect(validateUnitDuration(
      { frequency: 'monthly', interval: 1, time: '25:00' }, recurring))
      .toBe(false);
  });
});

describe('p1b: codeEditor', () => {
  it('formula: ref allowlist + hàm an toàn + cân ngoặc', () => {
    const config = { kind: 'formula' as const, refs: ['amount', 'qty'] };
    expect(formulaRefs('amount * qty + min(amount, 10)'))
      .toEqual(['amount', 'qty']);
    expect(validateCodeValue('amount * qty', config)).toBe(true);
    expect(validateCodeValue('amount * other', config)).toBe(false);
    expect(validateCodeValue('eval(amount)', config)).toBe(false);
    expect(validateCodeValue('amount * (qty', config)).toBe(false);
    expect(validateCodeValue('amount; qty', config)).toBe(false);
  });
  it('json parse, markdown khử HTML thô', () => {
    expect(validateCodeValue('{"a":1}', { kind: 'json' })).toBe(true);
    expect(validateCodeValue('{a:1}', { kind: 'json' })).toBe(false);
    expect(validateCodeValue('<script>x</script>', { kind: 'markdown' }))
      .toBe(false);
    const html = markdownToSafeHtml(
      '# Tiêu đề\n\n- **đậm** <img src=x onerror=alert(1)>\n\n`code`');
    expect(html).toContain('<h1>Tiêu đề</h1>');
    expect(html).toContain('<strong>đậm</strong>');
    expect(html).not.toContain('<img');
    expect(html).toContain('&lt;img');
  });
});

describe('p1b: validation dùng chung', () => {
  it('validateValue bắt giá trị sai, required object rỗng', () => {
    const phone: FormComponent = {
      id: 'c1', type: 'smartInput', label: 'Điện thoại',
      variable: 'phone', smartInput: { kind: 'phone' },
    };
    expect(validateValue(phone, '123', {}, 'vi')).toHaveLength(1);
    expect(validateValue(phone, '0912345678', {}, 'vi')).toEqual([]);
    const map: FormComponent = {
      id: 'c2', type: 'mapPicker', label: 'Vị trí', variable: 'loc',
      required: true, mapPicker: {},
    };
    expect(validateValue(map, {}, {}, 'vi')).toHaveLength(1);
    expect(validateP1bValue(map, { lat: 10, lng: 106, address: '' }))
      .toBe(true);
  });
  it('markdown sanitize khi lưu + barcode pattern nguy hiểm', () => {
    const clean = sanitizeMarkdown(
      '# Hi <script>alert(1)</script> [x](javascript:alert(1))');
    expect(clean).not.toContain('<script');
    expect(clean).not.toContain('javascript:');
    expect(clean).toContain('[x](#)');
    expect(sanitizeMarkdown('```\n<script>x</script>\n```'))
      .toContain('<script>');
    expect(validateCodeValue('<script>x</script>',
      { kind: 'markdown' })).toBe(false);
    expect(dangerousBarcodePattern('(a+)+$')).toBe(true);
    expect(dangerousBarcodePattern('[A-Z0-9-]{6,}')).toBe(false);
    expect(validateBarcodeValue('aaaa',
      { pattern: '(a+)+$' })).toBe(false);
    expect(validateBarcodeValue('ABC-123',
      { pattern: '[A-Z0-9-]{6,}' })).toBe(true);
  });
});
