// Render body bình luận: rich subset -> React node từ cây allowlist
// (richText.parseRich), plain cũ / body không sạch -> text nguyên
// văn. Không dangerouslySetInnerHTML ở bất kỳ nhánh nào; mention
// chip chỉ khi @userId khớp danh bạ đã biết (hoặc span hệ thống
// data-mention khớp danh bạ), không tin chip HTML tự chế.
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
  insideLinkOrCode = false,
): ReactNode[] {
  return nodes.map((node, index) => {
    const key = `${keyPrefix}-${index}`;
    if (node.type === 'text') {
      return insideLinkOrCode
        ? <span key={key}>{node.text}</span>
        : <span key={key}>{renderText(node.text, users, key)}</span>;
    }
    const children = renderNodes(
      node.children, users, key,
      insideLinkOrCode || node.tag === 'a' || node.tag === 'code');
    switch (node.tag) {
      case 'br': return <br key={key} />;
      case 'p': return <p key={key} className="comments-rich-p">{children}</p>;
      case 'b': case 'strong': return <strong key={key}>{children}</strong>;
      case 'i': case 'em': return <em key={key}>{children}</em>;
      case 'u': return <u key={key}>{children}</u>;
      case 's': return <s key={key}>{children}</s>;
      case 'ul': return <ul key={key} className="comments-rich-list">{children}</ul>;
      case 'ol': return <ol key={key} className="comments-rich-list">{children}</ol>;
      case 'li': return <li key={key}>{children}</li>;
      case 'blockquote':
        return <blockquote key={key} className="comments-rich-quote">{children}</blockquote>;
      case 'code': return <code key={key} className="comments-rich-code">{children}</code>;
      case 'a':
        // href đã qua safeHref ở parser; hệ thống tự gắn target/rel.
        return (
          <a key={key} href={node.href} target="_blank"
            rel="noopener noreferrer" className="comments-rich-link">
            {children}
          </a>
        );
      case 'span': {
        const user = node.mentionUserId
          ? users.find((u) => u.id === node.mentionUserId)
          : undefined;
        return user
          ? (
            <span key={key} className="comments-mention-chip"
              title={`@${user.id}`}>@{user.label}</span>
          )
          : <span key={key}>{children}</span>;
      }
      default: return <span key={key}>{children}</span>;
    }
  });
}

export function RichMessage({
  body, users,
}: {
  body: string;
  users: MentionUser[];
}) {
  const rich = parseRich(body);
  if (!rich) return <>{renderText(body, users, 'plain')}</>;
  return <>{renderNodes(rich, users, 'rich')}</>;
}
