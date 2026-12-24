import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

// Wave1b hub-audit dev round3, ui-7 reopen: antd 6 preset tag rule
// is .ant-tag.ant-tag-<color>:not(.ant-tag-disabled).ant-tag-filled
// (4 classes, hash wrapped in :where) injected by cssinjs after
// styles.css, so the round2 2-class selector never applied and the
// Success tag stayed rgb(56,158,13) on rgb(246,255,237) = 3.37:1.
// Lock the outranking selector + AA contrast of the chosen text
// colour on the antd light preset background; computed-style proof
// on the real screen is the coordinator retest.
const styles = readFileSync(
  new URL('../../styles.css', import.meta.url), 'utf8');

function luminance(hex: string): number {
  const channels = [1, 3, 5].map((i) => {
    const value = parseInt(hex.slice(i, i + 2), 16) / 255;
    return value <= 0.03928
      ? value / 12.92
      : ((value + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * channels[0] + 0.7152 * channels[1]
    + 0.0722 * channels[2];
}

function contrast(foreground: string, background: string): number {
  const [light, dark] = [luminance(foreground), luminance(background)]
    .sort((a, b) => b - a);
  return (light + 0.05) / (dark + 0.05);
}

describe('hub/audit tag AA (ui-7 round3)', () => {
  const cases: Array<[string, string]> = [
    // [preset colour, antd light background]
    ['green', '#f6ffed'],
    ['gold', '#fffbe6'],
    ['blue', '#e6f2f5'], // DC-4: preset blue render teal trên tint
  ];

  it.each(cases)('%s tag selector outranks antd preset, text AA',
    (color, background) => {
      const selector = `.hub-panel .ant-tag.ant-tag-${color}`
        + '.ant-tag-filled:not(.ant-tag-disabled)';
      const rule = new RegExp(
        `${selector.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}`
        + '\\{color:(#[0-9a-f]{6}|var\\(--ds-[a-z-]+\\))[;}]');
      const match = styles.match(rule);
      expect(match, selector).not.toBeNull();
      // 5 classes > antd preset's 4, order-independent.
      expect(selector.match(/\./g)).toHaveLength(5);
      // UI9: màu tag qua token var(--ds-*), giải về hex token để đo AA.
      const tokenHex: Record<string, string> = {
        'var(--ds-success)': '#157347', 'var(--ds-primary)': '#0e7490',
        'var(--ds-warning)': '#92400e',
      };
      expect(contrast(tokenHex[match![1]] ?? match![1], background))
        .toBeGreaterThanOrEqual(4.5);
    });

  it('round2 losing selector is gone, red/default untouched', () => {
    expect(styles).not.toContain('.hub-panel .ant-tag-green,');
    expect(styles).not.toContain('.ant-tag-red');
  });
});
