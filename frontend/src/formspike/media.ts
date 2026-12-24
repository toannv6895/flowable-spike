import type { FormComponent } from './schema';

// P0 element media (upload/PDF/image): pure schema helpers, no React.
// Canonical schema stays ours; renderers (antd Image, react-pdf adapter)
// are replaceable behind these configs.

export type ImageFit = 'cover' | 'contain';

export interface PdfViewerConfig {
  toolbar: boolean;
  initialPage: number;
}

export interface ImageConfig {
  fit: ImageFit;
  previewable: boolean;
}

export function pdfViewerConfig(c: FormComponent): PdfViewerConfig {
  const page = typeof c.pdfInitialPage === 'number'
    && Number.isFinite(c.pdfInitialPage)
    ? Math.max(1, Math.floor(c.pdfInitialPage)) : 1;
  return { toolbar: c.pdfToolbar !== false, initialPage: page };
}

export function imageConfig(c: FormComponent): ImageConfig {
  return {
    fit: c.imageFit === 'contain' ? 'contain' : 'cover',
    previewable: c.previewable !== false,
  };
}

/**
 * PDF source safety (defense in depth; backend validator already checks
 * the deployed definition): http(s), blob: (authenticated fetch result),
 * relative path, or data:application/pdf only. javascript:/data:text
 * and protocol-relative URLs never reach the viewer or the open link.
 */
export function safePdfSrc(src: string | undefined): string | null {
  if (!src) return null;
  const target = src.trim();
  if (!target || target !== src || /[\s\\]/.test(target)) return null;
  if (/^(https?:\/\/|blob:)/i.test(target)) return target;
  if (/^data:application\/pdf[;,]/i.test(target)) return target;
  if (/^[a-z][a-z0-9+.-]*:/i.test(target)) return null;
  if (target.startsWith('//')) return null;
  return target;
}

/** Declared-MIME vs extension agreement for the upload candidate check.
 *  Empty declared type is tolerated (some OS/browser combos); the server
 *  magic-byte check remains the authority. */
const MIME_BY_EXTENSION: Record<string, string[]> = {
  pdf: ['application/pdf'],
  png: ['image/png'],
  jpg: ['image/jpeg'],
  jpeg: ['image/jpeg'],
  gif: ['image/gif'],
  webp: ['image/webp'],
  txt: ['text/plain'],
  csv: ['text/csv', 'application/vnd.ms-excel'],
  doc: ['application/msword'],
  docx: ['application/vnd.openxmlformats-officedocument.wordprocessingml.document'],
  xls: ['application/vnd.ms-excel'],
  xlsx: ['application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'],
};

export function mimeMatchesExtension(
  extension: string | null, declaredType: string | undefined,
): boolean {
  if (!extension || !declaredType) return true;
  const allowed = MIME_BY_EXTENSION[extension];
  if (!allowed) return true;
  return allowed.includes(declaredType.trim().toLowerCase());
}
