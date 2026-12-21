// @ts-expect-error @types/node chưa cài; vitest chạy bằng Node thật.
import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { lifecycleStageColumns } from './lifecycle';

// Wave1b dev round 1 (new vote): ui-2 canvas search empty feedback,
// ui-3 single-stage column cap, ui-6 run drawer waiting events + JSON
// advanced-only. Source-level checks pin the wiring the browser
// screenshots verify visually.
const editor = readFileSync(
  'src/components/cmmn/CmmnEditor.tsx', 'utf8');
const styles = readFileSync('src/styles.css', 'utf8');

describe('cmmn wave1b dev vote', () => {
  it('ui-3: one stage fills board, steps grid inside it', () => {
    expect(lifecycleStageColumns(1)).toBe('minmax(320px, 1fr) 120px');
    expect(styles).toContain(
      '.lifecycle-col .lifecycle-step{max-width:none;width:100%}');
    expect(styles).toContain('.lifecycle-col .lifecycle-group{display:grid');
  });

  it('ui-2: canvas search with no result says so, Enter opens first', () => {
    expect(editor).toContain('bpmn-search-empty');
    expect(editor).toContain("tr('work.noResultsFor', [search.trim()])");
    expect(editor).toContain("e.key === 'Enter' && searchResults[0]");
  });

  it('ui-6: waiting events are not listed as will-run', () => {
    expect(editor).toContain('WAITING_EVENT_TYPES');
    expect(editor).toContain("tr('cmmn.waitingEvents')");
    expect(editor).toContain(
      '!WAITING_EVENT_TYPES.has(n.type)');
  });

  it('ui-6: raw JSON variables are folded by default', () => {
    expect(editor).toContain(
      '<details className="start-variables-advanced">');
    expect(editor).not.toContain(
      'open={(graph.variables ?? []).length === 0}');
  });

  it('ui-4/ui-5: toolbar segmented 32px, palette scrollbar visible', () => {
    expect(styles).toContain(
      '.modeling-toolbar .builder-mode-toggle button{height:32px');
    expect(styles).toContain('.bpmn-palette::-webkit-scrollbar{width:10px');
  });
});
