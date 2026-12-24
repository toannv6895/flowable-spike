import { describe, expect, it } from 'vitest';
import type { FormComponent } from './schema';
import {
  imageConfig, mimeMatchesExtension, pdfViewerConfig, safePdfSrc,
} from './media';
import { checkAttachmentCandidate } from './attachment';

const comp = (patch: Partial<FormComponent>): FormComponent => ({
  id: 'c1', type: 'pdfViewer', label: 'PDF', ...patch,
});

describe('pdfViewerConfig / imageConfig defaults', () => {
  it('toolbar on, page 1, cover, previewable by default', () => {
    expect(pdfViewerConfig(comp({}))).toEqual({ toolbar: true, initialPage: 1 });
    expect(imageConfig(comp({ type: 'image' })))
      .toEqual({ fit: 'cover', previewable: true });
  });
  it('explicit config honoured, page clamped', () => {
    expect(pdfViewerConfig(comp({ pdfToolbar: false, pdfInitialPage: 3.9 })))
      .toEqual({ toolbar: false, initialPage: 3 });
    expect(pdfViewerConfig(comp({ pdfInitialPage: 0 })).initialPage).toBe(1);
    expect(imageConfig(comp({
      type: 'imageGallery', imageFit: 'contain', previewable: false,
    }))).toEqual({ fit: 'contain', previewable: false });
  });
});

describe('safePdfSrc', () => {
  it('allows http(s), blob, relative, data:application/pdf', () => {
    expect(safePdfSrc('https://example.com/a.pdf')).toBeTruthy();
    expect(safePdfSrc('blob:http://127.0.0.1/abc')).toBeTruthy();
    expect(safePdfSrc('/files/a.pdf')).toBe('/files/a.pdf');
    expect(safePdfSrc('data:application/pdf;base64,JVBERi0=')).toBeTruthy();
  });
  it('rejects script/html/protocol-relative sources', () => {
    expect(safePdfSrc('javascript:alert(1)')).toBeNull();
    expect(safePdfSrc('data:text/html,<script>1</script>')).toBeNull();
    expect(safePdfSrc('//evil.example/a.pdf')).toBeNull();
    expect(safePdfSrc(' https://example.com/a.pdf')).toBeNull();
    expect(safePdfSrc(undefined)).toBeNull();
  });
});

describe('upload candidate MIME + empty (client, server stays authority)', () => {
  const file = comp({
    type: 'file', variable: 'docs', validExtensions: ['pdf', 'png'],
  });
  it('declared MIME must agree with extension', () => {
    expect(mimeMatchesExtension('pdf', 'text/html')).toBe(false);
    expect(mimeMatchesExtension('pdf', '')).toBe(true);
    expect(checkAttachmentCandidate(file,
      { name: 'a.pdf', size: 10, type: 'text/html' }, 'en')).toBeTruthy();
    expect(checkAttachmentCandidate(file,
      { name: 'a.pdf', size: 10, type: 'application/pdf' }, 'en')).toBeNull();
  });
  it('empty file rejected before upload', () => {
    expect(checkAttachmentCandidate(file,
      { name: 'a.pdf', size: 0, type: 'application/pdf' }, 'en')).toBeTruthy();
  });
});
