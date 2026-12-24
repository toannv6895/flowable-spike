// Test rich text bình luận: allowlist, tương thích text cũ, URL,
// idempotent serialize, editor -> body. Payload đối kháng rút từ
// corpus QA 2026-12-24 (nhóm A/B/C/E/G/I) ở mức client.
import { describe, expect, it } from 'vitest';
import {
  bodyPlainText, bodyToEditorHtml, editorHtmlToBody, parseRich,
  safeHref, serializeRich,
} from './richText';

describe('parseRich strict (render)', () => {
  it('parses the allowed subset', () => {
    const nodes = parseRich(
      '<p>Xin <b>chào</b> <i>bạn</i> <u>nhé</u></p>'
      + '<ul><li>một</li><li>hai</li></ul>');
    expect(nodes).not.toBeNull();
    expect(bodyPlainText('<p>Xin <b>chào</b></p>')).toBe('Xin chào');
  });

  it('old plain text stays plain (no rich tag)', () => {
    expect(parseRich('Chào bạn, hẹn 3 < 5 giờ')).toBeNull();
    expect(parseRich('giá <3')).toBeNull();
  });

  it('old text containing script is NOT revived as HTML', () => {
    expect(parseRich(
      '<b>đậm</b> <script>alert(1)</script>')).toBeNull();
    expect(parseRich('<p>x</p><img src=x onerror=alert(1)>')).toBeNull();
    expect(parseRich('<svg><animate onbegin=alert(1)>')).toBeNull();
    expect(parseRich('<math><mtext><script>alert(1)</script>')).toBeNull();
    expect(parseRich('<!-- c --><p>x</p>')).toBeNull();
    expect(parseRich('<p>x</p><noscript><p title="</noscript>'
      + '<img src=x onerror=alert(1)>">')).toBeNull();
  });

  it('event handlers / style / id attrs force plain fallback', () => {
    expect(parseRich('<b onclick="alert(1)">x</b>')).toBeNull();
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
    expect(parseRich('<a href="mailto:an@example.com">mail</a>'))
      .not.toBeNull();
    expect(parseRich('<a href="mailto:an@example.com?subject=x%0d%0aBcc:e">m</a>'))
      .toBeNull();
  });

  it('mention chip only from system span, fake attrs rejected', () => {
    const nodes = parseRich(
      '<p><span data-mention="admin">@admin</span> xem giúp</p>');
    expect(nodes).not.toBeNull();
    expect(parseRich('<span data-mention="a b" onclick="x">@a</span>'))
      .toBeNull();
    // span thường: bỏ vỏ, không tự thành chip
    expect(parseRich('<p><span>@admin</span></p>')).not.toBeNull();
  });

  it('entities decode once, bidi/control stripped', () => {
    expect(bodyPlainText('<p>&amp;lt;b&amp;gt; &lt;3</p>'))
      .toBe('&lt;b&gt; <3');
    expect(bodyPlainText('<p>a\u202E b\u0000c</p>')).toBe('a bc');
  });

  it('deep nesting beyond cap falls back to plain', () => {
    const deep = '<b>'.repeat(40) + 'x' + '</b>'.repeat(40);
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
  it('accepts http/https/mailto only', () => {
    expect(safeHref('https://example.com/x')).toBe('https://example.com/x');
    expect(safeHref('http://example.com')).toBe('http://example.com/');
    expect(safeHref('mailto:an@example.com')).toBe('mailto:an@example.com');
    expect(safeHref('/relative/path')).toBeNull();
    expect(safeHref('example.com')).toBeNull();
    expect(safeHref('')).toBeNull();
    expect(safeHref(undefined)).toBeNull();
  });
});

describe('editorHtmlToBody (send path sanitize)', () => {
  it('plain content stays plain text (backward compatible)', () => {
    expect(editorHtmlToBody('<div>Chào bạn</div>')).toBe('Chào bạn');
    expect(editorHtmlToBody('Chào <span>bạn</span>')).toBe('Chào bạn');
    expect(editorHtmlToBody('<div><br></div>')).toBe('');
    expect(editorHtmlToBody('   ')).toBe('');
  });

  it('formatted content becomes allowlist HTML', () => {
    expect(editorHtmlToBody(
      '<div>Xin <b>chào</b></div><div>dòng hai</div>'))
      .toBe('<p>Xin <b>chào</b></p><p>dòng hai</p>');
    expect(editorHtmlToBody(
      '<ul><li>một</li><li><i>hai</i></li></ul>'))
      .toBe('<ul><li>một</li><li><i>hai</i></li></ul>');
  });

  it('strips handlers/style/unknown tags, drops script content', () => {
    expect(editorHtmlToBody(
      '<p onclick="alert(1)" style="color:red"><b>x</b></p>'
      + '<script>alert(2)</script>'))
      .toBe('<p><b>x</b></p>');
    expect(editorHtmlToBody(
      '<div><img src=x onerror=alert(1)><b>ảnh</b></div>'))
      .toBe('<p><b>ảnh</b></p>');
  });

  it('unsafe link unwraps to text, safe link kept', () => {
    expect(editorHtmlToBody(
      '<div><a href="javascript:alert(1)"><b>bấm</b></a></div>'))
      .toBe('<p><b>bấm</b></p>');
    expect(editorHtmlToBody(
      '<div><a href="https://example.com">trang</a></div>'))
      .toBe('<p><a href="https://example.com/">trang</a></p>');
  });

  it('mention text survives for backend extraction', () => {
    const body = editorHtmlToBody('<div><b>@admin</b> xem giúp</div>');
    expect(body).toBe('<p><b>@admin</b> xem giúp</p>');
    expect(bodyPlainText(body)).toBe('@admin xem giúp');
  });
});

describe('bodyToEditorHtml (edit path)', () => {
  it('escapes old plain text, keeps rich structure', () => {
    expect(bodyToEditorHtml('<b>đậm</b> <script>x</script>'))
      .toBe('<p>&lt;b&gt;đậm&lt;/b&gt; &lt;script&gt;x&lt;/script&gt;</p>');
    expect(bodyToEditorHtml('<p>Xin <b>chào</b></p>'))
      .toBe('<p>Xin <b>chào</b></p>');
    expect(bodyToEditorHtml('dòng một\ndòng hai'))
      .toBe('<p>dòng một<br>dòng hai</p>');
  });
});
