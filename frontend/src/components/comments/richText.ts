// Rich text bình luận: subset HTML allowlist dùng chung cho editor
// (serialize khi gửi) và renderer (parse khi hiện). Đây là lớp phòng
// thủ phía client (defense-in-depth): backend sanitize khi ghi là
// hàng chính, client không bao giờ chèn HTML thô vào DOM — renderer
// dựng React node từ cây đã parse, không dangerouslySetInnerHTML.
//
// Contract một nguồn sự thật (ADR-0005, phía backend): bodyHtml là
// HTML đã sanitize với allowlist hẹp p/br/strong/em/u/ul/ol/li/a,
// a[href] chỉ http/https; body luôn là text thuần trích xuất.
// - Không định dạng: gửi body plain text như cũ, không gửi bodyHtml
//   (backend lưu bodyHtml=null).
// - Có định dạng: gửi bodyHtml (không nhét HTML vào body); backend
//   sanitize lại khi ghi và tự trích body text thuần.
// - Render: chỉ bodyHtml mới được parse thành rich; body plain cũ
//   (kể cả chứa "<b>…<script>…") luôn hiện nguyên văn như text.
// Mention/attachment là quan hệ riêng phía backend, không phải chip
// HTML: span/data-mention/s/blockquote/code/mailto không thuộc
// allowlist và bị bỏ vỏ/mất href tại đây như phía backend.

export type RichTag =
  | 'p' | 'br' | 'strong' | 'em' | 'u' | 'ul' | 'ol' | 'li' | 'a';

export type RichNode =
  | { type: 'text'; text: string }
  | {
      type: 'element';
      tag: RichTag;
      href?: string;
      children: RichNode[];
    };

const ALLOWED_TAGS = new Set<string>([
  'p', 'br', 'strong', 'em', 'u', 'ul', 'ol', 'li', 'a',
]);

/** Thẻ editor sinh ra (execCommand bold/italic) chuẩn hoá như backend. */
const NORMALIZED_TAGS: Record<string, RichTag> = {
  b: 'strong', i: 'em',
};

/** Thẻ editor trình duyệt sinh ra nhưng không lưu: div = đoạn,
 * font/strike/sub/sup… bỏ vỏ giữ chữ (chế độ lenient khi gửi). */
const UNWRAP_TAGS = new Set<string>([
  'div', 'font', 'strike', 's', 'blockquote', 'code', 'span',
  'sub', 'sup', 'small', 'mark',
  'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'section', 'article',
]);

/** Thẻ bỏ cả nội dung khi sanitize phía gửi (không giữ chữ). */
const DROP_CONTENT_TAGS = new Set<string>([
  'script', 'style', 'iframe', 'object', 'embed', 'form',
  'template', 'noscript', 'title', 'textarea', 'svg', 'math',
  'link', 'meta', 'base', 'img', 'video', 'audio', 'source',
  'input', 'button', 'select', 'option',
]);

const VOID_TAGS = new Set<string>(['br']);

/** Thẻ nguy hiểm dạng void: bỏ chính nó, không có nội dung để nuốt. */
const VOID_DROP_TAGS = new Set<string>([
  'img', 'link', 'meta', 'base', 'input', 'source', 'embed',
]);

/** Trần an toàn: body backend tối đa 4000 ký tự; cây sâu/rộng bất
 * thường coi như không phải rich hợp lệ (render text / cắt khi gửi). */
const MAX_DEPTH = 24;
const MAX_NODES = 2000;

// Ký tự điều khiển + bidi override: loại khỏi text/href (O12).
// Giữ \n \t.
// eslint-disable-next-line no-control-regex
const CONTROL_CHARS = /[\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F\u202A-\u202E\u2066-\u2069\uFEFF]/g;

export function stripControlChars(value: string): string {
  return value.replace(CONTROL_CHARS, '');
}

const NAMED_ENTITIES: Record<string, string> = {
  amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: '\u00A0',
};

/** Giải mã entity một lượt (không đệ quy: &amp;lt; -> &lt; dạng chữ). */
export function decodeEntities(value: string): string {
  return value.replace(
    /&(#x[0-9a-fA-F]+|#\d+|[a-zA-Z][a-zA-Z0-9]+);/g,
    (whole, body: string) => {
      if (body.startsWith('#x') || body.startsWith('#X')) {
        const code = Number.parseInt(body.slice(2), 16);
        return Number.isFinite(code) && code > 0 && code <= 0x10FFFF
          ? String.fromCodePoint(code) : whole;
      }
      if (body.startsWith('#')) {
        const code = Number.parseInt(body.slice(1), 10);
        return Number.isFinite(code) && code > 0 && code <= 0x10FFFF
          ? String.fromCodePoint(code) : whole;
      }
      return NAMED_ENTITIES[body.toLowerCase()] ?? whole;
    });
}

function escapeHtml(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

/**
 * URL link an toàn: chỉ http/https tuyệt đối (đúng allowlist
 * backend; mailto cũng mất href). Chặn javascript:/data:/
 * vbscript:/file:/blob:, protocol-relative //, backslash lách
 * scheme, control/tab/newline chèn trong scheme. Trả URL đã
 * chuẩn hoá hoặc null.
 */
export function safeHref(raw: string | undefined): string | null {
  if (!raw) return null;
  const decoded = decodeEntities(raw);
  // Bỏ mọi control/space/tab/newline ở đầu và trong scheme.
  const compact = decoded.replace(/[\u0000-\u0020\u007F]/g, '');
  if (!compact || compact.includes('\\')) return null;
  if (compact.startsWith('//')) return null;
  const match = /^([a-zA-Z][a-zA-Z0-9+.-]*):(.*)$/.exec(compact);
  if (!match) return null;
  const scheme = match[1].toLowerCase();
  if (scheme !== 'http' && scheme !== 'https') {
    return null;
  }
  try {
    const url = new URL(compact);
    if (!url.hostname) return null;
    return url.toString();
  } catch {
    return null;
  }
}

interface Attr { name: string; value: string }
type Token =
  | { kind: 'text'; text: string }
  | { kind: 'open'; tag: string; attrs: Attr[]; selfClosing: boolean }
  | { kind: 'close'; tag: string }
  | { kind: 'junk' }; // comment/doctype/CDATA/PI: strict -> null

const TAG_NAME = /^[a-zA-Z][a-zA-Z0-9-]*/;

function tokenize(html: string): Token[] {
  const tokens: Token[] = [];
  let i = 0;
  const pushText = (text: string) => {
    if (text) tokens.push({ kind: 'text', text });
  };
  while (i < html.length) {
    const lt = html.indexOf('<', i);
    if (lt < 0) { pushText(html.slice(i)); break; }
    pushText(html.slice(i, lt));
    const rest = html.slice(lt);
    if (rest.startsWith('<!--') || rest.startsWith('<![CDATA[')
      || rest.startsWith('<!') || rest.startsWith('<?')) {
      const end = rest.startsWith('<!--')
        ? rest.indexOf('-->')
        : rest.startsWith('<![CDATA[')
          ? rest.indexOf(']]>')
          : rest.indexOf('>');
      tokens.push({ kind: 'junk' });
      i = end < 0 ? html.length : lt + end + (rest.startsWith('<!--') ? 3 : rest.startsWith('<![CDATA[') ? 3 : 1);
      continue;
    }
    const closeMatch = /^<\/\s*([a-zA-Z][a-zA-Z0-9-]*)\s*>/.exec(rest);
    if (closeMatch) {
      tokens.push({ kind: 'close', tag: closeMatch[1].toLowerCase() });
      i = lt + closeMatch[0].length;
      continue;
    }
    const nameMatch = TAG_NAME.exec(rest.slice(1));
    if (!nameMatch) {
      // '<' không mở thẻ hợp lệ (vd "a < b", "<3"): là chữ.
      pushText('<');
      i = lt + 1;
      continue;
    }
    const tag = nameMatch[0].toLowerCase();
    let j = lt + 1 + nameMatch[0].length;
    const attrs: Attr[] = [];
    let selfClosing = false;
    let closed = false;
    while (j < html.length) {
      while (j < html.length && /\s/.test(html[j])) j += 1;
      if (html.startsWith('/>', j)) { selfClosing = true; closed = true; j += 2; break; }
      if (html[j] === '>') { closed = true; j += 1; break; }
      const attrMatch = /^[^\s/>=]+/.exec(html.slice(j));
      if (!attrMatch) break;
      const name = attrMatch[0].toLowerCase();
      j += attrMatch[0].length;
      while (j < html.length && /\s/.test(html[j])) j += 1;
      let value = '';
      if (html[j] === '=') {
        j += 1;
        while (j < html.length && /\s/.test(html[j])) j += 1;
        const quote = html[j];
        if (quote === '"' || quote === "'") {
          const end = html.indexOf(quote, j + 1);
          value = end < 0 ? html.slice(j + 1) : html.slice(j + 1, end);
          j = end < 0 ? html.length : end + 1;
        } else {
          const bare = /^[^\s>]*/.exec(html.slice(j));
          value = bare ? bare[0] : '';
          j += value.length;
        }
      }
      attrs.push({ name, value });
    }
    if (!closed) {
      // Thẻ không đóng ngoặc tới cuối chuỗi: coi phần còn lại là chữ.
      pushText(html.slice(lt));
      break;
    }
    tokens.push({ kind: 'open', tag, attrs, selfClosing });
    i = j;
  }
  return tokens;
}

interface Frame {
  tag: RichTag | null; // null = gốc / thẻ bỏ vỏ (lenient)
  sourceTag?: string; // thẻ gốc khi bỏ vỏ / div->p, để đóng đúng khung
  href?: string;
  children: RichNode[];
}

/**
 * Parse body thành cây rich. strict=true (render): bất kỳ thẻ/attr
 * ngoài allowlist, href không an toàn, junk (comment/CDATA) đều trả
 * null để UI hiện text thuần nguyên văn. strict=false (editor gửi):
 * bỏ vỏ thẻ lạ giữ chữ, bỏ cả nội dung thẻ nguy hiểm, strip attr.
 * Trả null cả khi không có thẻ allowlist nào (plain text thường).
 */
export function parseRich(
  body: string, strict = true,
): RichNode[] | null {
  if (!body || !body.includes('<')) return null;
  const tokens = tokenize(body);
  const root: Frame = { tag: null, children: [] };
  const stack: Frame[] = [root];
  let sawRichTag = false;
  let nodeCount = 0;
  let dropDepth = 0; // đang trong thẻ bỏ-nội-dung (lenient)

  const top = () => stack[stack.length - 1];
  const pushNode = (node: RichNode): boolean => {
    nodeCount += 1;
    if (nodeCount > MAX_NODES) return false;
    top().children.push(node);
    return true;
  };
  const closeFrame = (): boolean => {
    const frame = stack.pop();
    if (!frame || frame === root) return true;
    if (frame.tag === null) {
      // Bỏ vỏ: nâng con lên cha.
      for (const child of frame.children) {
        if (!pushNode(child)) return false;
      }
      return true;
    }
    return pushNode({
      type: 'element', tag: frame.tag, href: frame.href,
      children: frame.children,
    });
  };

  for (const token of tokens) {
    if (dropDepth > 0) {
      if (token.kind === 'open' && !token.selfClosing
        && DROP_CONTENT_TAGS.has(token.tag)) dropDepth += 1;
      else if (token.kind === 'close'
        && DROP_CONTENT_TAGS.has(token.tag)) dropDepth -= 1;
      continue;
    }
    if (token.kind === 'junk') {
      if (strict) return null;
      continue;
    }
    if (token.kind === 'text') {
      const text = stripControlChars(decodeEntities(token.text));
      if (text && !pushNode({ type: 'text', text })) return null;
      continue;
    }
    if (token.kind === 'close') {
      const tag = NORMALIZED_TAGS[token.tag] ?? token.tag;
      if (strict && NORMALIZED_TAGS[token.tag]) return null;
      if (DROP_CONTENT_TAGS.has(tag)) {
        if (strict) return null;
        continue;
      }
      if (!ALLOWED_TAGS.has(tag) && !UNWRAP_TAGS.has(tag)) {
        if (strict) return null;
        // Thẻ lạ lenient đã mở khung bỏ-vỏ: đóng nếu khớp.
      }
      // Tìm khung đang mở gần nhất theo thẻ đích hoặc thẻ gốc
      // (span bỏ vỏ, div->p); thẻ đóng thừa: strict -> text thuần.
      let index = -1;
      for (let k = stack.length - 1; k >= 1; k -= 1) {
        if (stack[k].tag === tag || stack[k].sourceTag === tag) {
          index = k; break;
        }
      }
      if (index < 0) {
        if (strict) return null;
        continue;
      }
      while (stack.length > index) {
        if (!closeFrame()) return null;
      }
      continue;
    }
    // token open
    const { attrs, selfClosing } = token;
    if (strict && NORMALIZED_TAGS[token.tag]) return null;
    const tag: string = NORMALIZED_TAGS[token.tag] ?? token.tag;
    if (DROP_CONTENT_TAGS.has(tag)) {
      if (strict) return null;
      if (!selfClosing && !VOID_DROP_TAGS.has(tag)) dropDepth = 1;
      continue;
    }
    if (UNWRAP_TAGS.has(tag)) {
      if (strict) {
        // div là đoạn văn trình duyệt sinh; body đã lưu không có div
        // trong contract — có div nghĩa là không phải dạng đã sanitize.
        return null;
      }
      if (tag === 'div') {
        // div của contentEditable = một đoạn: chuyển thành <p> khi
        // có nội dung, nhưng lồng div trong li giữ nguyên bỏ vỏ.
        const inListItem = stack.some((f) => f.tag === 'li');
        if (!inListItem && stack.length - 1 < MAX_DEPTH) {
          sawRichTag = true;
          stack.push({ tag: 'p', sourceTag: 'div', children: [] });
          if (selfClosing && !closeFrame()) return null;
          continue;
        }
      }
      stack.push({ tag: null, sourceTag: tag, children: [] });
      if (selfClosing && !closeFrame()) return null;
      continue;
    }
    if (!ALLOWED_TAGS.has(tag)) {
      if (strict) return null;
      stack.push({ tag: null, sourceTag: tag, children: [] });
      if (selfClosing && !closeFrame()) return null;
      continue;
    }
    if (stack.length - 1 >= MAX_DEPTH) {
      if (strict) return null;
      stack.push({ tag: null, sourceTag: tag, children: [] });
      if (selfClosing && !closeFrame()) return null;
      continue;
    }
    // Attr allowlist theo thẻ.
    let href: string | undefined;
    for (const attr of attrs) {
      if (tag === 'a' && attr.name === 'href') {
        const safe = safeHref(attr.value);
        if (!safe) {
          if (strict) return null;
          href = undefined;
        } else href = safe;
      } else if (tag === 'a'
        && (attr.name === 'target' || attr.name === 'rel'
          || attr.name === 'title')) {
        // Hệ thống tự gắn target/rel khi render; title bỏ qua.
        continue;
      } else if (strict) {
        return null;
      }
      // lenient: attr lạ bị strip lặng (on*, style, id…).
    }
    if (tag === 'a' && !href) {
      // Backend bỏ href không an toàn nhưng giữ thẻ <a> trần + chữ:
      // bỏ vỏ giữ chữ ở cả hai chế độ (href xấu có mặt thì strict
      // đã return null ở trên, vì dạng lưu trữ không bao giờ có).
      stack.push({ tag: null, sourceTag: tag, children: [] });
      if (selfClosing && !closeFrame()) return null;
      continue;
    }
    sawRichTag = true;
    // Tự đóng ngầm: <p> mới đóng <p> đang mở, <li> đóng <li> anh em.
    if ((tag === 'p' || tag === 'li') && top().tag === tag) {
      if (!closeFrame()) return null;
    }
    if (VOID_TAGS.has(tag)) {
      if (!pushNode({ type: 'element', tag: tag as RichTag, children: [] })) {
        return null;
      }
      continue;
    }
    stack.push({
      tag: tag as RichTag, href, children: [],
    });
    if (selfClosing && !closeFrame()) return null;
  }
  // Đóng các khung còn mở (thẻ chưa đóng ở cuối: trình duyệt/editor
  // vẫn hiểu; strict vẫn chấp nhận vì cây đã qua allowlist).
  while (stack.length > 1) {
    if (!closeFrame()) return null;
  }
  if (!sawRichTag) return null;
  return root.children;
}

/** Text thuần trích từ cây rich (mention/empty/excerpt phía client). */
export function richPlainText(nodes: RichNode[]): string {
  let out = '';
  const walk = (list: RichNode[]) => {
    for (const node of list) {
      if (node.type === 'text') { out += node.text; continue; }
      if (node.tag === 'br') { out += '\n'; continue; }
      walk(node.children);
      if (node.tag === 'p' || node.tag === 'li') out += '\n';
    }
  };
  walk(nodes);
  return out.replace(/\n{3,}/g, '\n\n').trim();
}

/** HTML (bodyHtml/editor) -> text thuần; không phải rich thì text gốc. */
export function bodyPlainText(body: string): string {
  const rich = parseRich(body);
  return rich ? richPlainText(rich) : stripControlChars(body).trim();
}

function serializeNodes(nodes: RichNode[]): string {
  let out = '';
  for (const node of nodes) {
    if (node.type === 'text') { out += escapeHtml(node.text); continue; }
    if (node.tag === 'br') { out += '<br>'; continue; }
    const attrs = node.tag === 'a' && node.href
      ? ` href="${escapeHtml(node.href)}"` : '';
    out += `<${node.tag}${attrs}>${serializeNodes(node.children)}</${node.tag}>`;
  }
  return out;
}

/** Cây rich -> HTML subset chuẩn hoá (idempotent với parseRich). */
export function serializeRich(nodes: RichNode[]): string {
  return serializeNodes(nodes);
}

const FORMAT_TAGS = new Set<string>([
  'strong', 'em', 'u', 'ul', 'ol', 'li', 'a',
]);

function hasFormat(nodes: RichNode[]): boolean {
  return nodes.some((node) => node.type === 'element'
    && (FORMAT_TAGS.has(node.tag) || hasFormat(node.children)));
}

/**
 * Payload gửi bình luận theo contract backend (ADR-0005):
 * body là text thuần (mention/đếm ký tự/hiển thị dự phòng),
 * bodyHtml chỉ có khi nội dung thật sự có định dạng.
 */
export interface CommentBodyPayload {
  body: string;
  bodyHtml?: string;
}

/**
 * Nội dung editor (innerHTML contentEditable) -> payload gửi đi:
 * - rỗng (chỉ khoảng trắng/thẻ trống) -> { body: '' }
 * - không định dạng -> { body: plain text } như cũ, không bodyHtml
 * - có định dạng -> { body: text trích xuất, bodyHtml: HTML subset
 *   allowlist hẹp đã sanitize tại client } (backend sanitize lại).
 */
export function editorHtmlToPayload(html: string): CommentBodyPayload {
  const nodes = parseRich(html, false)
    ?? [{ type: 'text' as const, text: stripControlChars(decodeEntities(
      html.replace(/<[^>]*>/g, ''))) }];
  const text = richPlainText(nodes);
  if (!text) return { body: '' };
  if (!hasFormat(nodes)) return { body: text };
  // Chuẩn hoá: bọc nút cấp gốc không phải block vào <p> để dạng lưu
  // trữ nhất quán; bỏ <p> rỗng ở đầu/cuối.
  const blocks: RichNode[] = [];
  let inline: RichNode[] = [];
  const flush = () => {
    const hasContent = inline.some((n) => n.type === 'element'
      || n.text.trim() !== '');
    if (hasContent) {
      blocks.push({ type: 'element', tag: 'p', children: inline });
    }
    inline = [];
  };
  for (const node of nodes) {
    if (node.type === 'element'
      && (node.tag === 'p' || node.tag === 'ul' || node.tag === 'ol')) {
      flush();
      if (richPlainText([node]) !== '') blocks.push(node);
    } else {
      inline.push(node);
    }
  }
  flush();
  return { body: text, bodyHtml: serializeRich(blocks) };
}

/** Bình luận đã lưu -> HTML an toàn để nạp lại vào editor khi sửa.
 * Có bodyHtml hợp lệ: serialize cây đã parse; còn lại body là text
 * thuần nên escape thành đoạn văn (không sống lại thành HTML). */
export function bodyToEditorHtml(
  body: string, bodyHtml?: string | null,
): string {
  const rich = bodyHtml ? parseRich(bodyHtml) : null;
  if (rich) return serializeRich(rich);
  return stripControlChars(body)
    .split(/\n{2,}/)
    .map((para) => `<p>${escapeHtml(para).replace(/\n/g, '<br>')}</p>`)
    .join('');
}
