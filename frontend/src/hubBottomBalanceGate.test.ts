import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const css = readFileSync('src/styles.css', 'utf8');
const block = css.slice(
  css.indexOf('Hub listview bottom-balance residual'));

/** Regression bottom-balance: list Bí mật kéo hết chiều cao panel. */
describe('hub bottom-balance gate', () => {
  it('list con trực tiếp của hub-panel flex hết phần còn lại', () => {
    expect(block).toContain(
      '.hub-panel>.hub-list{flex:1 1 auto;min-height:160px;'
      + 'max-height:none}');
  });
});
