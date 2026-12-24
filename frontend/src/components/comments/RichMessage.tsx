// Render bình luận theo contract ADR-0005: chỉ bodyHtml (allowlist
// hẹp p/br/strong/em/u/ul/ol/li/a, href http/https) mới parse thành
// rich; body luôn là text thuần nên bình luận cũ chứa "<b>…<script>"
// hiện nguyên văn. bodyHtml không qua được parser strict thì dự
// phòng hiện body text, không hiện HTML thô. Không
// dangerouslySetInnerHTML; mention chip sinh từ @userId trong text
// khớp danh bạ (quan hệ mention riêng phía backend), không tin chip
// HTML/span data-mention tự chế.
import type { ReactNode } from 'react';
import { parseRich, type RichNode } from './richText';
import type { MentionUser } from './logic';

const MENTION_SPLIT = /(@[\p{L}\p{N}._-]+)/gu;

function renderText(
  text: string, users: MentionUser[], keyPrefix: string,
): ReactNode[] {
  return text.split(MENTION_SPLIT).map((part, index) => {
    const id = part.startsWith('@')
      ? part.slice(1).replace(/[._-]+$/, '') : null;
    const user = id ? users.find((u) => u.id === id) : undefined;
    if (!user) return <span key={`${keyPrefix}-${index}`}>{part}</span>;
    const trailing = part.slice(1 + id!.length);
    return (
      <span key={`${keyPrefix}-${index}`}>
        <span className="comments-mention-chip" title={`@${user.id}`}>
          @{user.label}
        </span>
        {trailing}
      </span>
    );
  });
}

function renderNodes(
  nodes: RichNode[], users: MentionUser[], keyPrefix: string,
  insideLink = false,
): ReactNode[] {
  return nodes.map((node, index) => {
    const key = `${keyPrefix}-${index}`;
    if (node.type === 'text') {
      return insideLink
        ? <span key={key}>{node.text}</span>
        : <span key={key}>{renderText(node.text, users, key)}</span>;
    }
    const children = renderNodes(
      node.children, users, key, insideLink || node.tag === 'a');
    switch (node.tag) {
      case 'br': return <br key={key} />;
      case 'p': return <p key={key} className="comments-rich-p">{children}</p>;
      case 'strong': return <strong key={key}>{children}</strong>;
      case 'em': return <em key={key}>{children}</em>;
      case 'u': return <u key={key}>{children}</u>;
      case 'ul': return <ul key={key} className="comments-rich-list">{children}</ul>;
      case 'ol': return <ol key={key} className="comments-rich-list">{children}</ol>;
      case 'li': return <li key={key}>{children}</li>;
      case 'a':
        // href đã qua safeHref ở parser; hệ thống tự gắn target/rel.
        return (
          <a key={key} href={node.href} target="_blank"
            rel="noopener noreferrer" className="comments-rich-link">
            {children}
          </a>
        );
      default: return <span key={key}>{children}</span>;
    }
  });
}

export function RichMessage({
  body, bodyHtml, users,
}: {
  body: string;
  bodyHtml?: string | null;
  users: MentionUser[];
}) {
  const rich = bodyHtml ? parseRich(bodyHtml) : null;
  if (!rich) return <>{renderText(body, users, 'plain')}</>;
  return <>{renderNodes(rich, users, 'rich')}</>;
}
