import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { FORM_ACTION_KINDS } from './schema';
import {
  PREVIEW_ALLOWED_ACTION_KINDS,
  PREVIEW_BLOCKED_ACTION_KINDS,
  previewActionBlocked,
  previewNavigationBlocked,
  previewSubmitBlocked,
  previewUserEventBlocked,
} from './previewDryRun';

// P0-3 Wave A: preview của designer là dry-run. Outcome/navigation/action
// API ghi bị chặn; script/assign/reload cục bộ + đọc datasource vẫn chạy;
// runtime thật (dryRun tắt) không đổi hành vi.
describe('preview dry-run action classification (pairwise dryRun x kind)', () => {
  it('blocks write/navigation action kinds only in dry-run', () => {
    for (const kind of ['service', 'event', 'createInstance', 'navigation'] as const) {
      expect(previewActionBlocked(true, { kind }), kind).toBe(true);
      expect(previewActionBlocked(false, { kind }), kind).toBe(false);
      expect(previewActionBlocked(undefined, { kind }), kind).toBe(false);
    }
  });

  it('allows local action kinds in dry-run (script/assign/reload)', () => {
    for (const kind of ['script', 'assign', 'reload'] as const) {
      expect(previewActionBlocked(true, { kind }), kind).toBe(false);
      expect(previewActionBlocked(false, { kind }), kind).toBe(false);
    }
  });

  it('partitions every form action kind exactly once', () => {
    const all = [...PREVIEW_BLOCKED_ACTION_KINDS, ...PREVIEW_ALLOWED_ACTION_KINDS];
    expect(new Set(all).size).toBe(all.length);
    expect([...all].sort()).toEqual([...FORM_ACTION_KINDS].sort());
  });
});

describe('preview dry-run submit/navigation/user-event decisions', () => {
  it('blocks outcome submit, navigation and user-event only in dry-run', () => {
    for (const decide of [
      previewSubmitBlocked, previewNavigationBlocked, previewUserEventBlocked,
    ]) {
      expect(decide(true)).toBe(true);
      expect(decide(false)).toBe(false);
      expect(decide(undefined)).toBe(false);
    }
  });
});

describe('preview dry-run wiring (seeded regression)', () => {
  const view = readFileSync(
    new URL('../components/AntdFormView.tsx', import.meta.url), 'utf8');
  const builder = readFileSync(
    new URL('../components/FormBuilder.tsx', import.meta.url), 'utf8');
  const messages = readFileSync(
    new URL('../i18n/messages.ts', import.meta.url), 'utf8');

  it('designer preview passes dryRun into the runtime view', () => {
    expect(builder).toMatch(/builder-preview[\s\S]{0,800}dryRun/);
  });

  it('view renders a sample-data banner and blocked notice in dry-run', () => {
    expect(view).toContain('data-preview-dry-run');
    expect(view).toContain('data-preview-blocked');
    expect(view).toContain("tr('form.previewDryRunBanner')");
    expect(view).toContain("tr('form.previewDryRunBlocked')");
  });

  it('submit guard runs before the outcome POST fetch', () => {
    const guard = view.indexOf('previewSubmitBlocked(props.dryRun)');
    const post = view.indexOf('const response = await fetchWithTimeout(url');
    expect(guard).toBeGreaterThan(-1);
    expect(post).toBeGreaterThan(guard);
  });

  it('action executor and navigation consult the dry-run guard', () => {
    expect(view).toContain('previewActionBlocked(props.dryRun, action)');
    expect(view).toContain('previewNavigationBlocked(props.dryRun)');
    expect(view).toContain('previewUserEventBlocked(ctx.dryRun)');
  });

  it('banner/blocked strings exist in both locales', () => {
    for (const key of ['form.previewDryRunBanner', 'form.previewDryRunBlocked']) {
      expect(messages.split(`'${key}'`).length - 1, key).toBe(2);
    }
  });
});
