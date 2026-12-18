import { describe, expect, it } from 'vitest';
import { FormComponent } from './schema';
import {
  acceptAttribute, attachmentConfig, attachmentPayload, attachmentRefs,
  attachmentValue, canDeleteAttachment, checkAttachmentCandidate,
  effectiveMinFiles, parseExtensionsInput, resolveGalleryQuery,
  runtimeScopeFrom, validateAttachmentValue,
} from './attachment';
import { collectPayload } from './antdAdapter';
import { validateComponents, validateValue } from './validation';
import { normalizeFileValue } from './normalize';
import { galleryUrl, fileDeleteUrl } from './constants';

const file = (patch: Partial<FormComponent> = {}): FormComponent => ({
  id: 'docs', type: 'file', label: { vi: 'Hồ sơ', en: 'Documents' },
  variable: 'docs', ...patch,
});
const ref = (patch: Record<string, unknown> = {}) => ({
  fileId: 'f1', name: 'a.pdf', size: 100,
  contentType: 'application/pdf', ...patch,
});

describe('attachmentConfig defaults (legacy compatible)', () => {
  it('single legacy field: max 1, thumbnail, autoupload, newOnly', () => {
    const config = attachmentConfig(file({ maxSize: 5000 }));
    expect(config).toMatchObject({
      multiple: false, minFiles: 0, maxFiles: 1,
      previewType: 'thumbnail', autoupload: true,
      allowDelete: 'newOnly', hasContentModel: false,
      requireContentModel: false, validExtensions: [],
    });
  });

  it('multiple without maxFiles is unlimited; bool allowDelete maps', () => {
    expect(attachmentConfig(file({ multiple: true })).maxFiles).toBeNull();
    expect(attachmentConfig(file({ allowDelete: true })).allowDelete)
      .toBe('all');
    expect(attachmentConfig(file({ allowDelete: false })).allowDelete)
      .toBe('none');
  });

  it('extensions derive from legacy accept; validExtensions wins', () => {
    expect(attachmentConfig(file({ accept: '.pdf,image/png' }))
      .validExtensions).toEqual(['pdf', 'png']);
    expect(attachmentConfig(file({
      accept: '.pdf', validExtensions: ['.DOCX', 'pdf'],
    })).validExtensions).toEqual(['docx', 'pdf']);
    expect(acceptAttribute(file({ validExtensions: ['pdf'] }))).toBe('.pdf');
  });

  it('require/allowed imply hasContentModel; required raises min', () => {
    expect(attachmentConfig(file({ requireContentModel: true }))
      .hasContentModel).toBe(true);
    expect(attachmentConfig(file({ allowedContentModels: ['contract'] }))
      .hasContentModel).toBe(true);
    expect(effectiveMinFiles(attachmentConfig(file()), true)).toBe(1);
    expect(effectiveMinFiles(
      attachmentConfig(file({ minFiles: 3 })), true)).toBe(3);
  });
});

describe('value <-> refs', () => {
  it('string/object/array values normalize to refs', () => {
    expect(attachmentRefs('f9')[0].fileId).toBe('f9');
    expect(attachmentRefs(ref())[0]).toMatchObject({ fileId: 'f1' });
    expect(attachmentRefs([ref(), { id: 'f2', name: 'b.png' }]))
      .toHaveLength(2);
    expect(attachmentRefs(undefined)).toEqual([]);
    expect(attachmentRefs([])).toEqual([]);
  });

  it('multiple value is array, single keeps object shape', () => {
    const refs = attachmentRefs([ref()]);
    expect(Array.isArray(attachmentValue(refs, true))).toBe(true);
    expect(attachmentValue(refs, false)).toMatchObject({ fileId: 'f1' });
    expect(attachmentValue([], false)).toBeUndefined();
  });

  it('payload strips pending/submitted, keeps contract fields', () => {
    const payload = attachmentPayload(file({ multiple: true }), [
      ref({ submitted: false, definitionKey: 'contract' }),
      { pending: true, localId: 'l1', name: 'b.pdf', size: 5 },
    ]) as Record<string, unknown>[];
    expect(payload).toHaveLength(1);
    expect(payload[0]).toMatchObject({
      fileId: 'f1', id: 'f1', value: 'f1',
      url: '/api/forms/files/f1', definitionKey: 'contract',
    });
    expect(payload[0]).not.toHaveProperty('submitted');
    expect(attachmentPayload(file(), ref()))
      .toMatchObject({ fileId: 'f1' });
  });

  it('collectPayload sanitizes file variables incl. subform rows', () => {
    const schema = {
      key: 'k', name: 'K', outcomes: [],
      components: [
        file({ multiple: true }),
        {
          id: 'sub', type: 'subform' as const, label: 'Rows',
          variable: 'rows', repeat: true,
          components: [file({ id: 'inner', variable: 'doc' })],
        },
      ],
    };
    const payload = collectPayload(schema, {
      docs: [ref(), { pending: true, localId: 'x', name: 'p.pdf' }],
      rows: [{ doc: ref({ fileId: 'f7' }) }],
    });
    expect(payload.docs).toHaveLength(1);
    expect((payload.rows as Record<string, unknown>[])[0].doc)
      .toMatchObject({ fileId: 'f7' });
  });

  it('normalizeFileValue wraps multiple, unwraps single', () => {
    expect(normalizeFileValue(ref(), true)).toHaveLength(1);
    expect(normalizeFileValue([ref(), ref({ fileId: 'f2' })], false))
      .toMatchObject({ fileId: 'f1' });
    expect(normalizeFileValue(undefined, true)).toEqual([]);
  });
});

describe('client validation', () => {
  it('min/max count with required', () => {
    const c = file({ multiple: true, minFiles: 2, maxFiles: 3 });
    expect(validateAttachmentValue(c, [ref()], 'vi')[0])
      .toContain('ít nhất 2');
    expect(validateAttachmentValue(c, [ref(), ref(), ref(), ref()], 'en')[0])
      .toContain('at most 3');
    expect(validateAttachmentValue(file({ required: true }), [], 'vi')[0])
      .toContain('ít nhất 1');
    expect(validateAttachmentValue(c, [ref(), ref()], 'vi')).toEqual([]);
  });

  it('extension + size per file, candidate check', () => {
    const c = file({ validExtensions: ['pdf'], maxSize: 1000 });
    expect(checkAttachmentCandidate(c, { name: 'a.exe', size: 1 }, 'vi'))
      .toContain('.pdf');
    expect(checkAttachmentCandidate(c, { name: 'a.pdf', size: 2000 }, 'en'))
      .toContain('exceeds');
    expect(checkAttachmentCandidate(c, { name: 'a.PDF', size: 10 }, 'vi'))
      .toBeNull();
    expect(validateAttachmentValue(
      c, ref({ name: 'a.exe' }), 'vi')[0]).toContain('không đúng loại');
  });

  it('content model required / allowed', () => {
    const required = file({
      requireContentModel: true, allowedContentModels: ['contract'],
    });
    expect(validateAttachmentValue(required, ref(), 'vi')[0])
      .toContain('chưa chọn loại');
    expect(validateAttachmentValue(
      required, ref({ definitionKey: 'policy' }), 'vi')[0])
      .toContain('không được phép');
    expect(validateAttachmentValue(
      required, ref({ definitionKey: 'contract' }), 'vi')).toEqual([]);
  });

  it('pending files count toward min', () => {
    const c = file({ multiple: true, minFiles: 1, autoupload: false });
    expect(validateAttachmentValue(c, [
      { pending: true, localId: 'l1', name: 'a.pdf', size: 3 },
    ], 'vi')).toEqual([]);
  });

  it('validateValue/validateComponents include file rules', () => {
    const c = file({ multiple: true, minFiles: 2 });
    expect(validateValue(c, [ref()], {}, 'vi')).toHaveLength(1);
    const errors = validateComponents([c], { docs: [] }, 'vi');
    expect(errors).toHaveLength(1);
    expect(errors[0].variable).toBe('docs');
  });
});

describe('delete policy', () => {
  it('newOnly only fresh, all any, none never, pending always', () => {
    const fresh = attachmentRefs(ref({ submitted: false }))[0];
    const submitted = attachmentRefs(ref({ submitted: true }))[0];
    const unknown = attachmentRefs(ref())[0];
    const pending = attachmentRefs(
      { pending: true, localId: 'l', name: 'a.pdf' })[0];
    expect(canDeleteAttachment(attachmentConfig(file()), fresh)).toBe(true);
    expect(canDeleteAttachment(attachmentConfig(file()), submitted))
      .toBe(false);
    expect(canDeleteAttachment(attachmentConfig(file()), unknown))
      .toBe(false);
    expect(canDeleteAttachment(
      attachmentConfig(file({ allowDelete: 'all' })), submitted)).toBe(true);
    expect(canDeleteAttachment(
      attachmentConfig(file({ allowDelete: 'none' })), fresh)).toBe(false);
    expect(canDeleteAttachment(
      attachmentConfig(file({ allowDelete: 'none' })), pending)).toBe(true);
  });
});

describe('gallery query + runtime scope', () => {
  it('runtimeScopeFrom submit URLs and variables', () => {
    expect(runtimeScopeFrom('/api/forms/tasks/t1/submit', {}, 'olivia'))
      .toMatchObject({ taskId: 't1', userId: 'olivia' });
    expect(runtimeScopeFrom('/api/forms/case-instances/c1/submit'))
      .toMatchObject({ caseInstanceId: 'c1' });
    expect(runtimeScopeFrom('/api/forms/x/submit',
      { caseInstanceId: 'c9' })).toMatchObject({ caseInstanceId: 'c9' });
  });

  it('resolveGalleryQuery substitutes runtime/variable scope', () => {
    const runtime = { taskId: 't1', caseInstanceId: 'c1', userId: 'olivia' };
    expect(resolveGalleryQuery({ scopeType: 'cmmn' }, runtime))
      .toEqual({ scopeType: 'cmmn', scopeId: 'c1' });
    expect(resolveGalleryQuery(
      { scopeType: 'cmmn', scopeId: '{{caseInstanceId}}' }, runtime,
      { caseInstanceId: 'c2' })).toEqual({ scopeType: 'cmmn', scopeId: 'c2' });
    expect(resolveGalleryQuery({}, runtime))
      .toEqual({ scopeType: 'task', scopeId: 't1' });
    expect(resolveGalleryQuery(
      { scopeType: 'user', definitionKeys: ['contract'], nameLike: 'hd' },
      runtime)).toEqual({
        scopeType: 'user', scopeId: 'olivia',
        definitionKeys: ['contract'], nameLike: 'hd',
      });
    expect(resolveGalleryQuery(
      { scopeType: 'bpmn', scopeId: 'literal-id' }, runtime))
      .toEqual({ scopeType: 'bpmn', scopeId: 'literal-id' });
  });

  it('gallery/delete URLs carry contract params', () => {
    expect(galleryUrl({
      scopeType: 'cmmn', scopeId: 'c1',
      definitionKeys: ['contract', 'policy'], maxRows: 20,
    })).toBe('/api/forms/gallery?scopeType=cmmn&scopeId=c1'
      + '&definitionKeys=contract%2Cpolicy&maxRows=20');
    expect(fileDeleteUrl('f1', 'loanForm', 'docs'))
      .toBe('/api/forms/files/f1?formKey=loanForm&componentId=docs');
  });

  it('parseExtensionsInput normalizes builder text', () => {
    expect(parseExtensionsInput('pdf, .PNG docx pdf'))
      .toEqual(['pdf', 'png', 'docx']);
    expect(parseExtensionsInput('')).toEqual([]);
  });
});
