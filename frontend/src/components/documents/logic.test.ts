import { describe, expect, it } from 'vitest';
import type { DocumentItem } from '../../formspike/api';
import {
  buildBreadcrumb, canCreateIn, canDelete, canEdit, canMoveCopy,
  canNewVersion, destinationOptions, fileKind, formatDocDate, formatSize,
  hasPermission, isFolder, metadataFormKey, normalizeDefinitions,
  normalizeFolder, valuesToProperties,
  normalizeMetadata, normalizeVersions, propertiesToRows, rowsToProperties,
  sortItems, versionLabel,
} from './logic';

const item = (patch: Partial<DocumentItem>): DocumentItem => ({
  id: 'x', name: 'x', ...patch,
});

describe('documents permission gating', () => {
  it('uses permissions[] when the backend sends it', () => {
    const viewOnly = item({ permissions: ['document.view'] });
    expect(hasPermission(viewOnly, 'document.view')).toBe(true);
    expect(canEdit(viewOnly)).toBe(false);
    expect(canDelete(viewOnly)).toBe(false);
    expect(canMoveCopy(viewOnly)).toBe(false);
  });

  it('falls back to readOnly when permissions are absent', () => {
    expect(canEdit(item({}))).toBe(true);
    expect(canEdit(item({ readOnly: true }))).toBe(false);
    expect(hasPermission(item({ readOnly: true }), 'document.view')).toBe(true);
    expect(hasPermission(null, 'document.view')).toBe(false);
  });

  it('never deletes or moves special folders, never versions a folder', () => {
    const special = item({
      special: true, folder: true,
      permissions: ['document.view', 'document.delete', 'document.move-or-copy'],
    });
    expect(canDelete(special)).toBe(false);
    expect(canMoveCopy(special)).toBe(false);
    expect(canNewVersion(item({ folder: true }))).toBe(false);
    expect(canNewVersion(item({ mimeType: 'application/pdf' }))).toBe(true);
  });

  it('gates create/upload on the current folder', () => {
    expect(canCreateIn({ id: 'top', name: 'Top', readOnly: true })).toBe(false);
    expect(canCreateIn({ id: 'p', name: 'Personal' })).toBe(true);
    expect(canCreateIn({
      id: 'w', name: 'Work', permissions: ['document.view'],
    })).toBe(false);
    expect(canCreateIn(null)).toBe(false);
  });
});

describe('documents formatting and kinds', () => {
  it('formats sizes', () => {
    expect(formatSize(undefined)).toBe('—');
    expect(formatSize(0)).toBe('0 B');
    expect(formatSize(512)).toBe('512 B');
    expect(formatSize(1024)).toBe('1 KB');
    expect(formatSize(1536)).toBe('1.5 KB');
    expect(formatSize(5 * 1024 * 1024)).toBe('5 MB');
  });

  it('detects folder/pdf/image by mime then extension', () => {
    expect(isFolder(item({ mimeType: 'inode/directory' }))).toBe(true);
    expect(fileKind(item({ mimeType: 'application/pdf', name: 'a' }))).toBe('pdf');
    expect(fileKind(item({ name: 'scan.JPG' }))).toBe('image');
    expect(fileKind(item({ name: 'notes.txt' }))).toBe('file');
    expect(versionLabel(item({ version: 3 }))).toBe('v3');
    expect(versionLabel(item({}))).toBeNull();
    expect(formatDocDate(undefined)).toBe('—');
    expect(formatDocDate('not-a-date')).toBe('—');
  });
});

describe('documents sorting', () => {
  const items = [
    item({ id: '1', name: 'b.pdf', lastModified: '2026-12-01T00:00:00Z' }),
    item({ id: '2', name: 'Folder', folder: true }),
    item({ id: '3', name: 'a.pdf', lastModified: '2026-12-10T00:00:00Z' }),
  ];

  it('keeps folders first and sorts by name/date both ways', () => {
    expect(sortItems(items, 'name', 'asc').map((i) => i.id))
      .toEqual(['2', '3', '1']);
    expect(sortItems(items, 'name', 'desc').map((i) => i.id))
      .toEqual(['2', '1', '3']);
    expect(sortItems(items, 'lastModified', 'desc').map((i) => i.id))
      .toEqual(['2', '3', '1']);
    expect(items.map((i) => i.id)).toEqual(['1', '2', '3']);
  });
});

describe('documents normalizers', () => {
  it('normalizes the top folder with path and content', () => {
    const folder = normalizeFolder({
      id: 'top', name: 'Top', readOnly: true,
      path: [{ id: 'top', name: 'Top' }],
      content: [
        { id: 'personal', name: 'Personal', folder: true, special: true },
        { id: 'f1', name: 'a.pdf', mimeType: 'application/pdf', size: '2048',
          version: 2, permissions: ['document.view', 42] },
        { name: 'no id' },
      ],
    });
    expect(folder?.content?.map((i) => i.id)).toEqual(['personal', 'f1']);
    expect(folder?.content?.[1].size).toBe(2048);
    expect(folder?.content?.[1].permissions).toEqual(['document.view']);
    expect(buildBreadcrumb(folder)).toEqual([{ id: 'top', name: 'Top' }]);
    expect(normalizeFolder(null)).toBeNull();
  });

  it('builds breadcrumb fallbacks', () => {
    expect(buildBreadcrumb({ id: 'p', name: 'Personal' }))
      .toEqual([{ id: 'top', name: 'Top' }, { id: 'p', name: 'Personal' }]);
    expect(buildBreadcrumb({
      id: 'sub', name: 'Sub',
      path: [{ id: 'top', name: 'Top' }, { id: 'p', name: 'Personal' }],
    })).toEqual([
      { id: 'top', name: 'Top' },
      { id: 'p', name: 'Personal' },
      { id: 'sub', name: 'Sub' },
    ]);
  });

  it('accepts wrapped versions and definitions', () => {
    expect(normalizeVersions({ items: [{ id: 'v2', name: 'a', version: 2 }] })
      .map((i) => i.id)).toEqual(['v2']);
    expect(normalizeVersions([{ id: 'v1', name: 'a' }])).toHaveLength(1);
    expect(normalizeDefinitions({
      items: [{ id: 'd1', key: 'invoice', name: 'Invoice' }, { key: 'k2' }],
    })).toEqual([
      { id: 'd1', key: 'invoice', name: 'Invoice' },
      { id: 'k2', key: 'k2', name: 'k2' },
    ]);
  });

  it('reads metadata from map shapes and extracts type', () => {
    expect(normalizeMetadata({ type: 'invoice', amount: 10, vendor: 'ACME' }))
      .toEqual({ type: 'invoice', properties: { amount: '10', vendor: 'ACME' } });
    expect(normalizeMetadata({
      metadataProperties: { type: 'contract', signed: true },
    })).toEqual({ type: 'contract', properties: { signed: 'true' } });
    expect(normalizeMetadata({
      attachments: [{ id: 'f1', metadataProperties: { code: 'A1' } }],
    })).toEqual({ type: undefined, properties: { code: 'A1' } });
    expect(normalizeMetadata(null)).toEqual({ type: undefined, properties: {} });
  });

  it('round-trips metadata rows, dropping blanks', () => {
    const rows = propertiesToRows({ a: '1', b: '2' });
    expect(rows).toEqual([{ key: 'a', value: '1' }, { key: 'b', value: '2' }]);
    expect(rowsToProperties([
      { key: ' a ', value: '9' }, { key: '', value: 'x' }, { key: 'a', value: '10' },
    ])).toEqual({ a: '10' });
  });

  it('keeps metadata form slots and picks create/edit with fallback', () => {
    const [both, editOnly, plain] = normalizeDefinitions({
      items: [
        { id: 'a', key: 'a', name: 'A', version: 2,
          forms: { create: { key: 'fc' }, edit: { key: 'fe' } } },
        { id: 'b', key: 'b', name: 'B', forms: { edit: { key: 'fe2' } } },
        { id: 'c', key: 'c', name: 'C' },
      ],
    });
    expect(both.version).toBe(2);
    expect(metadataFormKey(both, 'create')).toBe('fc');
    expect(metadataFormKey(both, 'edit')).toBe('fe');
    expect(metadataFormKey(editOnly, 'create')).toBe('fe2');
    expect(metadataFormKey(plain, 'edit')).toBeUndefined();
    expect(metadataFormKey(undefined, 'create')).toBeUndefined();
  });

  it('stringifies form values into metadataProperties', () => {
    expect(valuesToProperties({
      vendor: 'ACME', amount: 10, signed: true, empty: '', nil: null,
      tags: ['a'],
    })).toEqual({
      vendor: 'ACME', amount: '10', signed: 'true', tags: '["a"]',
    });
  });
});

describe('documents destinations', () => {
  it('flattens roots and first-level subfolders, excluding self', () => {
    const roots = [
      item({ id: 'personal', name: 'Personal', folder: true }),
      item({ id: 'work', name: 'Work', folder: true }),
      item({ id: 'file', name: 'a.pdf' }),
    ];
    const subs = {
      personal: [item({ id: 'p1', name: 'Invoices', folder: true }),
        item({ id: 'p2', name: 'b.pdf' })],
      work: [item({ id: 'w1', name: 'Cases', folder: true })],
    };
    expect(destinationOptions(roots, subs)).toEqual([
      { id: 'personal', label: 'Personal' },
      { id: 'p1', label: 'Personal / Invoices' },
      { id: 'work', label: 'Work' },
      { id: 'w1', label: 'Work / Cases' },
    ]);
    expect(destinationOptions(roots, subs, 'p1').map((o) => o.id))
      .not.toContain('p1');
  });
});
