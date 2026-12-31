import { readFileSync } from 'node:fs';
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import {
  Btn,
  CheckboxField,
  Chip,
  Field,
  IconBtn,
  SelectField,
  TextAreaField,
  TextField,
} from './index';

// Kiểm tra kiểu lúc biên dịch (tsc là cổng): các dòng @ts-expect-error
// phải thật sự lỗi, nếu API nới lỏng thì tsc báo thừa chỉ thị.
function typeChecks() {
  return [
    // @ts-expect-error IconBtn bắt buộc label
    <IconBtn key="a" icon={<svg />} dataIcon="refresh" />,
    // @ts-expect-error dataIcon phải là hành động canonical/domain
    <IconBtn key="b" label="Làm mới" icon={<svg />} dataIcon="sai-nghia" />,
    // @ts-expect-error file không qua TextField
    <TextField key="c" type="file" />,
    // Chip/IconBtn: aria-pressed/aria-label/title bị Omit khỏi props
    // và ghi đè lúc render (TS vẫn cho phép aria-* tuỳ ý trong JSX
    // nên không kiểm được bằng @ts-expect-error).
  ];
}

const html = (node: React.ReactNode) => renderToStaticMarkup(<>{node}</>);
const attr = (markup: string, name: string) =>
  markup.match(new RegExp(`${name}="([^"]*)"`))?.[1];

describe('Btn', () => {
  it('type mặc định button, không submit ngầm; submit phải khai tường minh', () => {
    expect(html(<Btn>Lưu</Btn>)).toContain('type="button"');
    expect(html(<Btn type="submit">Lưu</Btn>)).toContain('type="submit"');
  });

  it('variant/size thành class ds-*, secondary là mặc định', () => {
    const markup = html(<Btn>Huỷ</Btn>);
    expect(markup).toContain('ds-btn--secondary');
    expect(markup).toContain('ds-btn--md');
    expect(html(<Btn variant="danger" size="sm">Xoá</Btn>)).toContain(
      'ds-btn--danger ds-btn--sm',
    );
  });

  it('primary mang data-primary, secondary không, tắt được tường minh', () => {
    expect(html(<Btn variant="primary">Tạo</Btn>)).toContain(
      'data-primary="true"',
    );
    expect(html(<Btn>Huỷ</Btn>)).not.toContain('data-primary');
    expect(
      html(
        <Btn variant="primary" dataPrimary={false}>
          Tạo
        </Btn>,
      ),
    ).not.toContain('data-primary');
  });

  it('loading: disabled + aria-busy, giữ nguyên nhãn', () => {
    const markup = html(
      <Btn variant="primary" loading>
        Đang lưu
      </Btn>,
    );
    expect(markup).toContain('disabled=""');
    expect(markup).toContain('aria-busy="true"');
    expect(markup).toContain('Đang lưu');
  });

  it('icon kèm data-icon canonical, aria-hidden; props native giữ nguyên', () => {
    const markup = html(
      <Btn
        variant="primary"
        icon={<svg />}
        dataIcon="plus"
        name="create"
        data-testid="create-btn"
        aria-keyshortcuts="n"
      >
        Tạo mới
      </Btn>,
    );
    expect(markup).toContain('data-icon="plus"');
    expect(markup).toContain('aria-hidden="true"');
    expect(markup).toContain('name="create"');
    expect(markup).toContain('data-testid="create-btn"');
  });
});

describe('IconBtn', () => {
  it('label là nguồn duy nhất của aria-label + title, data-icon canonical', () => {
    const markup = html(
      <IconBtn label="Làm mới" icon={<svg />} dataIcon="refresh" />,
    );
    expect(attr(markup, 'aria-label')).toBe('Làm mới');
    expect(attr(markup, 'title')).toBe('Làm mới');
    expect(attr(markup, 'data-icon')).toBe('refresh');
    expect(markup).toContain('type="button"');
    expect(markup).not.toContain('aria-pressed');
  });

  it('active phản ánh aria-pressed hai chiều', () => {
    expect(
      html(<IconBtn label="Ghim" icon={<svg />} dataIcon="pin" active />),
    ).toContain('aria-pressed="true"');
    expect(
      html(
        <IconBtn label="Ghim" icon={<svg />} dataIcon="pin" active={false} />,
      ),
    ).toContain('aria-pressed="false"');
  });
});

describe('Chip', () => {
  it('aria-pressed theo active, count hiện sau nhãn', () => {
    const markup = html(
      <Chip active count={12}>
        Đang xử lý
      </Chip>,
    );
    expect(markup).toContain('aria-pressed="true"');
    expect(markup).toContain('is-active');
    expect(markup).toContain('>12<');
    expect(html(<Chip>Tất cả</Chip>)).toContain('aria-pressed="false"');
  });
});

describe('Field + TextField', () => {
  it('nối label htmlFor, hint/error qua aria-describedby, aria-invalid', () => {
    const markup = html(
      <TextField
        label="Tên hồ sơ"
        hint="Tối đa 100 ký tự"
        error="Tên đã tồn tại"
        required
        name="caseName"
        value="Hồ sơ A"
        onChange={() => undefined}
      />,
    );
    const inputId = attr(markup, 'id');
    expect(inputId).toBeTruthy();
    expect(attr(markup, 'for')).toBe(inputId);
    const describedBy = attr(markup, 'aria-describedby') ?? '';
    expect(describedBy.split(' ')).toHaveLength(2);
    for (const id of describedBy.split(' ')) {
      expect(markup).toContain(`id="${id}"`);
    }
    expect(markup).toContain('aria-invalid="true"');
    expect(markup).toContain('required=""');
    expect(markup).toContain('name="caseName"');
    expect(markup).toContain('value="Hồ sơ A"');
  });

  it('giữ nguyên giá trị chuỗi của input số, không parse/clamp', () => {
    const markup = html(
      <TextField type="number" value="1e3" onChange={() => undefined} />,
    );
    expect(markup).toContain('type="number"');
    expect(markup).toContain('value="1e3"');
  });

  it('Field độc lập giữ id/describedby sẵn có của control con', () => {
    const markup = html(
      <Field label="Mã" hint="Gợi ý">
        <input id="code-input" aria-describedby="external-note" />
      </Field>,
    );
    expect(attr(markup, 'for')).toBe('code-input');
    const describedBy = attr(markup, 'aria-describedby') ?? '';
    expect(describedBy.startsWith('external-note ')).toBe(true);
  });
});

describe('SelectField', () => {
  it('placeholder value rỗng không disabled mặc định, khoá khi khai rõ', () => {
    const markup = html(
      <SelectField
        label="Trạng thái"
        placeholder="Tất cả"
        value=""
        onChange={() => undefined}
        options={[{ value: 'open', label: 'Đang mở' }]}
      />,
    );
    expect(markup).toContain('<option value="" selected="">Tất cả</option>');
    expect(markup).toContain('<option value="open">Đang mở</option>');
    const locked = html(
      <SelectField placeholder="Chọn…" placeholderDisabled options={[]} />,
    );
    expect(locked).toContain('<option value="" disabled="">Chọn…</option>');
  });

  it('giữ giá trị chuỗi đã chọn và children option', () => {
    const markup = html(
      <SelectField value="2" onChange={() => undefined}>
        <option value="1">Một</option>
        <option value="2">Hai</option>
      </SelectField>,
    );
    expect(markup).toContain('<option value="2" selected="">Hai</option>');
  });
});

describe('TextAreaField + CheckboxField', () => {
  it('mono: class mono + spellCheck false; thường không ép spellCheck', () => {
    const mono = html(<TextAreaField mono value="{}" onChange={() => undefined} />);
    expect(mono).toContain('ds-textarea-field--mono');
    expect(mono.toLowerCase()).toContain('spellcheck="false"');
    const plain = html(<TextAreaField value="x" onChange={() => undefined} />);
    expect(plain.toLowerCase()).not.toContain('spellcheck');
  });

  it('checkbox native trong một label bấm được, checked giữ nguyên', () => {
    const markup = html(
      <CheckboxField
        label="Chỉ của tôi"
        checked
        onChange={() => undefined}
        hint="Lọc theo người phụ trách"
      />,
    );
    expect(markup).toContain('type="checkbox"');
    expect(markup).toContain('checked=""');
    expect(markup.match(/<label/g)).toHaveLength(1);
    expect(markup).toContain('Chỉ của tôi');
    const describedBy = attr(markup, 'aria-describedby') ?? '';
    expect(markup).toContain(`id="${describedBy}"`);
  });
});

describe('ui.css hợp đồng', () => {
  const css = readFileSync(new URL('./ui.css', import.meta.url), 'utf8')
    .replace(/\/\*[\s\S]*?\*\//g, '');

  it('cấm !important, cấm body .ds-*, không hex/rgb chép token', () => {
    expect(css).not.toContain('!important');
    expect(css).not.toMatch(/body\s+\.ds-/);
    expect(css).not.toMatch(/#[0-9a-fA-F]{3,8}\b/);
    expect(css).not.toMatch(/\brgba?\(/);
    expect(css).not.toMatch(/var\(--ds-[a-z0-9-]+,/);
  });

  it('focus-visible 2px và vùng chạm mobile qua token một chỗ', () => {
    expect(css).toContain(':focus-visible');
    expect(css).toContain('outline: var(--ds-focus-width) solid var(--ds-focus-ring)');
    const mobile = css.slice(css.indexOf('@media (max-width: 640px)'));
    expect(mobile).toContain('min-height: var(--ds-control-h-mobile)');
    expect(mobile.match(/--ds-control-h-mobile/g)).toHaveLength(
      css.match(/--ds-control-h-mobile/g)?.length ?? 0,
    );
  });

  it('ui.css một đường: main.tsx import trước styles.css, index không import', () => {
    const main = readFileSync(new URL('../main.tsx', import.meta.url), 'utf8');
    const index = readFileSync(new URL('./index.ts', import.meta.url), 'utf8');
    expect(main.indexOf("import './ui/ui.css'")).toBeGreaterThanOrEqual(0);
    expect(main.indexOf("import './ui/ui.css'"))
      .toBeLessThan(main.indexOf("import './styles.css'"));
    expect(index).not.toContain("import './ui.css'");
  });

  it('hover phân biệt cho từng variant/control chính', () => {
    for (const selector of [
      '.ds-btn--primary:hover',
      '.ds-btn--secondary:hover',
      '.ds-btn--ghost:hover',
      '.ds-btn--danger:hover',
      '.ds-icon-btn:hover',
      '.ds-chip:hover',
      '.ds-text-field:hover',
      '.ds-select-field:hover',
    ]) {
      expect(css).toContain(selector);
    }
  });
});

describe('kiểu API', () => {
  it('typeChecks tồn tại cho tsc kiểm tra', () => {
    expect(typeof typeChecks).toBe('function');
  });
});
