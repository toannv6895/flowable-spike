import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

// Seeded regression Robert Form/Page 31/12/2026 (L02/L03/L05/L06):
// khóa hành vi fail-closed ở mức source như formBuilderUi.test;
// hành vi thật đo bằng Playwright/API trên stack riêng của làn.
const builder = readFileSync(new URL('./FormBuilder.tsx', import.meta.url),
  'utf8');
const panel = readFileSync(new URL('./FormSpikePanel.tsx', import.meta.url),
  'utf8');

describe('robert form/page fixes', () => {
  it('L03/C2 deploy review nêu key + bản đang chạy + số thay đổi', () => {
    // Wave C thay confirm một dòng bằng review-changes: vẫn xác nhận
    // trước khi chạy, thêm số thay đổi + confirm đích riêng.
    expect(builder).toContain("tr('formBuilder.deployReview'");
    expect(builder).toContain('reviewDeployChanges(');
    expect(builder).toContain("tr('formBuilder.deployDestinationConfirm'");
    expect(builder).toContain('window.confirm');
  });

  it('L05 canvas item focus/chọn/resize được bằng phím', () => {
    // P1-C: roving tabIndex (item chọn/đầu tiên 0, còn lại -1) thay
    // tabIndex={0} mọi item; mũi tên di chuyển focus+selection.
    expect(builder).toContain('data-canvas-item={component.id}');
    expect(builder).toContain('tabIndex={isSelected || (selectedId === null');
    expect(builder).toContain('role="button"');
    expect(builder).toContain("event.key === 'Enter'");
    expect(builder).toContain("event.key === '['");
  });

  it('L02 tải lỗi khác 404 thì fail-closed, không nuốt lỗi Page', () => {
    expect(panel).toContain('setLoadFailed(true)');
    expect(panel).toContain('error.status === 404');
    expect(panel).not.toContain('.catch(() => undefined)');
    expect(panel).toContain("tr('formBuilder.loadFailedBlocked')");
  });

  it('L06 error boundary quanh builder/run, nháp autosave còn', () => {
    expect(panel).toContain('class BuilderErrorBoundary');
    expect(panel).toContain('<BuilderErrorBoundary>');
    expect(panel).toContain("tr('formBuilder.builderCrashed')");
  });
});
