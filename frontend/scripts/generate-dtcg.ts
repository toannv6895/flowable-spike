// Sinh lại src/design-tokens/tokens.dtcg.json từ DS_TOKENS.
// Chạy trong frontend/: npx vite-node scripts/generate-dtcg.ts
// (vite-node đi kèm vitest đã có trong devDependencies; không thêm
// dependency, không sửa package.json cho lát dtcg.)
import { writeFileSync } from 'node:fs';
import {
  DTCG_CONTRAST_PAIRS, exportDtcgTokens, serializeDtcg, validateDtcg,
} from '../src/design-tokens/dtcg';

const doc = exportDtcgTokens();
const issues = validateDtcg(doc, DTCG_CONTRAST_PAIRS);
if (issues.length > 0) {
  for (const issue of issues) {
    console.error(`${issue.path} [${issue.code}] ${issue.message}`);
  }
  process.exit(1);
}
const out = new URL('../src/design-tokens/tokens.dtcg.json', import.meta.url);
writeFileSync(out, serializeDtcg(doc));
console.log('Đã sinh src/design-tokens/tokens.dtcg.json từ DS_TOKENS.');
