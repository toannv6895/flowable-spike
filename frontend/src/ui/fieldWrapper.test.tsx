import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import { Field } from './Field';
import { Heading, normalizeHeadingLevel } from './Heading';
import { StatusText } from './StatusText';
import { TextField } from './TextField';

const html = (node: React.ReactNode) => renderToStaticMarkup(<>{node}</>);
const attr = (markup: string, name: string) =>
  markup.match(new RegExp(`${name}="([^"]*)"`))?.[1];

describe('Field contract (FieldWrapper)', () => {
  it('instructions canonical thắng hint alias, một đường render', () => {
    const markup = html(
      <Field label="Mã hồ sơ" instructions="Định dạng HS-0000" hint="cũ">
        <input />
      </Field>,
    );
    expect(markup).toContain('Định dạng HS-0000');
    expect(markup).not.toContain('>cũ<');
    const describedBy = attr(markup, 'aria-describedby') ?? '';
    expect(describedBy).toContain('-instructions');
    expect(markup).toContain(`id="${describedBy}"`);
  });

  it('hint cũ vẫn chạy (tương thích ngược)', () => {
    const markup = html(
      <Field label="Mã" hint="Gợi ý cũ"><input /></Field>,
    );
    expect(markup).toContain('Gợi ý cũ');
  });

  it('error: aria-invalid + describedby + role alert + icon, không chỉ màu', () => {
    const markup = html(
      <TextField label="Tên" error="Tên đã tồn tại" value="" onChange={() => undefined} />,
    );
    expect(markup).toContain('aria-invalid="true"');
    expect(markup).toContain('role="alert"');
    expect(markup).toContain('ds-field__error-icon');
    expect(markup).toContain('Tên đã tồn tại');
    const describedBy = attr(markup, 'aria-describedby') ?? '';
    expect(markup).toContain(`id="${describedBy}"`);
  });

  it('required: dấu * ẩn khỏi SR, chữ bắt buộc + aria-required', () => {
    const markup = html(
      <Field label="Tên" required requiredText="bắt buộc"><input /></Field>,
    );
    expect(markup).toContain('aria-hidden="true"> *</span>');
    expect(markup).toContain('(bắt buộc)');
    expect(markup).toContain('aria-required="true"');
    expect(markup).toContain('required=""');
  });

  it('labelPosition hidden: nhãn sr-only vẫn nối htmlFor', () => {
    const markup = html(
      <Field label="Tìm kiếm" labelPosition="hidden"><input /></Field>,
    );
    expect(markup).toContain('ds-field__label sr-only');
    expect(attr(markup, 'for')).toBeTruthy();
    expect(attr(markup, 'for')).toBe(attr(markup, 'id'));
  });

  it('labelPosition left: class lưới nhãn trái', () => {
    const markup = html(
      <Field label="Tên" labelPosition="left"><input /></Field>,
    );
    expect(markup).toContain('ds-field--label-left');
  });

  it('accessibilityText có nhãn = mô tả; không nhãn = accessible name', () => {
    const withLabel = html(
      <Field label="Số tiền" accessibilityText="Đơn vị triệu đồng">
        <input />
      </Field>,
    );
    expect(withLabel).toContain('sr-only');
    expect(withLabel).toContain('Đơn vị triệu đồng');
    expect(withLabel).not.toContain('aria-label="Đơn vị triệu đồng"');
    const noLabel = html(
      <Field accessibilityText="Tìm hồ sơ"><input /></Field>,
    );
    expect(noLabel).toContain('aria-label="Tìm hồ sơ"');
  });

  it('help: nút trợ giúp có accessible name + title, type button', () => {
    const markup = html(
      <Field label="Mã" help="Mã do hệ thống cấp" helpLabel="Trợ giúp: Mã">
        <input />
      </Field>,
    );
    expect(markup).toContain('type="button"');
    expect(markup).toContain('aria-label="Trợ giúp: Mã"');
    expect(markup).toContain('title="Mã do hệ thống cấp"');
    // Nội dung help nối cho SR bằng aria-describedby, không chỉ title.
    const helpDescribedBy = markup
      .match(/aria-describedby="([^"]*-help)"/)?.[1];
    expect(helpDescribedBy).toBeTruthy();
    expect(markup).toContain(`id="${helpDescribedBy}"`);
  });

  it('disabled/readOnly trình bày + truyền xuống control con', () => {
    const disabled = html(
      <Field label="Mã" disabled><input /></Field>,
    );
    expect(disabled).toContain('ds-field--disabled');
    expect(disabled).toContain('disabled=""');
    const readOnly = html(
      <TextField label="Mã" readOnly value="HS-1" onChange={() => undefined} />,
    );
    expect(readOnly).toContain('ds-field--readonly');
    expect(readOnly).toMatch(/<input[^>]*\breadOnly\b/);
  });

  it('nhiều control con: fieldset/legend thật, không label mồ côi', () => {
    const markup = html(
      <Field label="Khoảng ngày" instructions="Từ ngày đến ngày"
        error="Ngày kết thúc trước ngày bắt đầu">
        <input aria-label="Từ ngày" />
        <input aria-label="Đến ngày" />
      </Field>,
    );
    expect(markup).toContain('<fieldset');
    expect(markup).toContain('<legend');
    expect(markup).toContain('Khoảng ngày');
    expect(markup).not.toContain('<label');
    // aria-invalid không hợp lệ trên fieldset/group; lỗi qua
    // describedby + role="alert" + chữ.
    expect(markup).not.toContain('aria-invalid');
    expect(markup).toContain('role="alert"');
    const describedBy = attr(markup, 'aria-describedby') ?? '';
    expect(describedBy.split(' ')).toHaveLength(2);
    for (const id of describedBy.split(' ')) {
      expect(markup).toContain(`id="${id}"`);
    }
  });

  it('group ép fieldset cho composite một con; disabled khóa cả nhóm', () => {
    const markup = html(
      <Field label="Trạng thái" group disabled>
        <div>
          <label><input type="radio" name="s" /> Mở</label>
          <label><input type="radio" name="s" /> Đóng</label>
        </div>
      </Field>,
    );
    expect(markup).toContain('<fieldset');
    expect(markup).toContain('disabled=""');
    expect(markup).toContain('<legend');
  });

  it('id duy nhất giữa các Field (không trùng id control)', () => {
    const markup = html(
      <>
        <Field label="A"><input /></Field>
        <Field label="B"><input /></Field>
      </>,
    );
    const ids = [...markup.matchAll(/ id="([^"]+)"/g)].map((m) => m[1]);
    expect(new Set(ids).size).toBe(ids.length);
    expect(ids.length).toBeGreaterThanOrEqual(2);
  });
});

describe('Heading semantics', () => {
  it('cấp ngữ nghĩa độc lập cỡ chữ', () => {
    expect(html(<Heading level={2} size="sm">Mục</Heading>))
      .toContain('<h2 class="ds-heading ds-heading--sm"');
    expect(html(<Heading level={5} size="xl">Mục</Heading>))
      .toContain('<h5 class="ds-heading ds-heading--xl"');
  });

  it('normalizeHeadingLevel: lạ về cấp 4, hợp lệ giữ nguyên', () => {
    expect(normalizeHeadingLevel(1)).toBe(1);
    expect(normalizeHeadingLevel(6)).toBe(6);
    expect(normalizeHeadingLevel(0)).toBe(4);
    expect(normalizeHeadingLevel(9)).toBe(4);
    expect(normalizeHeadingLevel('2')).toBe(4);
    expect(normalizeHeadingLevel(undefined)).toBe(4);
  });
});

describe('StatusText không chỉ màu', () => {
  it('tone có icon hình dạng + chữ tone cho SR + nội dung', () => {
    const markup = html(
      <StatusText tone="warning" toneLabel="Cảnh báo">Sắp quá hạn</StatusText>,
    );
    expect(markup).toContain('ds-status--warning');
    expect(markup).toContain('ds-status__icon');
    expect(markup).toContain('Cảnh báo: ');
    expect(markup).toContain('Sắp quá hạn');
    const danger = html(<StatusText tone="danger">Quá hạn</StatusText>);
    expect(danger).toContain('data-status-tone="danger"');
    // Icon danger (x trong vòng) khác icon warning (tam giác).
    expect(danger).not.toBe(markup);
  });
});
