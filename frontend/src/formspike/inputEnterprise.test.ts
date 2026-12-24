import { describe, expect, it } from 'vitest';
import {
  VN_MASKS,
  applyMask,
  cascadeReset,
  charCountState,
  dateRangePreset,
  fileKind,
  formatMoneyVN,
  limitSelection,
  maskTaxCode,
  mergeLookupFill,
  nextFileVersion,
  parseShorthandNumber,
  resolveActionState,
  roundMoney,
  signatureMeta,
  sortVersions,
  unmask,
  validateCccd,
  validateConfirmReason,
  validateDateRange,
  validateFileSelection,
  validateMask,
  validatePhoneVN,
  validateTaxCode,
} from './inputEnterprise';

describe('mask', () => {
  it('áp mask điện thoại, bỏ ký tự lạ, không để literal thừa khi gõ dở', () => {
    expect(applyMask('0901234567', VN_MASKS.phone)).toBe('0901 234 567');
    expect(applyMask('0901', VN_MASKS.phone)).toBe('0901');
    expect(applyMask('09012', VN_MASKS.phone)).toBe('0901 2');
    expect(applyMask('0901abc2345679999', VN_MASKS.phone)).toBe('0901 234 567');
    expect(applyMask('', VN_MASKS.phone)).toBe('');
  });

  it('mask chữ/số hỗn hợp 9999-9999 và A/*', () => {
    expect(applyMask('12345678', '9999-9999')).toBe('1234-5678');
    expect(applyMask('ab12', 'AA-99')).toBe('ab-12');
    expect(applyMask('a1b2', '****')).toBe('a1b2');
    expect(applyMask('ấ1', 'A9')).toBe('ấ1');
  });

  it('unmask cả giá trị đã mask lẫn thô', () => {
    expect(unmask('0901 234 567', VN_MASKS.phone)).toBe('0901234567');
    expect(unmask('0901234567', VN_MASKS.phone)).toBe('0901234567');
    expect(unmask('0012 3456 7890', VN_MASKS.cccd)).toBe('001234567890');
  });

  it('validateMask: rỗng/required/chưa đủ/đủ', () => {
    expect(validateMask('', VN_MASKS.phone).valid).toBe(true);
    expect(validateMask('', VN_MASKS.phone, { required: true }).valid).toBe(false);
    const partial = validateMask('0901 234', VN_MASKS.phone, { label: 'Số điện thoại' });
    expect(partial.valid).toBe(false);
    expect(partial.error).toContain('chưa đủ 10');
    expect(validateMask('0901 234 567', VN_MASKS.phone)).toEqual({
      valid: true,
      complete: true,
      error: null,
    });
  });

  it('MST 10 và 13 số, mask tự chọn', () => {
    expect(maskTaxCode('0123456789')).toBe('0123456789');
    expect(maskTaxCode('0123456789001')).toBe('0123456789-001');
    expect(maskTaxCode('01234567890')).toBe('0123456789-0');
    expect(validateTaxCode('0123456789').valid).toBe(true);
    expect(validateTaxCode('0123456789-001').valid).toBe(true);
    expect(validateTaxCode('012345678').valid).toBe(false);
    expect(validateTaxCode('01234567890').error).toContain('10 hoặc 13');
    expect(validateTaxCode('', { required: true }).valid).toBe(false);
  });

  it('CCCD 12 số và điện thoại VN (+84)', () => {
    expect(validateCccd('0012 3456 7890').valid).toBe(true);
    expect(validateCccd('00123456789').valid).toBe(false);
    expect(validatePhoneVN('0901 234 567').valid).toBe(true);
    expect(validatePhoneVN('+84901234567').valid).toBe(true);
    expect(validatePhoneVN('1901234567').valid).toBe(false);
    expect(validatePhoneVN('090123456').valid).toBe(false);
  });
});

describe('charCountState', () => {
  it('đếm, còn lại, vượt, gần giới hạn', () => {
    expect(charCountState('abc', 10)).toEqual({ count: 3, remaining: 7, over: false, nearLimit: true });
    expect(charCountState('a'.repeat(95), 100).nearLimit).toBe(true);
    expect(charCountState('a'.repeat(50), 100).nearLimit).toBe(false);
    expect(charCountState('a'.repeat(101), 100)).toMatchObject({ over: true, remaining: -1, nearLimit: false });
    expect(charCountState('ấ😀b', 10).count).toBe(3);
    expect(charCountState('a'.repeat(8), 10, 2).nearLimit).toBe(true);
    expect(charCountState('a'.repeat(7), 10, 2).nearLimit).toBe(false);
  });
});

describe('roundMoney / parseShorthandNumber / formatMoneyVN', () => {
  it('half-up, banker, truncate, số âm, nhiễu float', () => {
    expect(roundMoney(2.5)).toBe(3);
    expect(roundMoney(-2.5)).toBe(-3);
    expect(roundMoney(1.005, 2)).toBe(1.01);
    expect(roundMoney(2.5, 0, 'banker')).toBe(2);
    expect(roundMoney(3.5, 0, 'banker')).toBe(4);
    expect(roundMoney(-2.5, 0, 'banker')).toBe(-2);
    expect(roundMoney(2.9, 0, 'truncate')).toBe(2);
    expect(roundMoney(-2.9, 0, 'truncate')).toBe(-2);
    expect(roundMoney(1234.567, 2)).toBe(1234.57);
    expect(Object.is(roundMoney(-0.1), -0)).toBe(false);
  });

  it('viết tắt tr/k/tỷ/nghìn/triệu, thập phân phẩy và chấm', () => {
    expect(parseShorthandNumber('1,5tr')).toBe(1_500_000);
    expect(parseShorthandNumber('2k')).toBe(2_000);
    expect(parseShorthandNumber('1.5 tỷ')).toBe(1_500_000_000);
    expect(parseShorthandNumber('1,5 tỷ')).toBe(1_500_000_000);
    expect(parseShorthandNumber('500 nghìn')).toBe(500_000);
    expect(parseShorthandNumber('3 triệu')).toBe(3_000_000);
    expect(parseShorthandNumber('2,5k')).toBe(2_500);
    expect(parseShorthandNumber('-1tr')).toBe(-1_000_000);
    expect(parseShorthandNumber('1.500.000')).toBe(1_500_000);
    expect(parseShorthandNumber('1,5')).toBe(1.5);
    expect(parseShorthandNumber('1500000đ')).toBe(1_500_000);
  });

  it('viết tắt rác -> null', () => {
    expect(parseShorthandNumber('')).toBeNull();
    expect(parseShorthandNumber('abc')).toBeNull();
    expect(parseShorthandNumber('tr')).toBeNull();
    expect(parseShorthandNumber('1,2,3tr')).toBeNull();
    expect(parseShorthandNumber('1tr5')).toBeNull();
  });

  it('định dạng tiền VN + cờ âm', () => {
    expect(formatMoneyVN(1234567.89, 2)).toEqual({ text: '1.234.567,89', negative: false });
    expect(formatMoneyVN(1000000)).toEqual({ text: '1.000.000', negative: false });
    expect(formatMoneyVN(-1234.5)).toEqual({ text: '-1.235', negative: true });
    expect(formatMoneyVN(0)).toEqual({ text: '0', negative: false });
    expect(formatMoneyVN(999.999, 2).text).toBe('1.000,00');
  });
});

describe('dateRangePreset / validateDateRange', () => {
  // Thứ Năm 2026-12-24 (tuần 21–27/12, quý 4)
  const now = new Date(2026, 11, 24, 10, 30);
  it('preset hôm nay/tuần/tháng/quý/tháng trước/custom', () => {
    expect(dateRangePreset('today', now)).toEqual({ from: '2026-12-24', to: '2026-12-24' });
    expect(dateRangePreset('thisWeek', now)).toEqual({ from: '2026-12-21', to: '2026-12-27' });
    expect(dateRangePreset('thisMonth', now)).toEqual({ from: '2026-12-01', to: '2026-12-31' });
    expect(dateRangePreset('thisQuarter', now)).toEqual({ from: '2026-10-01', to: '2026-12-31' });
    expect(dateRangePreset('lastMonth', now)).toEqual({ from: '2026-11-01', to: '2026-11-30' });
    expect(dateRangePreset('custom', now)).toEqual({ from: null, to: null });
  });

  it('preset qua năm: tháng trước của tháng 1, quý 1', () => {
    const jan = new Date(2027, 0, 15);
    expect(dateRangePreset('lastMonth', jan)).toEqual({ from: '2026-12-01', to: '2026-12-31' });
    expect(dateRangePreset('thisQuarter', jan)).toEqual({ from: '2027-01-01', to: '2027-03-31' });
    // Chủ Nhật thuộc tuần bắt đầu thứ Hai trước đó
    expect(dateRangePreset('thisWeek', new Date(2026, 11, 27))).toEqual({
      from: '2026-12-21',
      to: '2026-12-27',
    });
  });

  it('validate: ngược, động min/max theo trường khác, maxDays, mở cuối', () => {
    expect(validateDateRange('2026-12-01', '2026-12-31')).toEqual([]);
    expect(validateDateRange('2026-12-31', '2026-12-01')[0]).toContain('trước hoặc bằng');
    expect(
      validateDateRange('2026-11-01', '2026-12-01', { minFromVariableValue: '2026-12-01' })[0],
    ).toContain('không được trước');
    expect(
      validateDateRange('2026-12-01', '2027-02-01', { maxToVariableValue: '2026-12-31' })[0],
    ).toContain('không được sau');
    expect(validateDateRange('2026-12-01', '2026-12-31', { maxDays: 30 })[0]).toContain('tối đa 30');
    expect(validateDateRange('2026-12-01', '2026-12-30', { maxDays: 30 })).toEqual([]);
    expect(validateDateRange('2026-12-01', null)).toEqual(['Vui lòng chọn ngày kết thúc']);
    expect(validateDateRange('2026-12-01', null, { allowOpenEnd: true })).toEqual([]);
    expect(validateDateRange(null, null, { required: true })).toEqual(['Vui lòng chọn khoảng ngày']);
    expect(validateDateRange(null, null)).toEqual([]);
    expect(validateDateRange('2026-02-30', '2026-03-01')[0]).toContain('không hợp lệ');
  });
});

describe('lookup cascade / fill / limit', () => {
  it('cascade nhiều cấp, vòng lặp an toàn', () => {
    const deps = { tinh: ['huyen'], huyen: ['xa'], xa: ['thon'], khac: ['x'] };
    expect(cascadeReset('tinh', deps)).toEqual(['huyen', 'xa', 'thon']);
    expect(cascadeReset('xa', deps)).toEqual(['thon']);
    expect(cascadeReset('khongCo', deps)).toEqual([]);
    expect(cascadeReset('a', { a: ['b'], b: ['a', 'c'] })).toEqual(['b', 'c']);
    expect(cascadeReset('a', { a: ['b', 'c'], b: ['d'], c: ['d'] })).toEqual(['b', 'c', 'd']);
  });

  it('mergeLookupFill nạp biến, thiếu -> null, bỏ chọn -> null hết', () => {
    const fill = { tenKhach: 'name', maKhach: 'code', diaChi: 'address' };
    expect(mergeLookupFill({ name: 'Công ty A', code: 'KH01' }, fill)).toEqual({
      tenKhach: 'Công ty A',
      maKhach: 'KH01',
      diaChi: null,
    });
    expect(mergeLookupFill(null, fill)).toEqual({ tenKhach: null, maKhach: null, diaChi: null });
  });

  it('limitSelection chống trùng + giới hạn', () => {
    expect(limitSelection(['a', 'b', 'a', 'c'], 2)).toEqual({
      selected: ['a', 'b'],
      dropped: ['a', 'c'],
      overLimit: true,
    });
    expect(limitSelection(['a', 'b'], 5)).toEqual({ selected: ['a', 'b'], dropped: [], overLimit: false });
    expect(limitSelection([], 3).selected).toEqual([]);
  });
});

describe('file / phiên bản / chữ ký', () => {
  it('fileKind pdf/ảnh/office/khác + canPreview, mime ưu tiên', () => {
    expect(fileKind('hop-dong.pdf')).toEqual({ kind: 'pdf', canPreview: true });
    expect(fileKind('anh.PNG')).toEqual({ kind: 'image', canPreview: true });
    expect(fileKind('bang.xlsx')).toEqual({ kind: 'office', canPreview: false });
    expect(fileKind('nen.zip')).toEqual({ kind: 'other', canPreview: false });
    expect(fileKind('khong-duoi', 'application/pdf').kind).toBe('pdf');
    expect(fileKind('x.bin', 'image/jpeg').kind).toBe('image');
  });

  it('validateFileSelection: dung lượng, accept, số lượng, lỗi từng file', () => {
    const files = [
      { name: 'a.pdf', size: 1024, mime: 'application/pdf' },
      { name: 'b.pdf', size: 20 * 1024 * 1024, mime: 'application/pdf' },
      { name: 'c.exe', size: 10, mime: 'application/octet-stream' },
    ];
    const r = validateFileSelection(files, { maxSizeMB: 10, accept: ['.pdf', 'image/*'] });
    expect(r.valid).toBe(false);
    expect(r.accepted.map((f) => f.name)).toEqual(['a.pdf']);
    expect(r.errors).toHaveLength(2);
    expect(r.errors[0].error).toContain('vượt quá 10 MB');
    expect(r.errors[1].error).toContain('không đúng định dạng');

    const count = validateFileSelection(files.slice(0, 1), { maxCount: 2, existingCount: 2 });
    expect(count.valid).toBe(false);
    expect(count.errors[0].error).toContain('Tối đa 2 file');
    expect(validateFileSelection(files.slice(0, 1), { maxCount: 3, existingCount: 2 }).valid).toBe(true);
  });

  it('phiên bản file tiếp theo + sắp xếp không sửa gốc', () => {
    expect(nextFileVersion([])).toBe(1);
    expect(nextFileVersion([{ version: 1 }, { version: 3 }, { version: 2 }])).toBe(4);
    const versions = [{ version: 2, id: 'b' }, { version: 5, id: 'e' }, { version: 1, id: 'a' }];
    expect(sortVersions(versions).map((v) => v.version)).toEqual([5, 2, 1]);
    expect(sortVersions(versions, 'asc').map((v) => v.version)).toEqual([1, 2, 5]);
    expect(versions[0].version).toBe(2);
  });

  it('signatureMeta đủ/thiếu/hash sai/tương lai', () => {
    const now = new Date('2026-12-24T10:00:00Z');
    const hash = 'a'.repeat(64);
    const ok = signatureMeta({ signer: ' Nguyễn Văn A ', signedAt: '2026-12-24T09:00:00Z', contentHash: hash.toUpperCase() }, now);
    expect(ok.valid).toBe(true);
    expect(ok.meta).toEqual({ signer: 'Nguyễn Văn A', signedAt: '2026-12-24T09:00:00Z', contentHash: hash });
    expect(signatureMeta({}, now).errors).toHaveLength(3);
    expect(signatureMeta({ signer: 'A', signedAt: '2026-12-24T09:00:00Z', contentHash: 'xyz' }, now).errors[0]).toContain('băm nội dung');
    expect(
      signatureMeta({ signer: 'A', signedAt: '2027-01-01T00:00:00Z', contentHash: hash }, now).errors[0],
    ).toContain('tương lai');
  });
});

describe('action state / confirm reason', () => {
  it('quyền -> ẩn, visibleWhen -> ẩn, enabledWhen -> vô hiệu + lý do', () => {
    expect(resolveActionState({ permissionGroups: ['ke-toan'] }, ['nhan-vien']).state).toBe('hidden');
    expect(resolveActionState({ permissionGroups: ['ke-toan'] }, ['ke-toan']).state).toBe('enabled');
    expect(resolveActionState({}, []).state).toBe('enabled');
    expect(resolveActionState({ visibleWhen: false }, []).state).toBe('hidden');
    expect(resolveActionState({ enabledWhen: false, disabledReason: 'Chưa chọn hồ sơ' }, [])).toEqual({
      state: 'disabled',
      reason: 'Chưa chọn hồ sơ',
    });
    expect(resolveActionState({ enabledWhen: false }, []).reason).toBe('Chưa đủ điều kiện');
    // Không đủ quyền thắng cả enabledWhen
    expect(
      resolveActionState({ permissionGroups: ['admin'], enabledWhen: false }, []).state,
    ).toBe('hidden');
  });

  it('lý do xác nhận bắt buộc/không', () => {
    expect(validateConfirmReason('', true).valid).toBe(false);
    expect(validateConfirmReason('  ab ', true).valid).toBe(false);
    expect(validateConfirmReason('Sai số tiền', true).valid).toBe(true);
    expect(validateConfirmReason('', false).valid).toBe(true);
    expect(validateConfirmReason(null, true, 10).error).toContain('tối thiểu 10');
  });
});
