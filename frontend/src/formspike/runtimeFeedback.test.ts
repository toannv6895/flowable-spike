import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import {
  apiErrorShowsInline, formatStaleStamp, readSurfaceStale,
  staleBlocksSubmit, submitShowsInlineProblems,
} from './runtimeFeedback';

// P0-6 Wave C2: submit/options lỗi không im lặng; stale read-surface
// giữ-có-dấu, write-surface chặn submit. Pairwise host x kết quả.
describe('C6 default submit/api error channel (pairwise)', () => {
  it('shows inline problems only when submit failed and host has no onSubmit', () => {
    expect(submitShowsInlineProblems(false, false)).toBe(true);
    expect(submitShowsInlineProblems(false, true)).toBe(false);
    expect(submitShowsInlineProblems(true, false)).toBe(false);
    expect(submitShowsInlineProblems(true, true)).toBe(false);
  });
  it('shows inline api error only when host has no onApiError', () => {
    expect(apiErrorShowsInline(false)).toBe(true);
    expect(apiErrorShowsInline(true)).toBe(false);
  });
});

describe('C7 stale policy differs read vs write surface', () => {
  it('read surface is stale only with prior rows and error or reload', () => {
    const at = new Date(2026, 11, 31, 9, 5).getTime();
    expect(readSurfaceStale({ rowCount: 3, error: 'x', loading: false, loadedAt: at })).toBe(true);
    expect(readSurfaceStale({ rowCount: 3, error: '', loading: true, loadedAt: at })).toBe(true);
    expect(readSurfaceStale({ rowCount: 3, error: '', loading: false, loadedAt: at })).toBe(false);
    expect(readSurfaceStale({ rowCount: 0, error: 'x', loading: false, loadedAt: at })).toBe(false);
    expect(readSurfaceStale({ rowCount: 3, error: 'x', loading: false, loadedAt: null })).toBe(false);
  });
  it('formats stale stamp HH:mm zero-padded', () => {
    expect(formatStaleStamp(new Date(2026, 11, 31, 9, 5).getTime())).toBe('09:05');
    expect(formatStaleStamp(new Date(2026, 11, 31, 23, 59).getTime())).toBe('23:59');
  });
  it('write surface blocks submit while any options field is stale, except dry-run', () => {
    expect(staleBlocksSubmit(1, false)).toBe(true);
    expect(staleBlocksSubmit(2, undefined)).toBe(true);
    expect(staleBlocksSubmit(0, false)).toBe(false);
    expect(staleBlocksSubmit(1, true)).toBe(false);
  });
});

describe('P0-6 wiring (seeded regression)', () => {
  const view = readFileSync(
    new URL('../components/AntdFormView.tsx', import.meta.url), 'utf8');
  const display = readFileSync(
    new URL('../components/AntdDisplay.tsx', import.meta.url), 'utf8');
  const workspace = readFileSync(
    new URL('../components/workspaceapp/WorkspaceAppWork.tsx', import.meta.url), 'utf8');
  const messages = readFileSync(
    new URL('../i18n/messages.ts', import.meta.url), 'utf8');

  it('AntdFormView renders default inline submit/api error channel', () => {
    expect(view).toContain('data-runtime-submit-error');
    expect(view).toContain('data-runtime-api-error');
    expect(view).toContain('submitShowsInlineProblems');
    expect(view).toContain('apiErrorShowsInline');
  });
  it('options datasource error is distinct from empty and retryable', () => {
    expect(view).toContain('data-options-error');
    expect(view).toContain('optionsError');
    expect(view).toContain('retryOptions');
    expect(view).not.toMatch(/catch \{\s*if \(seq\.current === mine\) setOptions\(selectedRef\.current\);\s*\}/);
  });
  it('stale options block submit before POST', () => {
    expect(view).toContain('staleBlocksSubmit');
    expect(view).toContain('reportOptionsState');
  });
  it('read surface keeps old rows with HH:mm stale stamp and retry', () => {
    expect(display).toContain('data-stale-stamp');
    expect(display).toContain('loadedAt');
    expect(display).toContain('readSurfaceStale');
  });
  it('old page is inert while the next page loads', () => {
    expect(workspace).toMatch(/disabled=\{loadingPage\}/);
    expect(workspace).toContain('aria-busy={loadingPage}');
  });
  it('VI/EN strings exist for options/stale/submit feedback', () => {
    for (const key of [
      'form.optionsLoadFailed', 'form.staleSubmitBlocked',
      'form.staleDataAt', 'form.submitFailed',
    ]) {
      expect(messages.split(key).length - 1, key).toBeGreaterThanOrEqual(2);
    }
  });
});
