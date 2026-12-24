// Test rich text bình luận theo contract ADR-0005: allowlist hẹp
// p/br/strong/em/u/ul/ol/li/a + href http/https, bodyHtml là nguồn
// sự thật khi có định dạng, body plain như cũ khi không. Payload đối
// kháng rút từ corpus QA 2026-12-24 (nhóm A/B/C/E/G/I) ở mức client.
import { describe, expect, it } from 'vitest';
import {
  bodyPlainText, bodyToEditorHtml, editorHtmlToPayload, parseRich,
  safeHref, serializeRich,
} from './richText';

describe('parseRich strict (render bodyHtml)', () => {
  it('parses the narrow backend subset', () => {
    const nodes = parseRich(
      '<p>Xin <strong>chào</strong> <em>bạn</em> <u>nhé</u></p>'
      + '<ul><li>một</li><li>hai</li></ul>');
    expect(nodes).not.toBeNull();
    expect(bodyPlainText('<p>Xin <strong>chào</strong></p>'))
      .toBe('Xin chào');
  });

  it('rejects tags outside the backend allowlist', () => {
    // b/i backend chuẩn hoá thành strong/em khi lưu; dạng lưu trữ
    // chứa b/i/s/blockquote/code/span chip không phải bodyHtml sạch.
    for (const html of [
      '<p><b>đậm</b></p>', '<p><i>nghiêng</i></p>',
      '<p><s>gạch</s></p>', '<blockquote>trích</blockquote>',
      '<p><code>mã</code></p>',
      '<p><span data-mention="admin">@admin</span></p>',
      '<p><span>@admin</span></p>',
    ]) {
      expect(parseRich(html), html).toBeNull();
    }
  });

  it('old plain text stays plain (no rich tag)', () => {
    expect(parseRich('Chào bạn, hẹn 3 < 5 giờ')).toBeNull();
    expect(parseRich('giá <3')).toBeNull();
  });

  it('old text containing script is NOT revived as HTML', () => {
    expect(parseRich(
      '<strong>đậm</strong> <script>alert(1)</script>')).toBeNull();
    expect(parseRich('<p>x</p><img src=x onerror=alert(1)>')).toBeNull();
    expect(parseRich('<svg><animate onbegin=alert(1)>')).toBeNull();
    expect(parseRich('<math><mtext><script>alert(1)</script>')).toBeNull();
    expect(parseRich('<!-- c --><p>x</p>')).toBeNull();
    expect(parseRich('<p>x</p><noscript><p title="</noscript>'
      + '<img src=x onerror=alert(1)>">')).toBeNull();
  });

  it('event handlers / style / id attrs force plain fallback', () => {
    expect(parseRich('<strong onclick="alert(1)">x</strong>')).toBeNull();
    expect(parseRich('<p style="position:fixed">x</p>')).toBeNull();
    expect(parseRich('<p id="app">x</p>')).toBeNull();
    expect(parseRich('<a href="https://example.com" ping="https://evil">x</a>'))
      .toBeNull();
  });

  it('dangerous href schemes force plain fallback', () => {
    for (const href of [
      'javascript:alert(1)', 'JaVaScRiPt:alert(1)',
      'java\tscript:alert(1)', ' javascript:alert(1)',
      '&#106;avascript:alert(1)', 'data:text/html,<script>alert(1)</script>',
      'vbscript:msgbox', 'file:///etc/passwd', '//evil.example/x',
      'https:\\\\evil.example', 'blob:https://example.com/id',
      'mailto:an@example.com',
      'mailto:an@example.com?subject=x%0d%0aBcc:e',
    ]) {
      expect(parseRich(`<a href="${href}">x</a>`), href).toBeNull();
    }
  });

  it('safe links parse, target/rel from server tolerated', () => {
    const nodes = parseRich(
      '<p><a href="https://example.com/a?b=1&amp;c=2" '
      + 'target="_blank" rel="noopener noreferrer">liên kết</a></p>');
    expect(nodes).not.toBeNull();
    expect(serializeRich(nodes!)).toBe(
      '<p><a href="https://example.com/a?b=1&amp;c=2">liên kết</a></p>');
  });

  it('bare <a> from backend href-stripping unwraps, keeps format', () => {
    const nodes = parseRich(
      '<p>xem <a>liên kết xấu</a> và <strong>đậm</strong></p>');
    expect(nodes).not.toBeNull();
    expect(serializeRich(nodes!)).toBe(
      '<p>xem liên kết xấu và <strong>đậm</strong></p>');
  });

  it('entities decode once, bidi/control stripped', () => {
    expect(bodyPlainText('<p>&amp;lt;b&amp;gt; &lt;3</p>'))
      .toBe('&lt;b&gt; <3');
    expect(bodyPlainText('<p>a\u202E b\u0000c</p>')).toBe('a bc');
  });

  it('deep nesting beyond cap falls back to plain', () => {
    const deep = '<strong>'.repeat(40) + 'x' + '</strong>'.repeat(40);
    expect(parseRich(deep)).toBeNull();
  });

  it('serialize(parse(x)) is idempotent', () => {
    const body = '<p>Một <strong>hai</strong> '
      + '<a href="https://example.com">ba</a></p>'
      + '<ol><li>bốn</li><li>năm<br>sáu</li></ol>';
    const once = serializeRich(parseRich(body)!);
    const twice = serializeRich(parseRich(once)!);
    expect(twice).toBe(once);
  });
});

describe('safeHref', () => {
  it('accepts http/https only (no mailto)', () => {
    expect(safeHref('https://example.com/x')).toBe('https://example.com/x');
    expect(safeHref('http://example.com')).toBe('http://example.com/');
    expect(safeHref('mailto:an@example.com')).toBeNull();
    expect(safeHref('/relative/path')).toBeNull();
    expect(safeHref('example.com')).toBeNull();
    expect(safeHref('')).toBeNull();
    expect(safeHref(undefined)).toBeNull();
  });
});

describe('editorHtmlToPayload (send path, contract bodyHtml)', () => {
  it('plain content stays plain text without bodyHtml', () => {
    expect(editorHtmlToPayload('<div>Chào bạn</div>'))
      .toEqual({ body: 'Chào bạn' });
    expect(editorHtmlToPayload('Chào <span>bạn</span>'))
      .toEqual({ body: 'Chào bạn' });
    expect(editorHtmlToPayload('<div><br></div>')).toEqual({ body: '' });
    expect(editorHtmlToPayload('   ')).toEqual({ body: '' });
  });

  it('formatted content sends bodyHtml, b/i normalized', () => {
    expect(editorHtmlToPayload(
      '<div>Xin <b>chào</b></div><div>dòng hai</div>'))
      .toEqual({
        body: 'Xin chào\ndòng hai',
        bodyHtml: '<p>Xin <strong>chào</strong></p><p>dòng hai</p>',
      });
    expect(editorHtmlToPayload(
      '<ul><li>một</li><li><i>hai</i></li></ul>'))
      .toEqual({
        body: 'một\nhai',
        bodyHtml: '<ul><li>một</li><li><em>hai</em></li></ul>',
      });
  });

  it('s/blockquote/code/span chip unwrap, no HTML chip survives', () => {
    expect(editorHtmlToPayload(
      '<blockquote><s>cũ</s> <code>mã</code> '
      + '<span data-mention="admin">@admin</span> <b>mới</b></blockquote>'))
      .toEqual({
        body: 'cũ mã @admin mới',
        bodyHtml: '<p>cũ mã @admin <strong>mới</strong></p>',
      });
  });

  it('strips handlers/style/unknown tags, drops script content', () => {
    expect(editorHtmlToPayload(
      '<p onclick="alert(1)" style="color:red"><b>x</b></p>'
      + '<script>alert(2)</script>'))
      .toEqual({ body: 'x', bodyHtml: '<p><strong>x</strong></p>' });
    expect(editorHtmlToPayload(
      '<div><img src=x onerror=alert(1)><b>ảnh</b></div>'))
      .toEqual({ body: 'ảnh', bodyHtml: '<p><strong>ảnh</strong></p>' });
  });

  it('unsafe/mailto link unwraps to text, safe link kept', () => {
    expect(editorHtmlToPayload(
      '<div><a href="javascript:alert(1)"><b>bấm</b></a></div>'))
      .toEqual({ body: 'bấm', bodyHtml: '<p><strong>bấm</strong></p>' });
    expect(editorHtmlToPayload(
      '<div><a href="mailto:an@example.com">mail</a></div>'))
      .toEqual({ body: 'mail' });
    expect(editorHtmlToPayload(
      '<div><a href="https://example.com">trang</a></div>'))
      .toEqual({
        body: 'trang',
        bodyHtml: '<p><a href="https://example.com/">trang</a></p>',
      });
  });

  it('mention text survives for backend extraction', () => {
    const payload = editorHtmlToPayload(
      '<div><b>@admin</b> xem giúp</div>');
    expect(payload).toEqual({
      body: '@admin xem giúp',
      bodyHtml: '<p><strong>@admin</strong> xem giúp</p>',
    });
  });
});

describe('bodyToEditorHtml (edit path)', () => {
  it('escapes old plain text, keeps bodyHtml structure', () => {
    expect(bodyToEditorHtml('<b>đậm</b> <script>x</script>'))
      .toBe('<p>&lt;b&gt;đậm&lt;/b&gt; &lt;script&gt;x&lt;/script&gt;</p>');
    expect(bodyToEditorHtml('Xin chào', '<p>Xin <strong>chào</strong></p>'))
      .toBe('<p>Xin <strong>chào</strong></p>');
    // bodyHtml không sạch: dự phòng body text đã escape.
    expect(bodyToEditorHtml('Xin chào', '<p><s>chào</s></p>'))
      .toBe('<p>Xin chào</p>');
    expect(bodyToEditorHtml('dòng một\ndòng hai'))
      .toBe('<p>dòng một<br>dòng hai</p>');
  });
});
