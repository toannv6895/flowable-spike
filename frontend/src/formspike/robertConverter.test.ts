import { describe, expect, it } from 'vitest';
import { normalizeUnifiedPageDefinition } from './normalize';

// L14/L19 seeded regression (Robert 31/12/2026): mixed legacy page
// (legacy blocks + one non-legacy sibling) must keep legacy meaning,
// and section fields must survive normalize round-trip.
describe('robert converter/normalize', () => {
  it('mixed legacy text stays paragraph, filterBar stays keyword', () => {
    const page = normalizeUnifiedPageDefinition({
      key: 'mix', name: 'Mix',
      components: [
        { id: 't', type: 'text', label: 'Intro', text: 'Hello' },
        { id: 'f', type: 'filterBar', label: 'Filter' },
        { id: 'n', type: 'number', label: 'N', variable: 'n' },
      ],
    }, 'mix');
    expect(page?.components.map((c) => c.type))
      .toEqual(['label', 'text', 'number']);
    expect(page?.components[1].variable).toBe('keyword');
  });

  it('section description survives normalize', () => {
    const page = normalizeUnifiedPageDefinition({
      key: 'p', name: 'P', modelType: 'page', schemaVersion: 2,
      components: [{
        id: 'tabs1', type: 'tabs', label: 'Tabs',
        tabs: [{
          label: 'One', description: 'Mô tả mục',
          components: [{ id: 'h', type: 'heading', label: 'Hi' }],
        }],
      }],
    }, 'p');
    const tab = page?.components[0].tabs?.[0] as
      { description?: string } | undefined;
    expect(tab?.description).toBe('Mô tả mục');
  });
});
