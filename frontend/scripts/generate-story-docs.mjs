#!/usr/bin/env node
/**
 * Sinh catalog story (docs hook nhẹ) từ storybook-static/index.json:
 * một nguồn cho designer/agent đọc đúng story/state đang có, thay
 * docs chép tay. `--check` so với file đã commit, lệch = exit 1.
 * Catalog element đầy đủ (props/enum/default) thuộc lát registry;
 * file này chỉ liệt kê executable specification hiện có.
 */
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('..', import.meta.url));
const indexPath = join(root, 'storybook-static/index.json');
const outPath = join(root, 'docs/story-catalog.generated.md');

if (!existsSync(indexPath)) {
  console.error('Thiếu storybook-static/index.json — chạy npm run build-storybook trước.');
  process.exit(2);
}

const index = JSON.parse(readFileSync(indexPath, 'utf8'));
const stories = Object.values(index.entries ?? {})
  .filter((e) => e.type === 'story')
  .sort((a, b) => a.id.localeCompare(b.id));

const lines = [
  '# Catalog story (file sinh, không sửa tay)',
  '',
  'Sinh bằng `npm run stories:docs` từ Storybook index. '
    + 'Axe gate: `npm run axe:gate`.',
  '',
  `Tổng: ${stories.length} story.`,
  '',
  '| Story | Nhóm | Tên | Tag |',
  '|---|---|---|---|',
  ...stories.map((s) => `| \`${s.id}\` | ${s.title} | ${s.name} | `
    + `${(s.tags ?? []).filter((t) => !t.startsWith('storybook')).join(', ')} |`),
  '',
];
const content = lines.join('\n');

if (process.argv.includes('--check')) {
  const current = existsSync(outPath) ? readFileSync(outPath, 'utf8') : '';
  if (current !== content) {
    console.error('docs/story-catalog.generated.md lệch — chạy npm run stories:docs.');
    process.exit(1);
  }
  console.log('Story catalog khớp.');
} else {
  writeFileSync(outPath, content);
  console.log(`Đã sinh ${outPath} (${stories.length} story).`);
}
